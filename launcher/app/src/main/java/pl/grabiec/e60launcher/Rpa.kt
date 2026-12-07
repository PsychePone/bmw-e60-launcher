package pl.grabiec.e60launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * RPA (wskaźnik utraty ciśnienia z czujników ABS) przez diagnostykę DSC `0x29` na `0x6F1` – bez nowego ID nadawania.
 * Joby z SP-Daten (`DSC_60.prg`, rozkodowane z BEST2, docs/15):
 * - `STATUS_RPA` = `21 05` → `61 05` + B2 bit 0 kalibracja (Standardisierung) w toku, bit 1 ostrzeżenie aktywne;
 *   B3 bit 1 system aktywny; B10–B13 półbajtami stan 7 zakresów (15 = zakończony): ogólny, 25–110, 110–135, 135–160,
 *   160–185, 185–210, > 210 km/h.
 * - `RPA_SCHREIBEN 0x01` = `3B 05 01` „Standardisierung starten” – to samo, co „Set tyre pressure” w CCC
 *   (zerowanie po dopompowaniu / zmianie koła; potem auto uczy się w jeździe).
 * DSC siedzi na PT-CAN – czy bramka przepuszcza zapytania z K-CAN, pokaże pierwszy odczyt w aucie (jak DME / EGS).
 */
object RpaParse {
    const val ADDR = 0x29
    val Q_STATUS = byteArrayOf(0x21, 0x05)
    val C_RESET = byteArrayOf(0x3B, 0x05, 0x01)

    fun allowed(addr: Int, p: ByteArray) = addr == ADDR && (Q_STATUS.contentEquals(p) || C_RESET.contentEquals(p))

    data class Status(val calibrating: Boolean, val warning: Boolean, val active: Boolean, val ranges: List<Int>) {
        /** Zakres 25–110 km/h – ten, który kończy się w zwykłej jeździe. */
        val cityDone get() = ranges.getOrNull(1) == 15
        val doneCount get() = ranges.count { it == 15 }
    }

    private fun u(r: ByteArray, i: Int) = r[i].toInt() and 0xff

    fun status(r: ByteArray?): Status? {
        if (r == null || r.size < 14 || u(r, 0) != 0x61 || u(r, 1) != 0x05) return null
        val ranges = listOf(u(r, 10) shr 4, u(r, 10) and 15, u(r, 11) shr 4, u(r, 11) and 15, u(r, 12) shr 4, u(r, 12) and 15, u(r, 13) shr 4)
        return Status(u(r, 2) and 1 != 0, u(r, 2) and 2 != 0, u(r, 3) and 2 != 0, ranges)
    }

    fun resetOk(r: ByteArray?) = r != null && r.size >= 2 && u(r, 0) == 0x7B && u(r, 1) == 0x05
}

/** Stan RPA dla Ustawień › Opony. MainActivity podpina [req], [hold], [post] i [parked]. */
object Rpa {
    @Volatile var req: ((Int, ByteArray, Long) -> ByteArray?)? = null
    @Volatile var hold: (Boolean) -> Unit = {}
    @Volatile var post: (Runnable) -> Unit = Runnable::run
    @Volatile var parked: () -> Boolean = { true }
    var log: (String) -> Unit = { android.util.Log.i("E60Rpa", it) }

    /** null = nie sprawdzano, false = DSC nie odpowiada. */
    var responding by mutableStateOf<Boolean?>(null); internal set
    var status by mutableStateOf<RpaParse.Status?>(null); internal set
    var busy by mutableStateOf(false); internal set
    var message by mutableStateOf<String?>(null); internal set

    private fun run(block: (req: (Int, ByteArray, Long) -> ByteArray?) -> Unit) {
        val r = req
        if (r == null) { responding = false; return }
        if (busy) return
        busy = true
        Thread({
            hold(true)
            try { block(r) } catch (e: Exception) { log("błąd: $e") } finally {
                hold(false)
                post { busy = false }
            }
        }, "rpa").apply { isDaemon = true }.start()
    }

    private fun readNow(r: (Int, ByteArray, Long) -> ByteArray?) {
        var s: RpaParse.Status? = null
        for (i in 0 until 2) { s = RpaParse.status(runCatching { r(RpaParse.ADDR, RpaParse.Q_STATUS, 1000) }.getOrNull()); if (s != null) break }
        log("stan: $s")
        post { responding = s != null; if (s != null) status = s }
    }

    fun read() = run(::readNow)

    /** „Zapisz ciśnienie w oponach” – start kalibracji (`3B 05 01`), tylko na postoju. */
    fun reset() {
        if (!parked()) { message = "Tylko na postoju"; return }
        run { r ->
            val ok = RpaParse.resetOk(runCatching { r(RpaParse.ADDR, RpaParse.C_RESET, 1500) }.getOrNull())
            log("zerowanie: ${if (ok) "OK" else "odrzucone"}")
            post { message = if (ok) "Zapisano – auto nauczy się ciśnienia w czasie jazdy" else "DSC nie przyjął zerowania" }
            Thread.sleep(500)
            readNow(r)
        }
    }

    /** Tekst stanu do wiersza „Wskaźnik ciśnienia (RPA)”. */
    fun stateText(): String = when {
        busy && status == null -> "sprawdzam…"
        responding == false -> "DSC nie odpowiada"
        status == null -> "–"
        status!!.warning -> "Ostrzeżenie – spadek ciśnienia"
        status!!.calibrating || !status!!.cityDone -> "Kalibracja w toku"
        !status!!.active -> "Nieaktywny"
        else -> "Aktywny"
    }

    internal fun demo(s: RpaParse.Status?) { status = s; responding = s != null; busy = false; message = null }
}

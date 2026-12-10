package pl.grabiec.e60launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Odczyty diagnostyczne silnika i skrzyni na ekranie Sport (Piotr, 07.12.2026: „3 i 4 dodajemy”, docs/15).
 * Zapytania i przeliczenia rozkodowane z kodu jobów SP-Daten (BEST2), tylko odczyt:
 *  - skrzynia GS19 (EGS, `0x18`): `21 01` (STATUS_GETRIEBETEMPERATUR) → `61 01 T…`, temperatura oleju = T − 40 °C,
 *  - silnik MSV70 (DME, `0x12`): `30 0E 01` (STATUS_OEL) → `70 0E 01 Th Tl N Qh Ql`,
 *    temperatura oleju z czujnika = Th:Tl (ze znakiem) × 0,1 °C, poziom = N × 0,293 (mm, skala z MESSWERTETAB),
 *  - silnik: `30 1C 01` (STATUS_UBATT) → `70 1C 01 Ah Al U`, napięcie zasilania DME (kl. 87) = U × 0,1016 V.
 * W aucie niesprawdzone: czy DME i EGS (PT-CAN) odpowiadają na K-CAN przez bramkę i czy poziom oleju to mm.
 */
object EngineDiag {
    const val DME = 0x12
    const val EGS = 0x18
    val Q_OIL = byteArrayOf(0x30, 0x0E, 0x01)
    val Q_UBATT = byteArrayOf(0x30, 0x1C, 0x01)
    val Q_GEARBOX = byteArrayOf(0x21, 0x01)

    /** Temperatura oleju skrzyni (°C). */
    var gearboxC by mutableStateOf<Int?>(null)
    /** Temperatura oleju z czujnika DME (°C) – zapas, gdy z K-CAN `0x1D0` nic nie przychodzi. */
    var oilC by mutableStateOf<Float?>(null)
    /** Poziom oleju z czujnika (surowo × 0,293, prawdopodobnie mm) – do sprawdzenia w aucie, na razie tylko pokazujemy liczbę. */
    var oilLevel by mutableStateOf<Float?>(null)
    /** Napięcie zasilania DME (kl. 87) ≈ napięcie instalacji (V). */
    var batteryV by mutableStateOf<Float?>(null)

    data class Oil(val tempC: Float, val level: Float)

    private fun u(r: ByteArray, i: Int) = r[i].toInt() and 0xff

    fun gearbox(r: ByteArray?): Int? =
        if (r != null && r.size >= 3 && u(r, 0) == 0x61 && u(r, 1) == 0x01) u(r, 2) - 40 else null

    fun oil(r: ByteArray?): Oil? {
        if (r == null || r.size < 6 || u(r, 0) != 0x70 || u(r, 1) != 0x0E) return null
        val t = ((u(r, 3) shl 8) or u(r, 4)).toShort() * 0.1f
        return Oil(t, u(r, 5) * 0.29296875f)
    }

    fun voltage(r: ByteArray?): Float? =
        if (r != null && r.size >= 6 && u(r, 0) == 0x70 && u(r, 1) == 0x1C) u(r, 5) * 0.10156249f else null

    /** Zapytania dozwolone w KCanDiag.allowed. */
    fun allowed(addr: Int, p: ByteArray): Boolean = when (addr) {
        DME -> p.contentEquals(Q_OIL) || p.contentEquals(Q_UBATT)
        EGS -> p.contentEquals(Q_GEARBOX)
        else -> false
    }

    fun demo() { gearboxC = 78; oilC = 96.5f; oilLevel = 61.5f; batteryV = 14.2f }
}

/**
 * Odpytywanie silnika i skrzyni co 2 s, tylko gdy: włączone w Ustawieniach › Jazda, ekran Sport otwarty i launcher
 * widoczny. Domyślnie wyłączone – nadawanie na K-CAN przez CANable potrafiło dawać fałszywe „drzwi otwarte”
 * (docs/09 2a). Na czas odczytu adapter zostaje w trybie normalnym (`hold`).
 */
class EnginePoller(
    private val req: (addr: Int, payload: ByteArray, timeoutMs: Long) -> ByteArray?,
    private val hold: (Boolean) -> Unit,
    private val post: (Runnable) -> Unit,
    private val log: (String) -> Unit = { android.util.Log.i("E60Diag", it) },
) {
    @Volatile var enabled = false; set(v) { field = v; update() }
    @Volatile var visible = false; set(v) { field = v; update() }
    @Volatile var started = false; set(v) { field = v; update() }

    @Volatile private var thread: Thread? = null

    @Synchronized private fun update() {
        val want = enabled && visible && started
        if (want && thread == null) {
            hold(true)
            val t = Thread(::loop, "engine-diag").apply { isDaemon = true }
            thread = t
            t.start()
        } else if (!want && thread != null) {
            thread?.interrupt(); thread = null
            hold(false)
        }
    }

    private fun ask(addr: Int, p: ByteArray) = runCatching { req(addr, p, TIMEOUT_MS) }.getOrNull()

    private fun loop() {
        val me = Thread.currentThread()
        var rounds = 0
        while (thread === me) {
            val g = EngineDiag.gearbox(ask(EngineDiag.EGS, EngineDiag.Q_GEARBOX))
            if (thread !== me) return
            val o = EngineDiag.oil(ask(EngineDiag.DME, EngineDiag.Q_OIL))
            if (thread !== me) return
            val v = EngineDiag.voltage(ask(EngineDiag.DME, EngineDiag.Q_UBATT))
            post {
                EngineDiag.gearboxC = g; EngineDiag.oilC = o?.tempC; EngineDiag.oilLevel = o?.level; EngineDiag.batteryV = v
            }
            if (rounds++ % 15 == 0) log("silnik/skrzynia: skrzynia ${g ?: "–"} °C, olej ${o?.tempC ?: "–"} °C, poziom ${o?.level ?: "–"}, napięcie ${v ?: "–"} V")
            try { Thread.sleep(PERIOD_MS) } catch (_: InterruptedException) { return }
        }
    }

    companion object {
        const val PERIOD_MS = 2000L
        const val TIMEOUT_MS = 800L
    }
}

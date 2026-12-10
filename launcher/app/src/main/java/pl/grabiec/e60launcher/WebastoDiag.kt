package pl.grabiec.e60launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Diagnostyka Webasto (Piotr, 07.12.2026: „nie działa mi … są jakieś testy wykonawcze?”; projekt FigCraft rząd y 12558).
 * Moduł SHZH (Standheizung / Zuheizer), adres `0x7A`, plik SP-Daten SHZH_E65 (autor: Webasto AG). Zapytania i bajty
 * rozkodowane z kodu jobów (BEST2), odpowiedź od bajtu usługi:
 *  - `21 04` STATUS_IO → `61 04 P U S D G H`: płyn P − 40 °C, napięcie U × 0,06826 V, stan S (tabela ZUSTANDTEXTE,
 *    kolumna benzyna), dmuchawa spalania D %, świeca G %, pompka paliwa = (10000 / H) / 100 Hz (0 = stoi),
 *  - `30 02 01` → `70 02 01 X`: przekaźniki – 0x01 grzanie, 0x04 pompka, 0x08 pompa wody, 0x10 dmuchawa, 0x20 świeca,
 *    0x40 zawór, 0x80 płomień,
 *  - `22 30 00` SHZH_CODIERUNG_LESEN → `62 30 00 X`: bit 0 = ogrzewanie postojowe (0 = tylko dogrzewacz), bit 1 =
 *    pseudo-dogrzewanie, bit 7 = wyłączone w kodowaniu,
 *  - `21 03` STARTZAEHLER → udane starty = B6·256 + B5; `21 02` BETRIEBSDATEN → godziny pracy = B7·256 + B6,
 *  - `18 02 FF FF` błędy (DtcParse), teksty z bazy błędów (SHZH_E65).
 * Działania (za potwierdzeniem, tylko na postoju): `31 25` HGV_ENTRIEGELN – zdjęcie blokady po nieudanych startach;
 * `31 21` / `31 22` STEUERN_ZUHEIZER wł. / wył. – test pracy, Webasto ignoruje wtedy K-CAN i gaśnie samo po 3 min.
 * W aucie niesprawdzone.
 */
object WebastoParse {
    const val ADDR = 0x7A
    val Q_STATUS = byteArrayOf(0x21, 0x04)
    val Q_RELAYS = byteArrayOf(0x30, 0x02, 0x01)
    val Q_CODING = byteArrayOf(0x22, 0x30, 0x00)
    val Q_STARTS = byteArrayOf(0x21, 0x03)
    val Q_HOURS = byteArrayOf(0x21, 0x02)
    val Q_FAULTS = byteArrayOf(0x18, 0x02, 0xFF.toByte(), 0xFF.toByte())
    val Q_IDENT = byteArrayOf(0x1A, 0x80.toByte())
    val C_UNLOCK = byteArrayOf(0x31, 0x25)
    val C_TEST_ON = byteArrayOf(0x31, 0x21)
    val C_TEST_OFF = byteArrayOf(0x31, 0x22)
    private val ALL = listOf(Q_STATUS, Q_RELAYS, Q_CODING, Q_STARTS, Q_HOURS, Q_FAULTS, Q_IDENT, C_UNLOCK, C_TEST_ON, C_TEST_OFF)

    fun allowed(addr: Int, p: ByteArray) = addr == ADDR && ALL.any { it.contentEquals(p) }

    data class Status(val coolantC: Int, val voltage: Float, val state: Int, val blowerPct: Int, val glowPct: Int, val pumpHz: Float)
    data class Coding(val parking: Boolean, val pseudo: Boolean, val disabled: Boolean)

    const val R_HEATING = 0x01; const val R_PUMP = 0x04; const val R_WATER = 0x08; const val R_BLOWER = 0x10
    const val R_GLOW = 0x20; const val R_VALVE = 0x40; const val R_FLAME = 0x80

    private fun u(r: ByteArray, i: Int) = r[i].toInt() and 0xff

    fun status(r: ByteArray?): Status? {
        if (r == null || r.size < 8 || u(r, 0) != 0x61 || u(r, 1) != 0x04) return null
        val h = u(r, 7)
        return Status(u(r, 2) - 40, (u(r, 3) * 6826 + 500) / 100000f, u(r, 4), u(r, 5), u(r, 6),
            if (h == 0) 0f else (10000 / h) / 100f)
    }

    fun relays(r: ByteArray?): Int? =
        if (r != null && r.size >= 4 && u(r, 0) == 0x70 && u(r, 1) == 0x02) u(r, 3) else null

    fun coding(r: ByteArray?): Coding? {
        if (r == null || r.size < 4 || u(r, 0) != 0x62 || u(r, 1) != 0x30 || u(r, 2) != 0x00) return null
        val x = u(r, 3)
        return Coding(parking = x and 1 != 0, pseudo = x and 2 != 0, disabled = x and 0x80 != 0)
    }

    fun starts(r: ByteArray?): Int? =
        if (r != null && r.size >= 7 && u(r, 0) == 0x61 && u(r, 1) == 0x03) u(r, 6) * 256 + u(r, 5) else null

    fun hours(r: ByteArray?): Int? =
        if (r != null && r.size >= 8 && u(r, 0) == 0x61 && u(r, 1) == 0x02) u(r, 7) * 256 + u(r, 6) else null

    // --- stany pracy (ZUSTANDTEXTE, kolumna benzyna) ---
    enum class Group(val text: String) {
        OFF("Gotowe, wyłączone"), START("Rozruch"), HALF("Grzeje – pół mocy"), FULL("Grzeje – pełna moc"),
        AFTER("Wygaszanie"), LOCK("Zablokowane"), PAUSE("Przerwa – płyn ciepły"), FAULT("Usterka – zatrzymane"),
    }

    private val G_OFF = Group.OFF; private val G_START = Group.START; private val G_HALF = Group.HALF; private val G_FULL = Group.FULL
    private val G_AFTER = Group.AFTER; private val G_LOCK = Group.LOCK; private val G_PAUSE = Group.PAUSE; private val G_FAULT = Group.FAULT

    private val STATES: Map<Int, Pair<String, Group>> = mapOf(
        0x01 to ("ABR11" to G_AFTER), 0x02 to ("ABR12" to G_AFTER), 0x03 to ("ABR13" to G_AFTER), 0x05 to ("ABR15" to G_AFTER),
        0x07 to ("ABR22" to G_AFTER), 0x08 to ("ABR23" to G_AFTER), 0x09 to ("ABR24" to G_AFTER), 0x0A to ("ABR25" to G_AFTER),
        0x0B to ("ABR32" to G_AFTER), 0x12 to ("ABSCH" to G_OFF), 0x13 to ("AUS" to G_OFF), 0x14 to ("BBTL" to G_HALF),
        0x15 to ("BBVL" to G_FULL), 0x16 to ("BFOE11" to G_START), 0x1B to ("BFOE21" to G_START), 0x1D to ("BFOE33" to G_START),
        0x1F to ("BFOE42" to G_START), 0x20 to ("FLA1" to G_START), 0x21 to ("FLA2" to G_START), 0x22 to ("FLA3" to G_START),
        0x23 to ("FLA4" to G_START), 0x24 to ("FLM1" to G_START), 0x25 to ("FLM2" to G_START), 0x26 to ("FLM3" to G_START),
        0x27 to ("FLM4" to G_START), 0x29 to ("GSR1" to G_START), 0x2A to ("GSR2" to G_START), 0x2B to ("GSR3" to G_START),
        0x2C to ("GSR4" to G_START), 0x2D to ("HGA" to G_LOCK), 0x2E to ("HGE" to G_LOCK), 0x2F to ("HGV" to G_LOCK),
        0x30 to ("KUEG1" to G_AFTER), 0x31 to ("KUEG2" to G_AFTER), 0x32 to ("KUEG3" to G_AFTER), 0x33 to ("KUEG4" to G_AFTER),
        0x34 to ("LTV1" to G_HALF), 0x35 to ("LTV2" to G_HALF), 0x38 to ("LUE" to G_START), 0x36 to ("LVT1" to G_FULL),
        0x37 to ("LVT2" to G_FULL), 0x50 to ("LOS" to G_START), 0x3A to ("RP2" to G_PAUSE), 0x3B to ("RUA" to G_OFF),
        0x3C to ("STV" to G_FAULT), 0x3E to ("VFOE1" to G_START), 0x40 to ("VGL1" to G_START), 0x46 to ("VGL10" to G_START),
        0x47 to ("VGL11" to G_START), 0x41 to ("VGL2" to G_START), 0x42 to ("VGL3" to G_START), 0x43 to ("VGL4" to G_START),
        0x44 to ("VGL5" to G_START),
    )

    fun group(state: Int): Group? = STATES[state]?.second
    fun code(state: Int): String = STATES[state]?.first ?: "%02X".format(state)

    /** Etap rozruchu 0–3 (przedmuch, żarzenie, paliwo, płomień) albo null. */
    fun startStep(state: Int): Int? {
        val a = STATES[state]?.first ?: return null
        return when {
            a.startsWith("LUE") || a.startsWith("LOS") -> 0
            a.startsWith("VGL") || a.startsWith("GSR") -> 1
            a.startsWith("VFOE") || a.startsWith("BFOE") -> 2
            a.startsWith("FLA") || a.startsWith("FLM") -> 3
            else -> null
        }
    }

    /** Krótki opis stanu po polsku. */
    fun stateText(state: Int): String {
        val a = STATES[state]?.first ?: return "Stan %02X".format(state)
        return when {
            a.startsWith("LUE") -> "Przedmuch"
            a.startsWith("LOS") -> "Rozruch dmuchawy"
            a.startsWith("VGL") || a.startsWith("GSR") -> "Żarzenie świecy"
            a.startsWith("VFOE") || a.startsWith("BFOE") -> "Podawanie paliwa"
            a.startsWith("FLA") || a.startsWith("FLM") -> "Sprawdzanie płomienia"
            a.startsWith("LTV") || a.startsWith("LVT") -> "Zmiana mocy"
            a.startsWith("ABR") -> "Wypalanie"
            a.startsWith("KUEG") -> "Chłodzenie"
            a == "ABSCH" -> "Wyłączanie"
            else -> STATES.getValue(state).second.text
        }
    }

    val STEPS = listOf("Przedmuch", "Żarzenie świecy", "Podawanie paliwa", "Płomień")
}

class WebastoDiag(
    private val req: (addr: Int, payload: ByteArray, timeoutMs: Long) -> ByteArray?,
    private val hold: (Boolean) -> Unit,
    private val post: (Runnable) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = { android.util.Log.i("E60Webasto", it) },
    private val tickMs: Long = 1000,
) {
    enum class Phase { IDLE, READING, ACTION, TESTING }
    enum class TestResult { FLAME, NO_FLAME, REFUSED, STOPPED }

    var phase by mutableStateOf(Phase.IDLE); internal set
    /** null = jeszcze nie sprawdzano, false = moduł nie odpowiedział. */
    var responding by mutableStateOf<Boolean?>(null); internal set
    var status by mutableStateOf<WebastoParse.Status?>(null); internal set
    var relays by mutableStateOf<Int?>(null); internal set
    var coding by mutableStateOf<WebastoParse.Coding?>(null); internal set
    var starts by mutableStateOf<Int?>(null); internal set
    var hours by mutableStateOf<Int?>(null); internal set
    var faults by mutableStateOf<List<DtcFault>?>(null); internal set
    /** Ostatni odczyt błędów się nie udał – [faults] to lista z [faultsAt]. */
    var faultsStale by mutableStateOf(false); internal set
    var faultsAt by mutableStateOf(0L); internal set
    var time by mutableStateOf(0L); internal set
    var message by mutableStateOf<String?>(null); internal set
    // test pracy
    var testElapsedMs by mutableStateOf(0L); internal set
    var testResult by mutableStateOf<TestResult?>(null); internal set
    var flameAtMs by mutableStateOf<Long?>(null); internal set
    var testSteps by mutableStateOf(emptySet<Int>()); internal set
    var db: DtcDb? by mutableStateOf(null)

    val busy get() = phase != Phase.IDLE
    val locked get() = status?.let { WebastoParse.group(it.state) == WebastoParse.Group.LOCK } == true ||
        faults.orEmpty().any { it.code == 0x9B2E && it.present }
    /** Coś wymaga uwagi (kropka przy „Diagnostyka ›”). */
    val attention get() = responding == false || locked || coding?.let { !it.parking || it.disabled } == true ||
        faults.orEmpty().isNotEmpty()

    fun text(code: Int): Pair<String, String>? = db?.text(SGBD, code)

    @Volatile private var worker: Thread? = null
    @Volatile private var stopReq = false

    private fun ask(p: ByteArray, t: Long = TIMEOUT_MS) = runCatching { req(WebastoParse.ADDR, p, t) }.getOrNull()

    private fun run(ph: Phase, block: () -> Unit) {
        if (worker != null) return
        stopReq = false
        phase = ph
        val t = Thread({
            hold(true)
            try { block() } catch (e: Exception) { log("błąd: $e") } finally {
                hold(false)
                post { phase = Phase.IDLE; worker = null }
            }
        }, "webasto-diag").apply { isDaemon = true }
        worker = t
        t.start()
    }

    /** Pełny odczyt: stan, przekaźniki, kodowanie, liczniki, błędy. */
    fun read() = run(Phase.READING) { readAll() }

    private fun readAll() {
        var s = WebastoParse.status(ask(WebastoParse.Q_STATUS))
        if (s == null && !stopReq) s = WebastoParse.status(ask(WebastoParse.Q_STATUS))   // drugie podejście (zakłócenia)
        if (s == null && !stopReq) s = WebastoParse.status(ask(WebastoParse.Q_STATUS))
        if (s == null) {
            log("brak odpowiedzi z 0x7A")
            post { responding = false; time = now() }
            return
        }
        val rel = WebastoParse.relays(ask(WebastoParse.Q_RELAYS))
        val cod = WebastoParse.coding(ask(WebastoParse.Q_CODING))
        val st = WebastoParse.starts(ask(WebastoParse.Q_STARTS))
        val h = WebastoParse.hours(ask(WebastoParse.Q_HOURS))
        val f = readFaults()
        log("stan ${WebastoParse.code(s.state)} (${WebastoParse.stateText(s.state)}), płyn ${s.coolantC} °C, ${"%.1f".format(s.voltage)} V, " +
            "kodowanie $cod, starty $st, godziny $h, błędy ${f?.joinToString { it.codeHex + "/" + "%02X".format(it.status) }}")
        post {
            responding = true; status = s; relays = rel; coding = cod; starts = st; hours = h; time = now()
            // nieudany odczyt błędów nie kasuje ostatniej znanej listy (w aucie 07.12.2026 lista raz była, raz „nie podał”)
            if (f != null) { faults = f; faultsStale = false; faultsAt = time } else if (faults != null) faultsStale = true
        }
    }

    /** Błędy (18 02 FF FF): do 3 prób, dłuższy czas; odmowa (7F 18 …) albo cisza → kolejna próba, w logu surowa odpowiedź. */
    private fun readFaults(): List<DtcFault>? {
        for (i in 1..3) {
            if (stopReq) return null
            val r = ask(WebastoParse.Q_FAULTS, FAULTS_TIMEOUT_MS)
            DtcParse.faults(r)?.let { return it }
            log("błędy: próba $i nieudana – ${r?.joinToString(" ") { "%02X".format(it) } ?: "cisza"}")
            try { Thread.sleep(tickMs * 2 / 5) } catch (_: InterruptedException) { return null }
        }
        return null
    }

    /** Zdjęcie blokady po nieudanych startach (31 25), potem ponowny odczyt. */
    fun unlock() = run(Phase.ACTION) {
        val r = ask(WebastoParse.C_UNLOCK)
        val ok = r != null && r.isNotEmpty() && r[0] == 0x71.toByte()
        log("odblokowanie: ${if (ok) "OK" else "odrzucone (${r?.joinToString(" ") { "%02X".format(it) }})"}")
        post { message = if (ok) "Odblokowano – Webasto ruszy z pilota, timera albo testu" else "Webasto nie przyjęło odblokowania" }
        readAll()
    }

    /** Test pracy (31 21): Webasto rusza, launcher co sekundę czyta stan; koniec po zgaśnięciu, przerwaniu albo ~3,5 min. */
    fun startTest() = run(Phase.TESTING) {
        post { testElapsedMs = 0; testResult = null; flameAtMs = null; testSteps = emptySet(); message = null }
        val r = ask(WebastoParse.C_TEST_ON)
        if (r == null || r.isEmpty() || r[0] != 0x71.toByte()) {
            log("test: polecenie odrzucone (${r?.joinToString(" ") { "%02X".format(it) }})")
            post { testResult = TestResult.REFUSED }
            readAll(); return@run
        }
        log("test: start")
        val t0 = now()
        var flame: Long? = null
        val steps = mutableSetOf<Int>()
        while (!stopReq) {
            val el = now() - t0
            val s = WebastoParse.status(ask(WebastoParse.Q_STATUS))
            val rel = WebastoParse.relays(ask(WebastoParse.Q_RELAYS))
            if (rel != null && rel and WebastoParse.R_FLAME != 0 && flame == null) { flame = el; log("test: płomień po ${el / 1000} s") }
            s?.let { WebastoParse.startStep(it.state)?.let(steps::add) }
            val fl = flame; val st = steps.toSet()
            post { status = s ?: status; relays = rel ?: relays; testElapsedMs = el; flameAtMs = fl; testSteps = st }
            val g = s?.let { WebastoParse.group(it.state) }
            if (el > 20_000 && (g == WebastoParse.Group.OFF || g == WebastoParse.Group.FAULT || g == WebastoParse.Group.LOCK)) break
            if (el > TEST_MAX_MS) break
            try { Thread.sleep(tickMs) } catch (_: InterruptedException) { break }
        }
        if (stopReq) { ask(WebastoParse.C_TEST_OFF); log("test: zatrzymany") }
        val res = when { stopReq -> TestResult.STOPPED; flame != null -> TestResult.FLAME; else -> TestResult.NO_FLAME }
        post { testResult = res }
        readAll()
    }

    fun stop() {
        stopReq = true
        if (phase != Phase.TESTING) worker?.interrupt()
    }

    fun clearTest() { testResult = null; message = null }

    /** Dane przykładowe (Paparazzi). */
    internal fun demo(kind: String) {
        responding = true; time = now(); phase = Phase.IDLE
        status = WebastoParse.Status(8, 12.4f, 0x13, 0, 0, 0f); relays = 0; coding = WebastoParse.Coding(true, false, false)
        starts = 840; hours = 312; faults = emptyList()
        when (kind) {
            "zablokowane" -> {
                status = WebastoParse.Status(8, 11.9f, 0x2F, 0, 0, 0f)
                faults = listOf(DtcFault(0x9B2E, 0x61), DtcFault(0x9B29, 0x21))
            }
            "test" -> {
                phase = Phase.TESTING; status = WebastoParse.Status(12, 12.1f, 0x2A, 35, 80, 0f)
                relays = WebastoParse.R_BLOWER or WebastoParse.R_GLOW or WebastoParse.R_WATER
                testElapsedMs = 72_000; testSteps = setOf(0, 1)
            }
            "brak" -> { responding = false; status = null; coding = null; starts = null; hours = null; faults = null }
            "dogrzewacz" -> { coding = WebastoParse.Coding(false, false, false); faults = listOf(DtcFault(0x9B36, 0x21)) }
        }
    }

    companion object {
        const val SGBD = "SHZH_E65"
        const val TIMEOUT_MS = 1000L
        const val FAULTS_TIMEOUT_MS = 2500L
        const val TEST_MS = 180_000L
        const val TEST_MAX_MS = 210_000L
    }
}

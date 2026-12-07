package pl.grabiec.e60launcher

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File

/*
 * Błędy sterowników (Auto › Serwis › Błędy sterowników, docs/15, FigCraft rząd y 11592).
 *
 * 1. Szukanie: identyfikacja `1A 80` po adresach E60 z SP-Daten (DTC_MODULES). Odpowiada tylko to, co jest w aucie.
 *    W odpowiedzi bajty 10–11 (licząc od 5A) = indeks diagnostyczny → plik SGBD sterownika (baza dtc_db.json).
 *    Lista znalezionych zapamiętana (preferencje „bledy”, w kopii ustawień) – kolejne sprawdzenia pytają tylko je.
 * 2. Odczyt: `18 02 FF FF` → `58 n [kod 2 B, status 1 B]…`. Status: bit 6 = występuje teraz, bit 5 = zapisany,
 *    bit 7 = zapala kontrolkę. Teksty: polskie tłumaczenie + oryginał z SP-Daten.
 * 3. Kasowanie `14 FF FF` → `54 FF FF` – zapis do sterownika (zgoda Piotra 07.12.2026), tylko na postoju, z potwierdzeniem;
 *    po kasowaniu od razu ponowny odczyt (błąd, który wraca, = usterka trwa).
 *
 * Baza tekstów: assets/dtc/dtc_db.json (src/main, we wszystkich buildach; generator launcher/tools/sgbd) albo
 * nowszy plik Android/data/pl.grabiec.e60launcher/files/dtc_db.json. Bez bazy: same kody.
 * Debug: adb shell am broadcast -a pl.grabiec.e60launcher.DTC_SCAN [--ez full true]; log E60Dtc.
 */

/** Adres sterownika, nazwa po polsku, skrót. Lista: ecu/E60.prg (GROBNAME) + T_GRTB (seria E60), docs/15. */
data class DtcModule(val addr: Int, val name: String, val short: String)

val DTC_MODULES = listOf(
    DtcModule(0x00, "Gateway nadwozia", "KGM"), DtcModule(0x01, "Airbagi i bramka", "SGM"),
    DtcModule(0x02, "Przełączniki kierownicy", "SZL"), DtcModule(0x05, "Drzwi kierowcy", "TEFA"),
    DtcModule(0x06, "Drzwi pasażera", "TEBF"), DtcModule(0x07, "Fotel kierowcy", "SSFA"),
    DtcModule(0x08, "Fotel pasażera", "SSBF"), DtcModule(0x0E, "Airbag – środek auta", "SFZ"),
    DtcModule(0x12, "Silnik", "DME"), DtcModule(0x16, "Aktywny układ kierowniczy", "AFS"),
    DtcModule(0x17, "Pompa paliwa", "EKP"), DtcModule(0x18, "Skrzynia biegów", "EGS"),
    DtcModule(0x1C, "Tempomat (LDM)", "LDM"), DtcModule(0x20, "Ciśnienie w oponach", "RDC"),
    DtcModule(0x21, "Aktywny tempomat", "ACC"), DtcModule(0x22, "Doświetlanie zakrętów", "ALC"),
    DtcModule(0x23, "Aktywna stabilizacja", "ARS"), DtcModule(0x24, "Dach kabrioletu", "CVM"),
    DtcModule(0x29, "DSC i ABS", "DSC"), DtcModule(0x36, "Telefon", "TEL"),
    DtcModule(0x37, "Wzmacniacz audio", "AMP"), DtcModule(0x3B, "Nawigacja", "NAV"),
    DtcModule(0x3C, "Zmieniarka CD", "CDC"), DtcModule(0x3D, "Wyświetlacz HUD", "HUD"),
    DtcModule(0x3F, "Audio CCC", "ASK"), DtcModule(0x40, "Kluczyk i zapłon", "CAS"),
    DtcModule(0x41, "Alarm", "DWA"), DtcModule(0x43, "Zasilanie", "MPM"),
    DtcModule(0x44, "Szyberdach", "SHD"), DtcModule(0x47, "Tuner antenowy", "ANT"),
    DtcModule(0x53, "Tuner cyfrowy (USA)", "IBOC"), DtcModule(0x54, "Radio satelitarne", "SAT"),
    DtcModule(0x55, "Moduł telefonu", "ISPB"), DtcModule(0x59, "Boczki fotela kierowcy", "ALBV"),
    DtcModule(0x5A, "Boczki fotela pasażera", "ALBV"), DtcModule(0x5B, "Tuner DAB", "DAB"),
    DtcModule(0x5C, "Moduł służbowy", "BEHO"), DtcModule(0x5D, "Asystent pasa ruchu", "TLC"),
    DtcModule(0x5E, "Wybierak biegów", "GWS"), DtcModule(0x60, "Zegary", "KOMBI"),
    DtcModule(0x62, "Bramka MOST", "MOST"), DtcModule(0x63, "CCC", "CCC"),
    DtcModule(0x64, "Czujniki parkowania", "PDC"), DtcModule(0x65, "Przełączniki konsoli", "SZM"),
    DtcModule(0x67, "Kontroler iDrive", "ZBE"), DtcModule(0x6B, "Klapa bagażnika", "HKL"),
    DtcModule(0x70, "Światła", "LM"), DtcModule(0x72, "Moduł nadwozia", "KBM"),
    DtcModule(0x73, "Monitor centralny", "CID"), DtcModule(0x74, "Monitor tylny", "CIDF"),
    DtcModule(0x78, "Klimatyzacja", "IHKA"), DtcModule(0x7A, "Ogrzewanie postojowe", "SHZH"),
    DtcModule(0xA0, "CCC – aplikacje", "CCC"), DtcModule(0xA1, "Airbag – słupek B lewy", "SBSL"),
    DtcModule(0xA2, "Airbag – słupek B prawy", "SBSR"),
)

fun dtcModule(addr: Int) = DTC_MODULES.firstOrNull { it.addr == addr } ?: DtcModule(addr, "Sterownik 0x%02X".format(addr), "")

/** Błąd z pamięci sterownika. */
data class DtcFault(val code: Int, val status: Int) {
    /** Występuje teraz (bit 6). */
    val present get() = status and 0x40 != 0
    /** Zapisany w pamięci (bit 5). */
    val stored get() = status and 0x20 != 0
    /** Zapala kontrolkę (bit 7). */
    val lamp get() = status and 0x80 != 0
    val codeHex get() = "%04X".format(code)
}

/** Znaleziony sterownik: adres, indeks diagnostyczny z 1A 80, błędy z ostatniego odczytu (null = jeszcze nie czytane / brak odpowiedzi). */
data class DtcFound(val addr: Int, val diag: Int, val faults: List<DtcFault>? = null, val reading: Boolean = false, val error: Boolean = false) {
    val module get() = dtcModule(addr)
}

object DtcParse {
    /** Indeks diagnostyczny z odpowiedzi 1A 80 (od bajtu 5A), np. IHKA `5A 80 00 00 09 12 23 98 09 09 07 91 …` → 0x0791. */
    fun diagIndex(r: ByteArray?): Int? {
        if (r == null || r.size < 12 || r[0] != 0x5A.toByte()) return null
        return ((r[10].toInt() and 0xff) shl 8) or (r[11].toInt() and 0xff)
    }

    /** Odpowiedź 18 02 FF FF: `58 n [kod hi, kod lo, status]…`; null = odpowiedź negatywna / zła. */
    fun faults(r: ByteArray?): List<DtcFault>? {
        if (r == null || r.size < 2 || r[0] != 0x58.toByte()) return null
        val n = r[1].toInt() and 0xff
        return (0 until n).mapNotNull { i ->
            val o = 2 + i * 3
            if (o + 2 >= r.size) null
            else DtcFault(((r[o].toInt() and 0xff) shl 8) or (r[o + 1].toInt() and 0xff), r[o + 2].toInt() and 0xff)
        }
    }

    /** Zapis listy: „78:0791:9C5C/61,9C4E/21;60:06E0:” (adres:indeks:błędy; „?” = błędy nieprzeczytane). */
    fun encode(list: List<DtcFound>) = list.joinToString(";") { f ->
        "%02X:%04X:".format(f.addr, f.diag) + (f.faults?.joinToString(",") { "%04X/%02X".format(it.code, it.status) } ?: "?")
    }

    fun decode(s: String?): List<DtcFound> = s.orEmpty().split(';').mapNotNull { e ->
        val p = e.split(':')
        if (p.size < 3) return@mapNotNull null
        val faults = if (p[2] == "?") null else p[2].split(',').filter { it.contains('/') }.map {
            val (c, st) = it.split('/'); DtcFault(c.toInt(16), st.toInt(16))
        }
        runCatching { DtcFound(p[0].toInt(16), p[1].toInt(16), faults) }.getOrNull()
    }
}

/** Baza z SP-Daten: (adres, indeks) → pliki SGBD; SGBD → kod → [polski, oryginał]. */
class DtcDb(json: JSONObject) {
    data class Variant(val sgbd: String, val series: String, val name: String)

    private val variants = HashMap<String, List<Pair<Int, Variant>>>()
    private val faults = HashMap<String, JSONObject>()
    private val root = json

    init {
        val v = json.getJSONObject("variants")
        v.keys().forEach { adr ->
            val a = v.getJSONArray(adr)
            variants[adr.uppercase()] = (0 until a.length()).map { i ->
                val e = a.getJSONObject(i)
                e.getString("diag").toInt(16) to Variant(e.getString("sgbd"), e.optString("series"), e.optString("name"))
            }
        }
    }

    private fun table(sgbd: String): JSONObject? =
        faults.getOrPut(sgbd) { root.getJSONObject("faults").optJSONObject(sgbd) ?: return null }

    /**
     * Plik SGBD sterownika. Kilka kandydatów (silnik: ten sam indeks w różnych silnikach) – wygrywa ten, który zna
     * najwięcej odczytanych kodów, potem seria E60.
     */
    fun sgbd(addr: Int, diag: Int, codes: List<Int> = emptyList()): Variant? {
        val all = variants["%02X".format(addr)] ?: return null
        val c = all.filter { it.first == diag }.map { it.second }.ifEmpty { return null }
        return c.maxWithOrNull(compareBy<Variant>({ v -> codes.count { table(v.sgbd)?.has("%04X".format(it)) == true } },
            { if (it.series == "E60") 2 else if (it.series.startsWith("E6")) 1 else 0 }))
    }

    /** [polski, oryginał] albo null. */
    fun text(sgbd: String?, code: Int): Pair<String, String>? {
        val a = table(sgbd ?: return null)?.optJSONArray("%04X".format(code)) ?: return null
        return a.optString(0) to a.optString(1)
    }

    companion object {
        @Volatile private var cached: DtcDb? = null
        @Volatile private var tried = false

        /** Wczytanie (~2 MB JSON) – nie na wątku głównym. Najpierw plik w files/, potem asset. */
        fun load(ctx: Context): DtcDb? {
            cached?.let { return it }
            if (tried) return null
            synchronized(this) {
                cached?.let { return it }
                tried = true
                val text = runCatching { File(ctx.getExternalFilesDir(null), "dtc_db.json").takeIf { it.exists() }?.readText() }.getOrNull()
                    ?: runCatching { ctx.assets.open("dtc/dtc_db.json").bufferedReader().use { it.readText() } }.getOrNull()
                    ?: run { Log.w(DtcScanner.TAG, "brak bazy tekstów błędów (dtc_db.json) – same kody"); return null }
                return runCatching { DtcDb(JSONObject(text)) }.onFailure { Log.w(DtcScanner.TAG, "baza błędów: ${it.message}") }
                    .getOrNull().also { cached = it }
            }
        }
    }
}

/** Zapis listy sterowników (preferencje „bledy”). */
interface DtcStore {
    fun load(): Pair<String?, Long>
    fun save(list: String, time: Long)
}

class DtcPrefs(ctx: Context) : DtcStore {
    private val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    override fun load() = p.getString("lista", null) to p.getLong("czas", 0L)
    override fun save(list: String, time: Long) { p.edit().putString("lista", list).putLong("czas", time).apply() }
    companion object { const val PREFS = "bledy" }
}

/**
 * Skan i odczyt. `req` = KCanDiag.request (blokuje), `hold` = adapter w trybie normalnym na czas skanu (bez przełączania
 * co zapytanie), `post` = wątek główny (stan Compose).
 */
class DtcScanner(
    private val req: (addr: Int, payload: ByteArray, timeoutMs: Long) -> ByteArray?,
    private val store: DtcStore,
    private val hold: (Boolean) -> Unit = {},
    private val post: (Runnable) -> Unit = { it.run() },
    private val now: () -> Long = System::currentTimeMillis,
    private val addresses: List<Int> = DTC_MODULES.map { it.addr },
    private val log: (String) -> Unit = { Log.i(TAG, it) },
) {
    enum class Phase { IDLE, FINDING, READING }

    var phase by mutableStateOf(Phase.IDLE); internal set   // internal: zrzuty Paparazzi
    /** Szukanie: który adres z ilu. */
    var step by mutableIntStateOf(0); internal set   // internal: zrzuty Paparazzi
    val total get() = addresses.size
    var found by mutableStateOf<List<DtcFound>>(emptyList()); internal set   // internal: zrzuty Paparazzi
    /** Czas ostatniego pełnego odczytu (0 = nigdy). */
    var time by mutableLongStateOf(0L); private set
    /** Baza tekstów (ładowana w tle przy pierwszym skanie / wejściu). */
    var db by mutableStateOf<DtcDb?>(null)
    /** Wynik ostatniego kasowania do pokazania („Skasowano 3 błędy · 1 wrócił”). */
    var clearInfo by mutableStateOf<String?>(null); private set

    @Volatile private var worker: Thread? = null

    init {
        val (s, t) = store.load()
        found = DtcParse.decode(s); time = t
    }

    val known get() = found.isNotEmpty()
    val faultCount get() = found.sumOf { it.faults?.size ?: 0 }
    val busy get() = phase != Phase.IDLE

    fun sgbd(f: DtcFound) = db?.sgbd(f.addr, f.diag, f.faults.orEmpty().map { it.code })
    fun text(f: DtcFound, fault: DtcFault) = db?.text(sgbd(f)?.sgbd, fault.code)

    /** full = szukanie od nowa po wszystkich adresach; inaczej tylko zapamiętane (albo szukanie, gdy lista pusta). */
    fun start(full: Boolean = false) {
        if (worker != null) return
        val search = full || found.isEmpty()
        // najpierw przypisanie, potem start – wątek sprawdza `worker === siebie`
        val t = Thread({ run(search) }, "dtc-scan").apply { isDaemon = true }
        worker = t; t.start()
    }

    fun stop() { worker?.interrupt(); worker = null }

    private fun run(search: Boolean) {
        val me = Thread.currentThread()
        hold(true)
        try {
            if (search) {
                post { phase = Phase.FINDING; step = 0; found = emptyList(); clearInfo = null }
                val list = ArrayList<DtcFound>()
                var misses = 0
                for ((i, a) in addresses.withIndex()) {
                    if (worker !== me) return
                    post { step = i + 1 }
                    // Każda odpowiedź (też odmowa 7F 1A …) = sterownik jest. W aucie 07.12.2026 skan znalazł tylko 2 –
                    // wcześniej odpowiedź bez indeksu przepadała bez śladu w logu.
                    val r = ask(a, IDENT, IDENT_MS)
                    if (r == null) { misses++; continue }
                    val d = DtcParse.diagIndex(r) ?: 0
                    log("0x%02X %s: ".format(a, dtcModule(a).short) +
                        if (d != 0) "indeks %04X".format(d) else "bez indeksu (${r.joinToString(" ") { "%02X".format(it) }})")
                    val f = readFaults(DtcFound(a, d), me) ?: return
                    list += f
                    post { found = list.toList() }
                }
                log("szukanie: ${list.size} odpowiedziało, $misses cisza")
                finishRound(list)
            } else {
                val list = found.map { it.copy(faults = null, reading = false, error = false) }.toMutableList()
                post { phase = Phase.READING; found = list.toList(); clearInfo = null }
                for (i in list.indices) {
                    if (worker !== me) return
                    post { found = list.mapIndexed { j, f -> if (j == i) f.copy(reading = true) else f } }
                    list[i] = readFaults(list[i], me) ?: return
                    post { found = list.toList() }
                }
                finishRound(list)
            }
        } catch (_: InterruptedException) {
        } finally {
            hold(false)
            if (worker === me) worker = null
            post { phase = Phase.IDLE }
        }
    }

    private fun finishRound(list: List<DtcFound>) {
        val t = now()
        store.save(DtcParse.encode(list), t)
        post { found = list.toList(); time = t }
        log("koniec: ${list.size} sterowników, ${list.sumOf { it.faults?.size ?: 0 }} błędów")
    }

    /** null = przerwane. Brak odpowiedzi na 18 → error (sterownik jest, ale błędów nie podał). */
    private fun readFaults(f: DtcFound, me: Thread): DtcFound? {
        if (worker !== me) return null
        val r = DtcParse.faults(ask(f.addr, READ, READ_MS))
        r?.forEach { log("0x%02X %s: %s status %02X".format(f.addr, f.module.short, it.codeHex, it.status)) }
        return f.copy(faults = r, reading = false, error = r == null)
    }

    private fun ask(addr: Int, p: ByteArray, timeout: Long): ByteArray? =
        runCatching { req(addr, p, timeout) }.onFailure { if (it is InterruptedException) throw it }.getOrNull()

    /** Kasowanie błędów jednego sterownika (albo wszystkich: addr = null) i ponowny odczyt. */
    fun clear(addr: Int?) {
        if (!CLEAR_ENABLED || worker != null) return
        val targets = found.filter { (addr == null || it.addr == addr) && !it.faults.isNullOrEmpty() }
        val before = targets.sumOf { it.faults!!.size }
        worker = Thread({
            val me = Thread.currentThread()
            hold(true)
            try {
                post { phase = Phase.READING }
                val list = found.toMutableList()
                for (t in targets) {
                    val r = ask(t.addr, CLEAR, READ_MS)
                    log("kasowanie 0x%02X: %s".format(t.addr, r?.joinToString(" ") { "%02X".format(it) } ?: "brak odpowiedzi"))
                    val i = list.indexOfFirst { it.addr == t.addr }
                    list[i] = readFaults(list[i], me) ?: return@Thread
                }
                val after = targets.sumOf { t -> list.first { it.addr == t.addr }.faults?.size ?: 0 }
                finishRound(list)
                post { clearInfo = "Skasowano ${plural(before, "błąd", "błędy", "błędów")}" + if (after > 0) " · ${plural(after, "wrócił", "wróciły", "wróciło")} – usterka trwa" else "" }
            } finally {
                hold(false); if (worker === me) worker = null; post { phase = Phase.IDLE }
            }
        }, "dtc-clear").apply { isDaemon = true }
        worker!!.start()
    }

    companion object {
        const val TAG = "E60Dtc"
        /** Kasowanie (14 FF FF) = zapis do sterownika. Włączone za zgodą Piotra (07.12.2026), w UI tylko na postoju. */
        const val CLEAR_ENABLED = true
        val IDENT = byteArrayOf(0x1A, 0x80.toByte())
        val READ = byteArrayOf(0x18, 0x02, 0xFF.toByte(), 0xFF.toByte())
        val CLEAR = byteArrayOf(0x14, 0xFF.toByte(), 0xFF.toByte())
        /** Sterownik odpowiada w ~25 ms; zapas na ciszę na magistrali. Brak sterownika = pełny limit, stąd krótko. */
        const val IDENT_MS = 600L
        /** Mniej sterowników = najpewniej zapłon wyłączony (większość K-CAN śpi). W E60 z CCC jest ich kilkanaście. */
        const val FEW = 6
        const val READ_MS = 1500L
        const val ACTION_SCAN = "pl.grabiec.e60launcher.DTC_SCAN"

        fun plural(n: Int, one: String, few: String, many: String) =
            "$n " + when { n == 1 -> one; n % 10 in 2..4 && n % 100 !in 12..14 -> few; else -> many }
    }
}

package pl.grabiec.e60launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Zapytania diagnostyczne BMW (KWP2000 na K-CAN) – TYLKO ODCZYT.
 *
 * Panel klimy E60 (IHKA60) ma adres 0x78 (plik grupowy EDIABAS: „78 .DW. 0790 IHKA60 D_KLIMA E60
 * Klimabedienteil High”). Tester: ramka 0x6F1 [adres, PCI, usługa…]; odpowiedź: 0x600+adres [0xF1, PCI, …],
 * dłuższe odpowiedzi jak ISO-TP (First Frame → Flow Control od testera → Consecutive Frames).
 *
 * Czego szukamy (opis zadań IHKA60, emdzej/ediabasx-docs-sgbd): STATUS_BEDIENTEIL (temperatury z panelu,
 * dmuchawa %, OFF / DEFROST / MAX / AUC / UMLUFT / AC, AUTO nawiewu i dmuchawy), STATUS_REGLERGROESSEN
 * (28 bajtów: nastawy, temperatura wnętrza, zewnętrzna, siła nawiewu). Wszystkie to $30 <LID> $01
 * (InputOutputControlByLocalIdentifier, ReportCurrentState) – identyfikatory LID nieznane, do znalezienia skanem.
 *
 * Blokady w kodzie: panel klimy 0x78 – usługi odczytu $1A (identyfikacja), $21 (odczyt po LID), $30 z parametrem $01
 * (raport stanu), $18 02 FF FF (błędy). Inne adresy (błędy sterowników, Dtc.kt) – tylko $1A 80 i $18 02 FF FF.
 * Kasowanie błędów $14 FF FF tylko przy DtcScanner.CLEAR_ENABLED (zgoda autora). Żadnego sterowania ($30 … $07).
 *
 * Debug (adb, tylko wersja debug):
 *   adb shell am broadcast -a pl.grabiec.e60launcher.DIAG --es req 1A80           # pojedyncze zapytanie (hex)
 *   adb shell am broadcast -a pl.grabiec.e60launcher.DIAG_SCAN --ei from 0 --ei to 255   # $30 LID $01 po kolei
 * Wynik: log E60Diag, skan także do files/diag-scan-*.txt.
 */
class KCanDiag(private val send: (List<KCanLink.Tx>) -> Boolean) {
    private val lock = Object()
    /** Jedno zapytanie naraz (stały odczyt klimy i skan błędów z dwóch wątków; lock.wait zwalnia tylko `lock`). */
    private val serial = Object()
    private var expect = -1
    private var total = 0
    private var buf: ByteArrayOutputStream? = null
    private var result: ByteArray? = null
    private var pending = false
    private var quiet = false

    /** Ramka z magistrali (wątek USB). Interesują nas tylko odpowiedzi 0x600+adres do testera. */
    fun onFrame(id: Int, d: ByteArray) {
        synchronized(lock) {
            if (expect < 0 || id != 0x600 + expect || d.size < 2 || (d[0].toInt() and 0xff) != TESTER) return
            val pci = d[1].toInt() and 0xff
            when (pci shr 4) {
                0 -> {                                                         // Single Frame
                    val len = (pci and 0xF).coerceAtMost(d.size - 2)
                    val p = d.copyOfRange(2, 2 + len)
                    // 7F xx 78 = „przyjęte, odpowiedź za chwilę” – czekamy dalej
                    if (p.size >= 3 && (p[0].toInt() and 0xff) == 0x7F && (p[2].toInt() and 0xff) == 0x78) return
                    finish(p)
                }
                1 -> {                                                         // First Frame
                    if (d.size < 3) return
                    total = ((pci and 0xF) shl 8) or (d[2].toInt() and 0xff)
                    buf = ByteArrayOutputStream().apply { write(d, 3, d.size - 3) }
                    send(listOf(KCanLink.Tx(0x6F1, byteArrayOf(expect.toByte(), 0x30, 0x00, 0x00), log = !quiet)))   // Flow Control
                }
                2 -> {                                                         // Consecutive Frame
                    val b = buf ?: return
                    b.write(d, 2, d.size - 2)
                    if (b.size() >= total) finish(b.toByteArray().copyOf(total))
                }
            }
        }
    }

    private fun finish(p: ByteArray) { result = p; pending = false; buf = null; lock.notifyAll() }

    /** Jedno zapytanie (blokuje, nie na wątku głównym). Zwraca odpowiedź bez adresu i PCI albo null przy braku. */
    fun request(addr: Int, payload: ByteArray, timeoutMs: Long = 1000, quiet: Boolean = false): ByteArray? {
        require(addr in 0..0xFF) { "diagnostyka: zły adres" }
        require(payload.isNotEmpty() && payload.size <= 6) { "diagnostyka: 1–6 bajtów" }
        require(allowed(addr, payload)) { "diagnostyka: niedozwolone zapytanie ${payload.hex()} do 0x%02X".format(addr) }
        synchronized(serial) { return send1(addr, payload, timeoutMs, quiet) }
    }

    private fun send1(addr: Int, payload: ByteArray, timeoutMs: Long, quiet: Boolean): ByteArray? {
        synchronized(lock) {
            expect = addr; result = null; buf = null; pending = true; this.quiet = quiet
            if (!send(listOf(KCanLink.Tx(0x6F1, byteArrayOf(addr.toByte(), payload.size.toByte()) + payload, log = !quiet)))) {
                pending = false; expect = -1; return null
            }
            val end = System.currentTimeMillis() + timeoutMs
            while (pending) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) break
                lock.wait(left)
            }
            expect = -1; pending = false
            return result
        }
    }

    /** Skan $30 <LID> $01 – szukanie identyfikatorów zadań STATUS_*. Wynik do pliku i logu. */
    fun scan(ctx: Context, from: Int, to: Int) = Thread({
        val f = File(ctx.getExternalFilesDir(null), "diag-scan-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt")
        Log.i(TAG, "skan IHKA \$30 LID \$01: ${"%02X".format(from)}..${"%02X".format(to)} → ${f.name}")
        val ident = request(IHKA, byteArrayOf(0x1A, 0x80.toByte()), 1500)
        f.appendText("ident 1A80: ${ident?.hex() ?: "brak odpowiedzi"}\n")
        if (ident == null) { Log.w(TAG, "IHKA nie odpowiada na identyfikację – przerywam skan"); return@Thread }
        var found = 0
        for (lid in from..to) {
            val r = request(IHKA, byteArrayOf(0x30, lid.toByte(), 0x01), 600)
            val line = "30 %02X 01: %s".format(lid, r?.hex() ?: "brak")
            if (r != null && (r[0].toInt() and 0xff) == 0x70) { found++; Log.i(TAG, line) }
            f.appendText(line + "\n")
            Thread.sleep(30)
        }
        Log.i(TAG, "skan: koniec, odpowiedzi pozytywnych: $found")
    }, "kcan-diag-scan").apply { isDaemon = true; start() }

    /** Debug: włączenie / wyłączenie stałego odczytu klimy (IhkaPoller.enabled). */
    var onPollToggle: ((Boolean) -> Unit)? = null
    /** Debug: skan błędów sterowników (DtcScanner.start). */
    var onDtcScan: ((Boolean) -> Unit)? = null

    /** Odbiornik adb (tylko debug). */
    fun registerDebug(ctx: Context): BroadcastReceiver? {
        if (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return null
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    ACTION_DIAG -> {
                        val hex = i.getStringExtra("req") ?: return
                        val p = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
                        Thread({
                            val r = runCatching { request(IHKA, p, 1500) }
                            Log.i(TAG, "zapytanie $hex → ${r.getOrNull()?.hex() ?: r.exceptionOrNull()?.message ?: "brak odpowiedzi"}")
                        }, "kcan-diag").start()
                    }
                    ACTION_SCAN -> scan(ctx, i.getIntExtra("from", 0), i.getIntExtra("to", 255))
                    ACTION_POLL -> onPollToggle?.invoke(i.getBooleanExtra("on", true))
                    DtcScanner.ACTION_SCAN -> onDtcScan?.invoke(i.getBooleanExtra("full", false))
                }
            }
        }
        ContextCompat.registerReceiver(ctx, r, IntentFilter(ACTION_DIAG).apply { addAction(ACTION_SCAN); addAction(ACTION_POLL); addAction(DtcScanner.ACTION_SCAN) }, ContextCompat.RECEIVER_EXPORTED)
        return r
    }

    companion object {
        /** Odczyt: identyfikacja i błędy wszędzie; reszta usług tylko do panelu klimy; kasowanie za zgodą (CLEAR_ENABLED). */
        fun allowed(addr: Int, p: ByteArray): Boolean {
            val h = p.joinToString("") { "%02X".format(it) }
            if (h == "1A80" || h == "1802FFFF") return true
            if (h == "14FFFF") return DtcScanner.CLEAR_ENABLED
            if (EngineDiag.allowed(addr, p) || WebastoParse.allowed(addr, p) || RpaParse.allowed(addr, p)) return true
            if (addr != IHKA) return false
            val sid = p[0].toInt() and 0xff
            return sid == 0x1A || sid == 0x21 || (sid == 0x30 && p.size >= 3 && p[2].toInt() == 0x01)
        }
        private const val TAG = "E60Diag"
        const val TESTER = 0xF1
        const val IHKA = 0x78
        const val ACTION_DIAG = "pl.grabiec.e60launcher.DIAG"
        const val ACTION_SCAN = "pl.grabiec.e60launcher.DIAG_SCAN"
        const val ACTION_POLL = "pl.grabiec.e60launcher.IHKA_POLL"
        fun ByteArray.hex() = joinToString(" ") { "%02X".format(it) }
    }
}

/**
 * Stały odczyt panelu klimy (autor, 19.11.2026: co 0,5 s, bo 2 s to za długo na pokazanie zmiany).
 * Tylko dwa zapytania odczytu: LID 03 (nastawy temperatur, AUTO / OFF) i LID 02 (dmuchawa w %), docs/07.
 * Działa, gdy launcher jest widoczny (onStart → onStop). Gdy IHKA nie odpowiada (zapłon wyłączony, brak
 * adaptera), po ~5 s pustych rund pyta co 3 s. Co ~20 s wpis w logu E60Diag „klima: …” (skuteczność, czas).
 */
class IhkaPoller(private val diag: KCanDiag, private val onData: (lid: Int, data: ByteArray) -> Unit) {
    /**
     * WYŁĄCZONE domyślnie (19.11.2026): przy stałym odczycie (adapter w trybie normalnym) moduły w aucie widziały
     * fałszywie otwarte drzwi pasażera (ramka `0x2FC`, kamera 360 się włączała); w samym nasłuchu – nic.
     * CANable ma transceiver high-speed, a K-CAN to fault-tolerant – docs/09, punkt 2a. Włączanie do testów:
     * adb shell am broadcast -a pl.grabiec.e60launcher.IHKA_POLL --ez on true
     */
    @Volatile var enabled = false

    @Volatile private var thread: Thread? = null

    fun start() {
        if (!enabled || thread != null) return
        thread = Thread(::loop, "ihka-poll").apply { isDaemon = true; start() }
    }

    fun stop() { thread?.let { thread = null; it.interrupt() } }

    private fun loop() {
        val me = Thread.currentThread()
        var misses = 0
        var ok = 0; var rounds = 0; var latency = 0L
        while (thread === me) {
            val t0 = android.os.SystemClock.uptimeMillis()
            var got = false
            for (lid in LIDS) {
                if (thread !== me) return
                val q0 = android.os.SystemClock.uptimeMillis()
                val r = runCatching { diag.request(KCanDiag.IHKA, byteArrayOf(0x30, lid.toByte(), 0x01), TIMEOUT_MS, quiet = true) }.getOrNull()
                latency += android.os.SystemClock.uptimeMillis() - q0
                // odpowiedź spóźniona z poprzedniego zapytania ma inny LID – odrzucamy
                if (r != null && r.size > 3 && r[0] == 0x70.toByte() && r[1] == lid.toByte()) {
                    onData(lid, r.copyOfRange(3, r.size)); got = true; ok++
                }
            }
            if (got) misses = 0 else misses++
            if (++rounds % 40 == 0) {   // co ~20 s: ile odpowiedzi doszło i ile trwało zapytanie
                android.util.Log.i("E60Diag", "klima: ${ok}/${rounds * LIDS.size} odpowiedzi, średnio ${latency / (rounds * LIDS.size)} ms na zapytanie")
                ok = 0; rounds = 0; latency = 0
            }
            val left = (if (misses >= IDLE_AFTER) IDLE_MS else PERIOD_MS) - (android.os.SystemClock.uptimeMillis() - t0)
            if (left > 0) try { Thread.sleep(left) } catch (_: InterruptedException) { return }
        }
    }

    companion object {
        val LIDS = intArrayOf(0x03, 0x02)
        const val PERIOD_MS = 500L
        const val IDLE_MS = 3000L
        /** Tyle pustych rund z rzędu (~5 s) = IHKA śpi albo nie ma adaptera. */
        const val IDLE_AFTER = 10
        /** Przy zakłóceniach nadawanie czeka na ciszę (QUIET_MS 400 ms + przełączenie trybu) – stąd zapas. */
        const val TIMEOUT_MS = 1200L
    }
}

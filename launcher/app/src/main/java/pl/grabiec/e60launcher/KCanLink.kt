package pl.grabiec.e60launcher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.BufferedWriter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/*
 * K-CAN przez CANable (firmware candleLight, protokół gs_usb, USB 1d50:606f) wpięty w USB radia.
 * Android nie ma sterownika gs_usb, więc launcher rozmawia z adapterem przez USB host.
 *
 * Adapter startuje w trybie LISTEN_ONLY (nie nadaje ramek ani bitu ACK); bez obsługi listen-only w firmware
 * nie startujemy wcale.
 *
 * Ramki idą do `onFrame` z wątku czytającego. Opis ramek: katalog docs/sesje, mapa ID: docs/kcan_ids.txt.
 *
 * Debug (tylko wersja debug):
 *   adb shell am broadcast -a pl.grabiec.e60launcher.KCAN_REPLAY --es file /sdcard/Android/data/pl.grabiec.e60launcher/files/x.log
 *   adb shell am broadcast -a pl.grabiec.e60launcher.KCAN_LOG --ez on true      # nagrywanie candump do files/
 *   adb shell am broadcast -a pl.grabiec.e60launcher.KCAN_MARK --es t "opis"
 * Nadawanie: `send()` (KCanControl.kt), tylko ID z TX_ALLOWED. Domyślnie listen-only; na czas nadawania
 * adapter przechodzi w tryb normalny i wraca po 1,5 s ciszy. Test nadawania 18.11.2026: docs/07.
 * Debug: adb shell am broadcast -a pl.grabiec.e60launcher.KCAN_SEND --es frames "1E7#F1FF,1E7#F0FF" --ei gap 120
 * Log: adb logcat -s E60Can
 */
class KCanLink(private val ctx: Context, private val onFrame: (id: Int, data: ByteArray) -> Unit) {
    private val um = ctx.getSystemService(UsbManager::class.java)
    @Volatile private var reader: Thread? = null
    @Volatile private var replay: Thread? = null
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var session: Session? = null
    /** Czas (uptime ms) ostatniej ramki błędu z adaptera – zakłócenia odbioru (np. grzałka fotela pasażera, docs/07). */
    @Volatile var lastErrorAt = 0L; private set
    private var errorBurst = 0
    @Volatile var connected = false; private set
    private var receiver: BroadcastReceiver? = null

    fun start() {
        val f = IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED); addAction(ACTION_PERM)
        }
        val debug = ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debug) { f.addAction(ACTION_REPLAY); f.addAction(ACTION_LOG); f.addAction(ACTION_MARK); f.addAction(ACTION_SEND) }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED, ACTION_PERM -> open()
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> Log.i(TAG, "CANable odłączony")
                    ACTION_REPLAY -> replay(i.getStringExtra("file"))
                    ACTION_LOG -> record(i.getBooleanExtra("on", true))
                    ACTION_MARK -> mark(i.getStringExtra("t") ?: "znacznik")
                    ACTION_SEND -> sendDebug(i.getStringExtra("frames") ?: "", i.getIntExtra("gap", 120))
                }
            }
        }
        // Wyeksportowany tylko na potrzeby adb w wersji debug; w release i tak nie ma akcji debug.
        ContextCompat.registerReceiver(ctx, receiver, f,
            if (debug) ContextCompat.RECEIVER_EXPORTED else ContextCompat.RECEIVER_NOT_EXPORTED)
        open()
    }

    fun stop() {
        reader = null; replay = null
        receiver?.let { runCatching { ctx.unregisterReceiver(it) } }
        record(false)
    }

    /** Otwiera CANable, jeśli jest i nikt go jeszcze nie czyta. Bez zgody na USB prosi o nią raz. */
    fun open() {
        if (reader != null) return
        val dev = find() ?: run { Log.i(TAG, "brak CANable (USB 1d50:606f)"); return }
        if (!um.hasPermission(dev)) {
            Log.i(TAG, "proszę o zgodę na USB")
            val pi = PendingIntent.getBroadcast(ctx, 0, Intent(ACTION_PERM).setPackage(ctx.packageName), PendingIntent.FLAG_MUTABLE)
            um.requestPermission(dev, pi)
            return
        }
        val conn = um.openDevice(dev) ?: run { Log.w(TAG, "nie można otworzyć USB"); return }
        val s = Session(conn, dev)
        val info = try { s.start(BITRATE) } catch (e: Exception) { s.stop(); run { Log.w(TAG, "start: ${e.message}"); return } }
        Log.i(TAG, "K-CAN: $info")
        connected = true
        session = s
        reader = Thread({
            var frames = 0L
            var t = SystemClock.uptimeMillis()
            var lastRx = t
            var hadTraffic = false
            val openedAt = t
            while (reader != null) {
                val n = s.read({ id, data -> frames++; lastRx = SystemClock.uptimeMillis(); hadTraffic = true; log(id, data); onFrame(id, data) },
                    { raw, data -> lastRx = SystemClock.uptimeMillis(); onError(raw, data) }) { id, data ->
                    if (!quietTx) Log.i(TAG, "NADANE (potwierdzone przez adapter): ${"%03X".format(id)}#${data.joinToString("") { "%02X".format(it) }}")
                }
                if (n < 0 && find() == null) { Log.w(TAG, "CANable zniknął z USB"); break }   // odpięty albo zawieszony
                val now = SystemClock.uptimeMillis()
                // Strażnik: była transmisja (auto rozsyła ~155 ramek/s), a od 3 s nic – adapter mógł stanąć.
                // Zamykamy sesję; ponowne otwarcie (reset kanału w adapterze) robi wątek strażnika poniżej.
                if (hadTraffic && now - lastRx > SILENCE_MS) { Log.w(TAG, "strażnik: ${SILENCE_MS / 1000} s bez ramek – ponowne otwarcie adaptera"); reopenAfter = now + 500; deafReopens = 0; break }
                // Głuchy od otwarcia (20.11.2026: po restarcie radia adapter otwarty, a 0 ramek/min przy włączonym zapłonie –
                // gałka i klima martwe do odpięcia CANable). Ponowne otwarcie po DEAF_MS, najwyżej DEAF_MAX razy z rzędu
                // (przy zgaszonym zapłonie magistrala naprawdę milczy – nie mielimy adapterem w nieskończoność).
                if (!hadTraffic && now - openedAt > DEAF_MS && deafReopens == DEAF_MAX) {
                    // ponowne otwieranie nie pomogło (20.11.2026: pomagał dopiero restart radia) – reset portu USB adaptera
                    deafReopens++; Log.w(TAG, "strażnik: adapter dalej głuchy – reset portu USB")
                    onUsbReset?.invoke()
                    // radio 24.11.2026: po resecie wątek dalej czytał starym uchwytem („did not claim interface”) –
                    // zamykamy sesję; adapter otworzy się od nowa po zgłoszeniu USB (ATTACHED) albo po 8 s
                    reopenAfter = now + 8000; break
                }
                if (!hadTraffic && now - openedAt > DEAF_MS && deafReopens < DEAF_MAX) {
                    deafReopens++; Log.w(TAG, "strażnik: ${DEAF_MS / 1000} s od otwarcia bez ramek – ponowne otwarcie ($deafReopens/$DEAF_MAX)")
                    reopenAfter = now + 500; break
                }
                if (hadTraffic) deafReopens = 0
                if (now - t > 60_000) { Log.i(TAG, "ramek/min: $frames"); frames = 0; t = now; writer?.flush() }
            }
            s.stop(); connected = false; reader = null; session = null
            Log.i(TAG, "K-CAN zatrzymany")
            if (reopenAfter > 0) scheduleReopen()
        }, "kcan").apply { isDaemon = true; start() }
    }

    @Volatile private var reopenAfter = 0L
    @Volatile private var deafReopens = 0
    /** Reset portu USB adaptera (root, MainActivity → MapDisplay.rootShell); po nim adapter zgłasza się od nowa. */
    var onUsbReset: (() -> Unit)? = null
    private var lastReopen = 0L

    /** Ponowne otwarcie po strażniku – najwyżej raz na REOPEN_MIN_MS, żeby przy uśpionej magistrali nie mielić. */
    private fun scheduleReopen() {
        val now = SystemClock.uptimeMillis()
        val at = maxOf(reopenAfter, lastReopen + REOPEN_MIN_MS)
        reopenAfter = 0
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ lastReopen = SystemClock.uptimeMillis(); open() }, at - now)
    }

    /** Ramka błędu z adaptera (SocketCAN: id = klasa błędu, dane[1] stan kontrolera, dane[2..3] protokół). */
    private fun onError(raw: Int, data: ByteArray) {
        val now = SystemClock.uptimeMillis()
        if (now - lastErrorAt > 2000) {
            if (errorBurst > 1) Log.w(TAG, "zakłócenia: poprzednia seria $errorBurst ramek błędu")
            errorBurst = 0
            Log.w(TAG, "zakłócenia odbioru: klasa ${"%03X".format(raw and 0x1FFFFFFF)} dane ${data.joinToString(" ") { "%02X".format(it) }}")
        }
        errorBurst++; lastErrorAt = now
    }

    /** Ramka do nadania i przerwa po niej (ms). */
    /** `log = false` – ramka bez wpisu w logu (stały odczyt klimy co 0,5 s, IhkaPoller). */
    class Tx(val id: Int, val data: ByteArray, val gapMs: Long = 0, val log: Boolean = true)

    private val txQueue = java.util.concurrent.LinkedBlockingQueue<List<Tx>>()
    @Volatile private var txThread: Thread? = null
    /** Bieżąca sekwencja bez logu (stały odczyt klimy) – echo z adaptera i powrót do listen-only też bez wpisu. */
    @Volatile private var quietTx = false
    /**
     * Stały odczyt klimy trwa (IhkaPoller): adapter zostaje w trybie normalnym między rundami. Każde przełączenie
     * listen-only ↔ normalny to reset i start kanału w adapterze; przy odczycie co 0,5 s było ich 2–4 na sekundę
     * i 19.11.2026 adapter się zawiesił (trzy diody, zniknął z USB). Przy zakłóceniach i tak wraca do listen-only.
     */
    @Volatile var holdNormal = false

    /**
     * Nadaje sekwencję ramek (kolejka, jedna sekwencja naraz). Tylko ID z TX_ALLOWED.
     * Adapter na czas nadawania przechodzi w tryb normalny i wraca do listen-only po TX_TAIL_MS ciszy.
     * Przy zakłóceniach odbioru (serie ramek błędu, np. przy grzaniu fotela pasażera) czekamy na chwilę ciszy
     * (QUIET_MS bez błędów, najwyżej QUIET_WAIT_MS): adapter w trybie normalnym wysyłałby w trakcie serii
     * sygnały błędu i psuł ramki innym modułom. Zakłócenia idą seriami z przerwami 0,5–3 s, a polecenie trwa ms.
     */
    fun send(frames: List<Tx>): Boolean {
        if (session == null) { Log.w(TAG, "nadawanie: CANable nie jest otwarty"); return false }
        frames.firstOrNull { it.id !in TX_ALLOWED }?.let {
            Log.w(TAG, "nadawanie: ID ${"%03X".format(it.id)} spoza listy dozwolonych – nic nie wysłano"); return false
        }
        txQueue.put(frames)
        if (txThread == null) synchronized(this) {
            if (txThread == null) txThread = Thread(::txLoop, "kcan-tx").apply { isDaemon = true; start() }
        }
        return true
    }

    private fun txLoop() {
        var normal = false
        var echo = 0
        try {
            while (true) {
                val job = txQueue.poll(TX_TAIL_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                val s = session
                if (job == null && s != null && normal && holdNormal &&
                    SystemClock.uptimeMillis() - lastErrorAt > QUIET_MS) continue   // stały odczyt – bez resetu kanału; przy zakłóceniach listen-only
                if (job == null || s == null) {
                    if (normal && s != null) { s.setListenOnly(true); if (!quietTx) Log.i(TAG, "nadawanie: z powrotem listen-only") }
                    normal = false
                    if (job == null) continue else break
                }
                if (SystemClock.uptimeMillis() - lastErrorAt < QUIET_MS) {
                    if (normal) { s.setListenOnly(true); normal = false }
                    val deadline = SystemClock.uptimeMillis() + QUIET_WAIT_MS
                    while (SystemClock.uptimeMillis() - lastErrorAt < QUIET_MS && SystemClock.uptimeMillis() < deadline) Thread.sleep(20)
                    if (SystemClock.uptimeMillis() - lastErrorAt < QUIET_MS) {
                        Log.w(TAG, "nadawanie: ${QUIET_WAIT_MS / 1000} s bez chwili ciszy na magistrali – polecenie pominięte")
                        continue
                    }
                    if (job.any { it.log }) Log.i(TAG, "nadawanie: zakłócenia, nadaję w przerwie")
                }
                if (!normal) { s.setListenOnly(false); normal = true; Thread.sleep(150) }
                quietTx = job.none { it.log }
                for (f in job) {
                    val r = s.write(echo++, f.id, f.data)
                    if (f.log) Log.i(TAG, "nadawanie: ${"%03X".format(f.id)}#${f.data.joinToString("") { "%02X".format(it) }} → USB $r")
                    if (f.gapMs > 0) Thread.sleep(f.gapMs)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "nadawanie: ${e.message}")
            runCatching { session?.setListenOnly(true) }
        } finally { txThread = null }
    }

    /** Debug z adb: ramki `ID#DANE` po przecinku, odstęp `gap` ms. */
    private fun sendDebug(spec: String, gap: Int) {
        val frames = spec.split(',').mapNotNull { parseCandump("(0) kcan ${it.trim()}") }
        if (frames.isEmpty()) { Log.w(TAG, "nadawanie: brak ramek"); return }
        send(frames.map { Tx(it.second, it.third, gap.toLong()) })
    }

    private fun find(): UsbDevice? = um.deviceList.values.firstOrNull { it.vendorId == VID && it.productId == PID }

    /** Odtwarzanie nagrania candump -L (np. z docs/sesje) z zachowaniem odstępów – test bez auta. */
    private fun replay(path: String?) {
        val file = path?.let(::File)
        if (file == null || !file.canRead()) run { Log.w(TAG, "replay: brak pliku $path"); return }
        replay = Thread({
            Log.i(TAG, "replay: ${file.name}")
            var t0 = -1.0; val start = SystemClock.uptimeMillis(); var n = 0
            file.forEachLine { line ->
                if (replay == null || line.isEmpty() || line[0] != '(') return@forEachLine
                val f = parseCandump(line) ?: return@forEachLine
                if (t0 < 0) t0 = f.first
                val due = start + ((f.first - t0) * 1000).toLong()
                val wait = due - SystemClock.uptimeMillis()
                if (wait > 0) Thread.sleep(wait)
                onFrame(f.second, f.third); n++
            }
            Log.i(TAG, "replay: koniec, ramek $n"); replay = null
        }, "kcan-replay").apply { isDaemon = true; start() }
    }

    private fun record(on: Boolean) {
        synchronized(this) {
            writer?.close(); writer = null
            if (!on) return
            val f = File(ctx.getExternalFilesDir(null), "kcan-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".log")
            writer = f.bufferedWriter()
            Log.i(TAG, "nagrywam do ${f.absolutePath}")
        }
    }

    private fun mark(text: String) = synchronized(this) {
        writer?.apply { write("# MARK ${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())} ${stamp()} $text"); newLine(); flush() }
    }

    private fun log(id: Int, data: ByteArray) {
        val w = writer ?: return
        val line = "${stamp()} kcan ${if (id > 0x7FF) "%08X".format(id) else "%03X".format(id)}#${data.joinToString("") { "%02X".format(it) }}"
        synchronized(this) { w.write(line); w.newLine() }
    }

    private fun stamp(): String {
        val us = System.currentTimeMillis() * 1000
        return "(%d.%06d)".format(us / 1_000_000, us % 1_000_000)
    }

    /** gs_usb: konfiguracja i odczyt ramek. */
    private class Session(private val conn: UsbDeviceConnection, dev: UsbDevice) {
        private val intf = dev.getInterface(0)
        private val epIn = (0 until intf.endpointCount).map { intf.getEndpoint(it) }
            .first { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_IN }
        private val epOut = (0 until intf.endpointCount).map { intf.getEndpoint(it) }
            .first { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }
        private val buf = ByteArray(512)

        /** Przełącza tryb kanału: reset i start z flagą listen-only albo bez. */
        fun setListenOnly(on: Boolean) {
            out(2, 0, le(0, 0))
            check(out(2, 0, le(1, if (on) LISTEN_ONLY else 0)) >= 0) { "MODE odrzucony" }
        }

        /** Ramka do nadania (gs_host_frame, 20 B). `echo` wraca w potwierdzeniu od adaptera. */
        fun write(echo: Int, id: Int, data: ByteArray): Int {
            val b = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
            b.putInt(echo); b.putInt(if (id > 0x7FF) id or Int.MIN_VALUE else id)
            b.put(data.size.toByte()); b.put(0); b.put(0); b.put(0)
            b.put(data.copyOf(8))
            return conn.bulkTransfer(epOut, b.array(), 20, 1000)
        }

        private fun out(req: Int, value: Int, data: ByteArray) = conn.controlTransfer(0x41, req, value, intf.id, data, data.size, 1000)
        private fun inp(req: Int, value: Int, len: Int): ByteBuffer? {
            val b = ByteArray(len)
            return if (conn.controlTransfer(0xC1, req, value, intf.id, b, len, 1000) == len) ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN) else null
        }

        fun start(bitrate: Int): String {
            check(conn.claimInterface(intf, true)) { "nie można przejąć interfejsu USB" }
            out(0, 1, le(0x0000beef))                                         // HOST_FORMAT
            val cfg = inp(5, 1, 12) ?: error("brak DEVICE_CONFIG")
            cfg.position(4); val sw = cfg.int
            val bt = inp(4, 0, 40) ?: error("brak BT_CONST")
            val feature = bt.int; val fclk = bt.int
            val tseg1 = bt.int..bt.int; val tseg2 = bt.int..bt.int; bt.int
            val brpMin = bt.int; val brpMax = bt.int; val brpInc = bt.int.coerceAtLeast(1)
            check(feature and LISTEN_ONLY != 0) { "firmware bez listen-only – nie startuję" }
            var t: IntArray? = null
            var brp = brpMin
            while (t == null && brp <= brpMax) {                              // próbkowanie 87,5 %
                if (fclk % (brp * bitrate) == 0) {
                    val tq = fclk / (brp * bitrate)
                    val s1 = (tq * 0.875).roundToInt() - 1; val s2 = tq - 1 - s1
                    if (tq in 8..25 && s1 in tseg1 && s2 in tseg2) t = intArrayOf(1, s1 - 1, s2, 1, brp)
                }
                brp += brpInc
            }
            t ?: error("nie da się ustawić $bitrate bit/s")
            out(2, 0, le(0, 0))                                               // MODE reset
            check(out(1, 0, le(*t)) >= 0) { "BITTIMING odrzucony" }
            check(out(2, 0, le(1, LISTEN_ONLY)) >= 0) { "MODE start odrzucony" }
            return "candleLight sw $sw, ${fclk / 1_000_000} MHz, brp ${t[4]}, listen-only, $bitrate bit/s"
        }

        fun read(onFrame: (Int, ByteArray) -> Unit, onError: (Int, ByteArray) -> Unit = { _, _ -> },
                 onEcho: (Int, ByteArray) -> Unit = { _, _ -> }): Int {
            val n = conn.bulkTransfer(epIn, buf, buf.size, 500)
            if (n < 20) return n
            val b = ByteBuffer.wrap(buf, 0, n).order(ByteOrder.LITTLE_ENDIAN)
            var off = 0
            while (off + 20 <= n) {
                val echo = b.getInt(off); val raw = b.getInt(off + 4)
                val dlc = (buf[off + 8].toInt() and 0xff).coerceAtMost(8)
                val id = if (raw < 0) raw and 0x1FFFFFFF else raw and 0x7FF
                if (raw and 0x20000000 != 0) onError(raw, buf.copyOfRange(off + 12, off + 20))
                else if (echo == -1) onFrame(id, buf.copyOfRange(off + 12, off + 12 + dlc))   // odebrana
                else onEcho(id, buf.copyOfRange(off + 12, off + 12 + dlc))                    // nasza, nadana
                off += 20
            }
            return n
        }

        fun stop() {
            runCatching { out(2, 0, le(0, 0)) }
            runCatching { conn.releaseInterface(intf) }
            conn.close()
        }

        private fun le(vararg v: Int): ByteArray =
            ByteBuffer.allocate(4 * v.size).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putInt(it) } }.array()
    }

    companion object {
        private const val TAG = "E60Can"
        const val VID = 0x1d50
        const val PID = 0x606f
        const val BITRATE = 100_000
        private const val LISTEN_ONLY = 1
        const val ACTION_PERM = "pl.grabiec.e60launcher.KCAN_PERM"
        const val ACTION_REPLAY = "pl.grabiec.e60launcher.KCAN_REPLAY"
        const val ACTION_LOG = "pl.grabiec.e60launcher.KCAN_LOG"
        const val ACTION_MARK = "pl.grabiec.e60launcher.KCAN_MARK"
        const val ACTION_SEND = "pl.grabiec.e60launcher.KCAN_SEND"
        /** Po ilu ms ciszy w kolejce adapter wraca do listen-only. */
        const val TX_TAIL_MS = 300L
        /** Strażnik odbioru: tyle ciszy po wcześniejszym ruchu = adapter do ponownego otwarcia. */
        const val SILENCE_MS = 3000L
        const val REOPEN_MIN_MS = 15_000L
        const val DEAF_MS = 10_000L
        const val DEAF_MAX = 5
        /** Ile ms bez ramek błędu uznajemy za ciszę, w której wolno nadać; ile najwyżej na nią czekamy. */
        const val QUIET_MS = 400L
        const val QUIET_WAIT_MS = 5000L
        /**
         * ID, które launcher wolno nadać – polecenia nagrane z panelu klimy i z CCC (docs/sesje). Każde nowe tylko
         * po zgodzie autora. 1E7/1E8 przyciski grzania foteli, 1D8/1E0 rozdział nawiewu, 1DC rozkład grzania foteli,
         * 3DE program AUTO, 2A2 Webasto, 39E ustawienie zegara, 6F1 zapytania diagnostyczne (KCanDiag: tylko IHKA, tylko odczyt).
         */
        val TX_ALLOWED = setOf(0x1E7, 0x1E8, 0x1D8, 0x1E0, 0x1DC, 0x3DE, 0x2A2, 0x39E, 0x6F1)

        /** `(1795014779.609494) kcan 0A8#23B7F9B0F90F0F00` → (czas s, id, dane). */
        fun parseCandump(line: String): Triple<Double, Int, ByteArray>? {
            val p = line.split(' ')
            if (p.size < 3) return null
            val t = p[0].trim('(', ')').toDoubleOrNull() ?: return null
            val (ids, hex) = p[2].split('#').takeIf { it.size == 2 } ?: return null
            if (hex == "R" || hex.length % 2 != 0) return null
            val id = ids.toIntOrNull(16) ?: return null
            return Triple(t, id, ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
        }
    }
}

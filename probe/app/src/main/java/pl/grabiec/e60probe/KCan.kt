package pl.grabiec.e60probe

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.SystemClock
import java.io.BufferedWriter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/*
 * K-CAN przez CANable z firmware candleLight (protokół gs_usb, USB 1d50:606f).
 * Android nie ma sterownika gs_usb, więc rozmawiamy z adapterem bezpośrednio przez USB host.
 *
 * TYLKO NASŁUCH: adapter startuje w trybie LISTEN_ONLY - nie nadaje ramek ani nawet bitu ACK.
 * Jeśli firmware nie zgłasza obsługi listen-only, start jest przerywany.
 *
 * Log w formacie candump -L: `(sekundy.mikro) kcan ID#DANE`, znaczniki jako `# MARK ...`.
 */
object GsUsb {
    const val VID = 0x1d50
    const val PID = 0x606f

    private const val REQ_HOST_FORMAT = 0
    private const val REQ_BITTIMING = 1
    private const val REQ_MODE = 2
    private const val REQ_BT_CONST = 4
    private const val REQ_DEVICE_CONFIG = 5

    private const val MODE_RESET = 0
    private const val MODE_START = 1
    const val FLAG_LISTEN_ONLY = 1

    private const val FRAME_LEN = 20
    private const val ECHO_RX = -1               // 0xFFFFFFFF = ramka odebrana z magistrali
    const val EFF = 0x80000000.toInt()
    const val RTR = 0x40000000
    const val ERR = 0x20000000

    fun find(um: UsbManager): UsbDevice? =
        um.deviceList.values.firstOrNull { it.vendorId == VID && it.productId == PID }

    class BtConst(b: ByteBuffer) {
        val feature = b.int; val fclk = b.int
        val tseg1Min = b.int; val tseg1Max = b.int; val tseg2Min = b.int; val tseg2Max = b.int
        val sjwMax = b.int; val brpMin = b.int; val brpMax = b.int; val brpInc = b.int
    }

    /** prop, phase1, phase2, sjw, brp dla punktu próbkowania 87,5 %. */
    fun timing(c: BtConst, bitrate: Int): IntArray? {
        var brp = c.brpMin
        while (brp <= c.brpMax) {
            if (c.fclk % (brp * bitrate) == 0) {
                val tq = c.fclk / (brp * bitrate)
                if (tq in 8..25) {
                    val tseg1 = (tq * 0.875).roundToInt() - 1
                    val tseg2 = tq - 1 - tseg1
                    if (tseg1 in c.tseg1Min..c.tseg1Max && tseg2 in c.tseg2Min..c.tseg2Max)
                        return intArrayOf(1, tseg1 - 1, tseg2, minOf(1, c.sjwMax).coerceAtLeast(1), brp)
                }
            }
            brp += c.brpInc.coerceAtLeast(1)
        }
        return null
    }

    fun le(vararg v: Int): ByteArray {
        val b = ByteBuffer.allocate(4 * v.size).order(ByteOrder.LITTLE_ENDIAN)
        v.forEach { b.putInt(it) }
        return b.array()
    }

    class Session(private val conn: UsbDeviceConnection, dev: UsbDevice) {
        private val intf = dev.getInterface(0)
        private val epIn = (0 until intf.endpointCount).map { intf.getEndpoint(it) }
            .first { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_IN }

        private fun out(req: Int, value: Int, data: ByteArray) =
            conn.controlTransfer(0x41, req, value, intf.id, data, data.size, 1000)

        private fun inp(req: Int, value: Int, len: Int): ByteBuffer? {
            val buf = ByteArray(len)
            val n = conn.controlTransfer(0xC1, req, value, intf.id, buf, len, 1000)
            return if (n == len) ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN) else null
        }

        /** Zwraca opis adaptera albo rzuca wyjątek z powodem. */
        fun start(bitrate: Int): String {
            check(conn.claimInterface(intf, true)) { "nie można przejąć interfejsu USB" }
            out(REQ_HOST_FORMAT, 1, le(0x0000beef))
            val cfg = inp(REQ_DEVICE_CONFIG, 1, 12) ?: error("brak DEVICE_CONFIG")
            cfg.position(3)
            val channels = (cfg.get().toInt() and 0xff) + 1
            val sw = cfg.int; val hw = cfg.int
            val bt = BtConst(inp(REQ_BT_CONST, 0, 40) ?: error("brak BT_CONST"))
            check(bt.feature and FLAG_LISTEN_ONLY != 0) { "firmware nie obsługuje listen-only – przerywam, żeby nic nie nadać" }
            val t = timing(bt, bitrate) ?: error("nie da się ustawić $bitrate bit/s przy zegarze ${bt.fclk}")
            out(REQ_MODE, 0, le(MODE_RESET, 0))
            check(out(REQ_BITTIMING, 0, le(*t)) >= 0) { "BITTIMING odrzucony" }
            check(out(REQ_MODE, 0, le(MODE_START, FLAG_LISTEN_ONLY)) >= 0) { "MODE start odrzucony" }
            return "candleLight sw $sw hw $hw, kanały $channels, zegar ${bt.fclk / 1_000_000} MHz, " +
                "brp ${t[4]} tseg1 ${t[0] + t[1]} tseg2 ${t[2]}, listen-only"
        }

        private val buf = ByteArray(512)

        /** Czyta paczkę z USB, woła `onFrame(id, dane, flagi)`. -1 = błąd/timeout. */
        fun read(onFrame: (Int, ByteArray, Int) -> Unit): Int {
            val n = conn.bulkTransfer(epIn, buf, buf.size, 500)
            if (n < FRAME_LEN) return n
            val b = ByteBuffer.wrap(buf, 0, n).order(ByteOrder.LITTLE_ENDIAN)
            val step = if (n % 24 == 0 && n % FRAME_LEN != 0) 24 else FRAME_LEN
            var off = 0
            while (off + FRAME_LEN <= n) {
                val echo = b.getInt(off)
                val id = b.getInt(off + 4)
                val dlc = (buf[off + 8].toInt() and 0xff).coerceAtMost(8)
                val flags = buf[off + 10].toInt() and 0xff
                if (echo == ECHO_RX) onFrame(id, buf.copyOfRange(off + 12, off + 12 + dlc), flags)
                off += step
            }
            return n
        }

        fun stop() {
            runCatching { out(REQ_MODE, 0, le(MODE_RESET, 0)) }
            runCatching { conn.releaseInterface(intf) }
            conn.close()
        }
    }
}

/** Nasłuch K-CAN na osobnym wątku: log do pliku + statystyka ID do podglądu. */
class KCan(private val um: UsbManager, private val dir: File, private val status: (String) -> Unit) {
    class Stat(val id: Int) {
        var count = 0; var data = ByteArray(0); var changedAt = 0L; var changes = 0
    }

    private val stats = HashMap<Int, Stat>()
    @Volatile private var thread: Thread? = null
    @Volatile private var writer: BufferedWriter? = null
    @Volatile var file: File? = null; private set
    @Volatile var frames = 0L; private set
    @Volatile var overflows = 0; private set
    val running get() = thread != null
    private val t0 = SystemClock.elapsedRealtimeNanos()
    private val wall0 = System.currentTimeMillis()

    fun snapshot(): List<Stat> = synchronized(stats) {
        stats.values.map { s -> Stat(s.id).also { it.count = s.count; it.data = s.data; it.changedAt = s.changedAt; it.changes = s.changes } }
    }.sortedBy { it.id }

    fun clearStats() = synchronized(stats) { stats.clear() }

    fun mark(text: String) {
        val line = "# MARK ${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())} ${stamp()} $text"
        synchronized(this) { writer?.apply { write(line); newLine(); flush() } }
        status("znacznik: $text")
    }

    private fun stamp(): String {
        val us = (SystemClock.elapsedRealtimeNanos() - t0) / 1000 + wall0 * 1000
        return "(%d.%06d)".format(us / 1_000_000, us % 1_000_000)
    }

    fun start(bitrate: Int = 100_000) {
        if (running) return
        val dev = GsUsb.find(um) ?: return status("K-CAN: brak CANable (USB 1d50:606f)")
        if (!um.hasPermission(dev)) return status("K-CAN: brak zgody na USB")
        val conn = um.openDevice(dev) ?: return status("K-CAN: nie można otworzyć USB")
        val s = GsUsb.Session(conn, dev)
        val info = try { s.start(bitrate) } catch (e: Exception) { s.stop(); return status("K-CAN: ${e.message}") }
        val f = File(dir, "kcan-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".log")
        file = f
        writer = f.bufferedWriter().also { it.write("# $info, $bitrate bit/s\n") }
        frames = 0; overflows = 0
        status("K-CAN: $info → ${f.name}")
        thread = Thread({
            var lastFlush = SystemClock.uptimeMillis()
            var idle = 0
            while (thread != null) {
                val n = s.read { id, data, flags -> onFrame(id, data, flags) }
                if (n < 0) { if (++idle == 6) status("K-CAN: cisza od 3 s (zapłon? H/L zamienione?)") } else idle = 0
                val now = SystemClock.uptimeMillis()
                if (now - lastFlush > 500) { synchronized(this) { writer?.flush() }; lastFlush = now }
            }
            s.stop()
            synchronized(this) { writer?.close(); writer = null }
            status("K-CAN: zatrzymany, ramek $frames")
        }, "kcan").apply { isDaemon = true; start() }
    }

    private fun onFrame(rawId: Int, data: ByteArray, flags: Int) {
        if (flags and 1 != 0) overflows++
        if (rawId and GsUsb.ERR != 0) return
        frames++
        val ext = rawId and GsUsb.EFF != 0
        val id = if (ext) rawId and 0x1FFFFFFF else rawId and 0x7FF
        val hex = data.joinToString("") { "%02X".format(it) }
        val line = "${stamp()} kcan ${if (ext) "%08X".format(id) else "%03X".format(id)}#${if (rawId and GsUsb.RTR != 0) "R" else hex}"
        synchronized(this) { writer?.apply { write(line); newLine() } }
        synchronized(stats) {
            val st = stats.getOrPut(id) { Stat(id) }
            st.count++
            if (!st.data.contentEquals(data)) {
                if (st.count > 1) { st.changes++; st.changedAt = SystemClock.uptimeMillis() }
                st.data = data
            }
        }
    }

    fun stop() { thread = null }
}

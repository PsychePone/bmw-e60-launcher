package pl.grabiec.e60probe

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel

/**
 * Most do MCU przez eksportowaną usługę systemową radia (com.szchoiceway.eventcenter).
 * Wołamy surowe transakcje Bindera, żeby nie kopiować całego AIDL-a.
 * Kody transakcji wyciągnięte z IEventService tej wersji firmware.
 */
class Mcu(private val ctx: Context, private val onState: (String) -> Unit) {
    private var binder: IBinder? = null

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            binder = service
            onState("połączono z EventCenter")
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            binder = null
            onState("rozłączono z EventCenter")
        }
    }

    fun bind() {
        val i = Intent(ACTION).setPackage(PKG)
        val ok = try { ctx.bindService(i, conn, Context.BIND_AUTO_CREATE) } catch (e: Exception) { false }
        onState(if (ok) "łączenie z EventCenter…" else "nie można połączyć z EventCenter")
    }

    fun unbind() = runCatching { ctx.unbindService(conn) }

    val connected get() = binder != null

    /** Ramka bez sumy kontrolnej, np. F2 00 7A 03 d1 d2 00 – sumę dopisuje EventCenter. */
    fun send(frame: ByteArray): String {
        val b = binder ?: return "BRAK połączenia"
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeByteArray(frame)
            b.transact(TX_SEND_MCU_DATA_KSW, data, reply, 0)
            reply.readException()
            "OK"
        } catch (e: Exception) {
            "BŁĄD: ${e.message}"
        } finally {
            data.recycle(); reply.recycle()
        }
    }

    companion object {
        const val PKG = "com.szchoiceway.eventcenter"
        const val ACTION = "com.szchoiceway.eventcenter.EventService"
        const val DESCRIPTOR = "com.szchoiceway.eventcenter.IEventService"
        const val TX_SEND_MCU_DATA_KSW = 119
    }
}

/**
 * Klima w formacie z CustomerUI (AirDialog) – ten sam interfejs, którego radio używa dla BMW:
 * F2 00 7A 05 b4 b5 b6 b7 b8, jeden bit = jeden przycisk, potem ramka zerowa = puszczenie.
 */
object AirBmw {
    private fun f(idx: Int, bit: Int) = ByteArray(9).also {
        it[0] = 0xF2.toByte(); it[2] = 0x7A; it[3] = 0x05; it[idx] = (1 shl bit).toByte()
    }
    val release = byteArrayOf(0xF2.toByte(), 0x00, 0x7A, 0x05, 0, 0, 0, 0, 0)
    val buttons = listOf(
        "Temp L +" to f(5, 3), "Temp L −" to f(5, 4), "Temp P +" to f(5, 5), "Temp P −" to f(5, 6),
        "Nawiew L +" to f(5, 0), "Nawiew L −" to f(5, 1), "A/C" to f(4, 4), "Klima ON" to f(4, 5),
        "Sync" to f(4, 0), "Szyba przód" to f(4, 2), "Kier. L góra" to f(6, 2), "Kier. L środek" to f(6, 1),
        "Kier. L dół" to f(6, 0), "Kier. L auto" to f(7, 4), "Kier. P góra" to f(7, 2), "Kier. P auto" to f(7, 3),
    )
}

/** Komenda klimy 0x7A w wersji 3-bajtowej (AirCmdUtil, Lexus) – w E60 nie działa. */
object Air {
    fun frame(code: Int): ByteArray {
        val f = byteArrayOf(0xF2.toByte(), 0x00, 0x7A, 0x03, 0, 0, 0)
        if (code and 0x100 != 0) f[5] = (code and 0xFF).toByte() else f[4] = (code and 0xFF).toByte()
        return f
    }
    val release = byteArrayOf(0xF2.toByte(), 0x00, 0x7A, 0x03, 0, 0, 0)

    val buttons = listOf(
        "Temp L +" to 264, "Temp L −" to 272, "Temp P +" to 288, "Temp P −" to 320,
        "Nawiew +" to 257, "Nawiew −" to 258, "Kierunek" to 260, "AUTO" to -128,
        "A/C" to 16, "Recyrk." to 8, "Szyba przód" to 4, "Szyba tył" to 2,
        "Dual/Sync" to 1, "Klima ON/OFF" to 32,
    )
}

fun ByteArray.hex() = joinToString(" ") { "%02X".format(it) }

fun parseHex(s: String): ByteArray? = runCatching {
    s.replace("0x", "", true).split(Regex("[\\s,]+")).filter { it.isNotBlank() }
        .map { it.toInt(16).toByte() }.toByteArray()
}.getOrNull()

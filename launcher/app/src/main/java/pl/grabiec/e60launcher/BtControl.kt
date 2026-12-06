package pl.grabiec.e60launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Parcel
import android.util.Log

/**
 * Sterowanie muzyką w telefonie przez Bluetooth radia (20.11.2026). Telefon gra przez natywny `blink`, nie przez
 * Bluetooth Androida, więc klawisze multimediów do systemu trafiały do YT Music w radiu. Aplikacja Bluetooth KSW
 * (`com.szchoiceway.btsuite`) wystawia usługę `IBTService` (akcja `com.szchoiceway.btsuite.BTService`, bez uprawnień):
 * `sendData(String)` = transakcja 3 – usługa dokleja `AT+` i `\r\n` i pisze do modułu BT (z `BTSuite.apk`:
 * `BTService.SendThread.sendData`). Polecenia muzyki z `BTUtils`: PLAY, PAUSE, PLAYPAUSE, STOP, FORWARD (następny),
 * BACKWARD (poprzedni). Z tej samej usługi korzysta EventCenter.
 */
object BtControl {
    private const val TAG = "E60Bt"
    private const val PKG = "com.szchoiceway.btsuite"
    private const val ACTION = "com.szchoiceway.btsuite.BTService"
    private const val DESCRIPTOR = "com.szchoiceway.btsuite.IBTService"
    private const val TX_SEND_DATA = 3
    private const val TX_HIDE_FLOAT = 2

    const val PLAY = "PLAY"
    const val PAUSE = "PAUSE"
    const val PLAY_PAUSE = "PLAYPAUSE"
    const val NEXT = "FORWARD"
    const val PREV = "BACKWARD"

    @Volatile private var binder: IBinder? = null
    private var bound = false
    private val bg by lazy { Handler(HandlerThread("bt-ctl").apply { start() }.looper) }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) { binder = service; Log.i(TAG, "usługa BT KSW połączona") }
        override fun onServiceDisconnected(name: ComponentName?) { binder = null; Log.w(TAG, "usługa BT KSW rozłączona") }
    }

    fun bind(ctx: Context) {
        if (bound) return
        bound = try {
            ctx.applicationContext.bindService(Intent(ACTION).setPackage(PKG), conn, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) { Log.w(TAG, "bindService: $e"); false }
        if (!bound) Log.i(TAG, "brak usługi BT KSW (emulator?)")
    }

    /** Chowa pływające okno rozmowy aplikacji KSW (`IBTService.hideBTFloatWnd`, transakcja 2) – pokazujemy własny ekran. */
    fun hideFloatWindow() { bg.post {
        val b = binder ?: return@post
        val d = Parcel.obtain(); val r = Parcel.obtain()
        try {
            d.writeInterfaceToken(DESCRIPTOR)
            b.transact(TX_HIDE_FLOAT, d, r, 0); r.readException()
            Log.i(TAG, "okno rozmowy KSW schowane")
        } catch (e: Exception) { Log.w(TAG, "hideBTFloatWnd: $e") } finally { d.recycle(); r.recycle() }
    } }

    /** Polecenie do modułu BT (bez `AT+`), na wątku w tle. */
    fun send(cmd: String) { bg.post {
        val b = binder ?: run { Log.i(TAG, "polecenie $cmd – usługa BT KSW niepołączona"); return@post }
        val d = Parcel.obtain(); val r = Parcel.obtain()
        try {
            d.writeInterfaceToken(DESCRIPTOR); d.writeString(cmd)
            b.transact(TX_SEND_DATA, d, r, 0); r.readException()
            Log.i(TAG, "polecenie: AT+$cmd")
        } catch (e: Exception) { Log.w(TAG, "polecenie $cmd: $e") } finally { d.recycle(); r.recycle() }
    } }
}

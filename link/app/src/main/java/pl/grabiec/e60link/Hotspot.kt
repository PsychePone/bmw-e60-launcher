package pl.grabiec.e60link

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Proxy
import java.util.concurrent.Executors

/**
 * Hotspot telefonu włączany sam, gdy telefon połączy się z radiem po Bluetooth (Piotr 25.11.2026: „aplikacja musi sama
 * włączać tethering i łączyć się z radiem po Wi-Fi po połączeniu Bluetooth”). Radio ma hotspot telefonu zapisany
 * i wskakuje na niego samo, potem łączy się z BMW Link.
 *
 * Jak: TetheringManager.startTethering (API systemowe, ukryte – dostęp przez HiddenApiBypass). Tethering wpuszcza
 * aplikację ze zgodą „Modyfikowanie ustawień systemu” (WRITE_SETTINGS), gdy operator nie wymaga sprawdzenia
 * uprawnień (telefon Piotra: provisioningApp pusty – `dumpsys tethering`). Działa przy zablokowanym ekranie.
 * Wyłączamy tylko hotspot, który sami włączyliśmy (po rozłączeniu Bluetooth z autem).
 */
object Hotspot {
    private const val TAG = "E60LinkHotspot"
    private const val TETHERING_WIFI = 0
    private const val WIFI_AP_STATE_ENABLED = 13
    private const val WIFI_AP_STATE_ENABLING = 12
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var exempt = false

    fun canWrite(ctx: Context) = Settings.System.canWrite(ctx)

    /** Ostatnia próba (widać w aplikacji – bez adb do telefonu nie ma logów). */
    fun lastStatus(ctx: Context): String? = ctx.getSharedPreferences("link", Context.MODE_PRIVATE).getString("hs_status", null)
    private fun status(ctx: Context, s: String) {
        val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date())
        ctx.getSharedPreferences("link", Context.MODE_PRIVATE).edit().putString("hs_status", "$t $s").apply()
        Log.i(TAG, s)
    }

    private fun bypass() {
        if (exempt || Build.VERSION.SDK_INT < 28) return
        HiddenApiBypass.addHiddenApiExemptions("Landroid/net/TetheringManager", "Landroid/net/wifi/WifiManager;->getWifiApState")
        exempt = true
    }

    fun isOn(ctx: Context): Boolean = try {
        bypass()
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
        val st = WifiManager::class.java.getMethod("getWifiApState").invoke(wm) as Int
        st == WIFI_AP_STATE_ENABLED || st == WIFI_AP_STATE_ENABLING
    } catch (e: Throwable) { Log.w(TAG, "stan hotspotu: $e"); false }

    /** Włącza hotspot (z ustawieniami zapisanymi w telefonie). Wynik w logu E60LinkHotspot. */
    fun start(ctx: Context, why: String) {
        if (!canWrite(ctx)) { status(ctx, "brak zgody „Modyfikowanie ustawień systemu” ($why)"); return }
        if (isOn(ctx)) { status(ctx, "hotspot już był włączony ($why)"); return }
        try {
            bypass()
            val tm = ctx.applicationContext.getSystemService("tethering") ?: error("brak TetheringManager")
            val reqB = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder").getConstructor(Int::class.javaPrimitiveType).newInstance(TETHERING_WIFI)
            reqB.javaClass.getMethod("setShouldShowEntitlementUi", Boolean::class.javaPrimitiveType).invoke(reqB, false)
            val req = reqB.javaClass.getMethod("build").invoke(reqB)
            val cbCls = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
            val cb = Proxy.newProxyInstance(cbCls.classLoader, arrayOf(cbCls)) { _, m, args ->
                when (m.name) {
                    "onTetheringStarted" -> { status(ctx, "hotspot włączony ($why)"); started = true }
                    "onTetheringFailed" -> status(ctx, "hotspot nie włączony ($why): błąd ${args?.getOrNull(0)}")
                    "hashCode" -> return@newProxyInstance System.identityHashCode(this)
                    "equals" -> return@newProxyInstance args?.getOrNull(0) === this
                    "toString" -> return@newProxyInstance "E60LinkTetherCb"
                }
                null
            }
            tm.javaClass.getMethod("startTethering", req.javaClass, java.util.concurrent.Executor::class.java, cbCls).invoke(tm, req, exec, cb)
            status(ctx, "włączam hotspot ($why)…")
        } catch (e: Throwable) { status(ctx, "hotspot ($why): ${e.cause ?: e}") }
    }

    /** Czy to my włączyliśmy hotspot (tylko wtedy wyłączamy). */
    @Volatile private var started = false

    fun stopIfOurs(ctx: Context, why: String) {
        if (!started) return
        started = false
        try {
            bypass()
            val tm = ctx.applicationContext.getSystemService("tethering") ?: return
            tm.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType).invoke(tm, TETHERING_WIFI)
            Log.i(TAG, "hotspot wyłączony ($why)")
        } catch (e: Throwable) { Log.w(TAG, "wyłączenie hotspotu: ${e.cause ?: e}") }
    }
}

/**
 * Bluetooth auta: zapamiętany sam – urządzenia połączone przez zestaw głośnomówiący / audio w chwili, gdy radio
 * połączy się z BMW Link (radio = auto, z którym telefon jest właśnie połączony po Bluetooth).
 */
object CarBt {
    private const val TAG = "E60LinkHotspot"

    fun canUse(ctx: Context) = Build.VERSION.SDK_INT < 31 ||
        ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun known(ctx: Context): Set<String> = ctx.getSharedPreferences("link", Context.MODE_PRIVATE).getStringSet("car_bt", emptySet()) ?: emptySet()

    /** Sparowane urządzenia Bluetooth (nazwa, adres) – do wyboru auta w aplikacji. */
    fun bonded(ctx: Context): List<Pair<String, String>> = try {
        if (!canUse(ctx)) emptyList()
        else ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
            .map { (it.name ?: it.address) to it.address }.sortedBy { it.first.lowercase() }
    } catch (_: SecurityException) { emptyList() }

    fun names(ctx: Context): List<String> { val k = known(ctx); return bonded(ctx).filter { it.second in k }.map { it.first } }

    /** Wybór z listy (zastępuje zapamiętane). */
    fun choose(ctx: Context, mac: String) {
        ctx.getSharedPreferences("link", Context.MODE_PRIVATE).edit().putStringSet("car_bt", setOf(mac)).apply()
        Log.i(TAG, "Bluetooth auta wybrany: $mac")
    }

    /**
     * Sprawdzenie w trakcie sesji (LinkService co minutę): gdy żaden profil (zestaw głośnomówiący, audio) nie ma
     * połączonego auta, a zapisane jest „w aucie” – rozłączenie nie doszło (proces był zamknięty), poprawiamy stan.
     */
    fun verify(ctx: Context) {
        if (!InCar.bt(ctx) || !canUse(ctx)) return
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val k = known(ctx)
        val left = java.util.concurrent.atomic.AtomicInteger(2)
        val found = java.util.concurrent.atomic.AtomicBoolean(false)
        for (profile in intArrayOf(BluetoothProfile.HEADSET, BluetoothProfile.A2DP)) {
            try {
                val ok = adapter.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                        try { if (proxy.connectedDevices.any { it.address in k }) found.set(true) } catch (_: SecurityException) { found.set(true) }
                        adapter.closeProfileProxy(p, proxy)
                        if (left.decrementAndGet() == 0 && !found.get()) { Log.i(TAG, "Bluetooth auta już rozłączony"); InCar.setBt(ctx, false) }
                    }
                    override fun onServiceDisconnected(p: Int) {}
                }, profile)
                if (!ok) return
            } catch (e: Exception) { return }
        }
    }

    /** Woła Link po połączeniu z radiem. */
    fun rememberConnected(ctx: Context) {
        if (!canUse(ctx)) return
        val bm = ctx.getSystemService(BluetoothManager::class.java) ?: return
        val adapter = bm.adapter ?: return
        for (profile in intArrayOf(BluetoothProfile.HEADSET, BluetoothProfile.A2DP)) {
            try {
                adapter.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                        try {
                            val macs = proxy.connectedDevices.map { it.address }.toSet()
                            if (macs.isNotEmpty()) {
                                val p2 = ctx.getSharedPreferences("link", Context.MODE_PRIVATE)
                                val all = known(ctx) + macs
                                if (all != known(ctx)) { p2.edit().putStringSet("car_bt", all).apply(); Log.i(TAG, "Bluetooth auta zapamiętany: $macs") }
                            }
                        } catch (e: SecurityException) { Log.w(TAG, "Bluetooth: $e") }
                        adapter.closeProfileProxy(p, proxy)
                    }
                    override fun onServiceDisconnected(p: Int) {}
                }, profile)
            } catch (e: Exception) { Log.w(TAG, "Bluetooth: $e") }
        }
    }
}

/** Połączenie / rozłączenie Bluetooth z autem → sesja BMW Link (LinkService) i sieć radia (rejestracja w manifeście – działa też, gdy aplikacja śpi). */
class BtReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val dev: BluetoothDevice = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)) ?: return
        val mac = try { dev.address } catch (_: SecurityException) { return }
        Diag.init(ctx)
        val what = if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED) "połączony" else "rozłączony"
        val name = try { dev.name } catch (_: SecurityException) { null } ?: mac
        if (mac !in CarBt.known(ctx)) {
            if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED)
                Diag.log("E60Link", "Bluetooth: $name $what – to nie auto (auto: ${CarBt.known(ctx).ifEmpty { setOf("nie wybrane") }.joinToString()})")
            return
        }
        Diag.log("E60Link", "Bluetooth auta $name $what")
        Link.init(ctx)   // także bez parowania – pierwsze połączenie z radiem też idzie przez hotspot
        when (intent.action) {
            // telefon nie pozwala włączać hotspotu (błąd 14) – radio stawia własną sieć, telefon do niej dołącza (CarNet)
            BluetoothDevice.ACTION_ACL_CONNECTED -> { InCar.setBt(ctx, true); LinkService.start(ctx); CarNet.request(ctx, "Bluetooth z autem") }
            // usługa kończy się sama po ~2 min bez auta (LinkService) – krótki zanik Bluetooth jej nie przerywa
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> { InCar.setBt(ctx, false); CarNet.release(ctx) }
            BluetoothAdapter.ACTION_STATE_CHANGED -> {}
        }
    }
}

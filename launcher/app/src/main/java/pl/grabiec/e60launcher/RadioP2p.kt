package pl.grabiec.e60launcher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import pl.grabiec.e60launcher.mapdisplay.MapDisplay
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Wi-Fi Direct radia dla BMW Link (docs/14 „Wi-Fi – analiza”, 25.11.2026). Radio jest właścicielem grupy o stałej
 * nazwie i haśle wyliczonym z klucza parowania (SessionAuth.p2pName/p2pPass), a telefon dołącza bez okna zgody
 * (WifiP2pServiceImpl: FAST_CONNECTION). P2P ma osobny interfejs, więc radio ma zostać w swoim Wi-Fi (domowe,
 * Tailscale), a telefon przy internecie komórkowym.
 *
 * Bezpiecznik (nie odcinać zdalnego dostępu): jeśli radio było w sieci Wi-Fi i 20 s po założeniu grupy już nie jest,
 * grupa jest zdejmowana, Wi-Fi włączane z powrotem, a Wi-Fi Direct blokowane do ponownego włączenia w ustawieniach.
 * Wyłącznik: Ustawienia › BMW Link › Wi-Fi Direct.
 */
object RadioP2p {
    private const val TAG = "E60P2p"
    private const val CHECK_MS = 20_000L

    var on by mutableStateOf(false); private set
    @Volatile private var band5Failed = false
    @Volatile private var moved5 = false
    var status by mutableStateOf("uruchamiam…"); private set
    /** Ustawienia › BMW Link › Wi-Fi Direct. */
    var enabled: () -> Boolean = { true }

    @Volatile private var ctx: Context? = null
    @Volatile private var mgr: WifiP2pManager? = null
    @Volatile private var ch: WifiP2pManager.Channel? = null
    @Volatile private var creating = false
    private var wasEnabled = true
    private val main = Handler(Looper.getMainLooper())

    private fun prefs() = ctx!!.getSharedPreferences("e60link", Context.MODE_PRIVATE)
    private var blocked: Boolean
        get() = prefs().getBoolean("p2p_blocked", false)
        set(v) { prefs().edit().putBoolean("p2p_blocked", v).apply() }

    fun start(c: Context) {
        if (ctx != null) return
        ctx = c.applicationContext
        if (Build.VERSION.SDK_INT < 29) { status = "wymaga Androida 10"; return }
        Thread({
            Thread.sleep(5_000)
            while (true) {
                try { ensure() } catch (e: Exception) { Log.w(TAG, "Wi-Fi Direct: $e") }
                try { Thread.sleep(60_000) } catch (_: InterruptedException) { return@Thread }
            }
        }, "e60p2p").apply { isDaemon = true; start() }
    }

    /** Adres radia w grupie (interfejs p2p-…) – null, gdy grupy nie ma. */
    fun address(): InetAddress? = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && it.name.startsWith("p2p") }
            .firstNotNullOfOrNull { i -> i.inetAddresses.toList().firstOrNull { it is Inet4Address } }
    } catch (_: Exception) { null }

    private fun channel(c: Context): Pair<WifiP2pManager, WifiP2pManager.Channel>? {
        val m = mgr ?: c.getSystemService(WifiP2pManager::class.java)?.also { mgr = it } ?: return null
        val k = ch ?: m.initialize(c, Looper.getMainLooper()) { ch = null }?.also { ch = it } ?: return null
        return m to k
    }

    /** Wi-Fi radia połączone z jakąś siecią (P2P nie jest siecią w ConnectivityManager). */
    private fun staConnected(c: Context): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }

    private fun ensure() {
        val c = ctx ?: return
        val en = enabled()
        if (en && !wasEnabled && blocked) { blocked = false; Log.i(TAG, "odblokowane w ustawieniach") }
        wasEnabled = en
        val creds = E60Link.p2pCreds()
        when {
            !en -> { status = "wyłączone"; if (on || address() != null) remove("wyłączone w ustawieniach"); return }
            blocked -> { status = "wyłączone – radio traciło przy tym swoje Wi-Fi"; return }
            creds == null -> { status = "najpierw sparuj telefon"; return }
            c.getSystemService(WifiManager::class.java)?.isWifiEnabled != true -> { status = "Wi-Fi radia wyłączone"; on = false; return }
        }
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
            MapDisplay.rootShell(c, "pm grant ${c.packageName} android.permission.NEARBY_WIFI_DEVICES", "Wi-Fi Direct – uprawnienie")
        }
        val (m, k) = channel(c) ?: run { status = "brak Wi-Fi Direct w radiu"; return }
        val (name, pass) = creds!!
        try {
            m.requestGroupInfo(k) { g ->
                when {
                    // grupa na 2,4 GHz (stara albo pasmo AUTO) – raz na życie procesu próba przeniesienia na 5 GHz
                    g != null && g.isGroupOwner && g.networkName == name && g.frequency in 1..4999 && !band5Failed && !moved5 -> {
                        moved5 = true
                        Log.i(TAG, "grupa na ${g.frequency} MHz (pasmo Bluetooth) – zakładam od nowa na 5 GHz")
                        m.removeGroup(k, null)
                    }
                    g != null && g.isGroupOwner && g.networkName == name -> {
                        if (!on) Log.i(TAG, "grupa „$name” działa (${g.`interface`}, ${g.frequency} MHz, klienci: ${g.clientList.size})")
                        on = true; status = "działa · ${g.clientList.size} urz."
                    }
                    g != null -> { on = false; status = "Wi-Fi Direct zajęte (${g.networkName})"; Log.i(TAG, "inna grupa: ${g.networkName}, właściciel=${g.isGroupOwner}") }
                    !creating -> Thread { create(c, m, k, name, pass) }.start()
                }
            }
        } catch (e: SecurityException) { status = "brak uprawnienia Wi-Fi Direct"; Log.w(TAG, "$e") }
    }

    private fun create(c: Context, m: WifiP2pManager, k: WifiP2pManager.Channel, name: String, pass: String) {
        creating = true
        val staBefore = staConnected(c)
        // 06.12.2026 (Piotr: „po zmianie piosenki audio się przez pierwsze sekundy ścina”): grupa stała na 2412 MHz, czyli
        // w paśmie Bluetooth, którym gra muzyka – paczka okładki i kolejki zagłuszała A2DP. Najpierw 5 GHz; gdy radio albo
        // jego Wi-Fi nie da rady – AUTO (do restartu launchera).
        val band = if (band5Failed) WifiP2pConfig.GROUP_OWNER_BAND_AUTO else WifiP2pConfig.GROUP_OWNER_BAND_5GHZ
        val cfg = WifiP2pConfig.Builder().setNetworkName(name).setPassphrase(pass)
            .setGroupOperatingBand(band).enablePersistentMode(false).build()
        try {
            m.createGroup(k, cfg, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    Log.i(TAG, "zakładam grupę „$name” (Wi-Fi radia przed: ${if (staBefore) "połączone" else "bez sieci"})")
                    status = "uruchamiam…"
                    // bezpiecznik: grupa nie może zabrać radiu jego Wi-Fi (zdalny dostęp, Tailscale)
                    main.postDelayed({ Thread { guard(c, staBefore) }.start() }, CHECK_MS)
                }
                override fun onFailure(reason: Int) {
                    creating = false
                    if (band == WifiP2pConfig.GROUP_OWNER_BAND_5GHZ) { band5Failed = true; Log.w(TAG, "grupa na 5 GHz nie ruszyła ($reason) – pasmo AUTO") }
                    status = "nie ruszyło (${when (reason) { WifiP2pManager.P2P_UNSUPPORTED -> "brak P2P"; WifiP2pManager.BUSY -> "zajęte"; else -> "błąd $reason" }})"
                    Log.w(TAG, "createGroup: $reason")
                }
            })
        } catch (e: SecurityException) { creating = false; status = "brak uprawnienia Wi-Fi Direct"; Log.w(TAG, "$e") }
    }

    private fun guard(c: Context, staBefore: Boolean) {
        creating = false
        val now = staConnected(c)
        Log.i(TAG, "po 20 s: grupa ${if (address() != null) "jest (${address()?.hostAddress})" else "nie ma"}, Wi-Fi radia ${if (now) "połączone" else "bez sieci"}")
        if (!staBefore || now) { ensure(); return }
        Log.w(TAG, "Wi-Fi radia zniknęło po założeniu grupy – cofam")
        blocked = true
        remove("bezpiecznik – radio straciło Wi-Fi")
        Thread.sleep(3_000)
        if (c.getSystemService(WifiManager::class.java)?.isWifiEnabled != true)
            MapDisplay.rootShell(c, "cmd wifi set-wifi-enabled enabled", "Wi-Fi radia z powrotem (bezpiecznik Wi-Fi Direct)")
        status = "wyłączone – radio traciło przy tym swoje Wi-Fi"
    }

    private fun remove(why: String) {
        val c = ctx ?: return
        val (m, k) = channel(c) ?: return
        try { m.removeGroup(k, null) } catch (_: Exception) {}
        on = false
        Log.i(TAG, "grupa zdjęta ($why)")
    }
}

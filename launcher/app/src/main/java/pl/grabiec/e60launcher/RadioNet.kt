package pl.grabiec.e60launcher

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import pl.grabiec.e60launcher.mapdisplay.MapDisplay
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * Własna sieć Wi-Fi radia dla BMW Link (autor 25.11.2026: „zrób hotspot na radiu i połącz się telefonem” – telefon
 * nie pozwala aplikacjom włączać swojego hotspotu). Radio stawia sieć „BMW E60 xxxx” (WPA2, hasło losowe, raz na
 * zawsze w ustawieniach launchera), telefon dołącza do niej sam (BMW Link: CarNet), a internet radio dostaje przez
 * telefon – proxy HTTP telefonu ustawione w systemie radia tylko na czas sesji i tylko, gdy radio nie ma innego
 * internetu (np. domowego Wi-Fi). Sieć włączana przez adb radia (root): `cmd wifi start-softap`; co minutę
 * sprawdzenie, czy działa. Wyłącznik: Ustawienia › BMW Link › Sieć Wi-Fi auta.
 */
object RadioNet {
    private const val TAG = "E60Net"
    private const val PROXY_PORT = 8761
    var apOn by mutableStateOf(false); private set
    var proxyOn by mutableStateOf(false); private set
    @Volatile private var ctx: Context? = null
    @Volatile private var thread: Thread? = null
    /** Ustawienia › BMW Link › Sieć Wi-Fi auta. */
    var enabled: () -> Boolean = { true }

    private fun prefs() = ctx!!.getSharedPreferences("e60link", Context.MODE_PRIVATE)

    val ssid: String get() = prefs().getString("ap_ssid", null) ?: run {
        val id = prefs().getString("id", null)?.replace("-", "")?.take(4)?.uppercase() ?: "0000"
        "BMW E60 $id".also { prefs().edit().putString("ap_ssid", it).apply() }
    }
    val pass: String get() = prefs().getString("ap_pass", null) ?: run {
        val abc = "abcdefghjkmnpqrstuvwxyz23456789"   // bez 0/O, 1/l – do przepisania z ekranu
        val r = SecureRandom()
        (1..12).map { abc[r.nextInt(abc.length)] }.joinToString("").chunked(4).joinToString("-")
            .also { prefs().edit().putString("ap_pass", it).apply() }
    }

    fun start(c: Context) {
        ctx = c.applicationContext
        if (thread != null) return
        thread = Thread({
            // najpierw szansa dla Wi-Fi Direct (RadioP2p zakłada grupę od razu) – własna sieć to zapas
            try { Thread.sleep(30_000) } catch (_: InterruptedException) { return@Thread }
            while (true) {
                try { ensure() } catch (e: Exception) { Log.w(TAG, "sieć: $e") }
                try { recheckTunnel() } catch (e: Exception) { Log.w(TAG, "tunel: $e") }
                try { tailscaleBack() } catch (e: Exception) { Log.w(TAG, "Tailscale: $e") }
                try { Thread.sleep(60_000) } catch (_: InterruptedException) { return@Thread }
            }
        }, "e60net").apply { isDaemon = true; start() }
    }

    /** Interfejs sieci radia (punkt dostępu) z adresem IPv4 – null, gdy sieć nie działa. */
    private fun apAddress(): Pair<String, InetAddress>? = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && AP_IFACE.matches(it.name) }
            .firstNotNullOfOrNull { i -> i.inetAddresses.toList().firstOrNull { it is Inet4Address }?.let { i.name to it } }
    } catch (_: Exception) { null }

    /** Czy adres należy do sieci radia (telefon połączony z siecią radia, a nie radio z hotspotem telefonu). */
    fun onAp(a: InetAddress?): Boolean {
        val x = a?.address ?: return false
        // sieć radia albo grupa Wi-Fi Direct (RadioP2p) – w obu radio nie ma internetu od telefonu inaczej niż tunelem
        return listOfNotNull(apAddress()?.second, RadioP2p.address()).any { ap ->
            val y = ap.address
            x.size == 4 && y.size == 4 && x[0] == y[0] && x[1] == y[1] && x[2] == y[2]
        }
    }

    private fun ensure() {
        val c = ctx ?: return
        val now = apAddress()
        apOn = now != null
        if (!enabled()) { if (now != null) stop(); return }
        if (now != null) return
        // 06.12.2026: Wi-Fi radia KSW nie umie naraz własnej sieci i bycia w innej – sieć radia stawiana co minutę
        // odcinała radio od domowego Wi-Fi (adb, aktualizacje). Własna sieć tylko jako zapas: gdy radio nie jest
        // w żadnym Wi-Fi i nie działa grupa Wi-Fi Direct (RadioP2p – podstawowa droga telefonu od 0.10).
        if (staConnected(c)) { Log.i(TAG, "radio w sieci Wi-Fi – bez własnej sieci"); return }
        if (RadioP2p.address() != null) { Log.i(TAG, "działa Wi-Fi Direct – bez własnej sieci"); return }
        // pasmo 2,4 GHz – radio KSW i stary moduł Wi-Fi; jeśli nie ruszy, log
        val ok = MapDisplay.rootShell(c, "cmd wifi start-softap '${ssid}' wpa2 '${pass}' -b 2", "sieć Wi-Fi radia")
        Thread.sleep(3_000)
        apOn = apAddress() != null
        Log.i(TAG, "sieć „$ssid”: ${if (apOn) "działa (${apAddress()?.first})" else "nie ruszyła (adb $ok)"}")
    }

    @Suppress("DEPRECATION")
    private fun staConnected(c: Context): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true }
    }

    fun stop() {
        val c = ctx ?: return
        MapDisplay.rootShell(c, "cmd wifi stop-softap", "sieć Wi-Fi radia – wyłączona")
        apOn = false
    }

    /** Czy radio ma internet z innej sieci (np. domowe Wi-Fi) – wtedy bez proxy przez telefon. */
    private fun ownInternet(): Boolean {
        val cm = ctx?.getSystemService(ConnectivityManager::class.java) ?: return false
        // bez VPN: Tailscale w radiu wygląda jak sieć z internetem (25.11.2026: „radio ma własny internet” w sieci radia)
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { n -> cm.getNetworkCapabilities(n)?.let {
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        } == true }
    }

    /**
     * Początek sesji z telefonem w sieci radia: internet radia tunelem VPN przez telefon (LinkVpnService). Samo proxy
     * nie wystarczało – Android bez domyślnej sieci, Mapy „offline” (25.11.2026). Zgoda na VPN przez adb radia
     * (appops ACTIVATE_VPN), stały VPN Tailscale zdjęty – w radiu jeden VPN naraz.
     */
    fun phoneConnected(phone: InetAddress) {
        val c = ctx ?: return
        if (!onAp(phone)) return
        session = phone
        if (ownInternet()) { Log.i(TAG, "radio ma własny internet – bez tunelu"); return }
        val ip = phone.hostAddress ?: return
        MapDisplay.rootShell(c, "settings put global http_proxy :0; appops set ${c.packageName} ACTIVATE_VPN allow; " +
            "settings delete secure always_on_vpn_app; settings delete secure always_on_vpn_lockdown", "VPN przez telefon – zgoda")
        // zgoda jest (ACTIVATE_VPN), ale przejęcie VPN od innej aplikacji (Tailscale) idzie przez okno zgody systemu –
        // przy zgodzie zamyka się samo (VpnManagerService: aplikacja „pre-consented”)
        android.net.VpnService.prepare(c)?.let { i ->
            try { c.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Log.w(TAG, "zgoda VPN: $e") }
            Thread.sleep(1500)
        }
        if (android.net.VpnService.prepare(c) != null) { Log.w(TAG, "brak zgody na VPN"); return }
        pl.grabiec.e60launcher.vpn.LinkVpnService.start(c, ip)
        proxyOn = true
    }

    /**
     * Zdalny dostęp (Claude przez Tailscale): Tailscale nie jest już stałym VPN radia (zdjęte dla tunelu przez telefon,
     * 25.11.2026 – i przez to radio zniknęło z Tailscale). Gdy nie działa nasz tunel ani żaden VPN, launcher włącza
     * Tailscale sam: zgoda na VPN (appops) + rozgłoszenie CONNECT_VPN do Tailscale (IPNReceiver). Co minutę.
     */
    private fun tailscaleBack() {
        val c = ctx ?: return
        if (proxyOn) return                                   // tunel przez telefon zajmuje VPN
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return
        @Suppress("DEPRECATION")
        val vpn = cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
        if (vpn || !ownInternet()) return                     // bez internetu Tailscale i tak nic nie da
        MapDisplay.rootShell(c, "appops set com.tailscale.ipn ACTIVATE_VPN allow; " +
            "am broadcast -n com.tailscale.ipn/.IPNReceiver -a com.tailscale.ipn.CONNECT_VPN", "Tailscale z powrotem")
    }

    /** Koniec sesji – tunel zamknięty (bez telefonu prowadziłby donikąd). Też przy starcie launchera (stare proxy). */
    /** Telefon w sesji (sieć radia / Wi-Fi Direct) – do ponownego sprawdzenia tunelu co minutę. */
    @Volatile private var session: InetAddress? = null

    /**
     * 06.12.2026: decyzja „tunel czy nie” zapadała tylko na początku sesji – radio, które straciło domowe Wi-Fi w trakcie
     * (wyjazd z domu), zostawało bez internetu. Teraz co minutę: sesja trwa, tunelu nie ma, własnego internetu też nie → tunel.
     */
    private fun recheckTunnel() {
        val p = session ?: return
        if (proxyOn || ownInternet()) return
        Log.i(TAG, "radio straciło własny internet w trakcie sesji – tunel przez telefon")
        phoneConnected(p)
    }

    /** Koniec sesji z telefonem (z tunelem czy bez) – bez ponownego sprawdzania tunelu. */
    fun sessionEnded() { session = null }

    fun phoneGone() {
        session = null
        val c = ctx ?: return
        pl.grabiec.e60launcher.vpn.LinkVpnService.stop(c)
        if (MapDisplay.rootShell(c, "settings put global http_proxy :0", "internet przez telefon – koniec")) proxyOn = false
    }

    /** Nazwy interfejsu punktu dostępu w Androidzie / sterownikach Qualcomm. */
    private val AP_IFACE = Regex("^(ap\\d+|swlan\\d+|softap\\d*|wlan1|wigig\\d+)$")
}

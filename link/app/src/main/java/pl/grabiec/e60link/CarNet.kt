package pl.grabiec.e60link

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.util.Log
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Sieć Wi-Fi radia (autor 25.11.2026: „zrób hotspot na radiu i połącz się telefonem” – telefon nie pozwala aplikacjom
 * włączać swojego hotspotu, błąd 14). Radio stawia własną sieć, telefon łączy się z nią sam:
 *  - dane sieci (nazwa, hasło) radio podaje w sesji ({t:wifi}) – przy pierwszym razie telefon dołącza ręcznie
 *    (hasło na ekranie auta, Ustawienia › BMW Link) albo przez hotspot telefonu,
 *  - potem po połączeniu Bluetooth z autem: prośba o sieć (WifiNetworkSpecifier – pierwszy raz okienko zgody,
 *    potem Android łączy sam); telefon zostaje przy internecie komórkowym,
 *  - [dialLoop]: telefon łączy się do bramy każdej sieci Wi-Fi (radio = brama swojej sieci) na port BMW Link.
 */
object CarNet {
    private const val TAG = "E60LinkNet"
    private var cb: ConnectivityManager.NetworkCallback? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("link", Context.MODE_PRIVATE)
    fun ssid(ctx: Context): String? = prefs(ctx).getString("car_ssid", null)
    private fun pass(ctx: Context): String? = prefs(ctx).getString("car_pass", null)

    /** Z sesji z radiem ({t:wifi}). */
    fun save(ctx: Context, ssid: String, pass: String) {
        if (ssid == ssid(ctx) && pass == pass(ctx)) return
        prefs(ctx).edit().putString("car_ssid", ssid).putString("car_pass", pass).apply()
        Log.i(TAG, "sieć auta zapamiętana: $ssid")
    }

    /** Po połączeniu Bluetooth z autem (i z aplikacji): poproś Androida o sieć radia. */
    fun request(ctx: Context, why: String, tries: Int = 1) {
        val s = ssid(ctx) ?: run { Log.i(TAG, "sieć auta jeszcze nieznana ($why)"); return }
        val p = pass(ctx) ?: return
        if (Build.VERSION.SDK_INT < 29) return
        val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        release(ctx)
        val spec = WifiNetworkSpecifier.Builder().setSsid(s).setWpa2Passphrase(p).build()
        val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(spec).build()
        val c = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { Diag.log(TAG, "w sieci auta $s ($why)") }
            override fun onLost(network: Network) { Log.i(TAG, "poza siecią auta $s") }
            override fun onUnavailable() {
                Diag.log(TAG, "sieć auta $s niedostępna ($why)"); cb = null
                // radio stawia sieć ok. minutę po starcie, a Bluetooth łączy się wcześniej – ponów (najwyżej 2 razy)
                if (tries < 3 && LinkService.running && !Link.connected) android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed({ if (cb == null && LinkService.running && !Link.connected) request(ctx, "ponowienie", tries + 1) }, 5_000)
            }
        }
        try { cm.requestNetwork(req, c, 120_000); cb = c; Log.i(TAG, "szukam sieci auta $s ($why)") }
        catch (e: Exception) { Log.w(TAG, "prośba o sieć auta: $e") }
    }

    /** Po rozłączeniu Bluetooth z autem – telefon wychodzi z sieci radia. */
    fun release(ctx: Context) {
        val c = cb ?: return
        cb = null
        try { ctx.applicationContext.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(c) } catch (_: Exception) {}
    }

    /** Sieci Wi-Fi z bramą IPv4 (kandydaci na radio). */
    fun gateways(ctx: Context): List<Pair<Network, String>> {
        val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        @Suppress("DEPRECATION")
        return cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
            .mapNotNull { n ->
                val lp = cm.getLinkProperties(n) ?: return@mapNotNull null
                val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
                    ?: (if (Build.VERSION.SDK_INT >= 30) lp.dhcpServerAddress?.hostAddress else null)
                gw?.let { n to it }
            }
    }

    @Volatile private var relayFor: String? = null
    /** Bieżąca sieć radia – po ponownym połączeniu Wi-Fi Android nadaje nowy numer sieci. */
    @Volatile private var relayNet: Network? = null

    /**
     * Debug (Claude przez adb telefonu): port 15556 na telefonie, tylko z localhost (`adb forward tcp:15556 tcp:15556`)
     * → adb radia (brama:5555) przez sieć radia. Gdy radio stoi na własnej sieci, nie ma internetu ani Tailscale.
     */
    fun relay(ctx: Context, net: Network, gw: String) {
        relayNet = net
        if (relayFor == gw) return
        relayFor = gw
        Thread({
            try {
                java.net.ServerSocket(15556, 4, java.net.InetAddress.getByName("127.0.0.1")).use { ss ->
                    Log.i(TAG, "przekaźnik adb radia: 127.0.0.1:15556 → $gw:5555")
                    while (relayFor == gw) {
                        val a = ss.accept()
                        Thread({
                            try {
                                val b = (relayNet ?: net).socketFactory.createSocket(gw, 5555)
                                val t = Thread({ try { b.getInputStream().copyTo(a.getOutputStream()) } catch (_: Exception) {}; try { a.close() } catch (_: Exception) {} }).apply { isDaemon = true; start() }
                                try { a.getInputStream().copyTo(b.getOutputStream()) } catch (_: Exception) {}
                                try { b.close() } catch (_: Exception) {}; t.join(1000)
                            } catch (e: Exception) { Log.w(TAG, "przekaźnik: $e"); try { a.close() } catch (_: Exception) {} }
                        }).apply { isDaemon = true; start() }
                    }
                }
            } catch (e: Exception) { Log.w(TAG, "przekaźnik adb: $e"); relayFor = null }
        }, "e60link-relay").apply { isDaemon = true; start() }
    }

    /** Połączenie do radia przez daną sieć (null, gdy tam nie ma BMW Link). */
    fun dial(net: Network, host: String, port: Int): Socket? = try {
        net.socketFactory.createSocket().apply { connect(InetSocketAddress(host, port), 1_500) }
    } catch (_: Exception) { null }
}

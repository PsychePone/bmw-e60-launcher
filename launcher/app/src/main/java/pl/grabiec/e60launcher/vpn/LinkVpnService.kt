package pl.grabiec.e60launcher.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import java.net.InetAddress

/**
 * Internet radia przez telefon, gdy radio stoi na własnej sieci Wi-Fi (RadioNet). Samo proxy nie wystarczało
 * (25.11.2026: Android w radiu bez domyślnej sieci → Mapy „offline”). VPN to dla Androida zwykła sieć z internetem;
 * pakiety idą tunelem do przekaźnika w BMW Link na telefonie, a ten wysyła je swoim internetem komórkowym.
 * Klient na wzór GnirehtetService z gnirehtet v2.5.1 (Genymobile, Apache 2.0, pliki obok). Działa tylko na czas
 * sesji z telefonem w sieci radia; w radiu może być jeden VPN naraz (Tailscale zostaje wyłączony).
 */
class LinkVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var forwarder: Forwarder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> intent.getStringExtra(EXTRA_HOST)?.let { start(it) }
            ACTION_STOP -> { stopVpn(); stopSelf() }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() { Log.i(TAG, "VPN odebrany przez system"); stopVpn(); super.onRevoke() }
    override fun onDestroy() { stopVpn(); super.onDestroy() }

    private fun start(host: String) {
        RelayTunnel.host = host
        if (tun != null) { Log.i(TAG, "tunel już działa (telefon $host)"); return }
        val b = Builder().addAddress(VPN_ADDRESS, 32).addRoute("0.0.0.0", 0)
            .addDnsServer("8.8.8.8").addDnsServer("1.1.1.1")
            .setSession("BMW Link – internet z telefonu").setBlocking(true).setMtu(MTU)
        // gniazdo tunelu omija VPN przez protect() (RelayTunnel); połączenia przychodzące (BMW Link, adb) wracają tą
        // siecią, którą przyszły
        val fd = try { b.establish() } catch (e: Exception) { Log.w(TAG, "VPN: $e"); null }
        if (fd == null) { Log.w(TAG, "VPN nie wystartował (brak zgody albo inny VPN)"); return }
        tun = fd
        findVpnNetwork()?.let { setUnderlyingNetworks(arrayOf(it)) }   // jak w gnirehtet: aplikacje widzą sieć dostępną
        forwarder = Forwarder(this, fd.fileDescriptor, RelayTunnelListener(Handler(Looper.getMainLooper()))).also { it.forward() }
        Log.i(TAG, "internet przez telefon: tunel do $host:${RelayTunnel.PORT}")
    }

    private fun findVpnNetwork(): Network? {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { n -> cm.getLinkProperties(n)?.linkAddresses?.any { it.address == VPN_ADDRESS } == true }
    }

    private fun stopVpn() {
        val f = forwarder; val t = tun
        forwarder = null; tun = null
        try { f?.stop() } catch (_: Exception) {}
        try { t?.close() } catch (_: Exception) {}
        if (t != null) Log.i(TAG, "tunel zamknięty")
    }

    companion object {
        private const val TAG = "E60Vpn"
        private const val ACTION_START = "pl.grabiec.e60launcher.VPN_START"
        private const val ACTION_STOP = "pl.grabiec.e60launcher.VPN_STOP"
        private const val EXTRA_HOST = "host"
        private val VPN_ADDRESS: InetAddress = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 2))
        private const val MTU = 0x4000

        fun start(ctx: Context, host: String) {
            ctx.startService(Intent(ctx, LinkVpnService::class.java).setAction(ACTION_START).putExtra(EXTRA_HOST, host))
        }
        fun stop(ctx: Context) {
            try { ctx.startService(Intent(ctx, LinkVpnService::class.java).setAction(ACTION_STOP)) } catch (_: Exception) {}
        }
    }
}

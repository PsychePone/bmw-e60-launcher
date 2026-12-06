package pl.grabiec.e60link

import android.content.Context
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import pl.grabiec.e60link.proto.SessionAuth
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Wi-Fi Direct do radia (docs/14 „Wi-Fi – analiza”, 25.11.2026): radio trzyma grupę o nazwie i haśle z klucza
 * parowania (SessionAuth.p2pName/p2pPass), telefon dołącza bez okna zgody (WifiP2pServiceImpl: FAST_CONNECTION),
 * nie zmienia przy tym sieci domyślnej (internet zostaje). Tylko w sesji z autem (LinkService), ponawiane z
 * Link.dialLoop. Po końcu jazdy telefon wychodzi z grupy.
 */
object CarP2p {
    private const val TAG = "E60LinkP2p"
    private const val RETRY_MS = 20_000L
    @Volatile private var mgr: WifiP2pManager? = null
    @Volatile private var ch: WifiP2pManager.Channel? = null
    @Volatile private var lastJoin = 0L
    var status by androidx.compose.runtime.mutableStateOf("czekam na sesję z autem"); private set

    private fun channel(ctx: Context): Pair<WifiP2pManager, WifiP2pManager.Channel>? {
        if (Build.VERSION.SDK_INT < 29) return null
        val c = ctx.applicationContext
        val m = mgr ?: c.getSystemService(WifiP2pManager::class.java)?.also { mgr = it } ?: return null
        val k = ch ?: m.initialize(c, Looper.getMainLooper()) { ch = null }?.also { ch = it } ?: return null
        return m to k
    }

    private fun creds(): Pair<String, String>? {
        val key = Link.store.key ?: return null
        val id = Link.store.radioId ?: return null
        return SessionAuth.p2pName(id) to SessionAuth.p2pPass(key)
    }

    /** Adres radia, gdy telefon jest w grupie radia (null – poza grupą). Czeka najwyżej 2 s na odpowiedź systemu. */
    fun radioAddress(ctx: Context): InetAddress? {
        val (m, k) = channel(ctx) ?: return null
        val name = creds()?.first ?: return null
        var out: InetAddress? = null
        val done = CountDownLatch(1)
        try {
            m.requestGroupInfo(k) { g ->
                if (g != null && !g.isGroupOwner && g.networkName == name) {
                    m.requestConnectionInfo(k) { i -> out = i?.groupOwnerAddress?.takeIf { i.groupFormed && it is Inet4Address }; done.countDown() }
                } else done.countDown()
            }
        } catch (e: SecurityException) { status = "brak zgody „Urządzenia w pobliżu”"; return null }
        done.await(2, TimeUnit.SECONDS)
        return out
    }

    /** Dołączenie do grupy radia (najwyżej co 20 s). */
    fun join(ctx: Context, why: String) {
        val now = System.currentTimeMillis()
        if (now - lastJoin < RETRY_MS) return
        lastJoin = now
        val (name, pass) = creds() ?: run { status = "najpierw sparuj"; return }
        if (ctx.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled != true) { status = "Wi-Fi telefonu wyłączone"; Diag.log(TAG, "Wi-Fi Direct: Wi-Fi telefonu wyłączone"); return }
        val (m, k) = channel(ctx) ?: run { status = "brak Wi-Fi Direct"; return }
        val cfg = WifiP2pConfig.Builder().setNetworkName(name).setPassphrase(pass).build()
        try {
            m.connect(k, cfg, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { status = "dołączam do „$name”"; Diag.log(TAG, "Wi-Fi Direct: dołączam do „$name” ($why)") }
                override fun onFailure(reason: Int) { status = "nie dołączył (błąd $reason)"; Diag.log(TAG, "Wi-Fi Direct: nie dołączył, błąd $reason ($why)") }
            })
        } catch (e: SecurityException) { status = "brak zgody „Urządzenia w pobliżu”"; Diag.log(TAG, "Wi-Fi Direct: brak zgody „Urządzenia w pobliżu”") }
    }

    /** Koniec jazdy: wyjście z grupy radia. */
    fun leave(ctx: Context) {
        val (m, k) = channel(ctx) ?: return
        try { m.removeGroup(k, null) } catch (_: Exception) {}
        lastJoin = 0
    }

    fun dial(host: InetAddress, port: Int): Socket? = try {
        Socket().apply { connect(InetSocketAddress(host, port), 1_500) }
    } catch (_: Exception) { null }
}

package pl.grabiec.e60link

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import pl.grabiec.e60link.proto.LineIO
import pl.grabiec.e60link.proto.LinkProto
import pl.grabiec.e60link.proto.Pairing
import pl.grabiec.e60link.proto.SecureChannel
import pl.grabiec.e60link.proto.SessionAuth
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.UUID

/** Ustawienia aplikacji: id telefonu, sparowane radio, wyłączniki. */
class LinkStore(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("link", Context.MODE_PRIVATE)
    val phoneId: String = p.getString("id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("id", it).apply() }
    val radioId get() = p.getString("radio_id", null)
    val radioName get() = p.getString("radio_name", null)
    val key: ByteArray? get() = p.getString("key", null)?.let { LinkProto.unb64(it) }
    var navOn: Boolean
        get() = p.getBoolean("nav", true)
        set(v) { p.edit().putBoolean("nav", v).apply() }
    var musicOn: Boolean
        get() = p.getBoolean("music", true)
        set(v) { p.edit().putBoolean("music", v).apply() }

    fun savePair(id: String, name: String, key: ByteArray) =
        p.edit().putString("radio_id", id).putString("radio_name", name).putString("key", LinkProto.b64(key)).apply()

    fun forget() = p.edit().remove("radio_id").remove("radio_name").remove("key").apply()
}

/**
 * Serwer BMW Link na telefonie (port [LinkProto.PORT]). Jedno radio naraz. Parowanie tylko przy otwartym ekranie
 * parowania ([pairingOpen]); potem sesja szyfrowana (linkproto). Stan dla ekranu i powiadomienia usługi.
 */
object Link {
    private const val TAG = "E60Link"
    enum class Status { WAITING, PAIRING, CONNECTED }

    var status by mutableStateOf(Status.WAITING); private set
    var pairCode by mutableStateOf<String?>(null); private set
    var pairPeer by mutableStateOf<String?>(null); private set
    var paired by mutableStateOf(false); private set
    var radioName by mutableStateOf<String?>(null); private set
    /** Ekran parowania na wierzchu – tylko wtedy przyjmujemy nowe radio. */
    @Volatile var pairingOpen = false

    lateinit var store: LinkStore; private set
    private var app: Context? = null
    private var server: ServerSocket? = null
    @Volatile private var conn: Conn? = null
    /** Zmiana stanu (dla powiadomienia usługi). */
    var onChange: (() -> Unit)? = null

    fun init(ctx: Context) {
        Diag.init(ctx)
        if (app != null) return
        app = ctx.applicationContext
        store = LinkStore(ctx.applicationContext)
        paired = store.key != null
        radioName = store.radioName
    }

    fun deviceName(): String {
        val ctx = app ?: return Build.MODEL
        return Settings.Global.getString(ctx.contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL
    }

    @Synchronized fun start(ctx: Context) {
        init(ctx)
        synchronized(wake) { active = true; wake.notifyAll() }
        if (server != null) return
        val ss = try { ServerSocket(LinkProto.PORT).apply { reuseAddress = true } } catch (e: Exception) { Log.w(TAG, "serwer: $e"); return }
        server = ss
        Thread({
            Log.i(TAG, "serwer na porcie ${LinkProto.PORT}")
            while (!ss.isClosed) {
                val s = try { ss.accept() } catch (e: SocketException) { break } catch (e: Exception) { Log.w(TAG, "accept: $e"); continue }
                Thread({ handle(s) }, "e60link-conn").start()
            }
        }, "e60link-server").start()
        // radio na własnej sieci Wi-Fi: telefon łączy się do niego (CarNet) i daje mu internet (HttpProxy)
        if (dialer == null) dialer = Thread({ dialLoop() }, "e60link-dial").apply { isDaemon = true; start() }
        // tunel VPN radia (gnirehtet, Apache 2.0 – pakiet relay): pakiety z radia wychodzą internetem telefonu
        if (relay == null) relay = Thread({
            pl.grabiec.e60link.relay.TunnelServer.allow = java.util.function.Predicate { a -> conn?.sock?.inetAddress == a }
            try { pl.grabiec.e60link.relay.Relay(31416).run() } catch (e: Exception) { Log.w(TAG, "przekaźnik VPN: $e") }
        }, "e60link-relay").apply { isDaemon = true; start() }
        if (proxy == null) proxy = try {
            HttpProxy(HttpProxy.PORT, { a -> conn?.sock?.inetAddress == a }, { Log.i(TAG, it) }).start()
        } catch (e: Exception) { Log.w(TAG, "proxy: $e"); null }
    }

    /** Sesja z autem trwa (LinkService) – poza nią [dialLoop] śpi bez budzenia telefonu. */
    @Volatile private var active = false
    private val wake = Object()

    /** Koniec jazdy (LinkService): bez szukania radia i bez serwera; przekaźniki czekają bezczynnie. */
    @Synchronized fun pause() {
        synchronized(wake) { active = false }
        stop()
        app?.let { CarP2p.leave(it) }
        Log.i(TAG, "pauza – poza autem")
    }

    private var relay: Thread? = null
    private var dialer: Thread? = null
    private var lastGws: List<String>? = null
    private var lastFail: String? = null
    private var proxy: HttpProxy? = null

    /** Co 5 s bez sesji: brama każdej sieci Wi-Fi telefonu na porcie BMW Link (radio stawia sieć, telefon jest klientem). */
    private fun dialLoop() {
        while (true) {
            try {
                synchronized(wake) { while (!active) wake.wait() }
                Thread.sleep(5_000)
                val ctx = app ?: continue
                if (conn != null) { CarNet.gateways(ctx).forEach { (n, g) -> CarNet.relay(ctx, n, g) }; continue }
                if (!paired && !pairingOpen) continue
                // Wi-Fi Direct (radio = właściciel grupy, telefon dołącza sam – CarP2p)
                if (paired) {
                    val go = CarP2p.radioAddress(ctx)
                    if (go != null) {
                        val s = CarP2p.dial(go, LinkProto.PORT)
                        if (s != null) { Diag.log(TAG, "radio przez Wi-Fi Direct (${go.hostAddress})"); handle(s); continue }
                        if (lastFail != go.hostAddress) { lastFail = go.hostAddress; Diag.log(TAG, "w grupie radia (${go.hostAddress}), ale radio nie odpowiada na porcie ${LinkProto.PORT}") }
                    } else CarP2p.join(ctx, "szukam radia")
                }
                val gws = CarNet.gateways(ctx)
                if (gws.map { it.second } != lastGws) { lastGws = gws.map { it.second }; Diag.log(TAG, "sieci Wi-Fi z bramą: ${lastGws?.ifEmpty { null } ?: "brak"}") }
                for ((net, gw) in gws) {
                    CarNet.relay(ctx, net, gw)   // debug: adb radia przez telefon (tylko z adb telefonu)
                    val s = CarNet.dial(net, gw, LinkProto.PORT) ?: run { if (lastFail != gw) { lastFail = gw; Log.i(TAG, "brama $gw: brak BMW Link na porcie ${LinkProto.PORT}") }; null } ?: continue
                    lastFail = null
                    Diag.log(TAG, "radio w sieci Wi-Fi ($gw)")
                    handle(s)
                    break
                }
            } catch (_: InterruptedException) { return } catch (e: Exception) { Log.w(TAG, "dial: $e") }
        }
    }

    @Synchronized fun stop() {
        try { server?.close() } catch (_: Exception) {}
        server = null
        conn?.close()
    }

    fun forget() {
        store.forget(); paired = false; radioName = null
        conn?.close()
        changed()
    }

    /** Wysyłka poza wątkiem głównym (powiadomienia, sesje multimediów i ekran wołają z wątku głównego). */
    private val tx = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Wiadomość do radia (gdy jest sesja). */
    fun send(msg: JSONObject): Boolean {
        val c = conn ?: return false
        if (c.ch == null) return false
        tx.execute { c.send(msg) }
        return true
    }

    val connected get() = status == Status.CONNECTED

    private fun changed() { onChange?.invoke() }

    // ---------------- połączenie ----------------

    private class Conn(val sock: Socket, val io: LineIO) {
        @Volatile var ch: SecureChannel? = null
        fun send(msg: JSONObject): Boolean {
            val c = ch ?: return false
            return try { io.write(c.seal(msg)); true } catch (e: Exception) { Log.w(TAG, "wysyłka: $e"); close(); false }
        }
        fun close() { try { sock.close() } catch (_: Exception) {} }
    }

    private val pairLock = Object()
    private var pairState: PairState? = null

    private class PairState(val conn: Conn, val pairing: Pairing) { var mine: Boolean? = null; var radio: Boolean? = null }

    private fun handle(s: Socket) {
        val io = try { s.soTimeout = 45_000; LineIO(s.getInputStream(), s.getOutputStream()) } catch (e: Exception) { s.close(); return }
        val c = Conn(s, io)
        try {
            val first = io.read() ?: return
            when (first.optString("t")) {
                "pair1" -> pair(c, first)
                "auth" -> session(c, first)
                else -> io.write(LinkProto.obj("t" to "err", "e" to "unknown"))
            }
        } catch (e: Exception) {
            Diag.log(TAG, "połączenie zakończone: $e")
        } finally {
            c.close()
            if (conn === c) { conn = null; status = Status.WAITING; changed(); Diag.log(TAG, "rozłączono z radiem") }
            synchronized(pairLock) { if (pairState?.conn === c) { pairState = null; pairCode = null; pairPeer = null; if (status == Status.PAIRING) status = Status.WAITING } }
        }
    }

    private fun pair(c: Conn, m: JSONObject) {
        if (!pairingOpen) { c.io.write(LinkProto.obj("t" to "err", "e" to "pairing_closed")); return }
        val p = Pairing(radio = false, ownId = store.phoneId)
        p.onCommit(m.getString("id"), m.optString("name", "Radio"), LinkProto.unb64(m.getString("commit")))
        c.io.write(LinkProto.obj("t" to "pair2", "id" to store.phoneId, "name" to deviceName(),
            "pub" to LinkProto.b64(p.ownPub), "n" to LinkProto.b64(p.ownNonce)))
        val m3 = c.io.read() ?: return
        if (m3.optString("t") != "pair3" || !p.onRadioReveal(LinkProto.unb64(m3.getString("pub")), LinkProto.unb64(m3.getString("n")))) {
            Log.w(TAG, "parowanie: klucz radia niezgodny z zobowiązaniem"); return
        }
        synchronized(pairLock) { pairState = PairState(c, p) }
        pairCode = LinkProto.pretty(p.code()); pairPeer = p.peerName; status = Status.PAIRING; changed()
        Log.i(TAG, "parowanie z ${p.peerName}: kod ${pairCode}")
        c.sock.soTimeout = 120_000
        val r = c.io.read() ?: return
        synchronized(pairLock) {
            pairState?.radio = r.optString("t") == "pair_ok"
            finishPair()
        }
        // czekamy na decyzję na telefonie (najwyżej 2 min), potem koniec połączenia – radio połączy się od nowa
        val until = System.currentTimeMillis() + 120_000
        while (System.currentTimeMillis() < until) {
            synchronized(pairLock) { if (pairState == null || pairState?.mine != null) return }
            Thread.sleep(200)
        }
    }

    /** Klik „Paruj” / „Anuluj” na telefonie. */
    fun confirmPair(ok: Boolean) {
        synchronized(pairLock) {
            val st = pairState ?: return
            st.mine = ok
            val io = st.conn.io
            tx.execute { try { io.write(LinkProto.obj("t" to if (ok) "pair_ok" else "pair_no")) } catch (_: Exception) {} }
            // zamknięcie połączenia po zapisie klucza – też w kolejce, po wysłaniu pair_ok
            finishPair()
        }
    }

    private fun finishPair() {
        val st = pairState ?: return
        val mine = st.mine; val radio = st.radio
        if (mine == false || radio == false) {
            pairState = null; pairCode = null; pairPeer = null; status = Status.WAITING; changed()
            Log.i(TAG, "parowanie przerwane (telefon=$mine, radio=$radio)")
        } else if (mine == true && radio == true) {
            store.savePair(st.pairing.peerId, st.pairing.peerName, st.pairing.key())
            paired = true; radioName = st.pairing.peerName
            pairState = null; pairCode = null; pairPeer = null; status = Status.WAITING; changed()
            Log.i(TAG, "sparowano z ${st.pairing.peerName}")
            val cc = st.conn
            tx.execute { Thread.sleep(300); cc.close() }
        }
    }

    private fun session(c: Conn, m: JSONObject) {
        val key = store.key
        if (key == null || m.optString("id") != store.radioId) { Diag.log(TAG, "radio nieznane – odrzucone (parowanie od nowa)"); c.io.write(LinkProto.obj("t" to "err", "e" to "not_paired")); return }
        val nR = LinkProto.unb64(m.getString("n"))
        val nT = LinkProto.nonce()
        c.io.write(LinkProto.obj("t" to "auth", "n" to LinkProto.b64(nT), "m" to LinkProto.b64(SessionAuth.phoneProof(key, nR, nT))))
        val ok = c.io.read() ?: return
        if (ok.optString("t") != "auth_ok" || !LinkProto.eq(LinkProto.unb64(ok.getString("m")), SessionAuth.radioProof(key, nR, nT))) {
            Diag.log(TAG, "radio nie zna klucza – odrzucone"); return
        }
        c.ch = SecureChannel(SessionAuth.sessionKey(key, nR, nT), radio = false)
        conn?.close()
        conn = c
        status = Status.CONNECTED; changed()
        Diag.log(TAG, "połączono z ${store.radioName}")
        app?.let { CarBt.rememberConnected(it) }   // Bluetooth auta do włączania hotspotu (Hotspot.kt)
        // od razu stan bieżący: trasa i to, co gra
        NavTracker.resend()
        MediaTracker.resend()
        while (true) {
            val f = c.io.read() ?: break
            val msg = c.ch!!.open(f)
            when (msg.optString("t")) {
                "ping" -> c.send(LinkProto.obj("t" to "pong"))
                "cmd" -> MediaTracker.command(msg.optString("a"), msg.optLong("pos", -1))
                "nav_ok" -> NavTracker.onCarNavigating(msg.optString("dest"))
                "wifi" -> app?.let { CarNet.save(it, msg.optString("ssid"), msg.optString("pass")) }
            }
        }
    }
}

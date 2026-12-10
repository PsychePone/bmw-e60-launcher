package pl.grabiec.e60launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import pl.grabiec.e60link.proto.LineIO
import pl.grabiec.e60link.proto.LinkProto
import pl.grabiec.e60link.proto.Pairing
import pl.grabiec.e60link.proto.SecureChannel
import pl.grabiec.e60link.proto.SessionAuth
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors

/** Co gra w telefonie (z BMW Link) – opis i okładka; dźwięk dalej przez Bluetooth. */
/** Utwór z kolejki „Dalej” w telefonie (wybór: [E60Link.playQueueItem]). */
data class LinkQueueItem(val id: Long, val title: String, val artist: String?, val art: Bitmap?)

data class LinkNow(val app: String, val pkg: String, val title: String?, val artist: String?, val album: String?,
                   val durMs: Long?, val posMs: Long?, val playing: Boolean, val art: Bitmap?, val at: Long = SystemClock.elapsedRealtime())

/**
 * BMW Link po stronie radia (docs/14-e60-link.md, protokół w linkproto/). Radio jest klientem: łączy się z bramą
 * sieci Wi-Fi (hotspot telefonu) na porcie [LinkProto.PORT]. Nowy telefon – parowanie kodem ([pairCode], popup
 * [LinkPairPopup]); potem sesja szyfrowana: trasa z Map w telefonie rusza w Mapach w kaflu sama ([onRoute]),
 * co gra w telefonie → [now].
 */
object E60Link {
    private const val TAG = "E60Link"
    private const val RETRY_MS = 5_000L
    private const val PING_MS = 15_000L

    var connected by mutableStateOf(false); private set
    var phoneName by mutableStateOf<String?>(null); private set
    var paired by mutableStateOf(false); private set
    /** Kod parowania do pokazania (popup); null = brak parowania. */
    var pairCode by mutableStateOf<String?>(null); private set
    var pairPeer by mutableStateOf<String?>(null); private set
    var now by mutableStateOf<LinkNow?>(null); private set
    /** Następne utwory w telefonie (najwyżej 10). */
    var queue by mutableStateOf<List<LinkQueueItem>>(emptyList()); private set
    /** Manewr z telefonu (gdy celu nie dało się odczytać – docs/14). */
    var maneuver by mutableStateOf<String?>(null); private set

    /** Trasa z telefonu do uruchomienia (wątek główny): cel, długość w m. */
    var onRoute: ((String, Int?) -> Unit)? = null
    /** Koniec trasy w telefonie, gdy trasa w aucie przyszła z telefonu. */
    var onRouteEnded: (() -> Unit)? = null
    /**
     * Głos nawigacji: true = trasę prowadzi telefon (jego Mapy mówią przez Bluetooth) – Mapy w radiu cicho, inaczej
     * podwójne komunikaty (autor 25.11.2026); false = głos z Map w radiu (koniec trasy z telefonu, telefon odpadł).
     */
    var onPhoneVoice: ((Boolean) -> Unit)? = null
    /** Wyłączniki z Ustawień › BMW Link. */
    var navEnabled: () -> Boolean = { true }
    var musicEnabled: () -> Boolean = { true }

    private val main = Handler(Looper.getMainLooper())
    private val tx = Executors.newSingleThreadExecutor()
    private var ctx: Context? = null
    @Volatile private var running = false
    @Volatile private var sock: Socket? = null
    @Volatile private var ch: SecureChannel? = null
    @Volatile private var io: LineIO? = null
    private var handledSid = 0L
    /** sid trasy, którą auto prowadzi z telefonu (koniec w telefonie = koniec w aucie). */
    private var carSid = 0L
    @Volatile private var tryPair = false
    private val pairLock = Object()
    private var pairing: Pairing? = null
    private var pairMine: Boolean? = null
    private var pairPhone: Boolean? = null

    private fun prefs() = ctx!!.getSharedPreferences("e60link", Context.MODE_PRIVATE)
    private val radioId: String get() = prefs().getString("id", null) ?: UUID.randomUUID().toString().also { prefs().edit().putString("id", it).apply() }
    private val key: ByteArray? get() = prefs().getString("key", null)?.let { LinkProto.unb64(it) }

    fun start(c: Context) {
        if (running) return
        ctx = c.applicationContext
        running = true
        paired = key != null
        phoneName = prefs().getString("phone_name", null)
        Thread({ loop() }, "e60link").start()
    }

    fun stop() { running = false; closeSock() }

    /** Nazwa i hasło grupy Wi-Fi Direct (RadioP2p) – z klucza parowania; null bez parowania. */
    fun p2pCreds(): Pair<String, String>? {
        if (ctx == null) return null
        val k = key ?: return null
        return SessionAuth.p2pName(radioId) to SessionAuth.p2pPass(k)
    }

    fun forget() {
        prefs().edit().remove("key").remove("phone_id").remove("phone_name").apply()
        paired = false; phoneName = null
        closeSock()
        Log.i(TAG, "parowanie usunięte")
    }

    /** Sterowanie muzyką w telefonie (play / pause / toggle / next / prev / seek). */
    fun command(a: String, pos: Long? = null) = send(LinkProto.obj("t" to "cmd", "a" to a, "pos" to pos))

    private fun send(m: JSONObject): Boolean {
        val c = ch ?: return false
        val w = io ?: return false
        tx.execute { try { w.write(c.seal(m)) } catch (e: Exception) { Log.w(TAG, "wysyłka: $e"); closeSock() } }
        return true
    }

    private fun closeSock() { try { sock?.close() } catch (_: Exception) {} }

    /** Brama sieci Wi-Fi (przy hotspocie = telefon); null bez Wi-Fi. */
    private fun gateway(): String? {
        val cm = ctx!!.getSystemService(ConnectivityManager::class.java) ?: return null
        val nets = cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        for (n in nets) {
            val gw = cm.getLinkProperties(n)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
            if (gw != null) return gw.hostAddress
        }
        return null
    }

    /** Jedna sesja naraz – z klienta (radio na hotspocie telefonu) albo z serwera (telefon w sieci radia, RadioNet). */
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun loop() {
        // serwer: telefon w sieci Wi-Fi radia łączy się do radia (bramy swojej sieci)
        Thread({ serve() }, "e60link-server").apply { isDaemon = true; start() }
        var lastGw: String? = null
        while (running) {
            val gw = gateway()
            if (gw == null || busy.get()) { Thread.sleep(RETRY_MS); continue }
            if (gw != lastGw) { Log.i(TAG, "brama Wi-Fi $gw – szukam BMW Link"); lastGw = gw }
            val s = try { Socket().apply { connect(InetSocketAddress(gw, LinkProto.PORT), 3_000) } } catch (_: Exception) { null }
            Thread.sleep(if (s == null) RETRY_MS else run(s))
        }
    }

    private fun serve() {
        val ss = try { java.net.ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(LinkProto.PORT)) } }
            catch (e: Exception) { Log.w(TAG, "serwer BMW Link: $e"); return }
        while (running) {
            val s = try { ss.accept() } catch (_: Exception) { continue }
            if (busy.get()) { try { s.close() } catch (_: Exception) {}; continue }
            Thread({ run(s) }, "e60link-conn").start()
        }
    }

    /** Jedno połączenie z telefonem (parowanie albo sesja); zwraca przerwę przed kolejną próbą. */
    private fun run(s: Socket): Long {
        if (!busy.compareAndSet(false, true)) { try { s.close() } catch (_: Exception) {}; return RETRY_MS }
        var wait = RETRY_MS
        try {
            s.use {
                s.soTimeout = 45_000
                sock = s
                val l = LineIO(s.getInputStream(), s.getOutputStream())
                io = l
                wait = if (key != null && !tryPair) session(l) else pair(l)
            }
        } catch (e: Exception) {
            if (connected) Log.i(TAG, "rozłączono: $e")
        } finally {
            sock = null; io = null; ch = null
            RadioNet.sessionEnded()
            if (RadioNet.proxyOn) Thread { RadioNet.phoneGone() }.start()
            // telefon odpadł w trakcie trasy z telefonu: trasa w aucie zostaje, ale mówić muszą Mapy w radiu
            main.post { if (carSid != 0L) { carSid = 0; onPhoneVoice?.invoke(false) } }
            main.post { connected = false; maneuver = null; queue = emptyList(); synchronized(pairLock) { if (pairCode != null) { pairing = null; pairCode = null; pairPeer = null } } }
            busy.set(false)
        }
        return wait
    }

    /** Sesja ze sparowanym telefonem; zwraca przerwę przed kolejną próbą. */
    private fun session(l: LineIO): Long {
        val k = key ?: return RETRY_MS
        val nR = LinkProto.nonce()
        l.write(LinkProto.obj("t" to "auth", "id" to radioId, "n" to LinkProto.b64(nR)))
        val a = l.read() ?: return RETRY_MS
        if (a.optString("t") == "err") {
            Log.i(TAG, "telefon odrzucił: ${a.optString("e")}")
            if (a.optString("e") == "not_paired") tryPair = true   // telefon zapomniał radio – parowanie od nowa
            return 20_000
        }
        val nT = LinkProto.unb64(a.getString("n"))
        if (!LinkProto.eq(LinkProto.unb64(a.getString("m")), SessionAuth.phoneProof(k, nR, nT))) { Log.w(TAG, "telefon nie zna klucza – odrzucone"); return 30_000 }
        l.write(LinkProto.obj("t" to "auth_ok", "m" to LinkProto.b64(SessionAuth.radioProof(k, nR, nT))))
        val c = SecureChannel(SessionAuth.sessionKey(k, nR, nT), radio = true)
        ch = c
        main.post { connected = true }
        Log.i(TAG, "połączono z $phoneName")
        // dane sieci radia dla telefonu (następnym razem dołączy sam) i internet radia przez telefon
        send(LinkProto.obj("t" to "wifi", "ssid" to RadioNet.ssid, "pass" to RadioNet.pass))
        sock?.inetAddress?.let { a -> Thread { RadioNet.phoneConnected(a) }.start() }
        // ping co 15 s (telefon odpowiada pong) – cisza ponad 45 s (soTimeout) = połączenie zerwane
        val pinger = Thread({
            try { while (ch === c) { Thread.sleep(PING_MS); if (ch === c) send(LinkProto.obj("t" to "ping")) } } catch (_: InterruptedException) {}
        }, "e60link-ping").apply { isDaemon = true; start() }
        try { while (running) {
            val f = l.read() ?: break
            val m = c.open(f)
            when (m.optString("t")) {
                "nav" -> onNav(m)
                // telefon prowadzi jedną trasę naraz – koniec w telefonie kończy trasę z telefonu w aucie bez względu na sid
                // (25.11.2026: sid się rozjechał i trasa w aucie zostawała)
                "nav_end" -> main.post { maneuver = null; if (carSid != 0L) { Log.i(TAG, "koniec trasy w telefonie"); carSid = 0; onRouteEnded?.invoke(); onPhoneVoice?.invoke(false) } }
                "now" -> onNow(m)
                "queue" -> onQueue(m)
            }
        } } finally { ch = null; pinger.interrupt() }
        return RETRY_MS
    }

    private fun onNav(m: JSONObject) {
        val sid = m.optLong("sid")
        val dest = m.optString("dest").takeIf { it.isNotBlank() && it != "null" }
        val man = m.optString("man").takeIf { it.isNotBlank() && it != "null" }
        main.post {
            maneuver = man
            if (sid != handledSid && dest != null && navEnabled()) {
                handledSid = sid; carSid = sid
                onPhoneVoice?.invoke(true)
                Log.i(TAG, "trasa z telefonu: „$dest” (${m.optInt("m")} m)")
                onRoute?.invoke(dest, m.optInt("m").takeIf { it > 0 })
                send(LinkProto.obj("t" to "nav_ok", "dest" to dest))
            }
        }
    }

    private fun onQueue(m: JSONObject) {
        if (!musicEnabled()) return
        val a = m.optJSONArray("items") ?: return
        val list = (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            val art = o.optString("art").takeIf { it.isNotEmpty() }?.let { b ->
                try { val bytes = LinkProto.unb64(b); BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } catch (_: Exception) { null }
            }
            LinkQueueItem(o.optLong("id"), title, o.optString("artist").takeIf { it.isNotBlank() && it != "null" }, art)
        }
        main.post { queue = list }
    }

    /** Dotknięcie utworu z „Dalej” – telefon przełącza na niego. */
    fun playQueueItem(id: Long) = command("queue", id)

    private var artId: String? = null
    private var art: Bitmap? = null

    private fun onNow(m: JSONObject) {
        if (!musicEnabled()) return
        m.optString("art").takeIf { it.isNotEmpty() }?.let { b ->
            try { val bytes = LinkProto.unb64(b); art = BitmapFactory.decodeByteArray(bytes, 0, bytes.size); artId = m.optString("artId") } catch (_: Exception) {}
        }
        if (m.optString("artId") != artId) art = null
        fun s(k: String) = m.optString(k).takeIf { it.isNotBlank() && it != "null" }
        val n = LinkNow(s("app") ?: "Telefon", s("pkg") ?: "", s("title"), s("artist"), s("album"),
            m.optLong("dur").takeIf { it > 0 }, if (m.has("pos")) m.optLong("pos") else null, m.optBoolean("play"), art)
        main.post { now = n }
    }

    // ---------------- parowanie ----------------

    private fun pair(l: LineIO): Long {
        val p = Pairing(radio = true, ownId = radioId)
        l.write(LinkProto.obj("t" to "pair1", "id" to radioId, "name" to "BMW E60", "commit" to LinkProto.b64(p.commit())))
        val m2 = l.read() ?: return RETRY_MS
        if (m2.optString("t") != "pair2") {
            // telefon bez otwartego ekranu parowania – spróbujemy później, bez popupu
            return 15_000
        }
        p.onPhoneKey(m2.getString("id"), m2.optString("name", "Telefon"), LinkProto.unb64(m2.getString("pub")), LinkProto.unb64(m2.getString("n")))
        l.write(LinkProto.obj("t" to "pair3", "pub" to LinkProto.b64(p.ownPub), "n" to LinkProto.b64(p.ownNonce)))
        val code = LinkProto.pretty(p.code())
        synchronized(pairLock) { pairing = p; pairMine = null; pairPhone = null }
        main.post { pairCode = code; pairPeer = p.peerName }
        Log.i(TAG, "parowanie z ${p.peerName}: kod $code")
        sock?.soTimeout = 120_000
        val r = l.read()
        synchronized(pairLock) { pairPhone = r?.optString("t") == "pair_ok"; finishPair() }
        val until = SystemClock.uptimeMillis() + 120_000
        while (SystemClock.uptimeMillis() < until) {
            synchronized(pairLock) { if (pairing == null) return 2_000 }
            Thread.sleep(200)
        }
        return RETRY_MS
    }

    /** „Paruj” / „Anuluj” w popupie. */
    fun confirmPair(ok: Boolean) {
        synchronized(pairLock) {
            if (pairing == null) return
            pairMine = ok
            val w = io
            tx.execute { try { w?.write(LinkProto.obj("t" to if (ok) "pair_ok" else "pair_no")) } catch (_: Exception) {} }
            finishPair()
        }
    }

    private fun finishPair() {
        val p = pairing ?: return
        val mine = pairMine; val phone = pairPhone
        if (mine == false || phone == false) {
            pairing = null
            main.post { pairCode = null; pairPeer = null }
            Log.i(TAG, "parowanie przerwane (radio=$mine, telefon=$phone)")
        } else if (mine == true && phone == true) {
            prefs().edit().putString("key", LinkProto.b64(p.key())).putString("phone_id", p.peerId).putString("phone_name", p.peerName).apply()
            tryPair = false
            pairing = null
            main.post { pairCode = null; pairPeer = null; paired = true; phoneName = p.peerName }
            Log.i(TAG, "sparowano z ${p.peerName}")
        }
    }
}

/** Popup parowania jak „Bluetooth – parowanie (PIN)” w FigCraft (ramka „BMW Link – parowanie (radio)”). */
@Composable
fun LinkPairPopup() {
    val code = E60Link.pairCode ?: return
    androidx.activity.compose.BackHandler { E60Link.confirmPair(false) }
    KnobBlock("link-pair", modal = true, frame = false) { km ->
        Box(km.at(0, 0).width(1920.dp).height(600.dp).background(Color.Black.copy(alpha = 0.45f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}) {
            // 480×260 w (400, 70) przy 1280×480 → ×1,5
            Column(Modifier.at(600, 105).width(720.dp).shadow(24.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
                .background(C.surface2).padding(36.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Parowanie z BMW Link", style = ts(20.sp(), weight = FontWeight.Medium))
                Text("${E60Link.pairPeer ?: "Telefon"} – sprawdź, czy telefon pokazuje ten sam kod:", style = ts(16.sp(), C.text2))
                Text(code, style = ts(40.sp(), weight = FontWeight.Medium))
                Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    PrimaryButton("Paruj", Modifier.width(300.dp), accent = true) { E60Link.confirmPair(true) }
                    PrimaryButton("Anuluj", Modifier.width(300.dp)) { E60Link.confirmPair(false) }
                }
            }
        }
    }
}

/** „Aktualizacja launchera” – w jeździe albo przy wyłączonej automatycznej instalacji (Updater.autoInstall). */
@Composable
fun UpdatePopup() {
    val v = Updater.ask ?: return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.activity.compose.BackHandler { Updater.answer(ctx, scope, false) }
    KnobBlock("update-ask", modal = true, frame = false) { km ->
        Box(km.at(0, 0).width(1920.dp).height(600.dp).background(Color.Black.copy(alpha = 0.45f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}) {
            Column(Modifier.at(600, 105).width(720.dp).shadow(24.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
                .background(C.surface2).padding(36.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Aktualizacja launchera $v", style = ts(20.sp(), weight = FontWeight.Medium))
                Text("Ekran uruchomi się od nowa na kilka sekund. Mapa i muzyka grają dalej.", style = ts(16.sp(), C.text2))
                Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    PrimaryButton("Aktualizuj", Modifier.width(300.dp), accent = true) { Updater.answer(ctx, scope, true) }
                    PrimaryButton("Później", Modifier.width(300.dp)) { Updater.answer(ctx, scope, false) }
                }
            }
        }
    }
}

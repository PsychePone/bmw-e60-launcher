package pl.grabiec.e60launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

/**
 * Telefon przez aplikację Bluetooth KSW (`com.szchoiceway.btsuite`) – docs/13 „Interfejs BTSuite”. Aplikacja KSW
 * zostaje (rozmawia z modułem `blink`), my podmieniamy tylko interfejs:
 *  - polecenia: [BtControl.send] (`IBTService.sendData`, wariant Qualcomm: `HFPDIAL=`, `HFPANSW`, `HFPCHUP` …),
 *  - stan: rozgłoszenia `com.szchoiceway.btsuite.HBCP_*` (nazwy dodatków nieznane – czytamy pierwszy liczbowy /
 *    tekstowy i logujemy wszystkie, log `E60Phone`; sprawdzić w aucie),
 *  - historia: dostawca `content://com.szchoiceway.btsuite.provider/user/callRec`,
 *  - kontakty: `REQUEST_PHONE_NAME_NUM_EVENT_ALL` → `SEND_PHONE_NAME_NUM_EVENT_ALL` (dodatek `Serializable`).
 * Bez BTSuite (emulator, debug) – dane przykładowe i symulacja: `am broadcast -a pl.grabiec.e60launcher.PANEL
 * --ei hfp 5 --es num "+48501222333" --es name "Kasia"` (hfp: 3 połączony, 4 wychodzące – na radiu całe połączenie,
 * 5 przychodzące, 6 – na radiu chwila przy rozłączeniu; z 3 prosto do 6 liczy się dopiero po 1 s).
 */
object Phone {
    private const val TAG = "E60Phone"
    private const val P = "com.szchoiceway.btsuite."

    // stany zestawu głośnomówiącego (BTUtils.HBCP_STATUS_HSHF_*)
    const val CLOSED = -1; const val READY = 1; const val CONNECTED = 3
    const val OUTGOING = 4; const val INCOMING = 5; const val ACTIVE = 6

    enum class CallType { IN, OUT, MISSED }
    data class Call(val name: String, val num: String, val type: CallType, val time: String, val sortKey: String)
    /** Kontakt; [num] = pierwszy numer, [nums] = wszystkie (BTSuite: nazwa → lista numerów). */
    data class Contact(val name: String, val num: String, val nums: List<String> = listOf(num))

    var hfp by mutableIntStateOf(CLOSED); private set
    var device by mutableStateOf<String?>(null); private set
    var callerNum by mutableStateOf<String?>(null); private set
    var callerName by mutableStateOf<String?>(null); private set
    /** Początek rozmowy (uptime) – licznik czasu na ekranie rozmowy. */
    var talkSince by mutableStateOf(0L); private set
    var micMuted by mutableStateOf(false); private set
    var audioOnPhone by mutableStateOf(false); private set
    var recents by mutableStateOf<List<Call>>(emptyList()); private set
    var contacts by mutableStateOf<List<Contact>>(emptyList()); private set
    /** Czy aplikacja Bluetooth KSW jest w systemie (radio) – bez niej dane przykładowe. */
    var ksw by mutableStateOf(false); private set
    /** Widoczność radia dla nowych telefonów (parowanie, `PAIR=1/0`) – stan tylko z naszych poleceń. */
    var pairing by mutableStateOf(false); private set
    fun togglePairing(on: Boolean) { pairing = on; BtControl.send(if (on) "PAIR=1" else "PAIR=0") }
    fun connect() = BtControl.send("HFPCONN")
    fun disconnect() = BtControl.send("HFPDISC")

    val connected get() = hfp >= CONNECTED
    /** Stan połączenia z BTSuite (4–6), także sam kanał audio bez rozmowy. */
    private val callState get() = hfp == OUTGOING || hfp == INCOMING || hfp == ACTIVE
    /**
     * Kanał audio bez rozmowy – głosówka / asystent w telefonie (radio 24.11.2026: nagrywanie głosówki dawało stan 4 → 6
     * z numerem-zaślepką modułu BT „10000000”, launcher pokazywał ekran rozmowy).
     */
    var audioOnly by mutableStateOf(false); private set
    /** Rozmowa potwierdzona: przychodzące, numer od BTSuite / z naszego wybierania albo 1,5 s bez zaślepki. */
    var callConfirmed by mutableStateOf(false); private set
    val inCall get() = callState && callConfirmed && !audioOnly
    /** Numer, który moduł BT KSW podaje przy kanale audio bez rozmowy. */
    const val FAKE_NUM = "10000000"

    private var appCtx: Context? = null

    private var started = false
    /** Raz na proces, na kontekście aplikacji (aktywność bywa tworzona od nowa – bez wycieku odbiornika). */
    fun start(context: Context) {
        val ctx = context.applicationContext
        appCtx = ctx
        if (started) { refreshRecents(); return }
        started = true
        ksw = try { ctx.packageManager.getPackageInfo("com.szchoiceway.btsuite", 0); true } catch (e: Exception) { false }
        val f = IntentFilter().apply {
            listOf("HBCP_EVT_HSHF_STATUS", "HBCP_EVT_CUR_CONNECTED_DEVICE_NAME", "HBCP_EVT_CONTACT_NAME", "HBCP_EVT_CONTACT_NUM",
                "HBCP_EVT_SPEAKING_TIME", "HBCP_HANGUP_EVENT", "SEND_PHONE_NAME_NUM_EVENT_ALL", "CALLREC_ACTION")
                .forEach { addAction(P + it) }
        }
        ContextCompat.registerReceiver(ctx, receiver, f, ContextCompat.RECEIVER_EXPORTED)
        if (!ksw) { demo(); Log.i(TAG, "brak aplikacji Bluetooth KSW – dane przykładowe") }
        else { refreshRecents(); requestContacts(); BtControl.send("HFPSTAT") }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { try { handle(i) } catch (e: Exception) { Log.w(TAG, "${i.action}: $e") } }

        private fun handle(i: Intent) {
            val a = i.action?.removePrefix(P) ?: return
            val ex = i.extras
            Log.i(TAG, "$a ${dump(ex)}")
            when (a) {
                "HBCP_EVT_HSHF_STATUS" -> firstInt(ex)?.let { applyHfp(it) }
                "HBCP_EVT_CUR_CONNECTED_DEVICE_NAME" -> device = firstString(ex)
                "HBCP_EVT_CONTACT_NAME" -> callerName = firstString(ex)?.takeIf { it.isNotBlank() }
                "HBCP_EVT_CONTACT_NUM" -> {
                    val n = firstString(ex)?.takeIf { it.isNotBlank() }
                    if (n == FAKE_NUM) {
                        if (callState && !audioOnly) { audioOnly = true; main.removeCallbacksAndMessages(CONFIRM); Log.i(TAG, "kanał audio bez rozmowy (głosówka / asystent) – bez ekranu rozmowy") }
                    } else { callerNum = n; if (callState && n != null) confirmCall("numer") }
                }
                "HBCP_HANGUP_EVENT" -> applyHfp(CONNECTED)
                "CALLREC_ACTION" -> refreshRecents()
                "SEND_PHONE_NAME_NUM_EVENT_ALL" -> parseContacts(ex)
            }
        }
    }

    /** Ostatni stan z BTSuite (przed filtrem stanu 6). */
    private var rawHfp = CLOSED
    private val PENDING_ACTIVE = Any()

    /**
     * Stan z BTSuite. Radio 21.11.2026: 4 trwa przez całe połączenie wychodzące (wybieranie + rozmowa), 6 przychodzi na
     * ~0,1 s przy rozłączeniu, a raz także bez żadnego połączenia (3 → 6 → 3 – wyciągało ekran rozmowy na wierzch).
     * 6 spoza połączenia uznajemy za rozmowę dopiero, gdy trwa ponad 1 s (np. odebrane przychodzące – do sprawdzenia).
     */
    private fun applyHfp(v: Int) {
        rawHfp = v
        if (v == ACTIVE && hfp !in OUTGOING..ACTIVE) {
            main.removeCallbacksAndMessages(PENDING_ACTIVE)
            main.postAtTime({ if (rawHfp == ACTIVE) enterState(ACTIVE) }, PENDING_ACTIVE, SystemClock.uptimeMillis() + 1000)
            Log.i(TAG, "stan HFP: $hfp → 6 – czekam 1 s, czy to rozmowa")
            return
        }
        enterState(v)
    }

    private fun enterState(v: Int) {
        val prev = hfp; hfp = v
        // licznik: wychodzące – od wybrania numeru (BTSuite nie mówi, kiedy druga strona odebrała, a czasu rozmowy
        // HBCP_EVT_SPEAKING_TIME na radiu nie wysyła); przychodzące – od odebrania
        val now = SystemClock.uptimeMillis()
        when {
            v == INCOMING && prev !in OUTGOING..ACTIVE -> talkSince = 0
            prev == INCOMING && (v == OUTGOING || v == ACTIVE) -> talkSince = now
            v in OUTGOING..ACTIVE && prev !in OUTGOING..ACTIVE -> talkSince = now
        }
        val wasCall = prev in OUTGOING..ACTIVE
        if (!callState) {
            micMuted = false; audioOnPhone = false; audioOnly = false; callConfirmed = false
            main.removeCallbacksAndMessages(CONFIRM)
            if (prev >= OUTGOING) { callerNum = null; callerName = null; refreshRecents() }
        } else if (!wasCall) {
            // początek połączenia: przychodzące i nasze wybieranie od razu; inaczej czekamy na numer od BTSuite (~1 s) –
            // zaślepka 10000000 = głosówka / asystent, bez ekranu rozmowy
            audioOnly = false; callConfirmed = false
            val known = callerNum?.takeIf { it != FAKE_NUM }
            if (v == INCOMING || known != null) confirmCall(if (v == INCOMING) "przychodzące" else "wybieranie")
            else main.postAtTime({ if (callState && !audioOnly) confirmCall("1,5 s bez numeru") }, CONFIRM, SystemClock.uptimeMillis() + 1500)
        }
        Log.i(TAG, "stan HFP: $prev → $v")
    }

    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) } // lazy: testy JVM nie mają loopera
    private fun hideKswWindow() {
        main.removeCallbacksAndMessages(HIDE)
        for (t in longArrayOf(0, 300, 700, 1200, 2000, 3500)) main.postAtTime({ if (inCall) BtControl.hideFloatWindow() }, HIDE, SystemClock.uptimeMillis() + t)
    }
    private val HIDE = Any()
    private val CONFIRM = Any()

    /** Ekran rozmowy launchera na wierzch (BTSuite-E60 nie pokazuje swojego okna, gdy działa launcher). */
    private fun confirmCall(why: String) {
        if (callConfirmed || !callState || audioOnly) return
        main.removeCallbacksAndMessages(CONFIRM)
        callConfirmed = true
        Log.i(TAG, "rozmowa: $why")
        appCtx?.let { LauncherTakeover.toFront(it, "rozmowa") }
        hideKswWindow()   // zapas dla fabrycznego BTSuite (bez łatki)
    }

    // --- polecenia ---
    fun dial(num: String) {
        val n = num.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        if (n.isEmpty()) return
        callerNum = n; callerName = nameFor(n)
        if (ksw) BtControl.send("HFPDIAL=$n") else simulate(OUTGOING)
    }
    fun answer() { if (ksw) BtControl.send("HFPANSW") else simulate(ACTIVE) }
    fun hangUp() { if (ksw) BtControl.send("HFPCHUP") else simulate(CONNECTED) }
    fun toggleMic() { micMuted = !micMuted; if (ksw) BtControl.send("MICMUTE") }
    fun toggleAudio() { audioOnPhone = !audioOnPhone; if (ksw) BtControl.send("HFPADTS") }
    fun dtmf(c: Char) { if (ksw) BtControl.send("HFPDTMF=$c") }

    /** Asystent głosowy telefonu przez zestaw głośnomówiący (`HFPVR=1/0`, docs/13); drugi przycisk wyłącza. */
    private var voiceOn = false
    private var voiceAt = 0L
    fun toggleVoiceAssistant() {
        val now = SystemClock.uptimeMillis()
        if (now - voiceAt > 60_000) voiceOn = false   // asystent sam się kończy – po minucie zaczynamy od „wł.”
        voiceOn = !voiceOn; voiceAt = now
        Log.i(TAG, "asystent telefonu: ${if (voiceOn) "wł." else "wył."}")
        BtControl.send(if (voiceOn) "HFPVR=1" else "HFPVR=0")
    }

    /** Nazwa dla numeru z książki (ostatnie 9 cyfr, dowolny z numerów kontaktu). */
    fun nameFor(num: String?): String? = num?.let { n -> contacts.firstOrNull { c -> c.nums.any { same(it, n) } }?.name }
    private fun same(a: String, b: String) = a.filter(Char::isDigit).takeLast(9) == b.filter(Char::isDigit).takeLast(9)

    fun requestContacts() {
        val c = appCtx ?: return
        if (!ksw) return
        c.sendBroadcast(Intent(P + "REQUEST_PHONE_NAME_NUM_EVENT_ALL").setPackage("com.szchoiceway.btsuite"))
    }

    /**
     * Historia z dostawcy BTSuite. Dostawca wymaga `com.example.READ_DATA_PERMISSION` (poziom signature – nie dla nas),
     * więc czytamy go przez adb radia (root, [pl.grabiec.e60launcher.mapdisplay.MapDisplay.rootOutput]), w tle.
     * calltype (radio 21.11.2026): 3 = wychodzące (sprawdzone), 2 / 4 – przychodzące / nieodebrane (do potwierdzenia).
     * Czas wpisu = koniec połączenia.
     */
    fun refreshRecents() {
        val c = appCtx ?: return
        if (!ksw) return
        Thread {
            val out = pl.grabiec.e60launcher.mapdisplay.MapDisplay.rootOutput(c,
                "content query --uri content://com.szchoiceway.btsuite.provider/user/callRec --projection name:num:date:time:calltype:timeDetail --sort 'timeDetail DESC'",
                "historia połączeń") ?: return@Thread
            val list = parseRecents(out)
            main.post { recents = list; notifyMissed(list) }
            Log.i(TAG, "historia: ${list.size} pozycji")
        }.start()
    }

    /** Klik w powiadomienie o nieodebranym – MainActivity otwiera ekran Telefonu. */
    var onOpenPhone: (() -> Unit)? = null
    private var missedSeen: Set<String>? = null

    /**
     * Powiadomienie o nieodebranym połączeniu: nowy wpis „nieodebrane” w historii BTSuite (pewniejsze niż stany HFP –
     * przychodzące na radiu jeszcze niesprawdzone). Pierwsze wczytanie historii to tylko punkt odniesienia.
     */
    private fun notifyMissed(list: List<Call>) {
        val (fresh, seen) = newMissed(list, missedSeen)
        missedSeen = seen
        if (fresh.isEmpty() || inCall) return
        val c = fresh.first()
        val who = c.name.ifBlank { nameFor(c.num) ?: c.num }
        Notifier.post(Note("phone:missed", NZone.EVENT, NLevel.INFO,
            if (fresh.size > 1) "Nieodebrane połączenia: ${fresh.size}" else "Nieodebrane: $who",
            if (fresh.size > 1) "Ostatnie: $who · ${c.time}" else c.time,
            showMs = Notifier.EVENT_MS, onClick = { onOpenPhone?.invoke() }))
        Log.i(TAG, "nieodebrane: ${fresh.size} (ostatnie: $who)")
    }

    /** Nowe nieodebrane względem [seen] (null = pierwsze wczytanie – nic nowego) i zaktualizowany zbiór. */
    internal fun newMissed(list: List<Call>, seen: Set<String>?): Pair<List<Call>, Set<String>> {
        val missed = list.filter { it.type == CallType.MISSED }
        val keys = missed.map { "${it.sortKey}|${it.num}" }.toSet()
        if (seen == null) return emptyList<Call>() to keys
        return missed.filter { "${it.sortKey}|${it.num}" !in seen } to (seen + keys)
    }

    internal fun parseRecents(out: String, today: java.time.LocalDate = java.time.LocalDate.now()): List<Call> {
        val kv = Regex("""(\w+)=(.*?)(?=, \w+=|$)""")
        return out.lineSequence().filter { it.startsWith("Row:") }.take(50).map { line ->
            val m = kv.findAll(line).associate { it.groupValues[1] to it.groupValues[2].trim() }
            val type = when (m["calltype"]) { "3" -> CallType.OUT; "4" -> CallType.MISSED; else -> CallType.IN }
            val date = m["date"]?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            val time = when (date) {
                null -> m["time"].orEmpty()
                today -> m["time"].orEmpty().take(5)
                today.minusDays(1) -> "wczoraj"
                else -> "%02d.%02d".format(date.dayOfMonth, date.monthValue)
            }
            Call(m["name"].orEmpty().takeIf { it != "NULL" }.orEmpty(), m["num"].orEmpty(), type, time, m["timeDetail"].orEmpty())
        }.toList()
    }

    @Suppress("DEPRECATION")
    private fun parseContacts(ex: Bundle?) {
        val v = try { ex?.keySet()?.firstNotNullOfOrNull { ex.get(it) } } catch (e: Exception) { Log.w(TAG, "kontakty: $e"); null }
        val list = mutableListOf<Contact>()
        fun add(name: Any?, num: Any?) {
            // kilka numerów u jednego kontaktu (praca, komórka) – wszystkie, bez powtórzeń po ostatnich 9 cyfrach
            val nums = (if (num is Iterable<*>) num.mapNotNull { it?.toString() } else listOfNotNull(num?.toString()))
                .map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.filter(Char::isDigit).takeLast(9) }
            if (nums.isEmpty()) return
            list += Contact(name?.toString().orEmpty().ifBlank { nums[0] }, nums[0], nums)
        }
        when (v) {
            // BTSuite (21.11.2026, radio): HashMap<nazwa, ArrayList<numer>>
            is Map<*, *> -> v.forEach { (k, n) -> add(k, n) }
            is Iterable<*> -> v.forEach { e ->
                when (e) {
                    is Map<*, *> -> add(e["name"] ?: e.values.firstOrNull(), e["num"] ?: e["number"] ?: e.values.lastOrNull())
                    is Pair<*, *> -> add(e.first, e.second)
                    is String -> e.split(',', ';', '|').let { if (it.size >= 2) add(it[0], it[1]) }
                }
            }
        }
        Log.i(TAG, "kontakty: ${list.size} (${v?.javaClass?.name})")
        if (list.isNotEmpty()) contacts = list.sortedBy { it.name.lowercase() }
    }

    private fun firstInt(b: Bundle?): Int? = b?.keySet()?.firstNotNullOfOrNull { k ->
        @Suppress("DEPRECATION") when (val v = b.get(k)) { is Int -> v; is String -> v.toIntOrNull(); else -> null }
    }
    private fun firstString(b: Bundle?): String? = b?.keySet()?.firstNotNullOfOrNull { k -> @Suppress("DEPRECATION") (b.get(k) as? String) }
    @Suppress("DEPRECATION")
    private fun dump(b: Bundle?): String = b?.keySet()?.joinToString { "$it=${b.get(it)}" } ?: ""

    // --- emulator / debug ---
    fun simulate(state: Int, num: String? = null, name: String? = null) {
        if (num != null) { callerNum = num; callerName = name ?: nameFor(num) }
        applyHfp(state)
    }

    private fun demo() {
        device = "Galaxy"; hfp = CONNECTED
        contacts = listOf(
            Contact("Adam Nowak", "+48 600 100 200"), Contact("Agnieszka", "+48 512 333 444"),
            Contact("Bartek", "+48 698 000 111"), Contact("BMW Serwis Wola", "22 555 66 77"),
            Contact("Kasia", "+48 501 222 333", listOf("+48 501 222 333", "22 444 55 66")),
            Contact("Mama", "+48 604 555 666"), Contact("Tomek", "+48 601 234 567"),
        )
        recents = listOf(
            Call("Kasia", "+48 501 222 333", CallType.IN, "12:40", "1"),
            Call("Mama", "+48 604 555 666", CallType.MISSED, "11:02", "2"),
            Call("BMW Serwis Wola", "22 555 66 77", CallType.OUT, "wczoraj", "3"),
            Call("", "+48 601 234 567", CallType.IN, "wczoraj", "4"),
            Call("Tomek", "+48 601 234 567", CallType.OUT, "pon.", "5"),
        )
    }
}

package pl.grabiec.e60launcher

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Manewr z powiadomienia Google Maps (to, co Maps same pokazują na pasku). */
data class NavInfo(val distance: String, val street: String, val eta: String, val icon: Bitmap?)

object NavRepo {
    var current by mutableStateOf<NavInfo?>(null)
    /** Kiedy zmieniła się instrukcja (nowy manewr) – dock pokazuje wtedy nawigację przez 10 s (DockPill.kt). */
    var changedAt = 0L
}

/**
 * Listener powiadomień: daje dostęp do sesji multimediów
 * i czyta nawigację z Google Maps (manewr, odległość, ETA).
 */
class MediaListener : NotificationListenerService() {
    private val maps = setOf("com.google.android.apps.maps", "com.google.android.apps.mapslite")
    private val MESSENGERS = setOf("com.whatsapp", "com.facebook.orca", "org.telegram.messenger", "com.google.android.apps.messaging",
        "org.thoughtcrime.securesms", "com.viber.voip")

    override fun onListenerConnected() {
        try { activeNotifications?.filter { it.packageName in maps }?.forEach { onNotificationPosted(it) } } catch (_: Exception) {}
    }

    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification) {
        if (sbn.packageName !in maps) { message(sbn); return }
        val n = sbn.notification
        val ongoing = sbn.isOngoing || (n.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0 ||
            n.category == android.app.Notification.CATEGORY_NAVIGATION
        if (!ongoing) return
        val ex = n.extras
        fun cs(k: String) = ex.getCharSequence(k)?.toString()?.trim().orEmpty()
        val title = cs(android.app.Notification.EXTRA_TITLE).ifBlank { cs(android.app.Notification.EXTRA_TITLE_BIG) }
        val text = cs(android.app.Notification.EXTRA_TEXT).ifBlank { cs(android.app.Notification.EXTRA_BIG_TEXT) }
            .ifBlank { n.tickerText?.toString().orEmpty() }
        val sub = cs(android.app.Notification.EXTRA_SUB_TEXT).ifBlank { cs(android.app.Notification.EXTRA_INFO_TEXT) }
        val icon = try {
            (n.getLargeIcon() ?: n.smallIcon)?.loadDrawable(this)?.let { d ->
                val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(b); d.setBounds(0, 0, 96, 96); d.draw(c); b
            }
        } catch (_: Exception) { null }
        // Piotr 24.11.2026: mała nawigacja w docku bez włączonej nawigacji – każde stałe powiadomienie Map (np. „Mapy
        // działają w tle”, udostępnianie lokalizacji) brało się za trasę. Trasa = kategoria nawigacji albo odległość do manewru.
        if (!isNavNotification(n.category, title, text)) {
            if (navKey == sbn.key) { NavRepo.current = null; navKey = null }
            return
        }
        val info = NavInfo(title.ifBlank { "Nawigacja" }, text, sub, icon)
        if (NavRepo.current?.street != info.street) NavRepo.changedAt = android.os.SystemClock.uptimeMillis()
        NavRepo.current = info
        navKey = sbn.key
    }

    /** Klucz powiadomienia, z którego jest bieżąca trasa – zniknięcie innego powiadomienia Map jej nie kasuje. */
    private var navKey: String? = null

    /**
     * Wiadomości (SMS, komunikatory) → Z3 (docs/12 punkt 17): nadawca + treść, w jeździe tylko nadawca, 6 s.
     * Na radiu to powiadomienia aplikacji zainstalowanych w radiu; z telefonu – dopiero przez BT / aplikację (punkt 19, 26).
     */
    private fun message(sbn: android.service.notification.StatusBarNotification) {
        val n = sbn.notification
        if (sbn.isOngoing || (n.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (n.category != android.app.Notification.CATEGORY_MESSAGE && sbn.packageName !in MESSENGERS) return
        val ex = n.extras
        val who = ex.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = ex.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (who.isBlank() && text.isBlank()) return
        val app = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() } catch (_: Exception) { "" }
        // klik otwiera aplikację nad dockiem, jak z ekranu Aplikacje (Piotr 24.11.2026) – bez głębokiego linku z powiadomienia
        val pkg = sbn.packageName
        Notifier.post(Note("msg:${sbn.key}", NZone.EVENT, NLevel.INFO, listOf(who, app).filter { it.isNotBlank() }.joinToString(" · "),
            text.ifBlank { null }, showMs = Notifier.EVENT_MS, hideDetailWhileDriving = true,
            onClick = { AppOpen.open?.invoke(pkg) }))
    }

    override fun onNotificationRemoved(sbn: android.service.notification.StatusBarNotification) {
        if (sbn.packageName in maps && (navKey == null || navKey == sbn.key)) { NavRepo.current = null; navKey = null }
    }
}

/**
 * Czy aplikację z wierzchu ekranu głównego przenieść nad dock: tylko zwykłe aplikacje z listy Aplikacje
 * ([userApps]) i ZLink / Android Auto; nigdy launcher, KSW (szchoiceway – kamera, BT, CCC) ani okna systemowe.
 */
fun shouldMoveOverDock(pkg: String, self: String, userApps: Set<String>): Boolean {
    if (pkg == self || pkg.startsWith("com.szchoiceway") || pkg.startsWith("com.android.") || pkg == "android") return false
    if (pkg.startsWith("com.zjinnova.zlink")) return true
    return pkg in userApps
}

/** Otwieranie aplikacji po pakiecie z miejsc bez dostępu do aktywności (powiadomienia) – ustawia MainActivity. */
object AppOpen { @Volatile var open: ((String) -> Unit)? = null }

/** Czy stałe powiadomienie Map to prowadzenie po trasie: kategoria nawigacji albo odległość do manewru w treści. */
fun isNavNotification(category: String?, title: String, text: String): Boolean =
    parseDistanceMeters(title) != null || parseDistanceMeters(text) != null ||
        // radio 24.11.2026: Mapy dla aut bez trasy trzymają powiadomienie „navigation” z samym tytułem
        // („Rynek Główny”, bez tekstu) – sama kategoria nie wystarcza, potrzebny manewr / tekst
        (category == android.app.Notification.CATEGORY_NAVIGATION && text.isNotBlank())

data class NowPlaying(
    val title: String,
    val artist: String,
    val source: String,
    val art: Bitmap?,
    val playing: Boolean,
    val durationMs: Long,
    val positionMs: Long,
    val positionAt: Long,
    val speed: Float,
) {
    /**
     * Czas utworu ma sens: znana długość, pozycja w jej granicach. 20.11.2026 w aucie karta pokazywała „losowy
     * licznik” – sesja bez długości albo z pozycją spoza utworu (np. sesja EventCenter, -1 = nieznana).
     */
    val timeKnown: Boolean get() = durationMs > 0 && positionMs >= 0 && positionMs <= durationMs + 5_000

    fun currentPosition(now: Long = SystemClock.elapsedRealtime()): Long =
        if (!playing) positionMs else (positionMs + ((now - positionAt) * speed).toLong()).coerceIn(0, durationMs.coerceAtLeast(0))
}

/** Odczyt aktywnej sesji (Spotify, YT Music, BT…) bez wyciągania telefonu. */
class MediaRepo(private val ctx: Context) {
    var hasAccess by mutableStateOf(false); private set
    var now by mutableStateOf<NowPlaying?>(null); private set
    /**
     * Muzyka z telefonu przez Bluetooth radia (20.11.2026): nie ma sesji multimediów Androida (gra natywny `blink`),
     * tytuł i wykonawcę podaje EventCenter (`getValidModeTitleInfor`, CarData.sourceTitle) – ustawia MainActivity.
     */
    var bt by mutableStateOf<NowPlaying?>(null)
    /** Co pokazać na karcie i w docku: grająca aplikacja radia, inaczej telefon przez BT, inaczej ostatnia sesja. */
    val shown: NowPlaying? get() = now?.takeIf { it.playing } ?: bt ?: now

    /** Ostatnia zmiana utworu albo pauza / start – dock pokazuje wtedy muzykę przez 5 s (DockPill.kt). */
    var touchedAt = 0L; private set

    private var controller: MediaController? = null
    private val msm by lazy { ctx.getSystemService(MediaSessionManager::class.java) }
    private val comp = ComponentName(ctx, MediaListener::class.java)

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onSessionDestroyed() { refresh() }
    }

    /*
     * Wszystkie aktywne sesje, nie tylko wybrana (19.11.2026 na radiu: „dalej” zmieniało utwór, a karta zostawała
     * przy starym tytule i okładce). YT Music (na radiu ReVanced, sesja „YouTube playerlib”) potrafi mieć kilka sesji
     * i przełączać między nimi; lista sesji się wtedy nie zmienia, więc karta zostawała przy starej. Teraz zmiana
     * stanu dowolnej sesji wybiera sesję od nowa (najpierw ta, która gra).
     */
    private val watched = HashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()

    private fun watch(list: List<MediaController>) {
        val tokens = list.map { it.sessionToken }.toSet()
        watched.keys.filter { it !in tokens }.forEach { t -> watched.remove(t)?.let { (c, w) -> c.unregisterCallback(w) } }
        for (c in list) if (c.sessionToken !in watched) {
            val w = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) { if (c.sessionToken != controller?.sessionToken) refresh() }
                override fun onMetadataChanged(metadata: MediaMetadata?) { if (c.sessionToken != controller?.sessionToken) refresh() }
            }
            c.registerCallback(w)
            watched[c.sessionToken] = c to w
        }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { refresh() }

    fun start() {
        hasAccess = checkAccess()
        if (!hasAccess) return
        // po aktualizacji APK system potrafi nie podpiąć listenera – wymuszamy
        try { NotificationListenerService.requestRebind(comp) } catch (_: Exception) {}
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, comp)
        } catch (_: SecurityException) { hasAccess = false; return }
        refresh()
    }

    fun stop() {
        try { msm.removeOnActiveSessionsChangedListener(sessionsListener) } catch (_: Exception) {}
        controller?.unregisterCallback(cb)
        watch(emptyList())
    }

    private fun checkAccess(): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(":").any { ComponentName.unflattenFromString(it)?.packageName == ctx.packageName }
    }

    private fun refresh() {
        val list = try { msm.getActiveSessions(comp).filter { it.packageName != ctx.packageName } } catch (_: SecurityException) { emptyList() }
        watch(list)
        val best = list.maxWithOrNull(compareBy<MediaController>({ score(it) }, { it.playbackState?.lastPositionUpdateTime ?: 0L }))
        // sesja radia KSW bez tytułu nic nie mówi (karta pokazywała „EventCenter”) – wtedy lepiej „Nic nie gra”
        val pick = best?.takeIf { score(it) > 0 || !isKsw(it) }
        if (pick?.sessionToken != controller?.sessionToken) {
            android.util.Log.i("E60Media", "sesja: ${pick?.packageName} (${pick?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)}); wszystkie: " +
                list.joinToString { "${it.packageName}:${it.playbackState?.state}:${score(it)}:\"${it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()}\":${it.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)}" })
            controller?.unregisterCallback(cb)
            controller = pick
            pick?.registerCallback(cb)
        }
        publish()
    }

    /**
     * Która sesja na kartę (20.11.2026 w aucie: po włączeniu YT Music karta przez ~30 s pokazywała „EventCenter”).
     * Radio KSW (EventCenter) ma własną sesję, często bez tytułu, a jako „grająca” odświeża pozycję częściej niż
     * YT Music, więc wygrywała. Kolejność: gra z tytułem (aplikacja przed KSW) > gra bez tytułu (aplikacja, np. jeszcze
     * ładuje utwór) > dotychczasowa z tytułem (bez przeskakiwania) > z tytułem > reszta (0).
     */
    private fun score(c: MediaController): Int {
        val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
        val title = !c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()
        val ksw = isKsw(c)
        return when {
            playing && title && !ksw -> 5
            playing && title -> 4
            playing && !ksw -> 3
            title && c.sessionToken == controller?.sessionToken -> 2
            title -> 1
            else -> 0
        }
    }

    private fun isKsw(c: MediaController) = isKswPackage(c.packageName)
    private fun isKswPackage(p: String) = p.startsWith("com.szchoiceway.")

    private fun publish() {
        val c = controller ?: run { now = null; return }
        val m = c.metadata
        val s = c.playbackState
        val label = if (isKsw(c)) "Radio" else try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(c.packageName, 0)).toString()
        } catch (_: Exception) { c.packageName }
        // pamięć ostatniego źródła (docs/09 punkt 23): pakiet, który ostatnio grał – do wznowienia po starcie radia.
        // Źródła radia KSW (BT z telefonu, FM) wznawia samo radio – ich nie zapamiętujemy.
        if (s?.state == PlaybackState.STATE_PLAYING && !isKsw(c) && lastPrefs.getString("pakiet", null) != c.packageName)
            lastPrefs.edit().putString("pakiet", c.packageName).apply()
        val newTitle = m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val newPlaying = s?.state == PlaybackState.STATE_PLAYING
        if (now != null && (now?.title != newTitle || now?.playing != newPlaying)) touchedAt = SystemClock.uptimeMillis()
        now = NowPlaying(
            title = newTitle,
            artist = m?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: "",
            source = label,
            art = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART),
            playing = s?.state == PlaybackState.STATE_PLAYING,
            durationMs = m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            positionMs = s?.position ?: 0L,
            positionAt = s?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
            speed = s?.playbackSpeed ?: 1f,
        )
    }

    private val lastPrefs by lazy { ctx.getSharedPreferences("muzyka", Context.MODE_PRIVATE) }

    /** Coś teraz gra (dowolna aktywna sesja). */
    fun anyPlaying(): Boolean = try {
        msm.getActiveSessions(comp).any { it.packageName != ctx.packageName && it.playbackState?.state == PlaybackState.STATE_PLAYING }
    } catch (_: Exception) { now?.playing == true }

    /**
     * Wznowienie ostatniego źródła (Piotr: „pamięć ostatniego źródła – obowiązkowa”, docs/09 punkt 23): po starcie radia
     * i po wybudzeniu (ACC), gdy nic nie gra. Sesja ostatniej aplikacji jest aktywna → play(); nie ma (proces po
     * restarcie radia nie działa) → klawisz PLAY do systemu, który kieruje go do ostatniej aplikacji z muzyką
     * (Android pamięta ją także po restarcie). Zwraca opis do logu.
     */
    fun resumeLast(): String {
        if (anyPlaying()) return "już gra – bez zmian"
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        // 20.11.2026 w aucie: muzyka z telefonu sama się pauzowała. Podejrzenie: klawisz PLAY z wznowienia trafiał do
        // sesji radia KSW (EventCenter) i przełączał odtwarzanie z telefonu. Gdy cokolwiek gra (także BT przez radio)
        // albo ostatnie źródło to radio KSW – nie ruszamy.
        if (am.isMusicActive) return "dźwięk już gra (np. Bluetooth z telefonu) – bez zmian"
        val pkg = lastPrefs.getString("pakiet", null)?.takeUnless { isKswPackage(it) }
            ?: return "brak ostatniej aplikacji spoza radia KSW – wznawia samo radio"
        val c = try { msm.getActiveSessions(comp).firstOrNull { it.packageName == pkg } } catch (_: Exception) { null }
        if (c != null) { c.transportControls.play(); return "play() w sesji $pkg" }
        val t = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY, 0))
        am.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY, 0))
        return "klawisz PLAY do systemu (ostatnia aplikacja: $pkg)"
    }

    /** Dane przykładowe – do podglądu/zrzutów. */
    fun demo() {
        hasAccess = true
        now = NowPlaying("Midnight City", "M83", "Spotify", null, true, 243_000, 96_000, SystemClock.elapsedRealtime(), 0f)
    }

    private val btShown get() = bt != null && now?.playing != true

    /*
     * Telefon przez BT – przyciski karty, kierownicy i radia (20.11.2026 w aucie: „następny” na karcie i kierownica szły do
     * YT Music w radiu, bo system oddaje klawisze multimediów ostatniej sesji, a telefon przez `blink` sesji nie ma).
     * Karta: polecenia przez usługę BT KSW (BtControl). Kierownica i przyciski radia: EventCenter zamienia je na klawisze
     * multimediów (`sendSysBtMediaButton` → KEYCODE_MEDIA_PLAY / NEXT / PREVIOUS) – odbiera je nasza sesja „Telefon”,
     * aktywna tylko, gdy na karcie jest telefon, i przekazuje do BtControl.
     */
    private val phoneSession: MediaSession by lazy {
        MediaSession(ctx, "E60Telefon").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = BtControl.send(BtControl.PLAY)
                override fun onPause() = BtControl.send(BtControl.PAUSE)
                override fun onStop() = BtControl.send(BtControl.PAUSE)
                override fun onSkipToNext() = BtControl.send(BtControl.NEXT)
                override fun onSkipToPrevious() = BtControl.send(BtControl.PREV)
            })
        }
    }

    /** Sesja „Telefon” za muzyką z telefonu (MainActivity po każdej zmianie `bt`). */
    fun syncPhoneSession() {
        val b = bt
        try {
            if (b == null) { if (phoneSession.isActive) phoneSession.isActive = false; return }
            phoneSession.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, b.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, b.artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, b.durationMs).build())
            phoneSession.setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP)
                .setState(if (b.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, b.positionMs, 1f, b.positionAt)
                .build())
            if (!phoneSession.isActive) { phoneSession.isActive = true; android.util.Log.i("E60Media", "sesja Telefon aktywna – klawisze multimediów do telefonu") }
        } catch (e: Exception) { android.util.Log.w("E60Media", "sesja Telefon: $e") }
    }

    fun playPause() {
        if (btShown) { BtControl.send(BtControl.PLAY_PAUSE); return }
        val t = controller?.transportControls ?: return
        if (now?.playing == true) t.pause() else t.play()
    }
    fun next() { if (btShown) BtControl.send(BtControl.NEXT) else controller?.transportControls?.skipToNext() }
    fun prev() { if (btShown) BtControl.send(BtControl.PREV) else controller?.transportControls?.skipToPrevious() }
}

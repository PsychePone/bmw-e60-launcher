package pl.grabiec.e60launcher.mapdisplay

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/*
 * Launcherowa strona „mapy w launcherze” (MapHelper.java): połączenie z helperem i widok, w którym
 * rysuje się wirtualny ekran z Google Maps. Helper łączy się sam (ContentProvider niżej), launcher nie
 * musi nic uruchamiać – bez helpera prawy kafel zostaje przy MapLibre / oknie freeform.
 */
object MapDisplay {
    private const val TAG = "E60MapDisplay"
    const val MAPS = "com.google.android.apps.maps"

    /** Helper połączony (stan Compose – prawy kafel przełącza się na wirtualny ekran). */
    val connected = mutableStateOf(false)
    /**
     * Czekamy na helper (był już podłączony na tym urządzeniu): kafel pokazuje samo tło, bez MapLibre
     * i bez okna freeform, które mignęłyby przed właściwą mapą. Po WAIT_MS bez helpera – zapas.
     */
    val waiting = mutableStateOf(false)
    private const val PREFS = "mapdisplay"
    private const val WAIT_MS = 10_000L
    private const val START_AFTER_MS = 3_000L
    /** adbd radia na stałym porcie TCP (setprop persist.adb.tcp.port 5555). */
    private const val ADB_PORT = 5555
    /** Gęstość wirtualnego ekranu względem ekranu radia. 0,75: kafel 640 px ma ~850 dp, Mapy w układzie tabletu. */
    var dpiScale = 1.0f   // 19.11.2026 na radiu: 120 dpi za drobne (autor), 160 czytelne – docs/09 8c

    /**
     * Google Maps (Android Automotive) – wersja „.E” (docs/09 8r): interfejs samochodowy ma dużo większe elementy,
     * przy 160 dpi za duże w kaflu (autor, 20.11.2026) – mniejsza gęstość. Wołane przy starcie launchera.
     */
    fun pickDpi(ctx: Context) {
        val v = try { ctx.packageManager.getPackageInfo(MAPS, 0).versionName.orEmpty() } catch (_: Exception) { "" }
        automotive = v.endsWith(".E")
        dpiScale = if (automotive) AUTOMOTIVE_DPI_SCALE else 1.0f
        Log.i(TAG, "Mapy $v${if (automotive) " (dla aut)" else ""} – gęstość ×$dpiScale")
    }
    var automotive = false; private set
    /** Id wirtualnego ekranu Map (-1 = brak) i jego rozmiar w px – gałka w przyciskach Map (AppA11y.kt). */
    @Volatile var displayId = -1; internal set
    val displaySize: Pair<Int, Int>? get() = view?.let { v -> if (v.vdW > 0) v.vdW to v.vdH else null }
    const val AUTOMOTIVE_DPI_SCALE = 0.75f

    /** Nowa gęstość od razu (debug: am broadcast -a pl.grabiec.e60launcher.PANEL --ef dpi 0.7). */
    fun setDpi(scale: Float) { dpiScale = scale; view?.resend() }
    /**
     * true: wirtualny ekran zmienia rozmiar w każdej klatce animacji panelu (Mapy robią relayout na żywo).
     * false: w trakcie ruchu skalowana ostatnia klatka, jedna zmiana rozmiaru na końcu.
     */
    var liveResize = false

    @Volatile private var helper: IBinder? = null
    private val main = Handler(Looper.getMainLooper())
    /** Binder launchera dla helpera: śmierć procesu (linkToDeath) i zgłoszenia L_TOP (pakiet na wierzchu ekranu). */
    internal val token = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            val uid = getCallingUid()
            if (uid != 0 && uid != 1000 && uid != 2000) return false
            if (code == MapHelper.L_INSTALL_FAIL) {
                val msg = data.readString() ?: "?"
                main.post { pl.grabiec.e60launcher.Updater.installFailed(msg) }
                return true
            }
            if (code == MapHelper.L_TOP) {
                val pkg = data.readString() ?: return true
                main.post { top.value = pkg; onTop?.invoke(pkg) }
                return true
            }
            if (code == MapHelper.L_TOP_MAIN) {
                val pkg = data.readString() ?: return true
                main.post { onTopMain?.invoke(pkg) }
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    /** Pakiet na wierzchu wirtualnego ekranu (z helpera, co 1 s przy zmianie). */
    val top = mutableStateOf<String?>(null)
    var onTop: ((String) -> Unit)? = null
    /** Pakiet na wierzchu ekranu głównego (helper, L_TOP_MAIN) – MainActivity przenosi aplikacje nad dock. */
    var onTopMain: ((String) -> Unit)? = null
    /** Kiedy helper się połączył (uptime) – zaraz po połączeniu obca aplikacja na wierzchu to resztka po restarcie. */
    @Volatile var connectedAt = 0L
        private set
    private var view: MapSurfaceView? = null
    private var started = false

    /** Tryb nocny do ustawienia w systemie (0 jasny, 1 ciemny, 2 auto); wysyłany przy każdym połączeniu helpera. */
    @Volatile private var night: Int? = null
    /** Helper padł (launcher wysuwa się na wierzch, bo Mapy z zamkniętego wirtualnego ekranu trafiają na ekran 0). */
    var onLost: (() -> Unit)? = null
    private var app: Context? = null
    private var startTries = 0
    private var lastStartTry = 0L

    /**
     * Na starcie launchera: jeśli helper już kiedyś działał, czekamy na niego zamiast pokazywać zapas.
     * Gdy po START_AFTER_MS go nie ma – próba uruchomienia przez `su` (radio z rootem; bez su nic się nie dzieje).
     */
    fun init(ctx: Context) {
        app = ctx.applicationContext
        main.postDelayed({ if (!connected.value) startHelper("start launchera") }, START_AFTER_MS)
        if (connected.value || !ctx.getSharedPreferences(PREFS, 0).getBoolean("used", false)) return
        waitForHelper()
    }

    private fun waitForHelper() {
        waiting.value = true
        main.postDelayed({
            if (!connected.value && waiting.value) { waiting.value = false; Log.i(TAG, "helper nie przyszedł w ${WAIT_MS / 1000} s – zapas") }
        }, WAIT_MS)
    }

    internal fun attach(ctx: Context, b: IBinder) {
        ctx.getSharedPreferences(PREFS, 0).edit().putBoolean("used", true).apply()
        helper = b
        try {
            b.linkToDeath({ helper = null; main.post(::lost) }, 0)
        } catch (e: Exception) { helper = null; return }
        startTries = 0
        night?.let { sendNight(it) }
        // onLost też po połączeniu: gdy Mapy zasłaniały launcher, jego widok nie ma Surface i helper nie dostałby
        // ekranu – launcher na wierzch, Surface wraca, helper przenosi Mapy z powrotem.
        main.post { connected.value = true; connectedAt = SystemClock.uptimeMillis(); waiting.value = false; Log.i(TAG, "helper połączony"); onLost?.invoke(); view?.resend() }
    }

    /**
     * Helper zniknął: zamiast od razu przechodzić na zapas (MapLibre / okno freeform) czekamy na niego
     * jak na starcie, wysuwamy launcher (Mapy wylądowały na ekranie 0 na całym ekranie) i próbujemy go
     * uruchomić ponownie. Po powrocie helper sam przenosi Mapy z powrotem (start() w MapHelper).
     */
    private fun lost() {
        connected.value = false
        started = false   // nowy helper nie zna Map – po podpięciu Surface start(MAPS) jeszcze raz
        Log.i(TAG, "helper zniknął")
        onLost?.invoke()
        waitForHelper()
        startHelper("helper zniknął")
    }

    /**
     * Uruchamia helpera przez su: najpierw jako uid shell (`su 2000`, jak adb shell – DisplayManager
     * przyjmuje wtedy pakiet com.android.shell), potem jako root. Co najwyżej co 20 s i 5 razy z rzędu.
     */
    fun startHelper(why: String) {
        val ctx = app ?: return
        val now = SystemClock.uptimeMillis()
        if (connected.value || startTries >= 5 || (lastStartTry != 0L && now - lastStartTry < 20_000L)) return
        startTries++; lastStartTry = now
        val cmd = startCommand(ctx)
        Thread {
            for (args in listOf(arrayOf("su", "2000", "-c", cmd), arrayOf("su", "-c", cmd))) {
                val code = try {
                    val p = Runtime.getRuntime().exec(args)
                    if (p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) p.exitValue() else -2
                } catch (e: Exception) { Log.i(TAG, "start helpera ($why): ${args.take(2).joinToString(" ")} – ${e.message}"); continue }
                Log.i(TAG, "start helpera ($why): ${args.take(2).joinToString(" ")} → $code")
                if (code == 0) return@Thread
            }
            // Radio KSW: aplikacje nie mają su (19.11.2026), ale adbd jest rootem i słucha na 127.0.0.1:5555
            // (persist.adb.tcp.port). Launcher łączy się jak komputer – za pierwszym razem radio pyta
            // „Zezwolić na debugowanie?” (zaznaczyć „Zawsze”). Klucz w plikach aplikacji.
            startViaAdb(ctx, cmd, why)
        }.start()
    }

    /**
     * Polecenie z uprawnieniami (adbd radia jest rootem, 127.0.0.1:5555 – jak start helpera). Wątek wywołującego (nie UI).
     * Używane do: włączenia usługi gałki w aplikacjach po aktualizacji (Android ją wtedy wyłącza), resetu portu USB CANable.
     */
    fun rootShell(ctx: Context, cmd: String, why: String): Boolean = try {
        val priv = java.io.File(ctx.filesDir, "adbkey"); val pub = java.io.File(ctx.filesDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) dadb.AdbKeyPair.generate(priv, pub)
        dadb.Dadb.create("127.0.0.1", ADB_PORT, dadb.AdbKeyPair.read(priv, pub)).use { d ->
            val r = d.shell(cmd)
            Log.i(TAG, "$why: adb → ${r.exitCode} ${r.allOutput.trim().take(200)}")
            r.exitCode == 0
        }
    } catch (e: Throwable) { Log.w(TAG, "$why: adb – ${e.javaClass.simpleName}: ${e.message}"); false }

    /** Jak [rootShell], ale zwraca wyjście polecenia (null przy błędzie) – np. odczyt dostawcy chronionego podpisem. */
    fun rootOutput(ctx: Context, cmd: String, why: String): String? = try {
        val priv = java.io.File(ctx.filesDir, "adbkey"); val pub = java.io.File(ctx.filesDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) dadb.AdbKeyPair.generate(priv, pub)
        dadb.Dadb.create("127.0.0.1", ADB_PORT, dadb.AdbKeyPair.read(priv, pub)).use { d ->
            val r = d.shell(cmd)
            if (r.exitCode != 0) Log.w(TAG, "$why: adb → ${r.exitCode} ${r.allOutput.trim().take(200)}")
            r.output.takeIf { r.exitCode == 0 }
        }
    } catch (e: Throwable) { Log.w(TAG, "$why: adb – ${e.javaClass.simpleName}: ${e.message}"); null }

    private fun startViaAdb(ctx: Context, cmd: String, why: String) {
        try {
            val priv = java.io.File(ctx.filesDir, "adbkey"); val pub = java.io.File(ctx.filesDir, "adbkey.pub")
            if (!priv.exists() || !pub.exists()) dadb.AdbKeyPair.generate(priv, pub)
            val keys = dadb.AdbKeyPair.read(priv, pub)
            dadb.Dadb.create("127.0.0.1", ADB_PORT, keys).use { d ->
                val r = d.shell(cmd)
                Log.i(TAG, "start helpera ($why): adb 127.0.0.1:$ADB_PORT → ${r.exitCode} ${r.allOutput.trim().take(200)}")
            }
        } catch (e: Throwable) {
            Log.w(TAG, "start helpera ($why): adb 127.0.0.1:$ADB_PORT – ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** Tryb nocny systemu (motyw launchera i Google Maps); zapamiętany i ponawiany przy każdym połączeniu helpera. */
    fun night(mode: Int) {
        night = mode
        if (helper != null) sendNight(mode)
    }

    private fun sendNight(mode: Int) = oneway(MapHelper.T_NIGHT) { it.writeInt(mode) }

    /** Aplikacja („pakiet” albo „pakiet/klasa”) na wierzch wirtualnego ekranu – pełny ekran nad dockiem albo powrót do Map. */
    fun front(spec: String) { lastFrontAt = SystemClock.uptimeMillis(); oneway(MapHelper.T_FRONT) { it.writeString(spec) } }
    /** Ostatnie wysunięcie aplikacji na wierzch (przez chwilę zgłoszenia L_TOP mogą być nieaktualne). */
    @Volatile var lastFrontAt = 0L
        private set

    /** Fokus systemu na ekran launchera (żeby EventCenter nie wysyłał gałki do Map); najwyżej co 1 s. */
    fun focusMain() {
        val now = SystemClock.uptimeMillis()
        if (now - lastFocusMain < 1000L) return
        lastFocusMain = now
        oneway(MapHelper.T_FOCUS_MAIN) {}
    }
    private var lastFocusMain = 0L

    internal fun bind(v: MapSurfaceView?) { view = v }

    /** Surface wirtualnego ekranu (null = odpięty), rozmiar w px. Zwraca id ekranu albo -1. */
    fun surface(s: Surface?, w: Int, h: Int, dpi: Int): Int {
        val b = helper ?: return -1
        val d = Parcel.obtain(); val r = Parcel.obtain()
        return try {
            d.writeInterfaceToken(MapHelper.DESCRIPTOR)
            if (s != null) { d.writeInt(1); s.writeToParcel(d, 0) } else d.writeInt(0)
            d.writeInt(w); d.writeInt(h); d.writeInt(dpi)
            b.transact(MapHelper.T_SURFACE, d, r, 0)
            r.readInt().also { id -> if (id >= 0 && !started) { started = true; start(MAPS) } }
        } catch (e: Exception) { Log.w(TAG, "surface: $e"); -1 } finally { d.recycle(); r.recycle() }
    }

    fun start(pkg: String) = oneway(MapHelper.T_START) { it.writeString(pkg) }
    fun motion(ev: MotionEvent) = oneway(MapHelper.T_MOTION) { ev.writeToParcel(it, 0) }
    fun key(ev: KeyEvent) = oneway(MapHelper.T_KEY) { ev.writeToParcel(it, 0) }
    /** Aktualizacja launchera (Updater): plik APK do pomocnika, który robi `pm install -r`. */
    fun install(pfd: android.os.ParcelFileDescriptor) = oneway(MapHelper.T_INSTALL) { pfd.writeToParcel(it, 0) }

    /*
     * Zoom Map gałką: gest szczypania dwoma palcami na środku wirtualnego ekranu. Klawisze zoomu odpadają
     * (emulator 19.11.2026): wirtualny ekran nie ma fokusu klawiszy, więc klawisz czeka na okno z fokusem
     * i po 5 s system zgłasza „Mapy nie odpowiadają”. Szybki obrót – kroki sumowane w jeden gest.
     */
    private val zoomHandler = Handler(Looper.getMainLooper())
    private var zoomPending = 0
    private var zoomBusy = false

    /** Kroki > 0 przybliżają, < 0 oddalają (jeden ząbek ≈ 0,6 poziomu zoomu). */
    fun zoom(steps: Int) {
        zoomPending += steps
        if (!zoomBusy) nextZoom()
    }

    private fun nextZoom() {
        val v = view
        val s = zoomPending.coerceIn(-3, 3); zoomPending = 0
        val w = v?.vdW ?: 0; val h = v?.vdH ?: 0
        if (s == 0 || w <= 0 || h <= 0 || !connected.value) { zoomBusy = false; return }
        zoomBusy = true
        val ratio = Math.pow(ZOOM_STEP, kotlin.math.abs(s).toDouble()).toFloat()
        val big = minOf(w, h) * 0.42f
        val small = big / ratio
        val (r0, r1) = if (s > 0) small to big else big to small
        val cx = w / 2f; val cy = h / 2f
        val down = SystemClock.uptimeMillis()
        fun ev(at: Long, action: Int, r: Float, two: Boolean): MotionEvent {
            val n = if (two) 2 else 1
            val props = Array(n) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val coords = Array(n) { i -> MotionEvent.PointerCoords().apply {
                x = if (i == 0) cx - r else cx + r; y = cy; pressure = 1f; size = 1f } }
            return MotionEvent.obtain(down, at, action, n, props, coords, 0, 0, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        }
        val ptr1 = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        val seq = ArrayList<Pair<Int, Float>>()   // (akcja, promień); -1 = DOWN jednym palcem, -2 = UP jednym palcem
        seq += -1 to r0
        seq += (MotionEvent.ACTION_POINTER_DOWN or ptr1) to r0
        for (i in 1..ZOOM_FRAMES) seq += MotionEvent.ACTION_MOVE to (r0 + (r1 - r0) * i / ZOOM_FRAMES)
        seq += (MotionEvent.ACTION_POINTER_UP or ptr1) to r1
        seq += -2 to r1
        seq.forEachIndexed { i, (a, r) ->
            zoomHandler.postDelayed({
                val t = SystemClock.uptimeMillis()
                val e = when (a) {
                    -1 -> ev(t, MotionEvent.ACTION_DOWN, r, false)
                    -2 -> ev(t, MotionEvent.ACTION_UP, r, false)
                    else -> ev(t, a, r, true)
                }
                motion(e); e.recycle()
                if (i == seq.lastIndex) zoomHandler.postDelayed({ nextZoom() }, 60)
            }, i * 16L)
        }
    }
    private const val ZOOM_STEP = 1.5
    private const val ZOOM_FRAMES = 8

    private fun oneway(code: Int, write: (Parcel) -> Unit) {
        val b = helper ?: return
        val d = Parcel.obtain()
        try {
            d.writeInterfaceToken(MapHelper.DESCRIPTOR); write(d)
            b.transact(code, d, null, IBinder.FLAG_ONEWAY)
        } catch (e: Exception) { Log.w(TAG, "transakcja $code: $e") } finally { d.recycle() }
    }

    /** Komenda startu helpera (adb albo su). */
    fun startCommand(ctx: Context): String =
        "CLASSPATH=${ctx.applicationInfo.sourceDir} nohup app_process /system/bin ${MapHelper::class.java.name} >/dev/null 2>&1 &"
}

/** Wirtualny ekran z Mapami w Compose. Rozmiar = rozmiar widoku; zmiana szerokości – patrz MapSurfaceView. */
@Composable
fun EmbeddedMap(modifier: Modifier = Modifier, cover: androidx.compose.ui.graphics.Color) {
    // Zasłona w kolorze tła kafla do pierwszej klatki z Map, potem płynnie znika (bez mignięcia pustego ekranu).
    var ready by androidx.compose.runtime.remember { mutableStateOf(false) }
    val coverAlpha by androidx.compose.animation.core.animateFloatAsState(
        if (ready) 0f else 1f,
        androidx.compose.animation.core.tween(MapSurfaceView.FADE_MS, MapSurfaceView.FADE_DELAY_MS), label = "mapCover")
    // Zamrożona klatka na czas zmiany rozmiaru wirtualnego ekranu: Mapy przerysowują się wtedy
    // kawałkami (czarny pas, elementy w starym miejscu), więc widać ostatni dobry obraz, a nowy
    // odsłania się płynnie, gdy Mapy skończą. Pokazanie natychmiast, zdjęcie z przenikaniem.
    var frozen by androidx.compose.runtime.remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var frozenOn by androidx.compose.runtime.remember { mutableStateOf(false) }
    val frozenAlpha by androidx.compose.animation.core.animateFloatAsState(
        if (frozenOn) 1f else 0f, androidx.compose.animation.core.tween(if (frozenOn) 0 else MapSurfaceView.UNFREEZE_MS),
        label = "mapFreeze", finishedListener = { if (!frozenOn) frozen = null })
    androidx.compose.foundation.layout.Box(modifier) {
        AndroidView(factory = {
            MapSurfaceView(it).apply {
                onFirstFrame = { ready = true }
                onFreeze = { bmp -> if (bmp != null) { frozen = bmp.asImageBitmap(); frozenOn = true } else frozenOn = false }
            }
        }, Modifier.fillMaxSize(), onRelease = { it.release() })
        frozen?.let {
            // bitmapa w rozmiarze wirtualnego ekranu; Crop = to samo kadrowanie co coverMatrix w trakcie ruchu
            androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize().graphicsLayer { alpha = frozenAlpha },
                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
        if (coverAlpha > 0f) androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().graphicsLayer { alpha = coverAlpha }
            .background(cover))
    }
}

/**
 * TextureView, w który helper rysuje wirtualny ekran. Przy zmianie rozmiaru (animacja panelu) wirtualny
 * ekran NIE zmienia się w każdej klatce – Mapy robiłyby wtedy pełny relayout co 16 ms. W trakcie ruchu
 * ostatnia klatka jest skalowana z zachowaniem proporcji (wypełnia kafel, nadmiar przycięty), a po
 * RESIZE_DELAY_MS bez zmian ekran dostaje nowy rozmiar jeden raz.
 */
class MapSurfaceView(ctx: Context) : TextureView(ctx), TextureView.SurfaceTextureListener {
    private var surface: Surface? = null
    internal var vdW = 0
        private set
    internal var vdH = 0
        private set
    private val baseDpi = ctx.resources.displayMetrics.densityDpi
    private val dpi get() = (baseDpi * MapDisplay.dpiScale).toInt()
    private val applySize = Runnable { freezeAndResize() }
    /** Zamrożona klatka (bitmapa = pokaż, null = zdejmij). */
    var onFreeze: ((android.graphics.Bitmap?) -> Unit)? = null
    private var settleFrames = -1
    private val settleTimeout = Runnable { settle() }
    private var lastLog = 0L

    private var shown = false
    /** Pierwsza klatka z wirtualnego ekranu (EmbeddedMap zdejmuje wtedy zasłonę). */
    var onFirstFrame: (() -> Unit)? = null

    init {
        surfaceTextureListener = this
        MapDisplay.bind(this)
    }

    fun release() {
        removeCallbacks(applySize)
        removeCallbacks(settleTimeout)
        MapDisplay.bind(null)
        MapDisplay.surface(null, vdW, vdH, dpi)
        surface?.release(); surface = null
    }

    internal fun resend() { if (surface != null && width > 0) sendSize(width, height) }

    private fun sendSize(w: Int, h: Int) {
        val s = surface ?: return
        if (w <= 0 || h <= 0) return
        val t0 = SystemClock.uptimeMillis()
        surfaceTexture?.setDefaultBufferSize(w, h)
        val id = MapDisplay.surface(s, w, h, dpi)
        if (id >= 0) { vdW = w; vdH = h; MapDisplay.displayId = id }
        setTransform(null)
        if (!MapDisplay.liveResize || SystemClock.uptimeMillis() - lastLog > 1000) {
            lastLog = SystemClock.uptimeMillis()
            Log.i("E60MapDisplay", "ekran $id: ${w}x$h @$dpi dpi (${SystemClock.uptimeMillis() - t0} ms)")
        }
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        surface = Surface(st)
        sendSize(w, h)
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
        if (MapDisplay.liveResize) { sendSize(w, h); return }
        // Bufor zostaje w rozmiarze wirtualnego ekranu, widok go skaluje – wyrównujemy proporcje.
        if (vdW > 0) st.setDefaultBufferSize(vdW, vdH)
        setTransform(coverMatrix(w, h))
        removeCallbacks(applySize)
        postDelayed(applySize, RESIZE_DELAY_MS)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        MapDisplay.surface(null, vdW, vdH, dpi)
        surface?.release(); surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
        if (settleFrames >= 0 && ++settleFrames >= SETTLE_FRAMES) settle()
        if (shown) return
        shown = true
        onFirstFrame?.invoke()
    }

    /**
     * Koniec ruchu panelu: zamraża obraz (bitmapa bufora vdW×vdH, kadrowana jak w trakcie ruchu), zmienia
     * rozmiar wirtualnego ekranu raz i czeka, aż Mapy narysują SETTLE_FRAMES klatek (najdłużej SETTLE_MAX_MS),
     * potem zdejmuje zamrożenie z przenikaniem.
     */
    private fun freezeAndResize() {
        if (width <= 0 || height <= 0) return
        if (width == vdW && height == vdH) { setTransform(null); return }
        val bmp = if (vdW > 0) try { getBitmap(vdW, vdH) } catch (e: Exception) { null } else null
        if (bmp == null) { sendSize(width, height); return }
        onFreeze?.invoke(bmp)
        // zamrożona klatka musi być już na ekranie, zanim wirtualny ekran zmieni rozmiar (2 klatki)
        postOnAnimation {
            postOnAnimation {
                sendSize(width, height)
                settleFrames = 0
                removeCallbacks(settleTimeout)
                postDelayed(settleTimeout, SETTLE_MAX_MS)
            }
        }
    }

    private fun settle() {
        removeCallbacks(settleTimeout)
        if (settleFrames < 0) return
        settleFrames = -1
        onFreeze?.invoke(null)
    }

    /** Bufor vdW×vdH wypełnia widok w×h bez zniekształceń (skala wspólna, środek na środku). */
    private fun coverMatrix(w: Int, h: Int): Matrix? {
        if (vdW <= 0 || vdH <= 0 || (w == vdW && h == vdH)) return null
        val s = maxOf(w.toFloat() / vdW, h.toFloat() / vdH)
        return Matrix().apply { setScale(s * vdW / w, s * vdH / h, w / 2f, h / 2f) }
    }

    /** Dotyk: współrzędne widoku → piksele wirtualnego ekranu (odwrotność transformacji widoku). */
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (vdW <= 0) return false
        val m = Matrix()
        getTransform(m)
        val inv = Matrix().also { m.invert(it) }
        inv.postScale(vdW.toFloat() / width, vdH.toFloat() / height)
        val e = MotionEvent.obtain(ev)
        e.transform(inv)
        MapDisplay.motion(e)
        e.recycle()
        return true
    }

    companion object {
        const val RESIZE_DELAY_MS = 120L
        /** Ile klatek z Map po zmianie rozmiaru, zanim odsłonimy nowy obraz (relayout kończy się w kilku). */
        const val SETTLE_FRAMES = 6
        const val SETTLE_MAX_MS = 450L
        const val UNFREEZE_MS = 220
        /** Pierwsze klatki pustego ekranu / startu Map pomijamy, potem wejście mapy. */
        const val FADE_DELAY_MS = 250
        const val FADE_MS = 400
    }
}

/**
 * Punkt kontaktu dla helpera: MapHelper (uid shell/root) woła `call("hello")` i podaje swój Binder.
 * Wpuszczamy tylko root, system i shell – zwykła aplikacja nie podepnie się pod launcher.
 */
class MapDisplayProvider : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val uid = Binder.getCallingUid()
        if (uid != 0 && uid != 1000 && uid != 2000) throw SecurityException("uid $uid")
        // aktualizacja launchera – token / repo ustawiane tylko z adb (uid sprawdzony wyżej), Updater.kt
        if (method == "update_token") { pl.grabiec.e60launcher.Updater.setToken(context!!, arg); return Bundle() }
        if (method == "update_repo") { pl.grabiec.e60launcher.Updater.setRepo(context!!, arg); return Bundle() }
        if (method != "hello") return null
        extras?.getBinder("helper")?.let { MapDisplay.attach(context!!, it) }
        return Bundle().apply { putBinder("launcher", MapDisplay.token) }
    }

    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}

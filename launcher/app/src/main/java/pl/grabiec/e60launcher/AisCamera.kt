package pl.grabiec.e60launcher

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.szchoiceway.aiscamera.CameraUtils

/**
 * Kamera cofania radia KSW przez Qualcomm AIS (jak fabryczny ekran EventCenter, docs/09 sekcja 0) – launcher jest jedynym
 * właścicielem kamery, gdy EventCenter-E60 ustępuje (Settings.Global `e60_takeover_cam` = 1 + działający proces launchera).
 *
 * Wywołania biblioteki idą do osobnego procesu `:cam` ([CamService]) – awaria biblioteki KSW (abort przy martwej usłudze
 * kamer, radio 24.11.2026) zabija tylko ten proces, nie launcher. Tutaj zostaje stan i powierzchnia obrazu:
 *  - jedna SurfaceTexture na cały proces launchera, nigdy zwalniana; kafel kamery zostaje, dopóki zamykanie się nie
 *    skończy ([visible]);
 *  - zamknięcie 1,5 s po zejściu z R (szybkie R → N → R nie przeładowuje kamery);
 *  - limity: otwarcie 7 s, zamknięcie 4 s → proces `:cam` ubijany, kamera od nowa przy następnym R; dopiero 3 awarie
 *    w 3 min → [State.BROKEN] i [onBroken] (launcher oddaje kamerę EventCenter – obraz fabryczny).
 */
object AisCamera {
    private const val TAG = "E60Cam"
    private const val CLOSE_DELAY = 1500L
    const val W = 720; const val H = 480   // kadr z kamery analogowej (log zxw_ais_camera_cfg)

    enum class State { CLOSED, OPENING, OPEN, CLOSING, BROKEN }

    var state by mutableStateOf(State.CLOSED); private set
    /** Kafel kamery ma zostać na ekranie (otwieranie / obraz / zamykanie w toku). */
    val visible get() = state == State.OPENING || state == State.OPEN || state == State.CLOSING
    val available: Boolean by lazy { CameraUtils.available() }
    var onBroken: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var texture: SurfaceTexture? = null
    private var surface: Surface? = null
    private var wanted = false
    private var opSeq = 0
    private var app: Context? = null
    private var cam: Messenger? = null
    private var binding = false
    private var pendingOpen = false
    private val failures = ArrayList<Long>()

    /** Kontekst aplikacji (MainActivity.onCreate) – do łączenia z procesem kamery. */
    fun attach(ctx: Context) { app = ctx.applicationContext }

    /** SurfaceTexture dla kafla (wątek UI); tworzona raz, odłączona od GL – TextureView ją podłącza i odłącza. */
    fun texture(): SurfaceTexture = texture ?: SurfaceTexture(false).also {
        it.setDefaultBufferSize(W, H); texture = it; surface = Surface(it)
    }

    /** Czy kamera ma być otwarta (wątek UI): bieg R / podgląd na żądanie. */
    fun want(on: Boolean) {
        wanted = on
        main.removeCallbacks(closeLater)
        if (on) open() else if (state == State.OPEN || state == State.OPENING) main.postDelayed(closeLater, CLOSE_DELAY)
    }

    private val closeLater = Runnable { if (!wanted) close() }

    // --- proces :cam ---
    private val replies = Messenger(Handler(Looper.getMainLooper()) { m ->
        when (m.what) {
            CamService.OPENED -> onOpened(m.arg1)
            CamService.CLOSED -> onClosed()
        }
        true
    })

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, b: IBinder?) {
            binding = false
            cam = b?.let { Messenger(it) }
            runCatching { b?.linkToDeath({ main.post { camDied() } }, 0) }
            if (pendingOpen) { pendingOpen = false; sendOpen() }
        }
        override fun onServiceDisconnected(name: ComponentName?) { main.post { camDied() } }
    }

    private fun bind(): Boolean {
        if (cam != null || binding) return true
        val c = app ?: return false
        binding = c.bindService(Intent(c, CamService::class.java), conn, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
        if (!binding) Log.w(TAG, "AIS: nie mogę połączyć z procesem kamery")
        return binding
    }

    private fun send(what: Int, data: Bundle? = null): Boolean {
        val m = cam ?: return false
        return try { m.send(Message.obtain(null, what).apply { replyTo = replies; data?.let { setData(it) } }); true }
            catch (e: Exception) { Log.w(TAG, "AIS: wysyłanie do :cam: $e"); false }
    }

    private fun sendOpen() {
        val sf = surface ?: return
        if (!send(CamService.OPEN, Bundle().apply { putParcelable("s", sf) })) { pendingOpen = true; bind() }
    }

    // --- stan ---
    private fun open() {
        if (state != State.CLOSED || !available) return
        texture()
        state = State.OPENING
        val seq = ++opSeq
        main.postDelayed({ if (opSeq == seq && state == State.OPENING) fail("otwarcie > 7 s") }, 7000)
        if (cam != null) sendOpen() else { pendingOpen = true; if (!bind()) fail("brak procesu kamery") }
    }

    private fun onOpened(r: Int) {
        if (state != State.OPENING) return
        if (r != 0) { fail("openCamera → $r"); return }
        state = State.OPEN
        if (!wanted) main.postDelayed(closeLater, CLOSE_DELAY)
    }

    private fun close() {
        if (state != State.OPEN) return
        state = State.CLOSING
        val seq = ++opSeq
        main.postDelayed({ if (opSeq == seq && state == State.CLOSING) fail("zamknięcie > 4 s") }, 4000)
        if (!send(CamService.CLOSE)) onClosed()
    }

    private fun onClosed() {
        if (state != State.CLOSING) return
        state = State.CLOSED
        if (wanted) open()
    }

    /** Proces :cam zginął (abort biblioteki albo nasze ubicie) – kamera zamknięta; przy R otworzy się w nowym procesie. */
    private fun camDied() {
        if (cam == null && !binding) return
        cam = null; binding = false
        runCatching { app?.unbindService(conn) }
        Log.w(TAG, "AIS: proces kamery zakończony (stan $state)")
        if (state == State.OPENING || state == State.OPEN || state == State.CLOSING) {
            opSeq++
            state = State.CLOSED
            // usługa kamer (HAL) wstaje ~1 s po awarii – ponowne otwarcie z opóźnieniem
            if (wanted) main.postDelayed({ if (wanted) open() }, 1500)
        }
    }

    /** Kafel zniknął w trakcie (np. ekran wyłączony) – zamknij od razu, nie czekając 1,5 s. */
    fun viewGone() { main.post { wanted = false; main.removeCallbacks(closeLater); close() } }

    /** Awaria: ubij proces :cam (zawieszona biblioteka) i spróbuj od nowa; 3 awarie w 3 min → obraz fabryczny. */
    private fun fail(why: String) {
        val now = SystemClock.uptimeMillis()
        failures.removeAll { now - it > 180_000 }; failures += now
        Log.e(TAG, "AIS: $why – ubijam proces kamery (awaria ${failures.size}/3)")
        killCam()
        opSeq++
        if (failures.size >= 3) {
            Log.e(TAG, "AIS: kamera nie odpowiada – oddaję kamerę EventCenter (obraz fabryczny)")
            state = State.BROKEN
            onBroken?.invoke()
            return
        }
        state = State.CLOSED
        if (wanted) main.postDelayed({ if (wanted) open() }, 2000)
    }

    private fun killCam() {
        val c = app ?: return
        val am = c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        am.runningAppProcesses?.firstOrNull { it.processName == c.packageName + ":cam" }?.let {
            android.os.Process.killProcess(it.pid); Log.w(TAG, "AIS: proces :cam (pid ${it.pid}) ubity")
        }
        cam = null; binding = false
        runCatching { c.unbindService(conn) }
    }
}

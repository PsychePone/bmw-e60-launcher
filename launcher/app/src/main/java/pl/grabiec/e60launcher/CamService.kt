package pl.grabiec.e60launcher

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.szchoiceway.aiscamera.CameraUtils

/**
 * Kamera AIS w osobnym procesie `:cam` (manifest). Radio 24.11.2026: przy zawieszonym zamykaniu usługa kamer
 * (vendor.fibo.multicamera) dostaje od init SIGALRM i ginie, a wątek `ccam_operate_close_thread` z libais_camera
 * robi abort() całego procesu – launcher znikał i wracał. Teraz ginie tylko ten proces; launcher ([AisCamera])
 * zauważa śmierć Bindera i przy następnym R podnosi go od nowa.
 *
 * Protokół (Messenger): [OPEN] z powierzchnią w `data["s"]` (Surface z SurfaceTexture launchera – Parcelable,
 * bufor idzie między procesami) → odpowiedź [OPENED] (arg1 = wynik openCamera, arg2 = ms); [CLOSE] → [CLOSED] (arg2 = ms).
 */
class CamService : Service() {
    companion object {
        const val OPEN = 1; const val CLOSE = 2; const val OPENED = 11; const val CLOSED = 12
        private const val TAG = "E60Cam"
        private const val SURFACE = 1   // indeks powierzchni w libais_camera (jak EventCenter przy cofaniu)
    }

    private val ais by lazy { Handler(HandlerThread("ais").apply { start() }.looper) }

    private val messenger by lazy {
        Messenger(Handler(Looper.getMainLooper()) { m ->
            val reply = m.replyTo
            when (m.what) {
                OPEN -> {
                    @Suppress("DEPRECATION") val s = m.data?.getParcelable<Surface>("s")
                    ais.post {
                        val t0 = SystemClock.uptimeMillis()
                        val r = if (s == null) -2 else try { CameraUtils.setSurface(s, SURFACE); CameraUtils.openCamera(0) }
                            catch (e: Throwable) { Log.w(TAG, "AIS open: $e"); -1 }
                        val dt = (SystemClock.uptimeMillis() - t0).toInt()
                        Log.i(TAG, "AIS (proces :cam): openCamera(0) → $r w $dt ms")
                        runCatching { reply?.send(Message.obtain(null, OPENED, r, dt)) }
                    }
                }
                CLOSE -> ais.post {
                    val t0 = SystemClock.uptimeMillis()
                    try { CameraUtils.closeCamera(); CameraUtils.deleteSurface(SURFACE) } catch (e: Throwable) { Log.w(TAG, "AIS close: $e") }
                    val dt = (SystemClock.uptimeMillis() - t0).toInt()
                    Log.i(TAG, "AIS (proces :cam): kamera zamknięta w $dt ms")
                    runCatching { reply?.send(Message.obtain(null, CLOSED, 0, dt)) }
                }
            }
            true
        })
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder
}

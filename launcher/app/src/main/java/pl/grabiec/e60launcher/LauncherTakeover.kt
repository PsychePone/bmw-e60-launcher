package pl.grabiec.e60launcher

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.util.Log
import pl.grabiec.e60launcher.mapdisplay.MapDisplay

/**
 * Przejęcie fabrycznych ekranów KSW przez launcher (docs/09 sekcja 0, łatki tools/eventcenter: BTSuite-E60,
 * EventCenter-E60 v3 z pomocnikiem `pl.grabiec.e60.Takeover`):
 *  - `Settings.Global e60_takeover_cam = 1` – EventCenter przy R nie pokazuje swojego ekranu i nie otwiera kamery
 *    (obraz daje [AisCamera] w kaflu mapy),
 *  - `e60_takeover_bt = 1` – BTSuite nie pokazuje okna rozmowy (ekran rozmowy launchera, [Phone]).
 * Obie łatki ustępują tylko, gdy proces launchera działa – inaczej zachowanie fabryczne.
 * Flagi i zgoda na wysuwanie się nad inne aplikacje (SYSTEM_ALERT_WINDOW) – przez adb radia ([MapDisplay.rootShell]).
 */
object LauncherTakeover {
    private const val TAG = "E60Takeover"

    /** Radio KSW: Camera2 bez kamer, obraz tylko przez AIS. */
    fun aisCamera(ctx: Context): Boolean {
        val n = try { (ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager).cameraIdList.size } catch (e: Exception) { 0 }
        return n == 0 && AisCamera.available
    }

    /** Ustawia flagi (wątek w tle – adb). [cam] = kamera w launcherze przy R (Ustawienia › Kamera). */
    fun apply(ctx: Context, cam: Boolean, bt: Boolean = true) {
        val app = ctx.applicationContext
        Thread {
            MapDisplay.rootShell(app,
                "settings put global e60_takeover_cam ${if (cam) 1 else 0}; settings put global e60_takeover_bt ${if (bt) 1 else 0}; " +
                    "appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow; " +
                    "pm grant ${app.packageName} android.permission.WRITE_SECURE_SETTINGS; " +
                    "pm grant ${app.packageName} android.permission.RECORD_AUDIO",
                "przejęcie KSW: kamera=$cam, rozmowa=$bt")
        }.start()
    }

    /**
     * Gałka (EventCenter v4, `Takeover.knob`): `e60_takeover_knob = 1` – EventCenter nie wstrzykuje klawiszy gałki,
     * całą gałkę obsługuje launcher z K-CAN. Radio 24.11.2026: klawisze EventCenter trafiały raz do launchera, raz
     * do Map (fokus skakał między ekranami) – w Mapach obrót przeskakiwał o kilka pozycji. 1 tylko, gdy launcher jest
     * na wierzchu i K-CAN żyje; inaczej (Android Auto, aplikacje KSW, głuchy adapter) – klawisze jak fabrycznie.
     */
    private var knobFlag: Boolean? = null
    /** Przejęcie gałki włączone (EventCenter nie wysyła klawiszy gałki) – fokus może zostać w Mapach (klawiatura). */
    val knobActive get() = knobFlag == true
    fun knob(ctx: Context, on: Boolean) {
        if (knobFlag == on) return
        knobFlag = on
        val app = ctx.applicationContext
        try {
            android.provider.Settings.Global.putInt(app.contentResolver, "e60_takeover_knob", if (on) 1 else 0)
            Log.i(TAG, "gałka: ${if (on) "launcher (K-CAN)" else "EventCenter"}")
        } catch (e: SecurityException) {   // jeszcze bez WRITE_SECURE_SETTINGS (pierwszy start) – przez adb radia
            Thread { MapDisplay.rootShell(app, "settings put global e60_takeover_knob ${if (on) 1 else 0}", "gałka: przejęcie=$on") }.start()
        }
    }

    /** Launcher na wierzch (bieg R, połączenie) – nad Android Auto / aplikacją na pełnym ekranie. */
    fun toFront(ctx: Context, why: String, activity: android.app.Activity? = MainActivity.canOwner) {
        // istniejąca aktywność (na radiu ekran główny = HomeAlias) – jej zadanie na wierzch; start MainActivity
        // tworzył drugą kopię launchera obok HomeAlias (radio 24.11.2026)
        if (activity != null && !activity.isFinishing && !activity.isDestroyed) try {
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).moveTaskToFront(activity.taskId, 0)
            Log.i(TAG, "launcher na wierzch: $why")
            return
        } catch (e: Exception) { Log.w(TAG, "moveTaskToFront ($why): $e") }
        try {
            ctx.startActivity(Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            Log.i(TAG, "launcher na wierzch: $why")
        } catch (e: Exception) { Log.w(TAG, "launcher na wierzch ($why): $e") }
    }
}

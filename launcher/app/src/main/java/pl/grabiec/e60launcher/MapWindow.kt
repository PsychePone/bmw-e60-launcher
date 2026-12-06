package pl.grabiec.e60launcher

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.util.Log
import androidx.core.content.ContextCompat

/*
 * Google Maps w prawym kaflu (układ z mapą, 18.11.2026): okno freeform w prostokącie kafla.
 *
 * Zwykla aplikacja nie moze osadzic okna innej aplikacji (TaskView / ActivityView z Android
 * Automotive wymagaja uprawnien systemowych). Da sie natomiast otworzyc ja jako OKNO
 * (tryb freeform) przypiete do prostokata - tak robi np. launcher Glass Auto. Wymaga
 * jednorazowo (adb, bez roota):
 *   adb shell settings put global enable_freeform_support 1
 *   adb shell settings put global force_resizable_activities 1
 * i restartu.
 *
 * Test bez UI (tylko wersja debug):
 *   adb shell am broadcast -a pl.grabiec.e60launcher.SIM_EMBED --es pkg com.google.android.apps.maps \
 *       --ei l 650 --ei t 16 --ei r 1264 --ei b 384
 * Log: adb logcat -s E60Map
 */
object MapWindow {
    private const val TAG = "E60Map"
    const val MAPS = "com.google.android.apps.maps"

    /** Google Maps zainstalowane, a system pozwala na okna (freeform włączony przez adb, patrz wyżej). */
    fun available(ctx: Context): Boolean {
        val installed = ctx.packageManager.getLaunchIntentForPackage(MAPS) != null
        val freeform = android.provider.Settings.Global.getInt(ctx.contentResolver, "enable_freeform_support", 0) == 1 ||
            ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)
        return installed && freeform
    }

    /**
     * Prawy kafel w pikselach ekranu: x od połowy, y do 400/480 wysokości (nad dockiem). Gdy Mapy mają fokus,
     * system pokazuje pasek statusu i spycha okno o jego wysokość w dół (na dock) – dlatego okno zaczyna się
     * pod paskiem (`top`). Pasek na górze ekranu to osobna sprawa (KSW / ustawienia systemu, docs/09).
     */
    fun tileBounds(w: Int, h: Int, top: Int = 0, panel: Int = 640) = Rect(w * panel / 1280, top, w, h * 400 / 480)

    /** Wysokość paska statusu z zasobów systemu (0, gdy brak). */
    fun statusBarHeight(ctx: Context): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
    }
    /**
     * Zmiana rozmiaru otwartego okna `pkg` przez `am task resize` z uprawnieniami root (radio KSW ma root,
     * zwykła aplikacja nie może zmieniać cudzych okien). Wołać poza wątkiem głównym. false = brak roota albo okna.
     */
    fun resizeRoot(pkg: String, b: Rect): Boolean = try {
        val list = su("am stack list") ?: ""
        val task = Regex("""taskId=(\d+): $pkg/""").find(list)?.groupValues?.get(1)
        if (task == null) { Log.w(TAG, "resize: brak zadania $pkg"); false }
        else {
            val ok = su("am task resize $task ${b.left} ${b.top} ${b.right} ${b.bottom}") != null
            Log.i(TAG, "resize $pkg (zadanie $task) → $b: ${if (ok) "OK" else "nie"}"); ok
        }
    } catch (e: Exception) { Log.w(TAG, "resize: $e"); false }

    private fun su(cmd: String): String? {
        val p = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
        val out = p.inputStream.bufferedReader().readText()
        return if (p.waitFor() == 0) out else null
    }

    const val ACTION_SIM = "pl.grabiec.e60launcher.SIM_EMBED"
    private const val WINDOWING_MODE_FREEFORM = 5

    /**
     * Otwiera aplikację `pkg` w oknie o granicach `bounds` (px ekranu). Granice działają tylko przy nowym
     * zadaniu – zwykła aplikacja nie może zmienić rozmiaru otwartego okna innej aplikacji – więc przy zmianie
     * szerokości `recreate` otwiera Mapy na nowo (CLEAR_TASK). Prowadzenie trasy działa w tle i nie przepada.
     */
    fun open(ctx: Context, pkg: String, bounds: Rect, recreate: Boolean = false): Boolean {
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) { Log.w(TAG, "brak aplikacji $pkg"); return false }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (recreate) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val opts = ActivityOptions.makeBasic().setLaunchBounds(bounds)
        // Tryb okna jawnie (ukryte API) - bez tego system moze otworzyc aplikacje na pelnym ekranie.
        val forced = try {
            ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                .invoke(opts, WINDOWING_MODE_FREEFORM); true
        } catch (e: Exception) { Log.w(TAG, "setLaunchWindowingMode niedostepne: $e"); false }
        Log.i(TAG, "otwieram $pkg w $bounds (freeform wymuszony: $forced)")
        return try {
            ctx.startActivity(intent, opts.toBundle()); true
        } catch (e: Exception) { Log.w(TAG, "start: $e"); false }
    }

    const val ACTION_NOFOCUS = "pl.grabiec.e60launcher.SIM_NOFOCUS"

    /** Odbiornik testowy - tylko w wersji debug. `onNoFocus(true)` = okno launchera bez fokusu. */
    fun registerDebug(ctx: Context, onNoFocus: (Boolean) -> Unit = {}): BroadcastReceiver? {
        if (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return null
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == ACTION_NOFOCUS) { onNoFocus(i.getBooleanExtra("on", true)); return }
                val pkg = i.getStringExtra("pkg") ?: "com.google.android.apps.maps"
                open(ctx, pkg, Rect(i.getIntExtra("l", 650), i.getIntExtra("t", 16), i.getIntExtra("r", 1264), i.getIntExtra("b", 384)))
            }
        }
        val f = IntentFilter(ACTION_SIM).apply { addAction(ACTION_NOFOCUS) }
        ContextCompat.registerReceiver(ctx, r, f, ContextCompat.RECEIVER_EXPORTED)
        return r
    }
}

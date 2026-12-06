package pl.grabiec.e60;

import android.app.ActivityManager;
import android.content.Context;
import android.provider.Settings;
import android.util.Log;

import java.util.List;

/**
 * Dokładany do BTSuite i EventCenter KSW (łatki E60). Launcher E60 przejmuje ekran rozmowy / obraz kamery cofania,
 * gdy (1) w Settings.Global jest włączone przejęcie ("e60_takeover_bt" / "e60_takeover_cam" = 1 – ustawia launcher)
 * i (2) proces launchera pl.grabiec.e60launcher działa. Inaczej (albo przy jakimkolwiek błędzie) – zachowanie fabryczne.
 * Tylko publiczne API Androida (+ ActivityThread.currentApplication przez refleksję – aplikacje systemowe).
 */
public final class Takeover {
    private static final String TAG = "E60Takeover";
    private static final String LAUNCHER = "pl.grabiec.e60launcher";

    private Takeover() {}

    private static Context app() throws Exception {
        return (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
    }

    private static boolean active(String key) {
        try {
            Context c = app();
            if (c == null) return false;
            if (Settings.Global.getInt(c.getContentResolver(), key, 0) != 1) return false;
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> l = am == null ? null : am.getRunningAppProcesses();
            if (l != null) for (ActivityManager.RunningAppProcessInfo p : l) if (LAUNCHER.equals(p.processName)) return true;
            Log.i(TAG, key + ": launcher nie działa – fabrycznie");
            return false;
        } catch (Throwable t) {
            Log.w(TAG, key + ": " + t);
            return false;
        }
    }

    /** Kamera cofania: true = EventCenter nie pokazuje swojego ekranu i nie otwiera kamery. */
    public static boolean camera() {
        boolean a = active("e60_takeover_cam");
        if (a) Log.i(TAG, "kamera: przejmuje launcher E60");
        return a;
    }

    /**
     * EventCenter: słuchawka na kierownicy (przycisk MCU 17) poza rozmową – true = nie otwierać aplikacji BT KSW
     * (BTMainActivity); ekran Telefonu otwiera launcher (radio 24.11.2026: fabryczna aplikacja migała).
     */
    public static boolean phoneKey() {
        boolean a = active("e60_takeover_bt");
        if (a) Log.i(TAG, "słuchawka: aplikacja BT KSW pominięta – launcher E60");
        return a;
    }

    /**
     * EventCenter: gałka iDrive – true = nie wstrzykiwać klawiszy (launcher na wierzchu obsługuje gałkę z K-CAN;
     * "e60_takeover_knob" = 1 ustawia launcher tylko wtedy). Radio 24.11.2026: klawisze trafiały do Map i fokus skakał.
     */
    public static boolean knob() {
        return active("e60_takeover_knob");
    }

    /** BTSuite: zamiast BTFloatWndBase.showBTFloatWnd() – okno rozmowy KSW tylko bez launchera. */
    public static void showBtFloat(Object w) {
        if (w == null) return;
        if (active("e60_takeover_bt")) { Log.i(TAG, "okno rozmowy KSW pominięte – launcher E60"); return; }
        try {
            // metoda z publicznej klasy bazowej (wywołanie wirtualne trafia do implementacji okna)
            java.lang.reflect.Method m = Class.forName("com.szchoiceway.uicontroller.BTFloatWndBase", false,
                    w.getClass().getClassLoader()).getMethod("showBTFloatWnd");
            m.setAccessible(true);
            m.invoke(w);
        } catch (Throwable t) {
            Log.w(TAG, "showBTFloatWnd: " + t);
        }
    }
}

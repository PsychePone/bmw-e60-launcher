package pl.grabiec.e60launcher.mapdisplay;

import android.annotation.SuppressLint;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.util.Log;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/*
 * Helper „mapa w launcherze” (18.11.2026): osobny proces z uprawnieniami shell (uid 2000), uruchamiany
 * z APK launchera przez app_process. Tworzy wirtualny ekran (VirtualDisplay z flagą TRUSTED, do czego
 * zwykła aplikacja nie ma prawa), uruchamia na nim Google Maps, a obraz rysuje na Surface, który podaje
 * launcher (TextureView w prawym kaflu). Dotyk i klawisze launcher odsyła tutaj, a helper wstrzykuje je
 * na wirtualny ekran. Skutek: Mapy są zwykłym widokiem launchera – bez paska statusu, bez okien freeform,
 * z płynną zmianą szerokości.
 *
 * Wzorzec i ukryte wywołania wzięte ze scrcpy (Genymobile, Apache 2.0): FakeContext, Workarounds,
 * NewDisplayCapture, getContentProviderExternal.
 *
 * Start (emulator / radio przez adb):
 *   adb shell "CLASSPATH=$(pm path pl.grabiec.e60launcher | cut -d: -f2) nohup app_process /system/bin \
 *       pl.grabiec.e60launcher.mapdisplay.MapHelper >/dev/null 2>&1 &"
 * Log: adb logcat -s E60MapHelper E60MapDisplay
 *
 * Połączenie: helper woła ContentProvider launchera (MapDisplayProvider, metoda „hello”) i podaje mu swój
 * Binder. Gdy launcher padnie, helper zostaje (Mapy dalej prowadzą na wirtualnym ekranie) i czeka, aż
 * launcher wróci.
 */
@SuppressLint({"PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi"})
public final class MapHelper extends Binder {
    static final String TAG = "E60MapHelper";
    public static final String AUTHORITY = "pl.grabiec.e60launcher.mapdisplay";
    public static final String DESCRIPTOR = "pl.grabiec.e60launcher.MapHelper";
    /** Surface (albo brak), szer., wys., dpi → id ekranu. */
    public static final int T_SURFACE = 1;
    /** MotionEvent we współrzędnych wirtualnego ekranu (oneway). */
    public static final int T_MOTION = 2;
    /** KeyEvent (oneway). */
    public static final int T_KEY = 3;
    /** pakiet → uruchamia aplikację na wirtualnym ekranie. */
    public static final int T_START = 4;
    /** tryb nocny systemu: 0 jasny, 1 ciemny, 2 automatyczny (oneway) – motyw launchera i Google Maps. */
    public static final int T_NIGHT = 5;
    /** „pakiet” albo „pakiet/klasa” → na wierzch wirtualnego ekranu (start, jeśli nie działa; oneway). */
    public static final int T_FRONT = 6;
    /** Fokus systemu z powrotem na ekran główny (launcher), oneway. */
    public static final int T_FOCUS_MAIN = 7;
    /** Helper → launcher (Binder launchera): pakiet na wierzchu wirtualnego ekranu zmienił się (writeString). */
    public static final int L_TOP = 1;
    /** Launcher → helper: instalacja nowej wersji launchera (ParcelFileDescriptor z plikiem APK). */
    public static final int T_INSTALL = 8;
    /** Helper → launcher: instalacja się nie udała (writeString – komunikat pm). */
    public static final int L_INSTALL_FAIL = 2;
    /** Helper → launcher: pakiet na wierzchu ekranu głównego (0) zmienił się (writeString) – launcher decyduje, czy
     *  przenieść go nad dock (aplikacja otwarta przez inną aplikację / powiadomienie / ZLink). */
    public static final int L_TOP_MAIN = 3;
    /** Stuknięcie przenoszące fokus: lewy dolny róg ekranu radia (dock, bez przycisków), px ekranu 1280×480. */
    public static final float FOCUS_TAP_Y = 478f;

    // DisplayManager.VIRTUAL_DISPLAY_FLAG_* (część ukryta)
    private static final int FLAG_PUBLIC = 1, FLAG_PRESENTATION = 1 << 1, FLAG_OWN_CONTENT_ONLY = 1 << 3,
            FLAG_SUPPORTS_TOUCH = 1 << 6, FLAG_TRUSTED = 1 << 10, FLAG_OWN_DISPLAY_GROUP = 1 << 11,
            FLAG_ALWAYS_UNLOCKED = 1 << 12, FLAG_TOUCH_FEEDBACK_DISABLED = 1 << 13, FLAG_OWN_FOCUS = 1 << 14,
            FLAG_DEVICE_DISPLAY_GROUP = 1 << 15;

    private static Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final IBinder token = new Binder();
    private VirtualDisplay vd;
    private int w, h, dpi;
    private boolean hasSurface;
    private IBinder launcher;
    /** Ostatnio uruchomiony pakiet – przy ponownym podpięciu Surface helper sprawdza, czy dalej jest na ekranie. */
    private volatile String lastPkg;
    private Object inputManager;
    private Method inject, setDisplayId;

    public static void main(String[] args) {
        Looper.prepareMainLooper();
        ctx = new ShellContext(systemContext());
        Log.i(TAG, "start, uid " + Process.myUid() + ", API " + Build.VERSION.SDK_INT);
        MapHelper helper = new MapHelper();
        helper.main.post(helper::connect);
        Looper.loop();
    }

    // ---------- połączenie z launcherem ----------

    private void connect() {
        try {
            Bundle in = new Bundle();
            in.putBinder("helper", this);
            Bundle out = callLauncher("hello", in);
            IBinder l = out == null ? null : out.getBinder("launcher");
            if (l == null) throw new IllegalStateException("brak odpowiedzi");
            launcher = l;
            l.linkToDeath(() -> main.post(this::launcherDied), 0);
            Log.i(TAG, "połączony z launcherem");
            lastTop = null;
            startTopWatch();
        } catch (Throwable t) {
            Log.w(TAG, "launcher niedostępny (" + t + "), ponawiam za 2 s");
            main.postDelayed(this::connect, 2000);
        }
    }

    private void launcherDied() {
        Log.i(TAG, "launcher zniknął – Mapy zostają na wirtualnym ekranie, czekam");
        launcher = null;
        if (vd != null) vd.setSurface(null);
        hasSurface = false;
        main.postDelayed(this::connect, 1000);
    }

    // ---------- co jest na wierzchu wirtualnego ekranu ----------

    private volatile String lastTop, lastTopMain;
    /** Od kiedy wirtualny ekran jest pusty (0 = nie jest) i kiedy ostatnio sami podnieśliśmy aplikację. */
    private long emptySince, lastAutoRestart;
    private static final long EMPTY_MS = 5_000, RESTART_MIN_MS = 20_000;
    /** Tryb nocny z launchera (0 nie, 1 tak, 2 auto; -1 = jeszcze nie przyszedł) i licznik sprawdzeń co 10 s. */
    private volatile int wantedNight = -1;
    private int nightTick;

    /**
     * Pilnuje trybu nocnego systemu (docs/09: „sprawdzić, czy KSW go nie nadpisuje po starcie”): co 10 s porównuje
     * z UiModeManager i przywraca wybór z launchera. Bez nowych procesów, dopóki tryb się zgadza.
     */
    private void checkNight() {
        int want = wantedNight;
        if (want < 0 || ++nightTick < 10) return;
        nightTick = 0;
        try {
            android.app.UiModeManager um = (android.app.UiModeManager) ctx.getSystemService(Context.UI_MODE_SERVICE);
            int cur = um.getNightMode();
            int expect = want == 1 ? android.app.UiModeManager.MODE_NIGHT_YES
                    : want == 2 ? android.app.UiModeManager.MODE_NIGHT_AUTO : android.app.UiModeManager.MODE_NIGHT_NO;
            if (cur == expect) return;
            String arg = want == 1 ? "yes" : want == 2 ? "auto" : "no";
            String out = exec("cmd uimode night " + arg);
            Log.w(TAG, "tryb nocny zmieniony z zewnątrz (" + cur + ") – przywracam " + arg + ": " + (out == null ? "błąd" : out.trim()));
        } catch (Throwable t) {
            Log.w(TAG, "sprawdzenie trybu nocnego: " + t);
        }
    }
    private Thread topWatch;

    /**
     * 19.11.2026 na radiu: aplikacja uruchomiona przez inną aplikację (logowanie Google z YT Music, Chrome) lądowała
     * w kaflu mapy, a launcher o tym nie wiedział. Co 1 s pakiet z wierzchu wirtualnego ekranu; zmiana → launcher
     * (L_TOP), który przełącza na pełny ekran tej aplikacji albo wraca do Map. Bez nowych procesów (bez `am`).
     */
    private synchronized void startTopWatch() {
        if (topWatch != null) return;
        topWatch = new Thread(() -> {
            Method all = null;
            Object atm = null;
            while (true) {
                try {
                    Thread.sleep(1000);
                    checkNight();
                    if (vd == null || launcher == null) continue;
                    if (all == null) {
                        atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
                        all = atm.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class);
                    }
                    java.util.List<?> tasks = (java.util.List<?>) all.invoke(atm, vd.getDisplay().getDisplayId());
                    String top = null;
                    if (tasks != null) for (Object t : tasks) {
                        Field vis = t.getClass().getField("visible");
                        if (!vis.getBoolean(t)) continue;
                        Object cn = t.getClass().getField("topActivity").get(t);
                        if (cn instanceof android.content.ComponentName) { top = ((android.content.ComponentName) cn).getPackageName(); break; }
                    }
                    // ekran główny: inna aplikacja na wierzchu (nie launcher) → launcher (L_TOP_MAIN) może ją przenieść nad dock
                    String topMain = null;
                    java.util.List<?> mainTasks = (java.util.List<?>) all.invoke(atm, 0);
                    if (mainTasks != null) for (Object t : mainTasks) {
                        if (!t.getClass().getField("visible").getBoolean(t)) continue;
                        Object cn = t.getClass().getField("topActivity").get(t);
                        if (cn instanceof android.content.ComponentName) { topMain = ((android.content.ComponentName) cn).getPackageName(); break; }
                    }
                    if (topMain != null && !topMain.equals(lastTopMain)) {
                        lastTopMain = topMain;
                        IBinder l = launcher;
                        if (l != null) {
                            Parcel p = Parcel.obtain();
                            try { p.writeString(topMain); l.transact(L_TOP_MAIN, p, null, IBinder.FLAG_ONEWAY); } finally { p.recycle(); }
                        }
                    }
                    // Mapy padły (helper żyje, a na naszym ekranie nic nie ma) – po EMPTY_MS pustego ekranu start od
                    // nowa, najwyżej raz na RESTART_MIN_MS (docs/09: wcześniej tylko przy połączeniu launchera).
                    long nowMs = android.os.SystemClock.uptimeMillis();
                    if (top != null || !hasSurface || lastPkg == null) emptySince = 0;
                    else if (emptySince == 0) emptySince = nowMs;
                    else if (nowMs - emptySince >= EMPTY_MS && nowMs - lastAutoRestart >= RESTART_MIN_MS) {
                        lastAutoRestart = nowMs; emptySince = 0;
                        String p = lastPkg;
                        Log.w(TAG, "pusty ekran " + vd.getDisplay().getDisplayId() + " od " + EMPTY_MS / 1000 + " s – " + p + " od nowa");
                        new Thread(() -> start(p, false)).start();
                    }
                    if (top != null && !top.equals(lastTop)) {
                        lastTop = top;
                        IBinder l = launcher;
                        if (l != null) {
                            Parcel p = Parcel.obtain();
                            try { p.writeString(top); l.transact(L_TOP, p, null, IBinder.FLAG_ONEWAY); } finally { p.recycle(); }
                        }
                        Log.i(TAG, "na wierzchu ekranu " + vd.getDisplay().getDisplayId() + ": " + top);
                    }
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable t) {
                    Log.w(TAG, "odczyt zadania na wierzchu: " + t + " – wyłączam");
                    return;
                }
            }
        }, "top-watch");
        topWatch.setDaemon(true);
        topWatch.start();
    }

    /** ContentProvider.call w launcherze, z procesu bez aplikacji (jak scrcpy: getContentProviderExternal). */
    private Bundle callLauncher(String method, Bundle extras) throws Exception {
        Object am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Method get = am.getClass().getMethod("getContentProviderExternal", String.class, int.class, IBinder.class, String.class);
        Object holder = get.invoke(am, AUTHORITY, 0, token, "e60map");
        if (holder == null) throw new IllegalStateException("brak providera " + AUTHORITY);
        Field pf = holder.getClass().getDeclaredField("provider");
        pf.setAccessible(true);
        Object provider = pf.get(holder);
        try {
            Method call = provider.getClass().getMethod("call", AttributionSource.class, String.class, String.class, String.class, Bundle.class);
            return (Bundle) call.invoke(provider, ctx.getAttributionSource(), AUTHORITY, method, null, extras);
        } finally {
            try {
                am.getClass().getMethod("removeContentProviderExternalAsUser", String.class, IBinder.class, int.class)
                        .invoke(am, AUTHORITY, token, 0);
            } catch (Throwable ignored) { }
        }
    }

    // ---------- Binder dla launchera ----------

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
        try {
            data.enforceInterface(DESCRIPTOR);
            switch (code) {
                case T_SURFACE: {
                    Surface s = data.readInt() != 0 ? Surface.CREATOR.createFromParcel(data) : null;
                    int nw = data.readInt(), nh = data.readInt(), nd = data.readInt();
                    int id = runOnMain(() -> setSurface(s, nw, nh, nd));
                    if (reply != null) reply.writeInt(id);
                    return true;
                }
                case T_MOTION: {
                    MotionEvent ev = MotionEvent.CREATOR.createFromParcel(data);
                    injectEvent(ev);
                    ev.recycle();
                    return true;
                }
                case T_KEY: {
                    injectEvent(KeyEvent.CREATOR.createFromParcel(data));
                    return true;
                }
                case T_START: {
                    String pkg = data.readString();
                    lastPkg = pkg;
                    new Thread(() -> start(pkg, false)).start();
                    return true;
                }
                case T_FRONT: {
                    String spec = data.readString();
                    lastPkg = spec;
                    new Thread(() -> start(spec, true)).start();
                    return true;
                }
                case T_FOCUS_MAIN: {
                    focusMain();
                    return true;
                }
                case T_INSTALL: {
                    android.os.ParcelFileDescriptor pfd = android.os.ParcelFileDescriptor.CREATOR.createFromParcel(data);
                    new Thread(() -> installUpdate(pfd), "install").start();
                    return true;
                }
                case T_NIGHT: {
                    int mode = data.readInt();
                    wantedNight = mode;
                    String arg = mode == 1 ? "yes" : mode == 2 ? "auto" : "no";
                    new Thread(() -> {
                        String out = exec("cmd uimode night " + arg);
                        Log.i(TAG, "tryb nocny " + arg + ": " + (out == null ? "błąd" : out.trim()));
                    }).start();
                    return true;
                }
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        } catch (Throwable t) {
            Log.e(TAG, "transakcja " + code, t);
            return false;
        }
    }

    private interface IntCall { int run() throws Exception; }

    private int runOnMain(IntCall c) throws Exception {
        if (Looper.myLooper() == main.getLooper()) return c.run();
        final int[] r = {-1};
        final Exception[] err = {null};
        final Object lock = new Object();
        final boolean[] done = {false};
        main.post(() -> {
            try { r[0] = c.run(); } catch (Exception e) { err[0] = e; }
            synchronized (lock) { done[0] = true; lock.notifyAll(); }
        });
        synchronized (lock) { while (!done[0]) lock.wait(); }
        if (err[0] != null) throw err[0];
        return r[0];
    }

    // ---------- wirtualny ekran ----------

    private int setSurface(Surface s, int nw, int nh, int nd) throws Exception {
        long t0 = System.nanoTime();
        if (vd == null) {
            if (s == null) return -1;
            int flags = FLAG_PUBLIC | FLAG_PRESENTATION | FLAG_OWN_CONTENT_ONLY | FLAG_SUPPORTS_TOUCH
                    | FLAG_TRUSTED | FLAG_OWN_DISPLAY_GROUP | FLAG_ALWAYS_UNLOCKED | FLAG_TOUCH_FEEDBACK_DISABLED;
            // 19.11.2026 na radiu: z FLAG_OWN_FOCUS wirtualny ekran trzymał fokus systemu (FocusedDisplayId = nasz ekran),
            // okno launchera na ekranie 0 było „NOT_FOCUSABLE” dla wejścia i EventCenter wysyłał gałkę (Tab / strzałki)
            // do Google Maps – gałka sterowała naraz launcherem i Mapami. Bez własnego fokusu.
            if (Build.VERSION.SDK_INT >= 34) flags |= FLAG_DEVICE_DISPLAY_GROUP;
            Constructor<DisplayManager> c = DisplayManager.class.getDeclaredConstructor(Context.class);
            c.setAccessible(true);
            vd = c.newInstance(ctx).createVirtualDisplay("e60map", nw, nh, nd, s, flags);
            w = nw; h = nh; dpi = nd;
            hasSurface = true;
            int id = vd.getDisplay().getDisplayId();
            imeLocal(id);
            Log.i(TAG, "ekran " + id + " " + nw + "x" + nh + " @" + nd + " dpi");
            return id;
        }
        boolean reattach = s != null && !hasSurface;
        vd.setSurface(s);
        hasSurface = s != null;
        if (reattach && lastPkg != null) { String p = lastPkg; new Thread(() -> start(p, false)).start(); }
        if (s != null && (nw != w || nh != h || nd != dpi)) {
            vd.resize(nw, nh, nd);
            w = nw; h = nh; dpi = nd;
            Log.i(TAG, "zmiana rozmiaru " + nw + "x" + nh + " @" + nd + " w " + (System.nanoTime() - t0) / 1000 + " µs");
        }
        return vd.getDisplay().getDisplayId();
    }

    /**
     * 19.11.2026 na radiu: po dotknięciu mapy (wstrzyknięty dotyk na naszym ekranie) fokus systemu przechodzi na
     * wirtualny ekran i EventCenter wysyła gałkę jako klawisze do Google Maps. Launcher woła to przy ruchu gałką:
     * zadanie z wierzchu ekranu 0 dostaje fokus z powrotem.
     */
    private void focusMain() {
        // Otwarta klawiatura (na dole ekranu 0, imeLocal) – stuknięcie w róg docka trafiłoby w nią i zabrało fokus Mapom.
        if (imeShown()) { Log.i(TAG, "fokus na ekran 0 pominięty – otwarta klawiatura"); return; }
        // focusTopTask(0) na radiu nic nie zmieniał (FocusedDisplayId zostawał na wirtualnym) – fokus ekranu przenosi
        // dopiero dotyk: stuknięcie w pusty róg docka na ekranie 0 (launcher ignoruje dotyk w tym rogu, MainActivity).
        try {
            if (inject == null) {
                inputManager = ctx.getSystemService(Context.INPUT_SERVICE);
                inject = inputManager.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
                setDisplayId = InputEvent.class.getMethod("setDisplayId", int.class);
            }
            long t = android.os.SystemClock.uptimeMillis();
            for (int action : new int[] { android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP }) {
                android.view.MotionEvent ev = android.view.MotionEvent.obtain(t, t, action, 1f, FOCUS_TAP_Y, 0);
                ev.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                setDisplayId.invoke(ev, 0);
                inject.invoke(inputManager, ev, 0);
                ev.recycle();
            }
        } catch (Throwable t) {
            Log.w(TAG, "fokus na ekran 0: " + t);
        }
    }

    /** Czy klawiatura ekranowa jest pokazana (helper ma uid shell / root, więc może czytać dumpsys). */
    private static boolean imeShown() {
        try {
            java.lang.Process p = Runtime.getRuntime().exec(new String[] { "dumpsys", "input_method" });
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
                String l;
                while ((l = r.readLine()) != null) if (l.contains("mInputShown=true")) { p.destroy(); return true; }
            }
        } catch (Throwable t) {
            Log.w(TAG, "stan klawiatury: " + t);
        }
        return false;
    }

    /**
     * Klawiatura ekranowa Map na całej szerokości radia (ekran 0, na dole), nie w kaflu mapy.
     * Piotr 25.11.2026: klawiatura w kaflu (DISPLAY_IME_POLICY_LOCAL) znikała po pierwszym kliknięciu – dotyk szedł przez
     * okno launchera na ekranie 0, fokus wracał do launchera i system chował klawiaturę. Klawiatura na ekranie 0 to
     * osobne okno bez fokusu: dotyk trafia prosto do niej, a tekst dalej do Map (DISPLAY_IME_POLICY_FALLBACK_DISPLAY).
     */
    private void imeLocal(int id) {
        try {
            IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "window");
            Object wm = Class.forName("android.view.IWindowManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            wm.getClass().getMethod("setDisplayImePolicy", int.class, int.class).invoke(wm, id, 1 /* DISPLAY_IME_POLICY_FALLBACK_DISPLAY */);
        } catch (Throwable t) {
            Log.w(TAG, "polityka IME: " + t);
        }
    }

    /**
     * Pilnuje, żeby `pkg` był na wirtualnym ekranie, bez restartu, jeśli już działa (trasa zostaje):
     * - zadanie na naszym ekranie → nic,
     * - pełnoekranowe zadanie na innym ekranie (system potrafi je przenieść, np. gdy ekran był bez
     *   Surface) → `am display move-stack` z powrotem,
     * - okno w innym trybie (freeform z prototypu MapWindow) → usunięte, start od nowa,
     * - brak zadania → start.
     * Wołane przy każdym połączeniu launchera i ponownym podpięciu Surface. Wątek w tle.
     * `spec` = pakiet albo „pakiet/klasa”; `front` = wysuń na wierzch, jeśli już działa (jak klik w ikonę
     * w launcherze: intencja MAIN/LAUNCHER z NEW_TASK | RESET_TASK_IF_NEEDED nie restartuje zadania).
     */
    private synchronized void start(String spec, boolean front) {
        if (vd == null) return;
        String pkg = spec.contains("/") ? spec.substring(0, spec.indexOf('/')) : spec;
        int id = vd.getDisplay().getDisplayId();
        String list = exec("am stack list");
        boolean onOurs = false, removed = false;
        if (list != null) {
            String root = null, display = null, mode = null;
            for (String l : list.split("\n")) {
                java.util.regex.Matcher rt = java.util.regex.Pattern.compile("^RootTask id=(\\d+) .*displayId=(\\d+)").matcher(l);
                if (rt.find()) { root = rt.group(1); display = rt.group(2); mode = null; continue; }
                java.util.regex.Matcher wm = java.util.regex.Pattern.compile("mWindowingMode=(\\w+)").matcher(l);
                if (l.startsWith(" configuration=") && wm.find()) { mode = wm.group(1); continue; }
                if (root == null || !l.contains(": " + pkg + "/")) continue;
                if (String.valueOf(id).equals(display)) { onOurs = true; continue; }
                if ("fullscreen".equals(mode)) {
                    String out = exec("am display move-stack " + root + " " + id);
                    Log.i(TAG, "zadanie " + root + " z ekranu " + display + " przeniesione na " + id + (out == null ? " – błąd" : ""));
                    if (out != null) onOurs = true;
                } else {
                    exec("am stack remove " + root);
                    removed = true;
                    Log.i(TAG, "usunięte zadanie " + root + " (tryb " + mode + ", ekran " + display + ")");
                }
            }
        }
        if (onOurs && !front) { Log.i(TAG, pkg + " na ekranie " + id + " – bez restartu"); return; }
        String c;
        if (spec.contains("/")) c = spec;
        else {
            String comp = exec("cmd package resolve-activity --brief -c android.intent.category.LAUNCHER " + pkg);
            String[] lines = comp == null ? new String[0] : comp.trim().split("\n");
            c = lines.length == 0 ? "" : lines[lines.length - 1].trim();
        }
        if (!c.contains("/")) { Log.w(TAG, "brak aktywności startowej " + pkg); return; }
        if (onOurs) {
            String out = exec("am start --display " + id
                    + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n " + c);
            Log.i(TAG, c + " na wierzch ekranu " + id + ": " + (out == null ? "błąd" : out.trim()));
            return;
        }
        // --windowingMode 1: pełny ekran wirtualnego ekranu (przy włączonym freeform domyślnie byłoby okno).
        String out = exec("am start --display " + id + " --windowingMode 1 -n " + c);
        Log.i(TAG, "start " + c + " na ekranie " + id + (removed ? " (po usunięciu starego)" : "") + ": " + (out == null ? "błąd" : out.trim()));
    }

    /**
     * Aktualizacja launchera (Updater.kt): APK z deskryptora do /data/local/tmp, `pm install -r`, potem launcher
     * od nowa (instalacja zabija jego proces). Helper działa dalej ze starym kodem – połączy się z nowym launcherem.
     */
    private void installUpdate(android.os.ParcelFileDescriptor pfd) {
        String tmp = "/data/local/tmp/e60-update.apk";
        try (java.io.InputStream in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd);
             java.io.OutputStream out = new java.io.FileOutputStream(tmp)) {
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Exception e) {
            reportInstallFail("kopia APK: " + e);
            return;
        }
        exec("chmod 644 " + tmp);
        String res = execAll("pm install -r " + tmp);
        Log.i(TAG, "pm install: " + res.trim());
        exec("rm -f " + tmp);
        if (res.contains("Success")) {
            exec("am start -n pl.grabiec.e60launcher/.MainActivity");
        } else {
            reportInstallFail(res.trim());
        }
    }

    private void reportInstallFail(String msg) {
        Log.w(TAG, "instalacja: " + msg);
        IBinder l = launcher;
        if (l == null) return;
        Parcel p = Parcel.obtain();
        try { p.writeString(msg); l.transact(L_INSTALL_FAIL, p, null, IBinder.FLAG_ONEWAY); } catch (Exception ignored) {
        } finally { p.recycle(); }
    }

    /** Jak exec, ale zwraca też wyjście błędów i nie gubi komunikatu przy kodzie ≠ 0. */
    private static String execAll(String cmd) {
        try {
            java.lang.Process p = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String l;
                while ((l = r.readLine()) != null) sb.append(l).append('\n');
            }
            p.waitFor();
            return sb.toString();
        } catch (Exception e) {
            return e.toString();
        }
    }

    private static String exec(String cmd) {
        try {
            java.lang.Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String l;
                while ((l = r.readLine()) != null) sb.append(l).append('\n');
            }
            return p.waitFor() == 0 ? sb.toString() : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- wejście ----------

    private void injectEvent(InputEvent ev) throws Exception {
        if (vd == null) return;
        if (inject == null) {
            inputManager = ctx.getSystemService(Context.INPUT_SERVICE);
            inject = inputManager.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
            setDisplayId = InputEvent.class.getMethod("setDisplayId", int.class);
        }
        setDisplayId.invoke(ev, vd.getDisplay().getDisplayId());
        inject.invoke(inputManager, ev, 0 /* INJECT_INPUT_EVENT_MODE_ASYNC */);
    }

    // ---------- kontekst systemowy w procesie bez aplikacji (scrcpy: Workarounds / FakeContext) ----------

    private static Context systemContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Constructor<?> c = at.getDeclaredConstructor();
            c.setAccessible(true);
            Object thread = c.newInstance();
            Field cur = at.getDeclaredField("sCurrentActivityThread");
            cur.setAccessible(true);
            cur.set(null, thread);
            Field sys = at.getDeclaredField("mSystemThread");
            sys.setAccessible(true);
            sys.setBoolean(thread, true);
            try {
                Class<?> cc = Class.forName("android.app.ConfigurationController");
                Constructor<?> ccc = cc.getDeclaredConstructor(Class.forName("android.app.ActivityThreadInternal"));
                ccc.setAccessible(true);
                Field f = at.getDeclaredField("mConfigurationController");
                f.setAccessible(true);
                f.set(thread, ccc.newInstance(thread));
            } catch (Throwable ignored) { }
            Method m = at.getDeclaredMethod("getSystemContext");
            return (Context) m.invoke(thread);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** Kontekst podpisany jako pakiet com.android.shell (uid 2000) – tego wymaga DisplayManager przy tworzeniu ekranu. */
    private static final class ShellContext extends ContextWrapper {
        ShellContext(Context base) { super(base); }

        @Override public String getPackageName() { return "com.android.shell"; }
        @Override public String getOpPackageName() { return "com.android.shell"; }
        @Override public Context getApplicationContext() { return this; }

        @Override
        public AttributionSource getAttributionSource() {
            return new AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build();
        }
    }
}

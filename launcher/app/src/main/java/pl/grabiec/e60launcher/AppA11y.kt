package pl.grabiec.e60launcher

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import pl.grabiec.e60launcher.mapdisplay.MapDisplay

/**
 * Gałka iDrive w obcej aplikacji na wirtualnym ekranie (docs/09 8r, 20.11.2026). Google Maps dla aut
 * (Android Automotive) działają na radiu, ale fokus pokrętła daje w AAOS systemowa usługa RotaryService, której
 * zwykły Android nie ma – wszystkie widoki Map mają `focusable=false`, klawisze nic nie robią. Przyciski mają za to
 * opisy dostępności i są klikalne, więc launcher robi to sam: usługa ułatwień dostępu czyta klikalne elementy
 * okna na ekranie Map, launcher rysuje nad kaflem własne podświetlenie (jak w Knob.kt), klik gałki = ACTION_CLICK.
 *
 * Włączenie (raz, adb / helper): `settings put secure enabled_accessibility_services
 * pl.grabiec.e60launcher/pl.grabiec.e60launcher.AppA11y` i `settings put secure accessibility_enabled 1`.
 */
class AppA11y : AccessibilityService() {
    override fun onServiceConnected() {
        instance = this
        Log.i(TAG, "usługa dostępności podłączona, flagi 0x${Integer.toHexString(serviceInfo?.flags ?: 0)}")
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    /**
     * Fokus Map jak systemowa usługa pokrętła AAOS (RotaryService): bez klawiszy, przez ułatwienia dostępu – następny
     * element `focusSearch` od elementu z fokusem wejścia, `ACTION_FOCUS`. Mapy rysują własne podświetlenie i same
     * przewijają listę do elementu z fokusem. Fokus systemu zostaje w launcherze, więc klawisze EventCenter do Map nie trafiają.
     * `direction` = View.FOCUS_FORWARD / BACKWARD / UP / DOWN / LEFT / RIGHT.
     */
    fun moveFocus(displayId: Int, direction: Int): Boolean {
        val root = appRoot(displayId) ?: return false
        val cur = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        var next = if (cur != null) cur.focusSearch(direction) else firstFocusable(root)
        // FocusParkingView – niewidoczny „parking” fokusu car-ui (RotaryService też go pomija): szukamy dalej od niego
        var guard = 0
        while (next != null && next.className?.endsWith("FocusParkingView") == true && guard++ < 4) next = next.focusSearch(direction)
        val ok = next?.performAction(AccessibilityNodeInfo.ACTION_FOCUS) == true
        Log.i(TAG, "Mapy: fokus ${dirName(direction)} → ${next?.let { label(it).ifEmpty { it.className?.toString()?.substringAfterLast('.') ?: "?" } } ?: "brak"}${if (ok) "" else " (nie przyjął)"}")
        return ok
    }

    /** Klik elementu z fokusem wejścia w Mapach. */
    fun clickFocused(displayId: Int): Boolean {
        val n = appRoot(displayId)?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val ok = n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        Log.i(TAG, "Mapy: klik ${label(n).ifEmpty { "?" }}${if (ok) "" else " (nie przyjął)"}")
        return ok
    }

    private fun appRoot(displayId: Int): AccessibilityNodeInfo? {
        if (displayId < 0 || android.os.Build.VERSION.SDK_INT < 30) return null
        val wins = try { windowsOnAllDisplays.get(displayId) } catch (e: Exception) { null } ?: return null
        return wins.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }?.root
    }

    private fun firstFocusable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (n.isFocusable && n.isVisibleToUser) return n
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> firstFocusable(c)?.let { return it } }
        return null
    }

    private fun dirName(d: Int) = when (d) {
        android.view.View.FOCUS_FORWARD -> "dalej"; android.view.View.FOCUS_BACKWARD -> "wstecz"
        android.view.View.FOCUS_UP -> "góra"; android.view.View.FOCUS_DOWN -> "dół"
        android.view.View.FOCUS_LEFT -> "lewo"; android.view.View.FOCUS_RIGHT -> "prawo"; else -> "$d"
    }

    // Filtr klawiszy (onKeyEvent) sprawdzony 20.11.2026 na emulatorze: klawisze wstrzykiwane programowo (tak wysyła gałkę
    // EventCenter) omijają filtr usług ułatwień dostępu – EventCenter nie da się tą drogą odciąć.
    override fun onInterrupt() {}
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    /** `list` = przewijalna lista, w której leży przycisk (null – poza listą); `listRect` – jej obszar. */
    class Target(val bounds: Rect, val label: String, val node: AccessibilityNodeInfo,
                 val list: AccessibilityNodeInfo? = null, val listRect: Rect? = null, val text: String = label)

    /** Klikalne, widoczne elementy okien aplikacji na ekranie `displayId`, w kolejności czytania. */
    fun targets(displayId: Int): List<Target> {
        if (displayId < 0 || android.os.Build.VERSION.SDK_INT < 30) return emptyList()
        val wins = try { windowsOnAllDisplays.get(displayId) } catch (e: Exception) { null } ?: return emptyList()
        val out = ArrayList<Target>()
        for (w in wins) {
            if (w.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = w.root ?: continue
            val win = Rect().also { root.getBoundsInScreen(it) }
            val winArea = win.width().toLong() * win.height()
            fun walk(n: AccessibilityNodeInfo, parent: Rect?, sc: AccessibilityNodeInfo?, scRect: Rect?) {
                val r = Rect().also { n.getBoundsInScreen(it) }
                var mine = parent
                var list = sc; var listRect = scRect
                if (n.isScrollable && r.width() > 8 && r.height() > 8) { list = n; listRect = r }
                if (n.isClickable && n.isVisibleToUser && n.isEnabled && r.width() > 8 && r.height() > 8 &&
                    r.width().toLong() * r.height() < winArea / 2 && r != parent) {
                    out += Target(r, label(n), n, list, listRect, fullText(n)); mine = r
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, mine, list, listRect) }
            }
            walk(root, null, null, null)
        }
        // ten sam przycisk dwa razy (zagnieżdżone klikalne widoki z tym samym opisem, np. „Zakończ nawigację”) – raz
        // warstwy obejmujące inne przyciski (np. klikalna warstwa wokół całej listy stacji) – pomijamy, zostają pozycje
        val leaves = out.filter { t -> out.none { u -> u !== t && t.bounds.contains(u.bounds) && t.bounds != u.bounds } }
        fun same(a: Rect, b: Rect): Boolean {
            val i = Rect(); if (!i.setIntersect(a, b)) return false
            val ia = i.width().toLong() * i.height()
            return ia * 10 >= a.width().toLong() * a.height() * 8 && ia * 10 >= b.width().toLong() * b.height() * 8
        }
        val uniq = ArrayList<Target>()
        for (t in leaves) if (uniq.none { u -> same(u.bounds, t.bounds) }) uniq += t
        // kolejność czytania, ale pozycje jednej listy zawsze po kolei (20.11.2026: przyciski lewej kolumny Map – trybik,
        // głośnik, +, − – wchodziły między pozycje listy stacji, a obrót kończył na „−”)
        val sorted = uniq.sortedWith(compareBy<Target>({ it.bounds.centerY() / 40 }, { it.bounds.left }))
        val outList = ArrayList<Target>(); val done = HashSet<String>()
        for (t in sorted) {
            val lr = t.listRect
            if (lr == null) { outList += t; continue }
            val k = lr.flattenToString()
            if (!done.add(k)) continue
            outList += sorted.filter { it.listRect?.flattenToString() == k }.sortedWith(compareBy<Target>({ it.bounds.top }, { it.bounds.left }))
        }
        return outList
    }

    /**
     * Przewinięcie listy, w której jest `near` (np. lista stacji paliw dłuższa niż kafel): najmniejszy przewijalny
     * kontener zawierający środek przycisku, ACTION_SCROLL_FORWARD / BACKWARD. true = lista się przewinęła.
     */
    fun scroll(displayId: Int, near: Rect, forward: Boolean): Boolean {
        if (displayId < 0 || android.os.Build.VERSION.SDK_INT < 30) return false
        val wins = try { windowsOnAllDisplays.get(displayId) } catch (e: Exception) { null } ?: return false
        var best: AccessibilityNodeInfo? = null; var bestArea = Long.MAX_VALUE
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        for (w in wins) {
            val root = w.root ?: continue
            fun walk(n: AccessibilityNodeInfo) {
                val r = Rect().also { n.getBoundsInScreen(it) }
                if (n.isScrollable && r.contains(near.centerX(), near.centerY()) && n.actionList.any { it.id == action }) {
                    val a = r.width().toLong() * r.height()
                    if (a < bestArea) { bestArea = a; best = n }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
            }
            walk(root)
        }
        return best?.performAction(action) == true
    }

    /** Cały tekst przycisku (nazwa, adres, czas) – rozróżnia pozycje listy o tej samej nazwie („Stacja Paliw ORLEN”). */
    private fun fullText(n: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        fun walk(x: AccessibilityNodeInfo, depth: Int) {
            if (sb.length > 200 || depth > 6) return
            (x.contentDescription ?: x.text)?.takeIf { it.isNotBlank() }?.let { sb.append(it).append('|') }
            for (i in 0 until x.childCount) x.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(n, 0)
        return sb.toString()
    }

    private fun label(n: AccessibilityNodeInfo): String {
        n.contentDescription?.takeIf { it.isNotBlank() }?.let { return it.toString() }
        n.text?.takeIf { it.isNotBlank() }?.let { return it.toString() }
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> label(c).takeIf { it.isNotEmpty() }?.let { return it } }
        return ""
    }

    companion object {
        const val TAG = "E60Knob"
        @Volatile var instance: AppA11y? = null

        /** Klawiatura ekranowa na którymkolwiek ekranie (wyszukiwanie w Mapach) – wtedy fokus zostaje w Mapach. */
        fun imeVisible(): Boolean {
            val svc = instance ?: return false
            if (android.os.Build.VERSION.SDK_INT < 30) return false
            return try {
                val all = svc.windowsOnAllDisplays
                (0 until all.size()).any { i -> all.valueAt(i).any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD } }
            } catch (_: Exception) { false }
        }
    }
}

/**
 * Tryb „przyciski Map” bloku gałki "map" (MainActivity): klik gałki na mapie wchodzi w przyciski aplikacji,
 * obrót = następny / poprzedni przycisk, klik = naciśnięcie, MENU albo wychylenie = wyjście (obrót znowu przybliża).
 */
object MapKnob {
    var active by mutableStateOf(false); private set
    var sel by mutableIntStateOf(0); private set
    /** Wybrany przycisk w pikselach wirtualnego ekranu (null = brak) – podświetlenie nad kaflem. */
    var rect by mutableStateOf<Rect?>(null); private set
    var label by mutableStateOf(""); private set
    private var list: List<AppA11y.Target> = emptyList()
    private val h = Handler(Looper.getMainLooper())

    val available get() = AppA11y.instance != null && MapDisplay.connected.value

    private fun load(keep: Rect? = rect) {
        list = AppA11y.instance?.targets(MapDisplay.displayId).orEmpty()
        // ten sam przycisk po odświeżeniu (układ Map zmienia się pod gałką) – po położeniu
        val i = keep?.let { k -> list.indexOfFirst { it.bounds == k } } ?: -1
        set(if (i >= 0) i else sel)
    }

    private fun set(i: Int) {
        sel = if (list.isEmpty()) 0 else i.coerceIn(0, list.size - 1)
        rect = list.getOrNull(sel)?.bounds
        label = list.getOrNull(sel)?.label.orEmpty()
    }

    /**
     * Tryb natywny (Google Maps dla aut z włączoną obsługą pokrętła – wpis ROTARY_SERVICE): fokus systemu przechodzi na
     * ekran Map – Mapy pokazują własne podświetlenie i listy
     * przewijane po jednej pozycji. Sterowanie z K-CAN przez ułatwienia dostępu (AppA11y.moveFocus – jak RotaryService),
     * fokus systemu zostaje w launcherze, więc źle zmapowane klawisze EventCenter do Map nie trafiają. MENU wychodzi.
     */
    var native by mutableStateOf(false); private set

    private fun nativeAvailable(): Boolean {
        if (!MapDisplay.automotive || !MapDisplay.connected.value) return false
        val ctx = AppA11y.instance ?: return false
        val s = android.provider.Settings.Secure.getString(ctx.contentResolver, "enabled_accessibility_services").orEmpty()
        return s.split(':').any { it.equals(pl.grabiec.e60launcher.ROTARY_SERVICE, true) }
    }

    fun exitNative() { native = false; Log.i(AppA11y.TAG, "Mapy: tryb natywny – wyjście") }


    /** true = weszliśmy (są przyciski). */
    fun enter(): Boolean {
        if (nativeAvailable()) {
            // fokus systemu zostaje w launcherze (klawisze EventCenter – źle zmapowane – nie trafiają do Map); pierwszy element
            // Map dostaje fokus przez ułatwienia dostępu
            native = true
            AppA11y.instance?.moveFocus(MapDisplay.displayId, android.view.View.FOCUS_FORWARD)
            Log.i(AppA11y.TAG, "Mapy: tryb natywny – gałka z K-CAN przez ułatwienia dostępu, MENU wychodzi")
            return true
        }
        if (!available) return false
        sel = 0; load(null)
        if (list.isEmpty()) { Log.i(AppA11y.TAG, "Mapy: brak przycisków (usługa dostępności?)"); return false }
        active = true
        Log.i(AppA11y.TAG, "Mapy: przyciski ${list.size}: " + list.joinToString { it.label.ifEmpty { "?" } + (it.listRect?.let { r -> " [lista ${r.toShortString()}]" } ?: "") })
        return true
    }

    fun rotate(steps: Int) {
        load()
        val cur = list.getOrNull(sel)
        val want = sel + steps
        val next = list.getOrNull(want)
        // koniec widocznej części listy (następny przycisk spoza tej listy albo brak) – przewinięcie listy zamiast wyjścia
        // z niej (20.11.2026: lista stacji paliw kończyła się na kaflu)
        val lst = cur?.list
        if (cur != null && lst != null && (next == null || next.listRect != cur.listRect)) {
            // przesunięcie gestem palca (ACTION_SCROLL_FORWARD w Mapach dla aut przewijał o kilkanaście px, emulator 20.11.2026)
            val lr = cur.listRect
            if (lr != null && swipe(lr, steps > 0)) {
                // po przewinięciu: pozycja tuż za (przed) dotychczas wybraną – po pełnym tekście; inaczej pierwsza (ostatnia) z listy
                val curText = cur.text; val inList = cur.listRect
                h.postDelayed({
                    if (!active) return@postDelayed
                    load(null)
                    val inside = list.indices.filter { list[it].listRect == inList }
                    val at = inside.firstOrNull { list[it].text == curText }
                    val i = when {
                        at != null -> (at + if (steps > 0) 1 else -1).coerceIn(inside.first(), inside.last())
                        inside.isNotEmpty() -> if (steps > 0) inside.first() else inside.last()
                        else -> sel
                    }
                    set(i)
                    Log.i(AppA11y.TAG, "Mapy: przewinięte, [$sel] $label; lista: " + list.joinToString { it.label.ifEmpty { "?" } + (if (it.listRect != null) "*" else "") + "@" + it.bounds.top })
                }, 800)   // Mapy przewijają płynnie – po 350 ms lista była jeszcze w ruchu (emulator, 20.11.2026)
                return
            }
        }
        set(want); Log.i(AppA11y.TAG, "Mapy: [$sel] $label")
    }

    private fun key(t: AppA11y.Target) = t.text + "@" + t.bounds.flattenToString()

    /** Pierwszy (albo ostatni) przycisk, którego nie było przed zmianą ekranu / przewinięciem; brak – najbliższy staremu. */
    private fun pickNew(before: Set<String>, forward: Boolean = true, near: Rect? = null) {
        val fresh = list.indices.filter { key(list[it]) !in before }
        val i = when {
            fresh.isNotEmpty() -> if (forward) fresh.first() else fresh.last()
            near != null -> list.indices.minByOrNull { j -> val b = list[j].bounds; Math.abs(b.centerX() - near.centerX()) + Math.abs(b.centerY() - near.centerY()) } ?: 0
            else -> sel
        }
        set(i)
    }

    fun click() {
        val t = list.getOrNull(sel) ?: return
        val ok = t.node.refresh() && t.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (!ok) tap(t.bounds)   // element zniknął z drzewa albo nie przyjął akcji – stuknięcie w jego środek
        Log.i(AppA11y.TAG, "Mapy: klik [$sel] $label${if (ok) "" else " (stuknięcie)"}")
        // po kliknięciu Mapy zmieniają ekran – wybór na pierwszym NOWYM przycisku (np. pierwsza stacja na liście), a nie
        // na trybiku w rogu (20.11.2026); gdy nic nowego – przycisk najbliżej klikniętego
        val before = list.map { key(it) }.toSet(); val at = t.bounds
        h.postDelayed({ if (active) { load(null); pickNew(before, near = at) } }, 600)
    }

    fun exit() { active = false; rect = null; label = "" }

    /** Gest palca po liście: o ~2/3 wysokości w górę (dalej) albo w dół (wstecz), ~200 ms – wątek w tle. */
    private fun swipe(r: Rect, forward: Boolean): Boolean {
        if (r.height() < 60) return false
        val x = r.exactCenterX(); val h = r.height()
        val y1 = if (forward) r.bottom - h * 0.15f else r.top + h * 0.15f
        val y2 = if (forward) r.top + h * 0.2f else r.bottom - h * 0.2f
        Thread {
            val t0 = SystemClock.uptimeMillis()
            fun ev(a: Int, y: Float, at: Long) { val e = MotionEvent.obtain(t0, at, a, x, y, 0); MapDisplay.motion(e); e.recycle() }
            ev(MotionEvent.ACTION_DOWN, y1, t0)
            for (i in 1..10) { Thread.sleep(20); ev(MotionEvent.ACTION_MOVE, y1 + (y2 - y1) * i / 10f, SystemClock.uptimeMillis()) }
            Thread.sleep(60); ev(MotionEvent.ACTION_MOVE, y2, SystemClock.uptimeMillis())   // przytrzymanie – bez rzutu listy
            ev(MotionEvent.ACTION_UP, y2, SystemClock.uptimeMillis())
        }.start()
        return true
    }

    private fun tap(r: Rect) {
        val t = SystemClock.uptimeMillis()
        for (a in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val ev = MotionEvent.obtain(t, t, a, r.exactCenterX(), r.exactCenterY(), 0)
            MapDisplay.motion(ev); ev.recycle()
        }
    }
}

/** Podświetlenie wybranego przycisku Map nad kaflem – ten sam styl co element gałki w launcherze (Knob.kt). */
@Composable
fun MapKnobHighlight() {
    if (!MapKnob.active || !Knob.visible || Knob.block != "map") return
    val r = MapKnob.rect ?: return
    val (vw, vh) = MapDisplay.displaySize ?: return
    Canvas(Modifier.fillMaxSize()) {
        // bufor vw×vh wypełnia kafel ze wspólną skalą, środek na środku (MapSurfaceView)
        val s = maxOf(size.width / vw, size.height / vh)
        val ox = (size.width - vw * s) / 2f; val oy = (size.height - vh * s) / 2f
        val w = 3.dp.toPx(); val pad = 4.dp.toPx()
        val tl = Offset(ox + r.left * s - pad, oy + r.top * s - pad)
        val sz = Size(r.width() * s + 2 * pad, r.height() * s + 2 * pad)
        val cr = CornerRadius(minOf(16.dp.toPx(), sz.minDimension / 2f))
        drawRoundRect(C.accent.copy(alpha = 0.35f), tl, sz, cr)
        drawRoundRect(C.text, tl + Offset(w / 2, w / 2), Size(sz.width - w, sz.height - w), cr, style = Stroke(w))
    }
}

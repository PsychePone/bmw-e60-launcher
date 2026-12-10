package pl.grabiec.e60link

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Cel z ekranu trasy w Mapach Google (tylko ten pakiet – res/xml/maps_watcher.xml). Czyta teksty, nic nie klika.
 * Po zdarzeniu czeka chwilę (animacje), przegląda drzewo i podaje cel do [NavTracker].
 */
class MapsWatcher : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val scan = Runnable { scheduled = false; scanNow() }
    private var scheduled = false
    private var lastCard: RouteCandidate? = null

    // Przegląd najwyżej co 400 ms, ale ZAWSZE (dławienie, nie odkładanie): Mapy na ekranie trasy i karcie miejsca
    // odświeżają się bez przerwy (mapa, korki), a odkładanie przy każdym zdarzeniu nie dochodziło do przeglądu
    // (Piotr 25.11.2026: cel łapał się tylko czasem).
    override fun onServiceConnected() { instance = this; apply(LinkService.running) }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    /** Poza autem system nie przysyła zdarzeń wcale (eventTypes = 0) – zero pracy przy zwykłym używaniu Map. */
    private fun apply(on: Boolean) {
        try {
            val i = serviceInfo ?: return
            val want = if (on) EVENTS else 0
            if (i.eventTypes != want) { i.eventTypes = want; serviceInfo = i }
        } catch (_: Exception) {}
        if (!on) { main.removeCallbacks(scan); scheduled = false; lastCard = null }
    }

    companion object {
        private const val EVENTS = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED
        @Volatile private var instance: MapsWatcher? = null
        /** LinkService: start / koniec sesji z autem. */
        fun setActive(on: Boolean) { val w = instance ?: return; w.main.post { w.apply(on) } }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e?.packageName != NavListener.MAPS || scheduled || !LinkService.running) return
        scheduled = true
        main.postDelayed(scan, 400)
    }

    override fun onInterrupt() {}

    private fun scanNow() {
        val out = ArrayList<UiNode>(256)
        // okno Map, nie „aktywne” – po wyborze z listy aktywne bywa okno klawiatury
        val roots = try { windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root } } catch (_: Exception) { emptyList() }
        for (r in roots.ifEmpty { listOfNotNull(rootInActiveWindow) }) if (r.packageName == NavListener.MAPS) collect(r, out, 0)
        if (out.isEmpty()) return
        NavParse.route(out)?.let { NavTracker.onRoute(NavParse.withAddress(it, lastCard)); return }
        NavParse.placeCard(out)?.let { lastCard = it; NavTracker.onRoute(it) }
    }

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<UiNode>, depth: Int) {
        if (out.size > 800 || depth > 50) return
        val r = Rect().also { n.getBoundsInScreen(it) }
        val t = n.text?.toString().orEmpty()
        val d = n.contentDescription?.toString().orEmpty()
        if (t.isNotEmpty() || d.isNotEmpty()) out += UiNode(t, d, n.className?.toString().orEmpty(), r.left, r.top, r.right, r.bottom)
        for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, out, depth + 1) }
    }
}

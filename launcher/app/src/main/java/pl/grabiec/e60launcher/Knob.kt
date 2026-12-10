package pl.grabiec.e60launcher

import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/*
 * Sterowanie gałką iDrive (autor, 19.11.2026). Źródło: ramka K-CAN 0x1B8 (KnobDecoder + KnobInput),
 * EventCenter nie wysyła naszemu launcherowi klawiszy gałki (pomiar 19.11.2026).
 *
 *  - wychylenie góra / dół / lewo / prawo  → najbliższy BLOK w tym kierunku (ramka akcentu wokół bloku),
 *  - obrót                                 → kolejny ELEMENT w bloku (płaskie podświetlenie akcentem),
 *  - klik / przytrzymanie gałki            → akcja / akcja długa elementu,
 *  - MENU                                  → Wstecz; przytrzymanie MENU → Home (Start, dock).
 *
 * Bloki: `KnobBlock(id)` (obszar ekranu); elementy rejestrują się same – `Modifier.press`, `LevelGauge`,
 * `DockTile`, `ListRow`, `OptionChip`, `BackButton` wołają `knobItem` i trafiają do najbliższego bloku.
 * Kolejność elementów w bloku = kolejność czytania (wiersze z góry, w wierszu od lewej).
 * Blok modalny (popup) przejmuje gałkę, dopóki jest na ekranie.
 * Podświetlenie widać dopiero po ruszeniu gałką; dotknięcie ekranu je chowa (pierwszy ruch gałki tylko je pokazuje).
 */
object Knob {
    /** Podświetlenie widoczne (po ruchu gałką, do dotknięcia ekranu). */
    var visible by mutableStateOf(false)
    var block by mutableStateOf("dock")
    var item by mutableIntStateOf(0)
    /**
     * Wybrany element po id (19.11.2026, emulator): układ zmienia się pod gałką (dock dostaje kafel muzyki,
     * karta muzyki rośnie do 760), więc sam indeks przeskakiwał na sąsiedni element. Id zostaje przy elemencie;
     * gdy element znika (nowy ekran, podstrona), wybór wraca na pierwszy element bloku.
     */
    private var focusId by mutableStateOf<Long?>(null)
    private var beforeModal: Pair<String, Long?>? = null
    /** Bloki, z których weszliśmy w podstronę (blok, element, indeks) – MENU wraca na to samo miejsce. */
    private val history = ArrayList<Triple<String, Long?, Int>>()
    /** Drugi poziom: klik na elemencie z wartością (pierścień nawiewu, fotel) – obrót zmienia wartość, klik / MENU kończy. */
    var editing by mutableStateOf(false)

    internal class ItemReg(val id: Long) {
        /** Pełne położenie elementu (bez przycięcia przez przewijany kontener). */
        var rect = Rect.Zero
        /** Widoczna część (przycięta, `boundsInRoot`) – pusta, gdy element jest przewinięty poza ekran. */
        var visible = Rect.Zero
        var onClick: () -> Unit = {}
        var onLongClick: (() -> Unit)? = null
        var onAdjust: ((Int) -> Unit)? = null
    }

    /** Czy gałka może wybrać element o położeniu [full] (widoczna część [visible]) w bloku [block]. */
    internal fun isReachable(full: Rect, visible: Rect, block: Rect): Boolean {
        if (visible.width > 0f && visible.height > 0f) return true
        if (full.width <= 0f || full.height <= 0f) return false
        val inColumn = full.left < block.right && full.right > block.left
        val outsideVertically = full.top >= block.bottom || full.bottom <= block.top
        return inColumn && outsideVertically
    }

    internal class BlockReg(val id: String) {
        var rect = Rect.Zero
        var modal = false
        var onRotate: ((Int) -> Unit)? = null
        var onClick: (() -> Unit)? = null
        var onLongClick: (() -> Unit)? = null
        var onEnter: (() -> Unit)? = null
        /** Blok sam obsługuje zdarzenie (true = obsłużone) – np. mapa: przyciski Google Maps dla aut (AppA11y.kt). */
        var onEvent: ((KnobInput.Event) -> Boolean)? = null
        /** Blok docelowy wychylenia z tego bloku (np. dock: w górę zawsze panel, nie mapa nad ikoną). */
        var targets: Map<KnobDecoder.Tilt, String> = emptyMap()
        /** Obrót od razu wybiera element (jak w CCC: lista kategorii Ustawień – szczegóły obok zmieniają się same). */
        var selectOnRotate = false
        val items = LinkedHashMap<Long, ItemReg>()
        /**
         * Elementy w kolejności czytania (wiersz = środek w pionie w granicach 24 px): widoczne oraz przewinięte
         * w pionie poza blok (lista pod spodem – np. bloki Silnik i Stan na karcie Auto, autor 24.11.2026);
         * fokus na takim elemencie przewija go do widoku (`bringIntoView`). Elementy schowane w poziomie
         * (za krawędzią zwężonej karty) dalej odpadają.
         */
        fun ordered(): List<ItemReg> = items.values.filter { isReachable(it.rect, it.visible, rect) }
            .sortedWith(compareBy<ItemReg>({ (it.rect.center.y / 24f).toInt() }, { it.rect.left }))
        val usable get() = rect.width > 48f && rect.height > 48f && (items.isNotEmpty() || onRotate != null || onClick != null)
    }

    internal val blocks = LinkedHashMap<String, BlockReg>()
    private var nextId = 1L
    internal fun newId() = nextId++

    /** Obca aplikacja na pełnym ekranie (openApp): zdarzenia idą do niej jako klawisze (true = obsłużone). */
    var passthrough: ((KnobInput.Event) -> Boolean)? = null

    /** Wstecz (MENU) i Home (przytrzymanie MENU) – ustawia MainActivity. */
    var onBack: () -> Unit = {}
    var onHome: () -> Unit = {}

    private fun modal(): BlockReg? = blocks.values.lastOrNull { it.modal && it.usable }

    private fun current(): BlockReg? {
        modal()?.let {
            if (block != it.id) { beforeModal = block to focusId; block = it.id; item = 0; focusId = null }
            return it
        }
        val b = blocks[block]
        if (b != null && b.usable) return b
        // popup zamknięty – wracamy do bloku i elementu sprzed popupu
        beforeModal?.let { (pb, pf) ->
            beforeModal = null
            blocks[pb]?.takeIf { it.usable }?.let { r -> block = pb; focusId = pf; return r }
        }
        // powrót z podstrony (np. MENU z ekranu fotela) – blok i element, z którego weszliśmy
        history.lastOrNull()?.let { (hb, hf, hi) ->
            blocks[hb]?.takeIf { it.usable && !it.modal }?.let { r ->
                history.removeAt(history.lastIndex)
                // ekran-rodzic jest składany od nowa, więc elementy mają nowe id – liczy się indeks
                block = hb; focusId = hf.takeIf { id -> r.ordered().any { it.id == id } }; item = hi; editing = false
                return r
            }
        }
        // blok zniknął, bo otworzyła się podstrona (fotel, komputer, ustawienia) – zostajemy w panelu, nie w docku
        if (block != "dock" && block != "map") {
            history.add(Triple(block, focusId, item)); if (history.size > 4) history.removeAt(0)
            val area = blocks["panel"]?.rect
            val p = blocks["panel"]?.takeIf { it.usable } ?: blocks.values.firstOrNull {
                it.usable && !it.modal && it.id != "dock" && it.id != "map" && area != null && area.contains(it.rect.center)
            }
            if (p != null) { block = p.id; item = 0; focusId = null; editing = false; return p }
        }
        // inaczej (zmiana ekranu) – dock
        block = "dock"; item = 0; focusId = null; editing = false
        return blocks["dock"]
    }

    fun focusedItemId(): Long? {
        val list = current()?.ordered() ?: return null
        val id = focusId
        if (id != null) return if (list.any { it.id == id }) id else list.firstOrNull()?.id
        return list.getOrNull(item)?.id
    }

    /** Indeks z id wybranego elementu (przed każdym ruchem gałki). */
    private fun sync(b: BlockReg?) {
        val list = b?.ordered() ?: return
        val id = focusId ?: return
        val i = list.indexOfFirst { it.id == id }
        item = if (i >= 0) i else 0
    }

    private fun select(b: BlockReg?, i: Int) {
        val list = b?.ordered().orEmpty()
        item = if (list.isEmpty()) 0 else i.coerceIn(0, list.size - 1)
        focusId = list.getOrNull(item)?.id
    }

    /** Wejście gałką w blok (MainActivity: wejście w kartę = fokus na karcie, jak dotknięcie). */
    var onBlockEnter: (String) -> Unit = {}

    /** Każdy ruch gałki obsługiwany przez launcher (MainActivity: fokus systemu z powrotem na ekran launchera). */
    var onUse: () -> Unit = {}

    /** Wygaszony ekran (◆ / ✱ → „Ekran wył.”): pierwszy ruch gałki tylko budzi (MainActivity.setBlackout). */
    var wake: (() -> Boolean)? = null

    fun handle(e: KnobInput.Event) {
        if (wake?.invoke() == true) return
        if (e !is KnobInput.Event.MenuLong && passthrough?.invoke(e) == true) return
        onUse()
        if (!visible) {   // pierwszy ruch tylko pokazuje, gdzie jesteśmy (jak iDrive po wybudzeniu)
            visible = true
            current()?.let { b -> sync(b); select(b, item) }
            if (e !is KnobInput.Event.Menu && e !is KnobInput.Event.MenuLong) return
        }
        val b = current()
        sync(b)
        val focused = b?.ordered()?.getOrNull(item)
        if (editing) {   // poziom wartości: obrót zmienia, klik / MENU wychodzi, wychylenie wychodzi i przechodzi dalej
            val adj = focused?.onAdjust
            if (adj == null) { editing = false } else when (e) {
                is KnobInput.Event.Rotate -> { adj(e.steps); return }
                KnobInput.Event.Click, KnobInput.Event.Menu -> { editing = false; return }
                // wychylenie kończy edycję i od razu przechodzi do bloku obok (19.11.2026: wymagało dwóch wychyleń)
                is KnobInput.Event.Push -> editing = false
                else -> editing = false
            }
        }
        if (b?.onEvent?.invoke(e) == true) return
        when (e) {
            is KnobInput.Event.Rotate -> {
                if (b == null) return
                val r = b.onRotate
                if (r != null && b.items.isEmpty()) { r(e.steps); return }
                select(b, item + e.steps)
                if (b.selectOnRotate) b.ordered().getOrNull(item)?.onClick?.invoke()
            }
            KnobInput.Event.Click -> {
                val it = focused
                when {
                    it?.onAdjust != null -> editing = true
                    it != null -> it.onClick()
                    else -> b?.onClick?.invoke()
                }
            }
            KnobInput.Event.LongClick -> {
                val it = b?.ordered()?.getOrNull(item)
                (it?.onLongClick ?: b?.onLongClick)?.invoke() ?: it?.onClick?.invoke()
            }
            is KnobInput.Event.Push -> if (b != null && !b.modal) move(b, e.dir)
            KnobInput.Event.Menu -> onBack()
            KnobInput.Event.MenuLong -> { onHome(); block = "dock"; item = 0; focusId = null; editing = false; history.clear() }
        }
    }

    /** Najbliższy blok w kierunku wychylenia: od środka wybranego elementu (albo bloku). */
    private fun move(from: BlockReg, dir: KnobDecoder.Tilt) {
        val origin = from.ordered().getOrNull(item)?.rect?.center ?: from.rect.center
        val want = from.targets[dir]?.let { blocks[it] }
        var best: BlockReg? = want?.takeIf { it.usable && !it.modal }
        var bestScore = if (best != null) -1f else Float.MAX_VALUE
        // blok docelowy bez własnych elementów (np. panel Komfortu podzielony na mniejsze bloki) – szukamy w jego obszarze
        val inside = want?.rect?.takeIf { best == null && it.width > 48f }
        if (best == null) for (c in blocks.values) {
            if (c === from || !c.usable || c.modal) continue
            if (inside != null && !inside.contains(c.rect.center)) continue
            val r = c.rect
            // odległość w osi ruchu liczona do krawędzi bloku, poprzeczna – do najbliższego punktu bloku
            val (main, cross) = when (dir) {
                KnobDecoder.Tilt.UP -> (origin.y - r.bottom) to distOutside(origin.x, r.left, r.right)
                KnobDecoder.Tilt.DOWN -> (r.top - origin.y) to distOutside(origin.x, r.left, r.right)
                KnobDecoder.Tilt.LEFT -> (origin.x - r.right) to distOutside(origin.y, r.top, r.bottom)
                KnobDecoder.Tilt.RIGHT -> (r.left - origin.x) to distOutside(origin.y, r.top, r.bottom)
            }
            if (main < -8f) continue
            val score = main.coerceAtLeast(0f) + cross * 2f
            if (score < bestScore) { bestScore = score; best = c }
        }
        val target = best ?: return
        block = target.id; editing = false; history.clear()
        // wejście w blok: element najbliższy miejscu, z którego przyszliśmy
        val items = target.ordered()
        select(target, if (items.isEmpty()) 0 else items.indices.minBy { i ->
            val c = items[i].rect.center
            abs(c.x - origin.x) + abs(c.y - origin.y)
        })
        target.onEnter?.invoke()
        onBlockEnter(target.id)
        Log.i("E60Knob", "blok: ${target.id}, element $item/${items.size}")
    }

    /** Stan do logu (debug KNOB): bieżący blok, element, poziom, wszystkie bloki z elementami. */
    fun dump(): String {
        val b = current()
        val f = b?.ordered()?.getOrNull(item)
        fun r(x: Rect) = "${x.left.toInt()},${x.top.toInt()} ${x.width.toInt()}x${x.height.toInt()}"
        return "widoczne=$visible blok=${b?.id} element=$item/${b?.ordered()?.size ?: 0}" +
            (if (editing) " EDYCJA" else "") + (f?.let { " @${r(it.rect)}" } ?: "") +
            " | bloki: " + blocks.values.filter { it.usable }.joinToString("; ") { "${it.id}(${r(it.rect)}, ${it.ordered().size})" }
    }

    /**
     * Wejście w ekran z docka (autor, 19.11.2026): po otwarciu Komfortu / Auto gałka ląduje od razu w panelu, bez
     * wychylenia w górę. Czeka, aż karta się rozłoży (animacja szerokości 380 ms), potem pierwszy dostępny blok z listy.
     */
    fun enterSoon(vararg ids: String, delayMs: Long = 450L) {
        enterHandler.removeCallbacksAndMessages(null)
        enterHandler.postDelayed({
            if (modal() != null) return@postDelayed
            val t = ids.firstNotNullOfOrNull { id -> blocks[id]?.takeIf { it.usable } } ?: return@postDelayed
            block = t.id; editing = false; history.clear()
            select(t, 0)
            t.onEnter?.invoke()
            onBlockEnter(t.id)
            Log.i("E60Knob", "wejście w ekran: blok ${t.id}")
        }, delayMs)
    }
    private val enterHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) } // lazy: testy JVM nie mają loopera

    private fun distOutside(v: Float, lo: Float, hi: Float) = when {
        v < lo -> lo - v
        v > hi -> v - hi
        else -> 0f
    }
}

val LocalKnobBlock = compositionLocalOf<String?> { null }

/**
 * Blok gałki: obszar ekranu z elementami. `onRotate` / `onClick` – blok bez elementów (np. mapa: obrót = zoom).
 * `modal` – popup, który przejmuje gałkę. Ramkę akcentu rysuje `Modifier`, który blok dostaje (ten sam obszar).
 */
@Composable
fun KnobBlock(
    id: String,
    modifier: Modifier = Modifier,
    modal: Boolean = false,
    onRotate: ((Int) -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onEnter: (() -> Unit)? = null,
    targets: Map<KnobDecoder.Tilt, String> = emptyMap(),
    /** Ramka akcentu wokół aktywnego bloku (popup na cały ekran – bez ramki, widać tylko wybrany element). */
    frame: Boolean = true,
    selectOnRotate: Boolean = false,
    onEvent: ((KnobInput.Event) -> Boolean)? = null,
    content: @Composable (Modifier) -> Unit,
) {
    val reg = remember(id) { Knob.BlockReg(id) }
    reg.modal = modal; reg.onRotate = onRotate; reg.onClick = onClick; reg.onLongClick = onLongClick; reg.onEnter = onEnter
    reg.targets = targets; reg.selectOnRotate = selectOnRotate; reg.onEvent = onEvent
    DisposableEffect(id) {
        Knob.blocks[id] = reg
        onDispose { if (Knob.blocks[id] === reg) Knob.blocks.remove(id) }
    }
    val active = Knob.visible && Knob.block == id
    val m = modifier
        .onGloballyPositioned { reg.rect = it.boundsInRoot() }
        .drawWithContent {
            drawContent()
            if (active && frame && size.minDimension > 48f) {   // blok zwinięty (panel przy aplikacji na pełnym ekranie) – bez ramki
                val w = 3.dp.toPx()
                drawRect(C.accent, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), style = Stroke(w))
            }
        }
    CompositionLocalProvider(LocalKnobBlock provides id) { content(m) }
}

/**
 * Element gałki w bieżącym bloku (LocalKnobBlock). Bez bloku – nic. Wybrany element dostaje płaskie tło akcentu
 * (pod treścią, w kształcie przycięcia elementu) i jest przewijany do widoku.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.knobItem(
    onClick: () -> Unit, onLongClick: (() -> Unit)? = null, radius: androidx.compose.ui.unit.Dp = 16.dp,
    onAdjust: ((Int) -> Unit)? = null,
): Modifier = composed {
    val blockId = LocalKnobBlock.current ?: return@composed this
    val click by rememberUpdatedState(onClick)
    val long by rememberUpdatedState(onLongClick)
    val adjust by rememberUpdatedState(onAdjust)
    val reg = remember { Knob.ItemReg(Knob.newId()) }
    reg.onClick = { click() }
    reg.onLongClick = long?.let { l -> { l() } }
    reg.onAdjust = adjust?.let { a -> { n: Int -> a(n) } }
    DisposableEffect(blockId) {
        val b = Knob.blocks[blockId]
        b?.items?.put(reg.id, reg)
        onDispose { Knob.blocks[blockId]?.items?.remove(reg.id) }
    }
    val focused = Knob.visible && Knob.block == blockId && Knob.focusedItemId() == reg.id
    val edit = focused && Knob.editing
    val bring = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) { if (focused) runCatching { bring.bringIntoView() } }
    this
        .bringIntoViewRequester(bring)
        .onGloballyPositioned {
            reg.visible = it.boundsInRoot()
            reg.rect = Rect(it.positionInRoot(), it.size.toSize())
        }
        // płaskie tło akcentu pod treścią + obwódka w kolorze tekstu (widoczna też na wierszu zaznaczonym akcentem)
        .drawBehind { if (focused) drawRect(C.accent.copy(alpha = if (edit) 0.75f else 0.35f)) }
        .drawWithContent {
            drawContent()
            if (focused) {
                val w = 3.dp.toPx()
                val r = minOf(radius.toPx(), size.minDimension / 2f)
                drawRoundRect(if (edit) C.accent else C.text, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(r - w / 2), style = Stroke(w))
            }
        }
}

/**
 * Gałka z K-CAN → zdarzenia z krótkim i długim naciśnięciem (klik i MENU; długo = ponad LONG_MS).
 * Ramka 0x1B8 przychodzi przy każdej zmianie, więc przytrzymanie odmierza zegar.
 */
class KnobInput(private val post: (Runnable, Long) -> Unit, private val cancel: (Runnable) -> Unit, private val out: (Event) -> Unit) {
    sealed interface Event {
        data class Rotate(val steps: Int) : Event
        data object Click : Event
        data object LongClick : Event
        data object Menu : Event
        data object MenuLong : Event
        data class Push(val dir: KnobDecoder.Tilt) : Event
    }

    private var pressAt = 0L; private var pressLong = false
    private var menuAt = 0L; private var menuLong = false
    private val pressTimer = Runnable { pressLong = true; out(Event.LongClick) }
    private val menuTimer = Runnable { menuLong = true; out(Event.MenuLong) }

    /** Wątek główny. */
    fun onRaw(e: KnobDecoder.Event) {
        when (e) {
            is KnobDecoder.Event.Rotate -> out(Event.Rotate(e.steps))
            is KnobDecoder.Event.Push -> out(Event.Push(e.dir))
            KnobDecoder.Event.Press -> { pressAt = SystemClock.uptimeMillis(); pressLong = false; post(pressTimer, LONG_MS) }
            KnobDecoder.Event.PressUp -> { cancel(pressTimer); if (pressAt != 0L && !pressLong) out(Event.Click); pressAt = 0 }
            KnobDecoder.Event.Menu -> { menuAt = SystemClock.uptimeMillis(); menuLong = false; post(menuTimer, LONG_MS) }
            KnobDecoder.Event.MenuUp -> { cancel(menuTimer); if (menuAt != 0L && !menuLong) out(Event.Menu); menuAt = 0 }
        }
    }

    companion object { const val LONG_MS = 600L }
}

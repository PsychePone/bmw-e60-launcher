package pl.grabiec.e60launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Pigułki stanu w docku obok temperatury kierowcy (autor, 20.11.2026; FigCraft „Dock – ostrzeżenia: oblodzenie,
 * silnik zimny”, ustawienia „Auto › Ustawienia – Wygląd: pigułki w docku”). Każda dana ma w Ustawieniach › Wygląd
 * wybór: nigdy / gdy warunek spełniony / zawsze; całość można wyłączyć. Nie dublujemy zegarów – domyślnie pokazują
 * się tylko ostrzeżenia (zimny silnik, oblodzenie, mały zasięg).
 */
object DockPills {
    const val K_ON = "dock_pigulki"
    const val K_OIL = "dock_olej"
    const val K_ICE = "dock_lod"
    const val K_RANGE = "dock_zasieg"
    const val K_COOLANT = "dock_plyn"
    const val K_WEATHER = "dock_pogoda"
    val WARMUP = listOf("Nigdy", "Do rozgrzania", "Zawsze")
    val ICE = listOf("Nigdy", "Poniżej 3 °C", "Zawsze")
    val RANGE = listOf("Nigdy", "Poniżej 80 km", "Zawsze")
    val WEATHER = listOf("Nigdy", "Opad w ciągu godziny", "Zawsze")

    /** Olej rozgrzany od 70 °C, płyn od 60 °C (N52: termostat ~ 90 °C). */
    const val OIL_WARM = 70
    const val COOLANT_WARM = 60
    const val ICE_BELOW = 3f
    const val RANGE_LOW = 80

    /** Pigułka: tekst i kolor kropki. */
    data class Pill(val key: String, val text: String, val dot: Color, val urgent: Boolean = false)

    /** Lista pigułek według ustawień i danych auta (null = brak danych → pigułki nie ma). */
    /** [hideWeather]: pogoda widoczna na ekranie (karta pogody na Komforcie) – bez pigułki pogody (autor 24.11.2026). */
    fun pills(s: CarSettings, oilC: Int?, coolantC: Int?, outsideC: Float?, rangeKm: Int?, hideWeather: Boolean = false,
              battery: Battery.Alert? = null): List<Pill> {
        val out = mutableListOf<Pill>()
        // akumulator zawsze pierwszy i niezależnie od włącznika pigułek – ostrzeżenie, nie informacja (Battery.kt)
        if (battery != null && battery.level != Battery.Level.NONE)
            out += Pill("akumulator", battery.pill, if (battery.level == Battery.Level.RED) C.critical else C.warning,
                urgent = battery.level == Battery.Level.RED)
        if (s.get(K_ON, 0) != 0) return out   // ON_OFF: 0 = Wł.
        val u = UnitPrefs.current
        val cold = Color(0xFF7FB3FF)
        fun deg(c: Float) = "${Math.round(u.temp(c))}°"
        fun mode(k: String, d: Int) = s.get(k, d)
        if (outsideC != null) when (mode(K_ICE, 1)) {
            1 -> if (outsideC < ICE_BELOW) out += Pill("lod", "❄ ${deg(outsideC)}", cold)
            2 -> out += Pill("lod", (if (outsideC < ICE_BELOW) "❄ " else "") + deg(outsideC), if (outsideC < ICE_BELOW) cold else C.text3)
        }
        if (oilC != null) when (mode(K_OIL, 1)) {
            1 -> if (oilC < OIL_WARM) out += Pill("olej", "Olej ${deg(oilC.toFloat())}", cold)
            2 -> out += Pill("olej", "Olej ${deg(oilC.toFloat())}", if (oilC < OIL_WARM) cold else C.text3)
        }
        if (coolantC != null) when (mode(K_COOLANT, 0)) {
            1 -> if (coolantC < COOLANT_WARM) out += Pill("plyn", "Płyn ${deg(coolantC.toFloat())}", cold)
            2 -> out += Pill("plyn", "Płyn ${deg(coolantC.toFloat())}", if (coolantC < COOLANT_WARM) cold else C.text3)
        }
        if (rangeKm != null) when (mode(K_RANGE, 1)) {
            1 -> if (rangeKm < RANGE_LOW) out += Pill("zasieg", "${Math.round(u.dist(rangeKm.toDouble()))} ${u.distUnit}", C.warning)
            2 -> out += Pill("zasieg", "${Math.round(u.dist(rangeKm.toDouble()))} ${u.distUnit}", if (rangeKm < RANGE_LOW) C.warning else C.text3)
        }
        // pogoda (Open-Meteo): „Deszcz za 20 min” tylko przy opadzie w ciągu godziny (FigCraft „Dock – pigułka pogody”)
        if (!hideWeather) Weather.data?.let { w ->
            when (mode(K_WEATHER, 1)) {
                1 -> Weather.soonPill(w)?.let { out += Pill("pogoda", it, C.accent) }
                2 -> out += Pill("pogoda", Weather.soonPill(w) ?: "${Math.round(u.temp(outsideC ?: w.tempC))}° ${Weather.describe(w.code)}",
                    if (w.precipInMin != null) C.accent else C.text3)
            }
        }
        // w docku mieszczą się dwie – reszta czeka (kolejność: oblodzenie, olej, płyn, zasięg, pogoda)
        // kolejność = ważność; ile się zmieści, decyduje DockPillsRow (wolne miejsce przed ikonami docka)
        return out
    }
}

/** Co ile pigułki, które się nie mieszczą, zmieniają się w ostatnim miejscu (autor 24.11.2026: „niech się przewijają”). */
const val PILL_ROTATE_MS = 4_000L

/**
 * Które pigułki stoją na stałe, a które rotują w ostatnim miejscu. Wszystkie się mieszczą → wszystkie stałe.
 * Inaczej: pilne (czerwone) zawsze na stałe, póki się mieszczą (autor: „czerwone są najważniejsze”); reszta rotuje
 * w miejscu, które zostanie (DockPillsRow pokazuje je, gdy zostało co najmniej [rotSlot]).
 * Zwraca (stałe, rotujące) jako indeksy w [widths].
 */
@Suppress("UNUSED_PARAMETER")
fun pillLayout(widths: List<Int>, urgent: List<Boolean>, max: Int, gap: Int, rotSlot: Int): Pair<List<Int>, List<Int>> {
    if (widths.isEmpty() || max <= 0) return emptyList<Int>() to emptyList()
    if (widths.sum() + gap * (widths.size - 1) <= max) return widths.indices.toList() to emptyList()
    val fixed = mutableListOf<Int>()
    var used = 0
    for (i in widths.indices) {
        if (!urgent[i]) continue
        val need = (if (fixed.isEmpty()) 0 else gap) + widths[i]
        if (used + need <= max) { fixed += i; used += need }
    }
    return fixed to widths.indices.filter { it !in fixed }
}

/**
 * Pigułki w wolnym miejscu między temperaturą kierowcy a ikonami docka (autor 24.11.2026: dwie pigułki wjeżdżały
 * na ikonę Start; „+N” bez sensu – „niech się przewijają”). Wszystkie się mieszczą – stoją; nie – czerwone stoją,
 * reszta (olej, zasięg, pogoda…) zmienia się co [PILL_ROTATE_MS] z przenikaniem w ostatnim miejscu; za długi tekst
 * skracany (…). Ikony docka mają pierwszeństwo.
 */
@Composable
fun DockPillsRow(pills: List<DockPills.Pill>, maxWidth: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    if (pills.isEmpty() || maxWidth <= 0.dp) return
    val gap = 12.dp
    var tick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(PILL_ROTATE_MS); tick++ } }
    androidx.compose.ui.layout.SubcomposeLayout(modifier) { c ->
        val max = maxWidth.roundToPx()
        val gapPx = gap.roundToPx()
        val loose = c.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity)
        val widths = pills.mapIndexed { i, p -> subcompose("m$i") { PillChip(p) }.first().measure(loose).width }
        val (fixed, rot) = pillLayout(widths, pills.map { it.urgent }, max, gapPx, rotSlot = 120.dp.roundToPx())
        val placed = mutableListOf<androidx.compose.ui.layout.Placeable>()
        var used = 0
        fixed.forEach { i ->
            placed += subcompose("f$i") { PillChip(pills[i]) }.first().measure(loose)
            used += (if (placed.size > 1) gapPx else 0) + placed.last().width
        }
        if (rot.isNotEmpty()) {
            val left = max - used - (if (placed.isEmpty()) 0 else gapPx)
            if (left >= 120.dp.roundToPx()) {
                val cur = pills[rot[tick % rot.size]]
                placed += subcompose("rot") {
                    androidx.compose.animation.Crossfade(cur, animationSpec = androidx.compose.animation.core.tween(350), label = "pigulka") { PillChip(it) }
                }.first().measure(c.copy(minWidth = 0, maxWidth = left))
                used += (if (placed.size > 1) gapPx else 0) + placed.last().width
            }
        }
        val h = placed.maxOfOrNull { it.height } ?: 0
        layout(used, h) {
            var x = 0
            placed.forEach { it.place(x, (h - it.height) / 2); x += it.width + gapPx }
        }
    }
}

@Composable
private fun PillChip(p: DockPills.Pill) {
    Row(
        Modifier.height(60.dp).clip(RoundedCornerShape(30.dp)).background(C.surface2).padding(start = 18.dp, end = 21.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(15.dp).clip(CircleShape).background(p.dot))
        Text(p.text, style = ts(16.sp(), C.text, FontWeight.Medium), maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

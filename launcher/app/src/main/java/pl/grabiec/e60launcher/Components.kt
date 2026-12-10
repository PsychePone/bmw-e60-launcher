package pl.grabiec.e60launcher

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Pozycjonowanie absolutne jak w FigCrafcie (x, y w px projektu). */
fun Modifier.at(x: Number, y: Number) = this.offset(x.toFloat().dp, y.toFloat().dp)

/** Klik bez ripple, z własnym stanem "pressed". */
@Composable
fun Modifier.press(onClick: () -> Unit): Modifier = press(onClick, null)

/** Klik (i przytrzymanie) bez ripple; ten sam element jest celem gałki (`knobItem`, bieżący blok). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.press(onClick: () -> Unit, onLongClick: (() -> Unit)?, radius: Dp = 16.dp): Modifier {
    val src = remember { MutableInteractionSource() }
    return this.knobItem(onClick, onLongClick, radius)
        .combinedClickable(interactionSource = src, indication = null, onLongClick = onLongClick, onClick = onClick)
}

@Composable
fun pressedState(src: MutableInteractionSource) = src.collectIsPressedAsState()

/*
 * Układ z mapą (FigCraft, strona „układ z mapą”, 18.11.2026): lewy kafel 640×400 = launcher,
 * prawy kafel 640×400 = okno mapy, oba do krawędzi i do docka, bez zaokrągleń i odstępów.
 * W przestrzeni projektowej (×1,5): lewy kafel 0..960 × 0..600, mapa 960..1920 × 0..600.
 */
const val TILE_W = 960f
const val TILE_H = 600f

/**
 * Karta panelu od lewej i górnej krawędzi ekranu do mapy i docka, bez zaokrągleń (autor, 18.11.2026).
 * Treść zostaje w układzie starej karty: pudełko innerW od (24, 24), jak w ramkach FigCrafta sprzed układu
 * z kaflami. `outerW` = panelWidth × 1,5 (jednostki projektu). **Pudełko sięga do docka (576, nie 552 jak stara
 * karta)** – autor 24.11.2026: auto i listy kończyły się 16 px nad dockiem. Sceny 3D trzymają kadr z projektu
 * (karta 552) i tylko rysują dalej w dół: [CARD_REF_FRAC]. Wystająca treść przycinana na krawędzi panelu.
 */
@Composable
fun EdgeCard(outerW: Float, innerW: Float, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) =
    Box(Modifier.at(0, 0).width(outerW.dp).height(TILE_H.dp).clipToBounds().background(C.surface)) {
        Box(Modifier.at(24, 24).width(innerW.dp).height((TILE_H - 24).dp), content = content)
    }

/** Jaka część wysokości płótna 3D na karcie to kadr z projektu (karta 552 z 576 do docka) – SeatShot / CabinShot / CarScene. */
const val CARD_REF_FRAC = 552f / 576f

/** Lewy kafel ekranu (tło `surface`, przycina zawartość). */
@Composable
fun LeftTile(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) =
    Box(modifier.at(0, 0).width(TILE_W.dp).height(TILE_H.dp).background(C.surface).clipToBounds(), content = content)

/**
 * Gałka poziomu (Komfort/Nawiew): łuk 270°, poziom = wypełniona część.
 * segments > 0 → łuk dzielony na segmenty (fotel).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LevelGauge(
    icon: Int,
    level: Int,
    max: Int,
    modifier: Modifier = Modifier,
    color: Color = C.text,
    dim: Boolean = false,
    segments: Int = 0,
    size: Dp = 88.dp,
    badge: String? = null,
    onLongClick: (() -> Unit)? = null,
    /** Gałka: klik wchodzi w poziom wartości, obrót ustawia 0..max (null = gałka tylko klika jak palec). */
    onSet: ((Int) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(if (pressed) C.surface2 else Color.Transparent)
            .knobItem(onClick, onLongClick, radius = size, onAdjust = onSet?.let { set -> { n: Int -> set((level + n).coerceIn(0, max)) } })
            .combinedClickable(interactionSource = src, indication = null, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size)) {
            val sw = 4.dp.toPx()
            val inset = sw / 2 + 4.dp.toPx()
            val tl = Offset(inset, inset)
            val sz = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            val active = if (dim) color.copy(alpha = 0.35f) else color
            if (segments > 0) {
                val gap = 10f
                val seg = (270f - gap * (segments - 1)) / segments
                for (i in 0 until segments) {
                    drawArc(
                        if (i < level) active else C.track, 135f + i * (seg + gap), seg, false, tl, sz,
                        style = Stroke(sw, cap = StrokeCap.Round)
                    )
                }
            } else {
                drawArc(C.track, 135f, 270f, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
                if (level > 0) drawArc(
                    active, 135f, 270f * level / max, false, tl, sz,
                    style = Stroke(sw, cap = StrokeCap.Round)
                )
            }
        }
        Icon(androidx.compose.ui.res.painterResource(icon), null, tint = if (dim) C.text3 else C.text, modifier = Modifier.size(size * 0.45f))
        if (badge != null) {
            androidx.compose.material3.Text(
                badge, style = ts(14.sp(), C.text2, androidx.compose.ui.text.font.FontWeight.Medium),
                modifier = Modifier.align(Alignment.BottomCenter).offset(y = (-6).dp)
            )
        }
    }
}

/** Kafel 88×88 w docku. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DockTile(icon: Int, active: Boolean, onLongClick: (() -> Unit)? = null, badge: Color? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    Box(
        Modifier
            .size(88.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(
                when {
                    pressed -> C.track
                    active -> C.surface2
                    else -> Color.Transparent
                }
            )
            .knobItem(onClick, onLongClick, radius = 22.dp)
            .combinedClickable(interactionSource = src, indication = null, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(androidx.compose.ui.res.painterResource(icon), null, tint = C.text, modifier = Modifier.size(40.dp))
        // Z4 (docs/12): kropka – aktywne ostrzeżenia auta (czerwona, gdy któreś jest czerwone)
        if (badge != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp).size(16.dp)
            .clip(androidx.compose.foundation.shape.CircleShape).background(badge))
    }
}

fun Int.sp() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Sp)

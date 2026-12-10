package pl.grabiec.e60launcher

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Tokeny z FigCrafta (kolekcja „Kolory”, tryby Ciemny / Jasny). [light] przełącza motyw całego launchera
 * (Ustawienia › Wygląd, MainActivity.applyTheme); odczyt koloru w Compose odświeża ekran przy zmianie.
 */
object C {
    var light by mutableStateOf(false)
    private fun pick(dark: Long, bright: Long) = Color(if (light) bright else dark)
    val bg get() = pick(0xFF201E1C, 0xFFFFFFFF)
    val surface get() = pick(0xFF2A2826, 0xFFF4F4F4)
    val surface2 get() = pick(0xFF35322F, 0xFFE6E7E9)
    val track get() = pick(0xFF3F3C38, 0xFFD0D1D2)
    val text get() = pick(0xFFF3F1EE, 0xFF171A20)
    val text2 get() = pick(0xFFB5B0A9, 0xFF393C41)
    val text3 get() = pick(0xFF918C85, 0xFF5C5E62)
    val accent = Color(0xFF3E6AE1)
    val accentPressed = Color(0xFF2E52B8)
    val onAccent = Color.White
    // jasny: biały – w FigCraft zmienna `dock` miała ten sam kolor co karty (#F4F4F4), dock się nie odcinał (Piotr, 19.11.2026)
    val dock get() = pick(0xFF181715, 0xFFFFFFFF)
    val heat get() = pick(0xFFE8833A, 0xFFD9702A)
    val warning get() = pick(0xFFE8B23A, 0xFFB7791F)
    val critical get() = pick(0xFFE5534B, 0xFFC93C35)   // czerwony priorytet Check Control (propozycja, zmienna `critical`)
    val mapBg get() = pick(0xFF1A1917, 0xFFEDEEF0)
    val mapBlock get() = pick(0xFF22201E, 0xFFE3E5E8)
    val mapPark get() = pick(0xFF1E221D, 0xFFDCEBDD)
    val mapWater get() = pick(0xFF16191C, 0xFFD3DEEC)
    val mapRoad get() = pick(0xFF2B2926, 0xFFFFFFFF)
    val mapRoadMajor get() = pick(0xFF3A3732, 0xFFD0D1D2)
    /** Tło kafla mapy przed pierwszą klatką Google Maps (ciemne / jasne jak mapa w danym motywie). */
    val mapCover get() = pick(0xFF1B1D20, 0xFFEDEEF0)
}

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
)

/**
 * Radio ma 1280×480. Układ liczymy w siatce 1920×720 (×1,5), a rozmiary tekstu
 * podajemy w px ekranu 1280×480 (skala typograficzna z FigCrafta: 14/16/18/24/32).
 */
const val TEXT_SCALE = 1.5f

fun ts(size: TextUnit, color: Color = C.text, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Inter, fontSize = size * TEXT_SCALE, color = color, fontWeight = weight, lineHeight = size * TEXT_SCALE * 1.2f)

const val DESIGN_W = 1920f
const val DESIGN_H = 720f

/**
 * Płótno projektowe 1920×720: 1 dp = 1 px z FigCrafta, przeskalowane do ekranu
 * (na radiu 1920×720 skala = 1, na telefonie dopasowane z czarnymi pasami).
 */
@Composable
fun DesignCanvas(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(C.dock)) {
        val d = LocalDensity.current
        val wPx = with(d) { maxWidth.toPx() }
        val hPx = with(d) { maxHeight.toPx() }
        val scale = minOf(wPx / DESIGN_W, hPx / DESIGN_H)
        CompositionLocalProvider(LocalDensity provides Density(scale, 1f)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(Modifier.requiredSize(DESIGN_W.dp, DESIGN_H.dp).background(C.bg)) { content() }
            }
        }
    }
}

@Suppress("unused")
val Number.px get() = this.toFloat().sp

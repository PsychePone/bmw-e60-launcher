package pl.grabiec.e60launcher

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Ekran postoju z autem 3D (autor, 20.11.2026; FigCraft „Postój – wsiadanie” / „Postój – wysiadanie”, docs/09 8s).
 * Wyzwalacz – tylko stan silnika (drzwi odpadają: wyjęcie kluczyka gasi radio):
 *  - [Park.HELLO]: radio wstało, silnik nie pracuje – „Dzień dobry”, stan przed jazdą; znika po odpaleniu silnika,
 *  - [Park.BYE]: silnik zgaszony, kluczyk jeszcze w stacyjce – „Do zobaczenia”, podsumowanie podróży.
 * Dotyk, gałka albo „Pełny widok ›” – od razu Start; ekran nie wraca do następnej zmiany stanu silnika (MainActivity).
 */
enum class Park { HELLO, BYE }

/** Dane ekranu postoju – liczone w MainActivity z CarData, Computer, Climate i pogody. */
data class ParkData(
    val title: String,
    val subtitle: String,
    /** Cztery wartości (etykieta, wartość, jednostka) w siatce 2×2. */
    val stats: List<Triple<String, String, String>>,
    /** Ostrzeżenie (pasek żółty) albo null. */
    val warning: String?,
    /** Dolny wiersz: Webasto, pogoda, Check Control. */
    val footer: String,
)

@Composable
fun ParkScreen(d: ParkData, onDismiss: () -> Unit) {
    // każdy dotyk zamyka (obserwacja bez przechwytywania – przycisk działa normalnie)
    Box(
        Modifier.fillMaxSize().background(C.surface).pointerInput(Unit) {
            awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); onDismiss() }
        }
    ) {
        // Auto 3D po lewej (0..930), dane od 960 (ramka FigCrafta: auto 20..580, tekst od 640 w px 1280);
        // własny kadr (CarFraming.PARK) – całe auto, nie ucięte jak na karcie Auto.
        Box(Modifier.at(0, 0).width(930.dp).height(TILE_H.dp)) {
            CarScene(Modifier.fillMaxSize(), framing = CarFraming.PARK) {
                Image(painterResource(R.drawable.e60_34), null, contentScale = ContentScale.FillBounds,
                    modifier = Modifier.at(60, 70).width(810.dp).height(510.dp))
            }
        }
        Column(Modifier.at(960, 56).width(904.dp)) {
            Text(d.title, style = ts(32.sp(), weight = FontWeight.Medium))
            Spacer(Modifier.height(6.dp))
            Text(d.subtitle, style = ts(16.sp(), C.text3))
            Spacer(Modifier.height(36.dp))
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                d.stats.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                        row.forEach { (label, value, unit) ->
                            Column(Modifier.width(354.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(label, style = ts(14.sp(), C.text3, FontWeight.Medium))
                                ValueWithUnit(value, unit, 24)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(30.dp))
            if (d.warning != null) Row(
                Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(16.dp)).background(C.surface2),
            ) {
                Box(Modifier.width(6.dp).height(72.dp).background(C.warning))
                Text(d.warning, style = ts(18.sp(), weight = FontWeight.Medium), maxLines = 1,
                    modifier = Modifier.padding(start = 24.dp, top = 22.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text(d.footer, style = ts(16.sp(), C.text2), maxLines = 1)
        }
        PrimaryButton("Pełny widok  ›", Modifier.at(1920 - 56 - 285, 56).width(285.dp), accent = true, onClick = onDismiss)
    }
}

/** Powitanie wg pory dnia (od 18:00 do 4:59 – wieczór). */
fun greeting(hour: Int) = if (hour >= 18 || hour < 5) "Dobry wieczór" else "Dzień dobry"

package pl.grabiec.e60launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/*
 * Pogoda na Komforcie (autor, 20.11.2026): mała karta w lewym dolnym rogu karty (nie blok pod Webasto – „za dużo
 * miejsca, wciśnięty na siłę”), klik = popup z prognozą nad kartą. FigCraft: „Komfort – pogoda”, „… prognoza (popup)”.
 * Jednostki 1920 (projekt × 1,5).
 */

/** Karta 234×72: ikona, „4° pochmurno”, „Deszcz od 15:00” (akcent) / „Bez opadów”. Temperatura z auta, gdy jest. */
@Composable
fun WeatherCard(d: Weather.Data, outsideC: Float?, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val u = UnitPrefs.current
    val t = Math.round(u.temp(outsideC ?: d.tempC))
    val line2 = Weather.precipLine(d)
    val rainy = line2 != "Bez opadów"
    Row(
        modifier.width(234.dp).height(72.dp).clip(RoundedCornerShape(16.dp)).background(if (selected) C.accent else C.surface2)
            .knobItem(onClick).clickable(remember { MutableInteractionSource() }, null, onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(Weather.icon(d.code, d.day), null, tint = if (selected) C.onAccent else C.text2, modifier = Modifier.size(36.dp))
        Column {
            Text("$t° ${Weather.describe(d.code)}", style = ts(14.sp(), if (selected) C.onAccent else C.text, FontWeight.Medium), maxLines = 1)
            Text(line2, style = ts(12.sp(), when { selected -> C.onAccent; rainy -> C.accent; else -> C.text3 }), maxLines = 1)
        }
    }
}

/** Popup nad kartą: 6 godzin + 2 dni; ostrzeżenie o oblodzeniu na żółto. Wstecz / MENU / ✕ / klik obok zamyka. */
@Composable
fun WeatherPopup(d: Weather.Data, modifier: Modifier, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    val u = UnitPrefs.current
    fun deg(c: Float) = "${Math.round(u.temp(c))}°"
    KnobBlock("popup", Modifier.fillMaxSize(), modal = true, frame = false) { km ->
        Box(km.background(Color.Black.copy(alpha = 0.18f))
            .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss)) {
            Column(
                modifier.width(780.dp).shadow(24.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
                    .background(C.surface).clickable(remember { MutableInteractionSource() }, null) {}.padding(28.dp),
            ) {
                Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Pogoda", style = ts(20.sp(), weight = FontWeight.Medium), modifier = Modifier.weight(1f))
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(C.surface2)
                        .knobItem(onDismiss).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss),
                        contentAlignment = Alignment.Center) { Text("✕", style = ts(20.sp(), C.text2, FontWeight.Medium)) }
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    d.hours.forEachIndexed { i, h ->
                        Column(
                            Modifier.width(108.dp).clip(RoundedCornerShape(16.dp)).background(if (i == 0) C.surface2 else Color.Transparent)
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(h.label, style = ts(14.sp(), C.text3))
                            Icon(Weather.icon(h.code, h.day), null, tint = if (h.precipMm >= 0.1f) C.accent else C.text2, modifier = Modifier.size(40.dp))
                            Text(deg(h.tempC), style = ts(16.sp(), weight = FontWeight.Medium))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                d.days.forEach { day ->
                    val ice = day.minC <= 0f
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(day.label, style = ts(16.sp(), weight = FontWeight.Medium), modifier = Modifier.width(118.dp))
                        Text("${deg(day.minC)} / ${deg(day.maxC)}", style = ts(16.sp(), C.text2), modifier = Modifier.width(150.dp))
                        Text(Weather.describe(day.code) + if (ice) " – możliwe oblodzenie" else "",
                            style = ts(14.sp(), if (ice) C.warning else C.text3), textAlign = TextAlign.Start, maxLines = 1)
                    }
                }
            }
        }
    }
}

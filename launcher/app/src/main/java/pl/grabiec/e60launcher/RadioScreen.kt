package pl.grabiec.e60launcher

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Pakiet tunera KSW (FM / AM) – docs/08 „Skąd dane i sterowanie”. */
const val KSW_RADIO_PKG = "com.szchoiceway.radio"

/**
 * Radio FM / AM (tuner KSW) – rozmiar M (760, mapa obok), układ wg ramki FigCrafta `Radio – M` (19.11.2026),
 * pierwsza wersja w kodzie.
 *
 * Dane: tekst stacji z EventCenter (`getValidModeTitleInfor` / `Artist`, CarData.sourceTitle) – częstotliwości
 * i listy stacji EventCenter w tym firmware nie podaje (odczyty to zaślepki, docs/08). Sterowanie: `sendRadioKey`
 * (EventCenter → MCU `02 k`): szukanie, krok częstotliwości, FM / AM, pamięci 1–6 (klik = wybór, przytrzymanie = zapis).
 * **Niesprawdzone w aucie** – czy tuner KSW gra i czy podpięta jest antena (docs/09 1.7a). Zapas: przycisk otwiera
 * aplikację radia KSW na pełnym ekranie nad dockiem.
 */
@Composable
fun RadioScreen(car: CarData, onOpenApp: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val installed = remember(ctx) { isInstalled(ctx) }
    val station = car.sourceTitle?.takeIf { it.isNotBlank() }
    val info = car.sourceArtist?.takeIf { it.isNotBlank() }
    Box(Modifier.fillMaxSize()) {
        EdgeCard(1140f, 1140f - 25.5f) {
            BackButton("Start", Modifier.at(32, 32), onBack)
            Text("Radio", style = ts(24.sp(), weight = FontWeight.Medium), modifier = Modifier.at(214, 46))
            Row(Modifier.at(1140 - 32 - 2 * 120 - 12, 32), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Chip("FM") { car.radioKey(RADIO_FM) }
                Chip("AM") { car.radioKey(RADIO_AM) }
            }

            Column(Modifier.at(32, 140).width(1060.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(station ?: if (installed) "Brak danych z tunera" else "Brak aplikacji radia KSW",
                    style = ts(32.sp(), weight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(info ?: if (installed) "Stacja pojawi się po włączeniu radia KSW" else "Na tym urządzeniu nie ma tunera",
                    style = ts(18.sp(), C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            // szukanie i krok częstotliwości
            Row(Modifier.at(32, 270), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Chip("◀◀  Szukaj", wide = true) { car.radioKey(RADIO_SEEK_DOWN) }
                Chip("−", small = true) { car.radioKey(RADIO_FREQ_DOWN) }
                Chip("+", small = true) { car.radioKey(RADIO_FREQ_UP) }
                Chip("Szukaj  ▶▶", wide = true) { car.radioKey(RADIO_SEEK_UP) }
            }

            // pamięci 1–6: klik = wybór, przytrzymanie = zapis bieżącej stacji
            Row(Modifier.at(32, 380), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for (n in 1..6) Box(
                    Modifier.size(160.dp, 84.dp).clip(RoundedCornerShape(16.dp)).background(C.surface2)
                        .press({ car.radioKey(n) }, { car.radioKey(RADIO_SAVE_BASE + n) }),
                    contentAlignment = Alignment.Center,
                ) { Text("$n", style = ts(24.sp(), weight = FontWeight.Medium)) }
            }
            Text("Przytrzymaj numer, żeby zapisać bieżącą stację", style = ts(14.sp(), C.text3), modifier = Modifier.at(32, 484))

            if (installed) Box(
                Modifier.at(1140 - 32 - 360, 520 - 8).width(360.dp).height(64.dp).clip(RoundedCornerShape(16.dp)).background(C.surface2)
                    .press(onOpenApp),
                contentAlignment = Alignment.Center,
            ) { Text("Aplikacja radia KSW ›", style = ts(16.sp(), weight = FontWeight.Medium)) }
        }
    }
}

@Composable
private fun Chip(label: String, wide: Boolean = false, small: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.width(if (wide) 260.dp else if (small) 96.dp else 120.dp).height(72.dp).clip(RoundedCornerShape(16.dp))
            .background(C.surface2).press(onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = ts(18.sp(), weight = FontWeight.Medium)) }
}

private fun isInstalled(ctx: Context) = try { ctx.packageManager.getPackageInfo(KSW_RADIO_PKG, 0); true } catch (_: Exception) { false }

// Kody sendRadioKey z CustomerUI (com.zqh.zxwlib.utils.EventUtils, docs/08)
const val RADIO_SEEK_UP = 16
const val RADIO_SEEK_DOWN = 17
const val RADIO_FREQ_UP = 14
const val RADIO_FREQ_DOWN = 15
const val RADIO_FM = 30
const val RADIO_AM = 31
/** 7–12 = zapis do pamięci 1–6 (długie naciśnięcie). */
const val RADIO_SAVE_BASE = 6

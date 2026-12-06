package pl.grabiec.e60launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Wspólne elementy podstron (Komfort › Fotel, Auto › Ustawienia). Odpowiedniki
 * komponentów z FigCrafta, wymiary ×1,5 (siatka 1920×720):
 *   Przycisk/Główny -> BackButton, Lista/Wiersz -> ListRow, Opcja -> OptionChip.
 */

@Composable
internal fun pressSource(): Pair<MutableInteractionSource, Boolean> {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    return src to pressed
}

/** „‹  Komfort" – powrót do ekranu-rodzica. */
@Composable
fun BackButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val (src, pressed) = pressSource()
    Box(
        modifier.height(72.dp).clip(RoundedCornerShape(16.dp)).background(if (pressed) C.track else C.surface2)
            .knobItem(onClick).clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) { Text("‹  $label", style = ts(18.sp(), weight = FontWeight.Medium)) }
}

/** Przycisk/Główny: 72 px, tło surface-2; `accent` = wariant Focus (główna akcja ekranu). */
@Composable
fun PrimaryButton(label: String, modifier: Modifier = Modifier, accent: Boolean = false, onClick: () -> Unit) {
    val (src, pressed) = pressSource()
    val bg = when {
        accent -> if (pressed) C.accentPressed else C.accent
        pressed -> C.track
        else -> C.surface2
    }
    Box(
        modifier.height(72.dp).clip(RoundedCornerShape(16.dp)).background(bg)
            .knobItem(onClick).clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = ts(18.sp(), if (accent) C.onAccent else C.text, FontWeight.Medium), maxLines = 1) }
}

/** Nagłówek podstrony: przycisk wstecz + tytuł. */
@Composable
fun SubHeader(back: String, title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        BackButton(back, onClick = onBack)
        Spacer(Modifier.width(24.dp))
        Text(title, style = ts(24.sp(), weight = FontWeight.Medium))
    }
}

/** Etykieta sekcji (16, Medium, text-3). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, style = ts(16.sp(), C.text3, FontWeight.Medium), modifier = modifier)

/** Wiersz listy 72 px: etykieta i wartość; zaznaczony = akcent. */
@Composable
fun ListRow(label: String, value: String = "", selected: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    val (src, pressed) = pressSource()
    val bg = when {
        selected -> if (pressed) C.accentPressed else C.accent
        pressed -> C.track
        else -> C.surface2
    }
    Row(
        modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(16.dp)).background(bg)
            .knobItem(onClick).clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(label, style = ts(18.sp(), if (selected) C.onAccent else C.text), maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) Text(value, style = ts(18.sp(), if (selected) C.onAccent else C.text2, FontWeight.Medium))
    }
}

/** Opcja z grupy jednokrotnego wyboru; wybrana ma tło i wskaźnik w kolorze akcentu. */
@Composable
fun OptionChip(label: String, selected: Boolean, width: Dp = 300.dp, onClick: () -> Unit) {
    val (src, pressed) = pressSource()
    Box(
        Modifier.width(width).height(72.dp).clip(RoundedCornerShape(16.dp))
            .background(if (pressed) C.track else if (selected) C.surface2 else Color.Transparent)
            .knobItem(onClick).clickable(interactionSource = src, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ts(16.sp(), if (selected) C.text else C.text2, FontWeight.Medium))
        if (selected) Box(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp).size(32.dp, 4.dp)
                .clip(RoundedCornerShape(2.dp)).background(C.accent)
        )
    }
}

/** Rząd opcji, odstęp 12 px. */
@Composable
fun OptionGroup(options: List<String>, selected: Int, width: Dp = 300.dp, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        options.forEachIndexed { i, o -> OptionChip(o, i == selected, width) { onSelect(i) } }
    }
}

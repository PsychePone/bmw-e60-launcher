package pl.grabiec.e60launcher

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/*
 * System powiadomień wg projektu `docs/12-powiadomienia.md` (autor zaakceptował 19.11.2026, ramki FigCraft y 5796).
 * Strefy: Z0 krytyczne (środek, przyciemnienie, przejmuje gałkę), Z1 auto (lewy górny róg), Z2 potwierdzenie
 * (pigułka nad dockiem, 2 s), Z3 zdarzenia (prawy górny róg), Z4 dock (kropka na kafelku Auto, nawigacja zamiast
 * „Teraz gra” przy schowanej mapie – MapAndDock.kt). W strefie widać jedną kartę – najważniejszą.
 */
enum class NZone { CRITICAL, CAR, CONFIRM, EVENT }
enum class NLevel { RED, YELLOW, INFO }

data class Note(
    val key: String,
    val zone: NZone,
    val level: NLevel,
    val title: String,
    val detail: String? = null,
    /** Karta widoczna tak długo (ms); null = do usunięcia (clear) albo zwinięcia przez kierowcę. */
    val showMs: Long? = null,
    /** Zostaje na liście po zniknięciu karty (kropka na kafelku Auto) – ostrzeżenia auta. */
    val keep: Boolean = false,
    /** W jeździe pokazać tylko tytuł (wiadomości: nadawca bez treści). */
    val hideDetailWhileDriving: Boolean = false,
    val icon: Bitmap? = null,
    val onClick: (() -> Unit)? = null,
    val at: Long = SystemClock.uptimeMillis(),
)

object Notifier {
    val notes = mutableStateListOf<Note>()
    /** Klucze kart zwiniętych przez kierowcę (dotyk / MENU) – zostają jako kropka. */
    private val collapsed = mutableStateListOf<String>()
    /** Prędkość (km/h) – reguły w jeździe; ustawia MainActivity. */
    var speed by mutableStateOf(0)

    fun post(n: Note) {
        val old = notes.indexOfFirst { it.key == n.key }
        if (old >= 0) {
            val o = notes[old]
            // ta sama treść – bez ponownego pokazywania (np. CC co kilka sekund z magistrali)
            if (o.title == n.title && o.detail == n.detail && o.level == n.level) return
            notes[old] = n
        } else notes.add(n)
        collapsed.remove(n.key)
        Log.i("E60Note", "${n.zone} ${n.level}: ${n.title}${n.detail?.let { " – $it" } ?: ""}")
    }

    fun clear(key: String) { notes.removeAll { it.key == key }; collapsed.remove(key) }
    fun clearPrefix(prefix: String, keep: Set<String> = emptySet()) {
        notes.removeAll { it.key.startsWith(prefix) && it.key !in keep }
    }
    fun collapse(key: String) {
        val n = notes.firstOrNull { it.key == key } ?: return
        if (n.keep) { if (key !in collapsed) collapsed.add(key) } else clear(key)
    }

    private fun visible(n: Note, now: Long) = n.key !in collapsed && (n.showMs == null || now - n.at < n.showMs)

    /** Najważniejsza widoczna karta strefy: czerwone przed żółtymi, potem najnowsza. */
    fun top(zone: NZone, now: Long): Note? = notes.filter { it.zone == zone && visible(it, now) }
        .sortedWith(compareBy<Note> { it.level.ordinal }.thenByDescending { it.at }).firstOrNull()

    fun more(zone: NZone, now: Long) = (notes.count { it.zone == zone && visible(it, now) } - 1).coerceAtLeast(0)

    /** Kropka na kafelku Auto (Z4): ostrzeżenia auta, także po zniknięciu karty. */
    val carCount get() = notes.count { (it.zone == NZone.CAR || it.zone == NZone.CRITICAL) && it.keep }
    val carRed get() = notes.any { (it.zone == NZone.CAR || it.zone == NZone.CRITICAL) && it.level == NLevel.RED && it.keep }

    /** Usuwa przeterminowane karty bez `keep` (Z2, Z3). */
    fun sweep(now: Long) { notes.removeAll { !it.keep && it.showMs != null && now - it.at >= it.showMs } }

    const val CAR_YELLOW_MS = 8_000L
    const val CONFIRM_MS = 2_000L
    const val EVENT_MS = 6_000L
}

/** Nakładka ze strefami Z0–Z3 (nad treścią, pod popupami). Pozycje w jednostkach projektu 1920×720. */
@Composable
fun NotificationOverlay() {
    var now by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(250); now = SystemClock.uptimeMillis(); Notifier.sweep(now) } }
    val driving = Notifier.speed > 5
    Box(Modifier.fillMaxSize()) {
        // Z1 – auto: lewy górny róg
        AnimatedContent(Notifier.top(NZone.CAR, now), Modifier.at(18, 18),
            transitionSpec = { (slideInVertically(tween(200)) { -it } + fadeIn(tween(200))) togetherWith fadeOut(tween(150)) },
            contentKey = { it?.key }, label = "z1") { n ->
            if (n != null) NoteCard(n, 588f, Notifier.more(NZone.CAR, now), driving)
        }
        // Z3 – zdarzenia: prawy górny róg
        AnimatedContent(Notifier.top(NZone.EVENT, now), Modifier.at(1920 - 18 - 600, 18),
            transitionSpec = { (slideInHorizontally(tween(200)) { it } + fadeIn(tween(200))) togetherWith (slideOutHorizontally(tween(150)) { it } + fadeOut(tween(150))) },
            contentKey = { it?.key }, label = "z3") { n ->
            if (n != null) NoteCard(n, 600f, Notifier.more(NZone.EVENT, now), driving)
        }
        // Z2 – potwierdzenie: pigułka nad dockiem, na środku
        Box(Modifier.at(0, 0).width(1920.dp).height((TILE_H - 18).dp), contentAlignment = Alignment.BottomCenter) {
            AnimatedContent(Notifier.top(NZone.CONFIRM, now),
                transitionSpec = { (slideInVertically(tween(200)) { it / 2 } + fadeIn(tween(200))) togetherWith (slideOutVertically(tween(150)) { it / 2 } + fadeOut(tween(150))) },
                contentKey = { it?.key + it?.at }, label = "z2") { n ->
                if (n != null) ConfirmPill(n)
            }
        }
        // Z0 – krytyczne: środek, przyciemnienie, gałka
        Notifier.top(NZone.CRITICAL, now)?.let { CriticalCard(it) }
    }
}

@Composable
private fun NoteCard(n: Note, w: Float, more: Int, driving: Boolean) {
    val bar = when (n.level) { NLevel.RED -> C.critical; NLevel.YELLOW -> C.warning; NLevel.INFO -> Color.Transparent }
    Row(
        Modifier.width(w.dp).height(IntrinsicSize.Min).shadow(18.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
            .background(C.surface2)
            .clickable(remember { MutableInteractionSource() }, null) { n.onClick?.invoke(); Notifier.collapse(n.key) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(8.dp).fillMaxHeight().background(bar))
        Row(Modifier.padding(start = 20.dp, end = 24.dp, top = 18.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            when {
                n.icon != null -> Image(n.icon.asImageBitmap(), null, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                n.level != NLevel.INFO -> Icon(Icons.Outlined.WarningAmber, null, tint = bar, modifier = Modifier.size(40.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(n.title, style = ts(18.sp(), weight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
                val d = n.detail?.takeUnless { driving && n.hideDetailWhileDriving }
                if (d != null) Text(d, style = ts(14.sp(), C.text2), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (more > 0) Text("+$more", style = ts(14.sp(), C.text3, FontWeight.Medium))
        }
    }
}

@Composable
private fun ConfirmPill(n: Note) {
    Row(
        Modifier.wrapContentSize().shadow(18.dp, RoundedCornerShape(42.dp)).clip(RoundedCornerShape(42.dp)).background(C.surface2)
            .padding(horizontal = 36.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(n.title, style = ts(22.sp(), weight = FontWeight.Medium))
        n.detail?.let { Text(it, style = ts(16.sp(), C.text2, FontWeight.Medium)) }
    }
}

/** Z0: przyciemnienie + karta na środku; przejmuje gałkę (klik „Rozumiem” / MENU zwija do kropki na Auto). */
@Composable
private fun CriticalCard(n: Note) {
    BackHandler { Notifier.collapse(n.key) }
    KnobBlock("powiadomienie", modal = true, frame = false) { km ->
        Box(km.at(0, 0).width(1920.dp).height(TILE_H.dp).background(Color.Black.copy(alpha = 0.45f))
            .clickable(remember { MutableInteractionSource() }, null) {}, contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(960.dp).shadow(30.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
                    .background(C.surface2).padding(42.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Icon(Icons.Outlined.WarningAmber, null, tint = C.critical, modifier = Modifier.size(60.dp))
                    Text(n.title, style = ts(24.sp(), weight = FontWeight.Medium))
                }
                n.detail?.let { Text(it, style = ts(18.sp(), C.text2)) }
                Box(Modifier.clip(RoundedCornerShape(16.dp)).background(C.critical).press { Notifier.collapse(n.key) }
                    .padding(horizontal = 36.dp, vertical = 18.dp)) {
                    Text("Rozumiem", style = ts(16.sp(), C.onAccent, FontWeight.Medium))
                }
            }
        }
    }
}

package pl.grabiec.e60launcher

import androidx.compose.foundation.clickable
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.TurnRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun StartScreen(media: MediaRepo, showNav: Boolean = true, expanded: Boolean = false, onRadio: () -> Unit = {}, onExpand: (Boolean) -> Unit = {}) {
    Box(Modifier.fillMaxSize()) {
        MusicCard(media, expanded = expanded, onRadio = onRadio, onExpand = onExpand)
        // Karta nawigacji tylko nad MapLibre – Google Maps w kaflu pokazuje prowadzenie samo.
        if (showNav) NavRepo.current?.let { NavOverlay(it, Modifier.at(648, 24)) }
    }
}

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * Karta muzyki na Starcie. Fokus (klik w tło karty albo fokus gałki) powiększa ją z 416 do 760 px, a mapa
 * zwęża się z tą samą animacją (panelWidth, Piotr 19.11.2026); ponowny klik albo Wstecz zmniejsza.
 */
@Composable
fun MusicCard(media: MediaRepo, modifier: Modifier = Modifier, expanded: Boolean = false, onRadio: () -> Unit = {}, onExpand: (Boolean) -> Unit = {}) {
    val ctx = LocalContext.current
    val np = media.shown
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(np?.playing) { while (np?.playing == true) { delay(500); tick++ } }
    // ta sama krzywa i czas co lewa krawędź mapy (MainActivity: mapX)
    val width by animateDpAsState(if (expanded) 1140.dp else 624.dp, tween(380, easing = FastOutSlowInEasing), label = "musicW")

    Column(
        // od krawędzi ekranu do mapy i docka, bez zaokrągleń; treść tam, gdzie w starej karcie
        modifier.width(width).height(TILE_H.dp).background(C.surface)
            .onFocusChanged { if (it.isFocused && !expanded) onExpand(true) }
            .focusable()
            // dotyk przełącza rozmiar; gałka nie: wejście w panel już daje 760, MENU wraca do 416
            // (karta jako element gałki podświetlała cały panel – emulator 19.11.2026)
            .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {
                if (media.hasAccess) onExpand(!expanded)
            }
            .padding(start = 56.dp, top = 56.dp, end = 32.dp, bottom = 56.dp)
    ) {
        if (!media.hasAccess) {
            Text("Muzyka", style = ts(24.sp(), weight = FontWeight.Medium))
            Spacer(Modifier.height(12.dp))
            Text(
                "Żeby widzieć, co gra na telefonie lub w Spotify, nadaj dostęp do powiadomień.",
                style = ts(18.sp(), C.text2)
            )
            Spacer(Modifier.height(32.dp))
            Box(
                Modifier.clip(RoundedCornerShape(12.dp)).background(C.accent)
                    .press { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .padding(horizontal = 28.dp, vertical = 18.dp)
            ) { Text("Nadaj dostęp", style = ts(18.sp(), C.onAccent, FontWeight.Medium)) }
            return@Column
        }
        val dur = np?.takeIf { it.timeKnown }?.durationMs ?: 0L
        val pos = run { tick; np?.currentPosition() ?: 0L }
        val frac = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
        Crossfade(expanded, animationSpec = tween(180), label = "musicLayout") { wide ->
            if (wide) Row(Modifier.fillMaxSize()) {
                Art(np, 456)
                Spacer(Modifier.width(48.dp))
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Text(np?.source ?: "", style = ts(16.sp(), C.text3), maxLines = 1, modifier = Modifier.weight(1f))
                        RadioButton(onRadio)
                    }
                    Spacer(Modifier.height(12.dp))
                    // kolejka z telefonu (BMW Link) – tylko gdy karta pokazuje właśnie utwór z telefonu
                    val next = if (E60Link.connected && np != null && np.title == E60Link.now?.title) E60Link.queue.take(3) else emptyList()
                    Text(np?.title?.ifBlank { null } ?: "Nic nie gra", style = ts(32.sp(), weight = FontWeight.Medium), maxLines = if (next.isEmpty()) 2 else 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Text(np?.artist ?: "Włącz muzykę w telefonie", style = ts(20.sp(), C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (next.isNotEmpty()) UpNext(next)
                    Spacer(Modifier.weight(1f))
                    Progress(frac, dur, pos)
                    Spacer(Modifier.height(24.dp))
                    Controls(media, np?.playing == true, Arrangement.Start)
                }
            } else Column(Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.Top) {
                    Art(np, 200)
                    Spacer(Modifier.width(24.dp))
                    Column(Modifier.padding(top = 8.dp)) {
                        Text(np?.source ?: "", style = ts(16.sp(), C.text3), maxLines = 1)
                    }
                }
                Spacer(Modifier.height(28.dp))
                Text(np?.title?.ifBlank { null } ?: "Nic nie gra", style = ts(24.sp(), weight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Text(np?.artist ?: "Włącz muzykę w telefonie", style = ts(18.sp(), C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(24.dp))
                Progress(frac, dur, pos)
                Spacer(Modifier.weight(1f))
                Controls(media, np?.playing == true, Arrangement.Center)
            }
        }
    }
}

/**
 * „Dalej” – trzy następne utwory z telefonu, w miejscu „Twoje playlisty” z ramki `Start – muzyka M: playlisty`
 * (te same kafelki 104×56, odstęp 14, podpis 14; ×1,5 na DesignCanvas). Dotknięcie = ten utwór w telefonie.
 */
@Composable
private fun UpNext(items: List<LinkQueueItem>) {
    Spacer(Modifier.height(16.dp))
    Text("Dalej", style = ts(14.sp(), C.text3))
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(21.dp)) {
        items.forEach { q ->
            Column(Modifier.width(156.dp)) {
                Box(Modifier.size(156.dp, 84.dp).clip(RoundedCornerShape(12.dp)).background(C.surface2).press { E60Link.playQueueItem(q.id) },
                    contentAlignment = Alignment.Center) {
                    val art = q.art
                    if (art != null) Image(art.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Icon(painterResource(R.drawable.ic_muzyka), null, tint = C.text3, modifier = Modifier.size(36.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text(q.title, style = ts(14.sp(), C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Wejście do radia FM / AM (Piotr, 19.11.2026): tylko w rozszerzonej karcie (760), w prawym górnym rogu –
 * w karcie 416 (rzut oka) go nie ma. Druga droga: kafel „Radio FM” na ekranie Aplikacje. Docelowo lista źródeł (docs/10).
 */
@Composable
private fun RadioButton(onRadio: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(16.dp)).background(C.surface2).press(onRadio)
            .padding(start = 14.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(R.drawable.ic_radio), null, tint = C.text, modifier = Modifier.size(28.dp))
        Text("Radio FM", style = ts(16.sp(), weight = FontWeight.Medium))
    }
}

@Composable
private fun Art(np: NowPlaying?, size: Int) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(16.dp)).background(C.surface2), contentAlignment = Alignment.Center) {
        val art = np?.art
        if (art != null) Image(art.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        // telefon przez BT: radio nie podaje okładki (AVRCP cover art nieobsługiwany w blink) – ikona Bluetooth
        else Icon(painterResource(if (np?.source == "Telefon") R.drawable.ic_bluetooth else R.drawable.ic_muzyka), null,
            tint = C.text3, modifier = Modifier.size((size * 0.36f).dp))
    }
}

@Composable
private fun Progress(frac: Float, dur: Long, pos: Long) {
    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(C.track)) {
        Box(Modifier.fillMaxWidth(frac).height(4.dp).background(C.text2))
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(if (dur > 0) fmt(pos) else "", style = ts(14.sp(), C.text3))
        Text(if (dur > 0) fmt(dur) else "", style = ts(14.sp(), C.text3))
    }
}

@Composable
private fun Controls(media: MediaRepo, playing: Boolean, arrangement: Arrangement.Horizontal) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = arrangement, verticalAlignment = Alignment.CenterVertically) {
        RoundBtn(R.drawable.ic_poprzedni, 72, false) { media.prev() }
        Spacer(Modifier.width(32.dp))
        RoundBtn(if (playing) R.drawable.ic_pauza else R.drawable.ic_odtworz, 96, true) { media.playPause() }
        Spacer(Modifier.width(32.dp))
        RoundBtn(R.drawable.ic_nastepny, 72, false) { media.next() }
    }
}

@Composable
private fun RoundBtn(icon: Int, size: Int, primary: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(if (primary) C.accent else C.surface2).press(onClick),
        contentAlignment = Alignment.Center
    ) { Icon(painterResource(icon), null, tint = if (primary) C.onAccent else C.text, modifier = Modifier.size((size * 0.42f).dp)) }
}

/** Nakładka nawigacji – manewr, odległość i ETA z powiadomienia Google Maps. */
@Composable
fun NavOverlay(nav: NavInfo, modifier: Modifier = Modifier) {
    Column(modifier.width(440.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.surface.copy(alpha = 0.96f)).padding(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)).background(C.accent), contentAlignment = Alignment.Center) {
                val ic = nav.icon
                if (ic != null) Image(ic.asImageBitmap(), null, Modifier.size(52.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.onAccent))
                else Icon(painterResource(R.drawable.ic_skret_prawo), null, tint = C.onAccent, modifier = Modifier.size(44.dp))
            }
            Spacer(Modifier.width(20.dp))
            Column {
                Text(nav.distance, style = ts(32.sp(), weight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(nav.street, style = ts(18.sp(), C.text2), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (nav.eta.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.clip(RoundedCornerShape(16.dp)).background(C.surface.copy(alpha = 0.96f)).padding(horizontal = 24.dp, vertical = 14.dp)) {
                Text(nav.eta, style = ts(18.sp(), C.text2))
            }
        }
    }
}

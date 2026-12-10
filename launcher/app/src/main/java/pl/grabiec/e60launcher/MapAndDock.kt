package pl.grabiec.e60launcher

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.layout.boundsInRoot
import android.os.SystemClock
import kotlinx.coroutines.delay
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot

/** Tło mapy – na razie statyczne (jak Mapa/Tło w FigCrafcie). Docelowo osmdroid/Mapsforge. */
@Composable
fun MapBackground(showPosition: Boolean = false) {
    Canvas(Modifier.fillMaxSize()) { scale(density, Offset.Zero) {
        drawRect(C.mapBg, Offset.Zero, Size(1920f, 720f))
        val water = Path().apply {
            moveTo(0f, 560f); lineTo(700f, 525f); lineTo(1300f, 505f); lineTo(1920f, 470f)
            lineTo(1920f, 720f); lineTo(0f, 720f); close()
        }
        drawPath(water, C.mapWater)
        val blocks = listOf(
            floatArrayOf(760f, 90f, 210f, 150f), floatArrayOf(1020f, 60f, 260f, 120f),
            floatArrayOf(1650f, 70f, 200f, 140f), floatArrayOf(840f, 290f, 240f, 110f),
            floatArrayOf(1620f, 260f, 230f, 100f), floatArrayOf(60f, 80f, 220f, 140f),
            floatArrayOf(340f, 300f, 240f, 90f),
        )
        blocks.forEach { drawRoundRect(C.mapBlock, Offset(it[0], it[1]), Size(it[2], it[3]), CornerRadius(6f)) }
        listOf(floatArrayOf(1400f, 110f, 180f, 200f), floatArrayOf(380f, 70f, 200f, 140f)).forEach {
            drawRoundRect(C.mapPark, Offset(it[0], it[1]), Size(it[2], it[3]), CornerRadius(6f))
        }
        fun road(x1: Float, y1: Float, x2: Float, y2: Float, w: Float, c: Color = C.mapRoad) =
            drawLine(c, Offset(x1, y1), Offset(x2, y2), w)
        road(0f, 155f, 1920f, 160f, 6f); road(728f, 0f, 730f, 720f, 6f); road(1160f, 0f, 1180f, 720f, 6f)
        road(1790f, 0f, 1800f, 720f, 6f); road(0f, 40f, 1920f, 60f, 10f); road(980f, 0f, 1000f, 720f, 10f)
        road(1600f, 0f, 1620f, 720f, 10f); road(0f, 420f, 1280f, 400f, 10f); road(1360f, 360f, 1920f, 340f, 10f)
        road(300f, 0f, 310f, 720f, 10f); road(620f, 0f, 626f, 720f, 6f)
        road(0f, 230f, 1920f, 260f, 22f, C.mapRoadMajor); road(1300f, 0f, 1340f, 720f, 22f, C.mapRoadMajor)
    } }
    if (showPosition) {
        Box(Modifier.at(1300, 330).size(56.dp).clip(RoundedCornerShape(28.dp)).background(C.accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Navigation, null, tint = C.accent, modifier = Modifier.size(34.dp))
        }
    }
}

@Composable
fun Dock(state: AppState, media: MediaRepo, onAndroidAuto: () -> Unit, pills: List<DockPills.Pill> = emptyList(),
         onOpenApp: (pkg: String, cls: String) -> Unit = { _, _ -> }) {
    val cl = state.climate
    // Blok gałki "dock": obrót po ekranach, klik wchodzi; przytrzymanie – skrót (Start → fokus muzyki, Komfort → fotel, Auto → komputer)
    KnobBlock("dock", Modifier.at(0, 600).width(1920.dp).height(120.dp), targets = DOCK_TARGETS) { km ->
    Box(km.background(C.dock)) {
    // pigułki stanu (olej, oblodzenie …) tuż za temperaturą kierowcy, poza układem docka – nie przesuwają ikon;
    // szerokość = wolne miejsce do grupy ikon (zmienia się z kaflem muzyki / nawigacji), nadmiar → „+N” (DockPillsRow)
    var iconsLeft by remember { mutableStateOf(0f) }
    val dens = androidx.compose.ui.platform.LocalDensity.current
    val pillsMax = with(dens) { iconsLeft.toDp() } - 186.dp - 24.dp
    DockPillsRow(pills, pillsMax, Modifier.align(Alignment.CenterStart).padding(start = 186.dp))
    Row(
        Modifier.fillMaxSize().padding(horizontal = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(cl.tempText(cl.tempDriver), style = ts(32.sp(), weight = FontWeight.Normal), modifier = Modifier.width(240.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.onGloballyPositioned { iconsLeft = it.positionInRoot().x }) {   // dock zaczyna się od x = 0
            DockTile(R.drawable.ic_start, state.screen == Screen.START, { state.screen = Screen.START; state.musicFocus = true }) { state.screen = Screen.START }
            // Z4 (docs/12): muzyka czy manewr nawigacji – zasady w DockPill.kt; klik w nawigację wraca do mapy
            val mapHidden = state.openApp != null || panelWidth(state.screen, state.sub, state.openApp, state.musicFocus, state.mapFocus) >= 1280
            val nav = NavRepo.current
            var tick by remember { mutableStateOf(0L) }
            LaunchedEffect(Unit) { while (true) { delay(1000); tick = SystemClock.uptimeMillis() } }
            val pill = run {
                tick
                val t = SystemClock.uptimeMillis()
                dockPill(DockPillInput(
                    onStart = state.screen == Screen.START && state.sub == null && state.openApp == null,
                    mapVisible = !mapHidden, navActive = nav != null,
                    navMeters = nav?.let { parseDistanceMeters(it.distance) }, navChangedAgoMs = t - NavRepo.changedAt,
                    musicPlaying = media.shown?.playing == true, musicTouchedAgoMs = t - media.touchedAt,
                ))
            }
            when (pill) {
                DockPill.NAV -> NavPill(nav!!) { state.openApp = null; state.sub = null }
                DockPill.MUSIC -> NowPlayingPill(media) { state.screen = Screen.START }
                DockPill.NONE -> {}
            }
            DockTile(R.drawable.ic_komfort, state.screen == Screen.KOMFORT, { state.screen = Screen.KOMFORT; state.open(Sub.SEAT_DRIVER) }) { state.screen = Screen.KOMFORT; Knob.enterSoon("kf_kierowca", "panel") }
            DockTile(R.drawable.ic_auto, state.screen == Screen.AUTO,
                onLongClick = { state.screen = Screen.AUTO; state.computerTab = 0; state.open(Sub.AUTO_COMPUTER) },
                badge = when { Notifier.carCount == 0 -> null; Notifier.carRed -> C.critical; else -> C.warning },
            ) { state.screen = Screen.AUTO; Knob.enterSoon("panel") }
            // telefon (autor 20.11.2026, FigCraft „Telefon – M”): klik = ekran Telefon, przytrzymanie = Android Auto (ZLink)
            DockTile(R.drawable.ic_android_auto, state.screen == Screen.PHONE, onAndroidAuto) { state.screen = Screen.PHONE; Knob.enterSoon("panel") }
            DockTile(R.drawable.ic_aplikacje, state.screen == Screen.APPS, null) { state.screen = Screen.APPS }
            // skróty (FigCraft „Dock – ulubione: 2 skróty po Aplikacjach”): kreska, ikony aplikacji; klik – aplikacja nad
            // dockiem, przytrzymanie – menu (odepnij / przesuń). Przy 2 skrótach i kaflu muzyki wszystko się mieści
            // (1360 jednostek między temperaturami, grupa ~1090); nadmiar pigułek rotuje (DockPillsRow).
            val pins = AppCatalog.pinnedApps()
            if (pins.isNotEmpty()) {
                Box(Modifier.width(2.dp).height(44.dp).background(C.text3.copy(alpha = 0.45f)))
                pins.forEach { a ->
                    val key = "${a.pkg}/${a.cls}"
                    DockAppTile(a, state.openApp == key, onLongClick = { r -> state.dockMenu = key to r }) { onOpenApp(a.pkg, a.cls) }
                }
            }
        }
        Text(
            cl.tempText(cl.tempPass), style = ts(32.sp()), modifier = Modifier.width(240.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.End
        )
    }
    }
    }
}

/** Skrót aplikacji w docku: kafel 88×88 jak ekrany, ikona aplikacji 48; [onLongClick] dostaje położenie kafla (menu). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DockAppTile(app: AppEntry, active: Boolean, onLongClick: (androidx.compose.ui.geometry.Rect) -> Unit, onClick: () -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    var bounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val dens = androidx.compose.ui.platform.LocalDensity.current.density
    val long = { onLongClick(bounds) }
    Box(
        Modifier.size(88.dp)
            .onGloballyPositioned { c -> val r = c.boundsInRoot(); bounds = androidx.compose.ui.geometry.Rect(r.left / dens, r.top / dens, r.right / dens, r.bottom / dens) }
            .clip(RoundedCornerShape(22.dp))
            .background(when { pressed -> C.track; active -> C.surface2; else -> Color.Transparent })
            .knobItem(onClick, long, radius = 22.dp)
            .combinedClickable(interactionSource = src, indication = null, onLongClick = long, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (app.icon != null) Image(app.icon, null, Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)))
        else Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(C.surface2))
    }
}

/** Nawigacja w docku (Z4, docs/12): ikona manewru z Map, odległość i ulica; akcent. */
@Composable
fun NavPill(nav: NavInfo, onClick: () -> Unit) {
    Row(
        Modifier.height(88.dp).width(314.dp).clip(RoundedCornerShape(22.dp)).background(C.accent)
            .press(onClick).padding(start = 12.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            nav.icon?.let { Image(it.asImageBitmap(), null, Modifier.size(52.dp)) }
        }
        Column {
            Text(nav.distance, style = ts(18.sp(), C.onAccent, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(nav.street, style = ts(14.sp(), C.onAccent), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun NowPlayingPill(media: MediaRepo, onClick: () -> Unit) {
    val np = media.shown
    Row(
        Modifier.height(88.dp).width(314.dp).clip(RoundedCornerShape(22.dp)).background(C.surface)
            .press(onClick).padding(start = 12.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)).background(C.surface2), contentAlignment = Alignment.Center) {
            val art = np?.art
            if (art != null) Image(art.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_muzyka), null, tint = C.text, modifier = Modifier.size(32.dp))
        }
        Column {
            Text(np?.title?.ifBlank { null } ?: "Nic nie gra", style = ts(18.sp()), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(np?.artist?.ifBlank { null } ?: (np?.source ?: "—"), style = ts(16.sp(), C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Wychylenie w górę z docka = wejście w panel (zasada UX z CLAUDE.md), mapa – w prawo z panelu. */
private val DOCK_TARGETS = mapOf(KnobDecoder.Tilt.UP to "panel")

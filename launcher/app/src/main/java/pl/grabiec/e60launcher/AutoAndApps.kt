package pl.grabiec.e60launcher

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.launch
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas as ACanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pozycja serwisu (CBS) – kolejność jak w CCC (Service › Status + Engine oil level, docs/08).
 * `due` != null = termin blisko (np. „za miesiąc"): pozycja jest żółta i sama wskakuje na Auto
 * jako karta, jak komunikat Check Control.
 */
data class ServiceItem(val name: String, val value: String, val left: Float, val due: String? = null)

/** Atrapa do czasu K-CAN (docs/04 „Wydmuszki"). */
val SERVICE_DEMO = listOf(
    ServiceItem("Olej silnikowy", "12 400 km", .55f),
    ServiceItem("Poziom oleju", "OK", 1f),
    ServiceItem("Klocki przód", "28 000 km", .75f),
    ServiceItem("Klocki tył", "41 000 km", .9f),
    ServiceItem("Płyn hamulcowy", "04.2028", .7f),
    ServiceItem("Mikrofiltr", "06.2027", .45f),
    ServiceItem("Świece zapłonowe", "90 000 km", .95f),
    ServiceItem("Przegląd pojazdu", "08.2027", .6f),
)

/** „1 komunikat", „3 komunikaty", „5 komunikatów". */
fun ccCount(n: Int): String = when {
    n == 0 -> "Brak komunikatów"
    n == 1 -> "1 komunikat"
    n % 10 in 2..4 && n % 100 !in 12..14 -> "$n komunikaty"
    else -> "$n komunikatów"
}

/** Podpis pod „BMW 530i": komunikaty CC, a bez nich najbliższy serwis. */
fun autoStatus(cc: Int, services: List<ServiceItem>): String {
    val due = services.firstOrNull { it.due != null }
    return if (cc == 0 && due != null) "Serwis ${due.due}" else ccCount(cc)
}

/*
 * Ekran Auto wg FigCrafta (ramki „Auto › Komputer: …"): nagłówek z liczbą komunikatów,
 * klucz (serwis) i trybik (ustawienia), a w lewej kolumnie komunikaty Check Control,
 * serwis „wkrótce" i blok „Podróż ›" z komputera pokładowego – klik otwiera Komputer.
 * Render auta bez zmian. Kolumna przewija się do dolnej krawędzi karty.
 */
@Composable
fun AutoScreen(
    checkControl: List<CheckControlMsg> = emptyList(),
    trip: TripValues = TripValues.DEMO,
    services: List<ServiceItem> = SERVICE_DEMO,
    onSettings: () -> Unit = {},
    onService: () -> Unit = {},
    onComputer: () -> Unit = {},
    /** Temperatura płynu i oleju z K-CAN (°C, null = brak) – blok „Silnik” pod Podróżą. */
    engine: Pair<Int?, Int?> = null to null,
    /** Klik w blok „Silnik ›” – ekran Sport. */
    onSport: () -> Unit = {},
    /** Fokus na nawigacji (dotknięcie mapy): karta 416 px bez renderu auta, mapa szersza. */
    compact: Boolean = false,
    onExpand: () -> Unit = {},
    /** Paliwo (surowa wartość z EventCenter – jednostka do sprawdzenia w aucie) i zasięg (km) – blok „Stan”. */
    fuel: Int? = null,
    rangeKm: Int? = null,
) {
    // ta sama krzywa i czas co lewa krawędź mapy (MainActivity: mapX)
    val outer by animateFloatAsState(if (compact) 624f else 1140f, tween(380, easing = FastOutSlowInEasing), label = "autoW")
    val inner = outer - 26f
    // dotknięcie karty przy fokusie na nawigacji wraca do zwykłego rozmiaru; obserwacja bez przechwytywania,
    // więc przyciski i „Podróż ›” działają normalnie
    val expandOnTouch = if (compact) Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            onExpand()
        }
    } else Modifier
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.at(0, 0).width(outer.dp).height(TILE_H.dp).then(expandOnTouch)) {
        EdgeCard(outer, inner) {
            // Auto na zywo na canvasie wielkosci calej karty, pod reszta tresci. Przy fokusie na nawigacji
            // render znika (i przestaje obciążać GPU) – zostają dane auta.
            // Tyl auta CELOWO wychodzi poza karte - przycina go clip karty.
            if (!compact) CarScene(Modifier.fillMaxSize(), refFrac = CARD_REF_FRAC) {
                // Zapas (Paparazzi, brak Filamentu): statyczny render w miejscu z projektu.
                // Obrazek (614..1206) tez celowo wystaje poza karte (konczy sie na 1138).
                Image(
                    painterResource(R.drawable.e60_34), null, contentScale = ContentScale.FillBounds,
                    modifier = Modifier.at(614, 89.5).width(592.dp).height(373.dp)
                )
            }
            Text("BMW 530i", style = ts(24.sp(), weight = FontWeight.Medium), modifier = Modifier.at(32, 24))
            Text(autoStatus(checkControl.size, services), style = ts(14.sp(), C.text3), modifier = Modifier.at(32, 72))
            // przyciski jadą za prawą krawędzią karty (1114 → 949,5 i 1022 w projekcie)
            HeaderButton(R.drawable.ic_serwis, "Serwis", Modifier.at(inner - 164.5f, 24), onService)
            HeaderButton(R.drawable.ic_ustawienia, "Ustawienia", Modifier.at(inner - 92f, 24), onSettings)

            Column(
                Modifier.at(32, 120).width(520.dp).height(456.dp).verticalScroll(rememberScrollState())   // do docka
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                val due = services.filter { it.due != null }
                if (checkControl.isNotEmpty() || due.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    checkControl.forEach {
                        AlertCard(it.title, if (it.priority == CcPriority.RED) C.critical else C.warning)
                    }
                    due.forEach { AlertCard("${it.name} – ${it.due}", C.warning) }
                }
                TripBlock(trip, onComputer)
                EngineBlock(engine.first, engine.second, onSport)
                StateBlock(fuel, rangeKm)
            }
        }
        }
    }
}

@Composable
private fun HeaderButton(icon: Int, label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(60.dp).clip(RoundedCornerShape(12.dp)).background(C.surface2).press(onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(icon), label, tint = C.text2, modifier = Modifier.size(40.dp)) }
}

/** „Podróż ›": 6 wartości w dwóch kolumnach; cały blok to jeden element (klik / fokus gałki). */
@Composable
private fun TripBlock(t: TripValues, onClick: () -> Unit) {
    val u = UnitPrefs.current
    val cells = listOf(
        Triple("Średnie spalanie", t.consumption, u.consUnit), Triple("Średnia prędkość", t.avgSpeed, u.speedUnit),
        Triple("Dystans", t.distance, u.distUnit), Triple("Czas jazdy", t.duration, "h"),
        Triple("Zasięg", t.range, u.distUnit), Triple("Wyjazd", t.departure, ""),
    )
    Column(Modifier.fillMaxWidth().press(onClick), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text("Podróż ›", style = ts(14.sp(), C.text3, FontWeight.Medium))
        Column(verticalArrangement = Arrangement.spacedBy(36.dp)) {
            cells.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                    row.forEach { (label, value, unit) ->
                        Column(Modifier.width(241.5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(label, style = ts(14.sp(), C.text3, FontWeight.Medium))
                            ValueWithUnit(value, unit, 24)
                        }
                    }
                }
            }
        }
    }
}

/**
 * „Silnik”: temperatura płynu i oleju z K-CAN (0x1D0). Zegary E60 nie mają wskaźnika temperatury, a fabryczne
 * radio jej nie pokazuje. Układ jak w bloku Podróż – propozycja, do projektu autora (docs/09).
 */
@Composable
private fun EngineBlock(coolant: Int?, oil: Int?, onClick: () -> Unit) {
    val u = UnitPrefs.current
    fun v(c: Int?) = c?.let { "%d".format(Math.round(u.temp(it.toFloat()))) } ?: "–"
    val unit = if (u.fahrenheit) "°F" else "°C"
    Column(Modifier.fillMaxWidth().press(onClick), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text("Silnik ›", style = ts(14.sp(), C.text3, FontWeight.Medium))
        Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
            listOf("Płyn chłodzący" to coolant, "Olej" to oil).forEach { (label, c) ->
                Column(Modifier.width(241.5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(label, style = ts(14.sp(), C.text3, FontWeight.Medium))
                    ValueWithUnit(v(c), unit, 24)
                }
            }
        }
    }
}

/**
 * „Stan”: paliwo i zasięg z EventCenter (autor, 20.11.2026 – dane auta tam, gdzie mają sens; FigCraft
 * „Auto › Komputer: bloki Silnik i Stan”). Paliwo w litrach – jednostkę z MCU sprawdzić w aucie (docs/05).
 */
@Composable
private fun StateBlock(fuel: Int?, rangeKm: Int?) {
    val u = UnitPrefs.current
    // bez akcji, ale cel gałki – żeby obrotem dało się przewinąć kartę do końca (autor 24.11.2026)
    Column(Modifier.fillMaxWidth().knobItem({}), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text("Stan", style = ts(14.sp(), C.text3, FontWeight.Medium))
        Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
            listOf(
                Triple("Paliwo", fuel?.toString() ?: "–", "l"),
                Triple("Zasięg", rangeKm?.let { Math.round(u.dist(it.toDouble())).toString() } ?: "–", u.distUnit),
            ).forEach { (label, value, unit) ->
                Column(Modifier.width(241.5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(label, style = ts(14.sp(), C.text3, FontWeight.Medium))
                    ValueWithUnit(value, unit, 24)
                }
            }
        }
    }
}

/** Komunikat (CC albo serwis): pasek i ikona w kolorze priorytetu, tytuł do dwóch linii. */
@Composable
private fun AlertCard(title: String, color: Color) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 66.dp)
            .clip(RoundedCornerShape(12.dp)).background(C.surface2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.5.dp).fillMaxHeight().background(color))
        Spacer(Modifier.width(16.5.dp))
        Icon(painterResource(R.drawable.ic_ostrzezenie), null, tint = color, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(14.dp))
        Text(title, style = ts(18.sp(), weight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(vertical = 16.5.dp))
        Spacer(Modifier.width(21.dp))
    }
}

@Composable
private fun ServiceRow(s: ServiceItem, onClick: () -> Unit) {
    val warn = s.due != null
    Box(Modifier.fillMaxWidth().height(40.5.dp).knobItem(onClick)
        .clickable(remember { MutableInteractionSource() }, null, onClick = onClick)) {
        Text(s.name, style = ts(16.sp()))
        Text(s.value, style = ts(16.sp(), if (warn) C.warning else C.text2), textAlign = TextAlign.End,
            modifier = Modifier.align(Alignment.TopEnd))
        Box(Modifier.at(0, 36).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(C.track))
        Box(Modifier.at(0, 36).fillMaxWidth(s.left.coerceIn(0.01f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp))
            .background(if (warn) C.warning else C.text2))
    }
}

/** Auto › Serwis (FigCraft „Auto › Serwis – lista"): pełna lista CBS w dwóch kolumnach. */
@Composable
fun ServiceScreen(services: List<ServiceItem> = SERVICE_DEMO, entry: @Composable () -> Unit = {}, onBack: () -> Unit) {
    var reset by remember { mutableStateOf<ServiceItem?>(null) }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.at(0, 0).width(1920.dp).height(TILE_H.dp).background(C.surface)
                .padding(56.dp),   // bez zaokrągleń, od krawędzi do docka; treść jak w starej karcie (24 + 32)
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SubHeader("Auto", "Serwis", onBack)
                Spacer(Modifier.weight(1f))
                entry()   // „Błędy sterowników · 3 ›” (DtcScreen.kt)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(96.dp)) {
                services.chunked((services.size + 1) / 2).forEach { col ->
                    Column(Modifier.width(600.dp), verticalArrangement = Arrangement.spacedBy(36.dp)) {
                        col.forEach { item -> ServiceRow(item) { reset = item } }
                    }
                }
            }
        }
        reset?.let { CbsResetPopup(it) { reset = null } }
    }
}

/**
 * Zerowanie pozycji serwisu (autor 22.11.2026: „dodaj reset serwisu”). CBS w E60 nie siedzi w jednym sterowniku (olej –
 * sterownik silnika, klocki – DSC, reszta – zegary) i polecenia zerowania z launchera jeszcze nie znamy (brak w sieci;
 * plan: nagrać K-CAN przy zerowaniu przyciskiem na zegarach i odtworzyć – docs/09 sekcja 0, za zgodą autora na nadawanie).
 * Do tego czasu okno prowadzi przez zerowanie na zegarach.
 */
@Composable
private fun CbsResetPopup(item: ServiceItem, onDismiss: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    KnobBlock("popup", Modifier.fillMaxSize(), modal = true, frame = false) { km ->
        Box(km.background(Color.Black.copy(alpha = 0.18f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss),
            contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(900.dp).shadow(24.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
                    .background(C.surface).clickable(remember { MutableInteractionSource() }, null) {}.padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Zerowanie: ${item.name}", style = ts(20.sp(), weight = FontWeight.Medium), modifier = Modifier.weight(1f))
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(C.surface2)
                        .knobItem(onDismiss).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss),
                        contentAlignment = Alignment.Center) { Text("✕", style = ts(20.sp(), C.text2, FontWeight.Medium)) }
                }
                Text("Zerowanie z ekranu będzie po sprawdzeniu w aucie. Teraz – przyciskiem na zegarach (lewy, licznik dzienny):",
                    style = ts(16.sp(), C.text2))
                listOf(
                    "Kluczyk w pozycji 0. Wciśnij i trzymaj przycisk licznika dziennego.",
                    "Przekręć kluczyk w pozycję 1 i trzymaj przycisk ok. 10 s – pokaże się pierwsza pozycja serwisu.",
                    "Krótkimi naciśnięciami przejdź do pozycji „${item.name}”.",
                    "Przytrzymaj przycisk, aż pojawi się „Reset?”, puść i przytrzymaj jeszcze raz, żeby wyzerować.",
                ).forEachIndexed { i, step -> Text("${i + 1}. $step", style = ts(16.sp())) }
                Text("Zegary zerują tylko pozycje, którym kończy się termin.", style = ts(14.sp(), C.text3))
            }
        }
    }
}

data class AppEntry(val label: String, val pkg: String, val cls: String, val icon: ImageBitmap?, val system: Boolean = false)

@Composable
fun AppsScreen(onRadio: () -> Unit = {}, onOpen: (pkg: String, cls: String) -> Unit) {
    val ctx = LocalContext.current
    // lista z pamięci (AppCatalog wczytuje ją przy starcie launchera i po instalacji / usunięciu aplikacji);
    // pierwsze wejście bez gotowej listy – wczytanie tutaj
    LaunchedEffect(Unit) { AppCatalog.attach(ctx); if (AppCatalog.apps.isEmpty()) AppCatalog.refresh(ctx) }
    var showHidden by remember { mutableStateOf(false) }
    val hidden = AppCatalog.hidden
    val apps = AppCatalog.apps.filter { showHidden || it.pkg !in hidden }
    val hiddenCount = AppCatalog.apps.count { it.pkg in hidden }
    // przytrzymanie (palcem albo gałką) – menu przy ikonie: otwórz, odinstaluj (aplikacje użytkownika), ukryj / pokaż
    var menu by remember { mutableStateOf<Pair<AppEntry, Rect>?>(null) }
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.at(0, 0).width(1920.dp).height(TILE_H.dp).background(C.surface)) {
            // Zwykła przewijana siatka zamiast LazyVerticalGrid (20.11.2026 w aucie: gałka nie schodziła na ostatni rząd –
            // leniwa siatka nie tworzy rzędów poza ekranem, więc nie było ich na liście elementów gałki). Aplikacji jest
            // kilkadziesiąt, więc wszystkie kafle naraz to żaden koszt.
            val cells = ArrayList<@Composable () -> Unit>()
            run {
                // ekrany launchera na początku listy (autor, 19.11.2026: radio także w Aplikacjach)
                cells.add {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).press(onRadio).padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(Modifier.size(80.dp).clip(RoundedCornerShape(20.dp)).background(C.accent), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_radio), null, tint = C.onAccent, modifier = Modifier.size(44.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("Radio FM", style = ts(14.sp(), C.text2), maxLines = 1, textAlign = TextAlign.Center)
                    }
                }
                apps.forEach { a -> cells.add { androidx.compose.runtime.key(a.pkg + a.cls) {
                    var bounds by remember { mutableStateOf(Rect.Zero) }
                    val isHidden = a.pkg in hidden
                    Column(
                        Modifier.fillMaxWidth()
                            .onGloballyPositioned { c ->
                                val r = c.boundsInRoot(); val d = density.density
                                bounds = Rect(r.left / d, r.top / d, r.right / d, r.bottom / d)   // jednostki projektu
                            }
                            .clip(RoundedCornerShape(16.dp))
                            .press({ onOpen(a.pkg, a.cls) }, { menu = a to bounds })
                            .graphicsLayer { alpha = if (isHidden) 0.4f else 1f }
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (a.icon != null) Image(a.icon, null, Modifier.size(80.dp))
                        else Box(Modifier.size(80.dp).background(C.surface2))
                        Spacer(Modifier.height(10.dp))
                        Text(a.label, style = ts(14.sp(), C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                } } }
                if (hiddenCount > 0) cells.add {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).press { showHidden = !showHidden }.padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(Modifier.size(80.dp).clip(RoundedCornerShape(20.dp)).background(C.surface2), contentAlignment = Alignment.Center) {
                            Text(if (showHidden) "–" else "+$hiddenCount", style = ts(20.sp(), C.text2, FontWeight.Medium))
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(if (showHidden) "Schowaj ukryte" else "Ukryte", style = ts(14.sp(), C.text2), maxLines = 1, textAlign = TextAlign.Center)
                    }
                }
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(52.dp),   // 24 + 28 jak w starej karcie
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                cells.chunked(10).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { c -> Box(Modifier.weight(1f)) { c() } }
                        repeat(10 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        menu?.let { (a, r) ->
            val isHidden = a.pkg in hidden
            val items = buildList<Pair<String, () -> Unit>> {
                add("Otwórz" to { onOpen(a.pkg, a.cls) })
                if (!a.system) add("Odinstaluj" to {
                    runCatching {
                        ctx.startActivity(Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:${a.pkg}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    Unit
                })
                // skróty w docku (FigCraft „Dock – ulubione: przypinanie”)
                val key = "${a.pkg}/${a.cls}"
                when {
                    key in AppCatalog.pinned -> add("Odepnij z docka" to { AppCatalog.unpin(ctx, key) })
                    AppCatalog.pinned.size < AppCatalog.DOCK_MAX -> add("Przypnij do docka" to { AppCatalog.pin(ctx, key) })
                    else -> add("Dock pełny – odepnij skrót" to {
                        android.widget.Toast.makeText(ctx, "W docku są już 2 skróty – przytrzymaj skrót w docku, żeby go odpiąć", android.widget.Toast.LENGTH_LONG).show()
                    })
                }
                add((if (isHidden) "Pokaż na liście" else "Ukryj na liście") to { AppCatalog.setHidden(ctx, a.pkg, !isHidden) })
            }
            ContextMenu(a.label, r, items) { menu = null }
        }
    }
}

/**
 * Menu kontekstowe przy elemencie (zasada: popup przy elemencie, nie na środku ekranu): pod elementem, a gdy się
 * nie mieści – nad nim. `anchor` w jednostkach projektu (1920×720). Blok gałki modalny – obrót po pozycjach,
 * klik wybiera, MENU zamyka.
 */
@Composable
fun ContextMenu(title: String, anchor: Rect?, items: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    val w = 480f
    val h = 28f * 2 + 56f + 16f + items.size * 84f - 12f
    val (x, y) = if (anchor == null || anchor.width <= 0f) (1920f - w) / 2 to (TILE_H - h) / 2 else {
        val px = (anchor.center.x - w / 2).coerceIn(16f, 1920f - w - 16f)
        when {
            anchor.bottom + 12f + h <= TILE_H - 16f -> px to anchor.bottom + 12f
            anchor.top - 12f - h >= 16f -> px to anchor.top - 12f - h
            // ani pod, ani nad – obok elementu (z prawej, a gdy brak miejsca – z lewej), żeby go nie zasłaniać
            else -> (if (anchor.right + 12f + w <= 1920f - 16f) anchor.right + 12f else (anchor.left - 12f - w).coerceAtLeast(16f)) to
                (anchor.center.y - h / 2).coerceIn(16f, (TILE_H - h - 16f).coerceAtLeast(16f))
        }
    }
    // blok musi dostać modyfikator (obszar na ekranie), inaczej nie jest „użyteczny” i nie przejmuje gałki
    KnobBlock("popup", modal = true, frame = false) { km ->
        Box(
            km.at(0, 0).width(1920.dp).height(TILE_H.dp).background(Color.Black.copy(alpha = 0.18f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        ) {
            Column(
                Modifier.at(x, y).width(w.dp)
                    .shadow(24.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(C.surface)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(Modifier.height(56.dp), contentAlignment = Alignment.CenterStart) {
                    Text(title, style = ts(20.sp(), weight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items.forEach { (label, act) -> ListRow(label) { onDismiss(); act() } }
                }
            }
        }
    }
}

/**
 * Lista aplikacji trzymana w pamięci (19.11.2026 na radiu: ekran Aplikacje doczytywał ikony kilka sekund przy każdym
 * wejściu). Wczytanie w tle przy starcie launchera i po zmianie pakietów.
 */
object AppCatalog {
    var apps by mutableStateOf<List<AppEntry>>(emptyList())
        private set
    /** Aplikacje ukryte z listy (systemowych KSW nie da się odinstalować) – SharedPreferences „aplikacje”. */
    var hidden by mutableStateOf<Set<String>>(emptySet())
        private set
    private var prefs: android.content.SharedPreferences? = null

    /**
     * Skróty w docku („pakiet/klasa”, najwyżej [DOCK_MAX]) – autor 24.11.2026, FigCraft „Dock – ulubione”: za ikoną
     * Aplikacji, oddzielone kreską; przypinanie przytrzymaniem w Aplikacjach, odpinanie / kolejność przytrzymaniem w docku.
     */
    var pinned by mutableStateOf<List<String>>(emptyList())
        private set
    const val DOCK_MAX = 2

    fun attach(ctx: Context) {
        if (prefs != null) return
        prefs = ctx.applicationContext.getSharedPreferences("aplikacje", Context.MODE_PRIVATE).also {
            hidden = it.getStringSet("ukryte", emptySet())!!.toSet()
            pinned = it.getString("dock", "")!!.split('|').filter { k -> k.isNotBlank() }.take(DOCK_MAX)
        }
    }

    private fun savePinned(v: List<String>) { pinned = v; prefs?.edit()?.putString("dock", v.joinToString("|"))?.apply() }
    fun pin(ctx: Context, key: String) { attach(ctx); if (key !in pinned && pinned.size < DOCK_MAX) savePinned(pinned + key) }
    fun unpin(ctx: Context, key: String) { attach(ctx); savePinned(pinned - key) }
    /** Przesunięcie skrótu o [dir] (−1 w lewo, +1 w prawo). */
    fun movePinned(ctx: Context, key: String, dir: Int) {
        attach(ctx)
        val i = pinned.indexOf(key); val j = i + dir
        if (i < 0 || j !in pinned.indices) return
        savePinned(pinned.toMutableList().apply { this[i] = this[j]; this[j] = key })
    }
    fun pinnedApps(): List<AppEntry> = pinned.mapNotNull { k -> apps.firstOrNull { "${it.pkg}/${it.cls}" == k } }

    fun setHidden(ctx: Context, pkg: String, hide: Boolean) {
        attach(ctx)
        hidden = if (hide) hidden + pkg else hidden - pkg
        prefs?.edit()?.putStringSet("ukryte", hidden)?.apply()
    }
    @Volatile private var loading = false

    suspend fun refresh(ctx: Context) {
        if (loading) return
        loading = true
        try { apps = withContext(Dispatchers.IO) { loadApps(ctx.applicationContext) } } finally { loading = false }
    }

    /** Start w tle i odświeżanie po instalacji / usunięciu aplikacji. */
    fun start(ctx: Context, scope: kotlinx.coroutines.CoroutineScope) {
        attach(ctx)
        scope.launch { refresh(ctx) }
        val f = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        androidx.core.content.ContextCompat.registerReceiver(ctx.applicationContext, object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { scope.launch { refresh(c) } }
        }, f, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }
}

private fun loadApps(ctx: Context): List<AppEntry> {
    val pm = ctx.packageManager
    val list: List<ResolveInfo> = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
    return list.filter { it.activityInfo.packageName != ctx.packageName }.map { ri ->
        val d = ri.loadIcon(pm)
        val bmp = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val cv = ACanvas(bmp); d.setBounds(0, 0, 160, 160); d.draw(cv)
        val sys = ri.activityInfo.applicationInfo.flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or
            android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        AppEntry(ri.loadLabel(pm).toString(), ri.activityInfo.packageName, ri.activityInfo.name, bmp.asImageBitmap(), sys)
    }.sortedBy { it.label.lowercase() }
}

@Suppress("unused") private val unusedColor = Color.Unspecified

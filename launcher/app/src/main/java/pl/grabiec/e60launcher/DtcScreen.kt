package pl.grabiec.e60launcher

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * Auto › Serwis › Błędy sterowników (FigCraft rząd y 11592: pierwsze sprawdzenie, szukanie, lista, bez błędów
 * rozwinięte, kasowanie, po skasowaniu, brak błędów). Siatka 1920×720 = ramka ×1,5. Logika: Dtc.kt.
 */

private const val LEFT_W = 600
private const val GAP = 96

/** Wejście z Auto › Serwis: „● Błędy sterowników · 3 ›”. */
@Composable
fun DtcEntryButton(scan: DtcScanner, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val n = scan.faultCount
    Row(
        modifier.height(72.dp).clip(RoundedCornerShape(16.dp)).background(C.surface2).press(onClick).padding(horizontal = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (n > 0) { Box(Modifier.size(12.dp).clip(CircleShape).background(C.warning)); Spacer(Modifier.width(18.dp)) }
        Text("Błędy sterowników" + (if (scan.known) " · $n" else "") + "  ›", style = ts(18.sp(), weight = FontWeight.Medium))
    }
}

@Composable
fun DtcScreen(scan: DtcScanner, parked: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { if (scan.db == null) scan.db = withContext(Dispatchers.IO) { DtcDb.load(ctx) } }
    var selected by remember { mutableStateOf<Int?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Int?>(null) }      // adres do skasowania, -1 = wszystkie
    val withFaults = scan.found.filter { !it.faults.isNullOrEmpty() }
    // wybór domyślny: pierwszy sterownik z błędami
    val sel = scan.found.firstOrNull { it.addr == selected } ?: if (!scan.busy) withFaults.firstOrNull() else null
    val canClear = DtcScanner.CLEAR_ENABLED && !scan.busy && withFaults.isNotEmpty()

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.at(0, 0).width(1920.dp).height(TILE_H.dp).background(C.surface).padding(56.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp)) {
            // nagłówek: wstecz, tytuł, podtytuł / postęp, przyciski
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SubHeader("Serwis", "Błędy sterowników", onBack)
                Spacer(Modifier.width(36.dp))
                Column(Modifier.weight(1f)) {
                    Text(subtitle(scan), style = ts(14.sp(), C.text3), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (scan.busy) {
                        val f = if (scan.phase == DtcScanner.Phase.FINDING) scan.step / scan.total.toFloat()
                        else scan.found.count { it.faults != null || it.error } / scan.found.size.coerceAtLeast(1).toFloat()
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.width(540.dp).height(4.5.dp).clip(RoundedCornerShape(2.dp)).background(C.track)) {
                            Box(Modifier.fillMaxWidth(f.coerceIn(0f, 1f)).height(4.5.dp).background(C.accent))
                        }
                    }
                }
                when {
                    scan.busy -> PrimaryButton("Zatrzymaj") { scan.stop() }
                    scan.known -> Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        if (canClear) PrimaryButton("Skasuj wszystkie") { confirm = -1 }
                        PrimaryButton("Sprawdź ponownie") { scan.start() }
                    }
                }
            }
            if (!scan.known && !scan.busy) FirstRun { scan.start(full = true) }
            else Row(Modifier.fillMaxWidth().weight(1f)) {
                ModuleList(scan, sel?.addr, expanded, { expanded = !expanded }, Modifier.width(LEFT_W.dp)) { selected = it }
                Spacer(Modifier.width(GAP.dp))
                Box(Modifier.weight(1f)) {
                    when {
                        scan.phase == DtcScanner.Phase.FINDING && sel == null -> Hint()
                        sel != null && !sel.faults.isNullOrEmpty() -> Faults(scan, sel, canClear) { confirm = sel.addr }
                        sel != null -> ModuleInfo(scan, sel)
                        !scan.busy && withFaults.isEmpty() -> NoFaults(scan)
                    }
                }
            }
        }
        confirm?.let { a ->
            ClearPopup(scan, a, parked = parked, onDismiss = { confirm = null }) { scan.clear(a.takeIf { it >= 0 }); confirm = null }
        }
    }
}

private fun subtitle(s: DtcScanner): String = when {
    s.phase == DtcScanner.Phase.FINDING -> "Szukam sterowników… adres ${s.step} z ${s.total} · znaleziono ${s.found.size}"
    s.phase == DtcScanner.Phase.READING -> "Czytam pamięć błędów… ${s.found.count { it.faults != null || it.error }} z ${s.found.size}"
    s.clearInfo != null -> s.clearInfo!!
    !s.known -> ""
    else -> {
        val n = s.found.count { !it.faults.isNullOrEmpty() }
        DtcScanner.plural(s.found.size, "sterownik", "sterowniki", "sterowników") +
            (if (n > 0) " · $n z błędami" else "") + " · " + whenText(s.time)
    }
}

private fun whenText(t: Long): String {
    if (t <= 0) return "nie sprawdzano"
    val c = Calendar.getInstance(); val now = Calendar.getInstance(); c.timeInMillis = t
    val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))
    val days = now.get(Calendar.DAY_OF_YEAR) - c.get(Calendar.DAY_OF_YEAR) + 365 * (now.get(Calendar.YEAR) - c.get(Calendar.YEAR))
    return when (days) { 0 -> "dziś $hm"; 1 -> "wczoraj $hm"; else -> SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(t)) }
}

@Composable
private fun FirstRun(onStart: () -> Unit) = Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Text("Najpierw sprawdzę, jakie sterowniki są w aucie", style = ts(24.sp(), weight = FontWeight.Medium))
    Text("Zapytam wszystkie adresy znane w E60 (${DTC_MODULES.size}) i zapamiętam te, które odpowiedzą. Potem przeczytam ich pamięć błędów.",
        style = ts(16.sp(), C.text2), modifier = Modifier.width(1140.dp))
    Text("Tylko odczyt – nic w aucie się nie zmienia. Około pół minuty, zapłon włączony.", style = ts(14.sp(), C.text3))
    Spacer(Modifier.height(8.dp))
    PrimaryButton("Sprawdź sterowniki", accent = true, onClick = onStart)
}

@Composable
private fun Hint() = Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
    Text("Pytam po kolei adresy sterowników E60. Odpowiadają tylko te, które są w tym aucie – je zapamiętam i przy następnym " +
        "sprawdzeniu pytam już tylko je.", style = ts(16.sp(), C.text2), modifier = Modifier.width(900.dp))
    Text("Tylko odczyt – nic w aucie się nie zmienia.", style = ts(14.sp(), C.text3))
}

/** Stan w wierszu sterownika: tekst i kolor. */
private fun rowState(f: DtcFound, busy: Boolean): Pair<String, Color> = when {
    f.reading -> "czytam…" to C.accent
    f.error -> "brak odpowiedzi" to C.text3
    f.faults == null -> (if (busy) "w kolejce" else "") to C.text3
    f.faults.isEmpty() -> "bez błędów" to C.text3
    else -> DtcScanner.plural(f.faults.size, "błąd", "błędy", "błędów") to C.warning
}

@Composable
private fun ModuleList(scan: DtcScanner, sel: Int?, expanded: Boolean, onToggle: () -> Unit, modifier: Modifier, onSelect: (Int) -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState())) {
        if (scan.phase == DtcScanner.Phase.FINDING) {
            Label("Znalezione")
            scan.found.asReversed().forEach { f -> ModuleRow(f, rowState(f, true), f.addr == sel) { onSelect(f.addr) } }   // najnowszy na górze
            return@Column
        }
        val bad = scan.found.filter { !it.faults.isNullOrEmpty() || it.reading || (it.faults == null && scan.busy) }
        val ok = scan.found - bad.toSet()
        if (bad.isNotEmpty()) {
            Label(if (scan.busy) "Sterowniki" else "Z błędami")
            bad.forEach { f -> ModuleRow(f, rowState(f, scan.busy), f.addr == sel) { onSelect(f.addr) } }
            Spacer(Modifier.height(18.dp))
        }
        if (ok.isNotEmpty()) {
            GroupRow("Bez błędów", ok.size, expanded, onToggle)
            if (expanded) ok.forEach { f -> ModuleRow(f, rowState(f, false).let { if (it.first == "bez błędów") "" to it.second else it }, f.addr == sel) { onSelect(f.addr) } }
        }
        Spacer(Modifier.height(21.dp))
        Text("W aucie " + DtcScanner.plural(scan.found.size, "sterownik", "sterowniki", "sterowników") + " (zapamiętane)",
            style = ts(14.sp(), C.text3), modifier = Modifier.padding(start = 24.dp))
        if (scan.found.size < DtcScanner.FEW && !scan.busy)
            Text("Mało? Przy wyłączonym zapłonie większość sterowników śpi. Włącz zapłon i szukaj od nowa.",
                style = ts(14.sp(), C.warning), modifier = Modifier.padding(start = 24.dp, top = 6.dp).width(900.dp))
        if (!scan.busy) Box(Modifier.padding(top = 6.dp).clip(RoundedCornerShape(16.dp)).press({ scan.start(full = true) }).padding(horizontal = 24.dp, vertical = 12.dp)) {
            Text("Szukaj sterowników od nowa", style = ts(14.sp(), C.text2, FontWeight.Medium))
        }
    }
}

@Composable
private fun Label(t: String) = Text(t, style = ts(14.sp(), C.text3, FontWeight.Medium), modifier = Modifier.padding(start = 24.dp, top = 3.dp, bottom = 12.dp))

@Composable
private fun ModuleRow(f: DtcFound, state: Pair<String, Color>, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).height(66.dp).clip(RoundedCornerShape(16.dp))
            .background(if (selected) C.surface2 else Color.Transparent).press(onClick).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(f.module.name, style = ts(16.sp()), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(15.dp))
            Text(f.module.short, style = ts(14.sp(), C.text3), maxLines = 1)
        }
        Spacer(Modifier.width(18.dp))
        Text(state.first, style = ts(16.sp(), state.second), maxLines = 1)
    }
}

@Composable
private fun GroupRow(label: String, n: Int, expanded: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).height(66.dp).clip(RoundedCornerShape(16.dp)).press(onClick).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = ts(16.sp()), modifier = Modifier.weight(1f))
        Text("$n  " + if (expanded) "⌄" else "›", style = ts(16.sp(), C.text2))
    }
}

@Composable
private fun ModuleHeader(scan: DtcScanner, f: DtcFound, sub: String) {
    Text("${f.module.name} (${f.module.short})", style = ts(18.sp(), weight = FontWeight.Medium))
    Spacer(Modifier.height(6.dp))
    Text(sub, style = ts(14.sp(), C.text3))
}

@Composable
private fun Faults(scan: DtcScanner, f: DtcFound, canClear: Boolean, onClear: () -> Unit) {
    val faults = f.faults.orEmpty().sortedByDescending { it.present }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        val file = scan.sgbd(f)?.sgbd
        ModuleHeader(scan, f, DtcScanner.plural(faults.size, "błąd", "błędy", "błędów") + " · adres 0x%02X".format(f.addr) + (file?.let { " · $it" } ?: ""))
        Spacer(Modifier.height(30.dp))
        faults.forEach { e ->
            val t = scan.text(f, e)
            val (st, col) = when {
                e.present && e.stored -> "aktywny" to C.critical
                e.present -> "występuje" to C.warning
                else -> "zapisany" to C.text3
            }
            // element gałki bez akcji: obrót przechodzi po błędach i przewija długą listę
            Row(Modifier.fillMaxWidth().padding(bottom = 18.dp).knobItem({})) {
                Text(e.codeHex, style = ts(14.sp(), C.text3, FontWeight.Medium), modifier = Modifier.width(84.dp).padding(top = 2.dp))
                Column(Modifier.weight(1f)) {
                    Text(t?.first ?: if (scan.db == null) "Kod ${e.codeHex}" else "Nieznany kod", style = ts(16.sp()))
                    Spacer(Modifier.height(6.dp))
                    val detail = listOfNotNull(
                        if (e.present) "Występuje teraz" else "Teraz nie występuje",
                        "zapala kontrolkę".takeIf { e.lamp },
                        t?.second?.takeIf { it != t.first },
                    ).joinToString(" · ")
                    Text(detail, style = ts(14.sp(), C.text3))
                }
                Row(Modifier.width(150.dp).padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(col)); Spacer(Modifier.width(12.dp))
                    Text(st, style = ts(14.sp(), col, FontWeight.Medium))
                }
            }
            Box(Modifier.fillMaxWidth().padding(bottom = 18.dp).height(1.5.dp).background(C.track))
        }
        if (canClear) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            PrimaryButton("Skasuj błędy: ${f.module.name.lowercase()}", onClick = onClear)
        }
    }
}

@Composable
private fun ModuleInfo(scan: DtcScanner, f: DtcFound) {
    val v = scan.sgbd(f)
    Column {
        ModuleHeader(scan, f, (if (f.error) "Nie podał błędów" else "Bez błędów") + " · sprawdzono " + whenText(scan.time))
        Spacer(Modifier.height(36.dp))
        listOf(
            "Sterownik" to (v?.let { "${it.name} · ${it.sgbd}" } ?: "nieznany wariant"),
            "Adres" to "0x%02X · K-CAN".format(f.addr),
            "Indeks diagnostyczny" to "%04X".format(f.diag),
        ).forEach { (k, value) ->
            Row(Modifier.fillMaxWidth().height(54.dp)) {
                Text(k, style = ts(16.sp(), C.text2), modifier = Modifier.width(300.dp))
                Text(value, style = ts(16.sp()), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.fillMaxWidth().height(1.5.dp).background(C.track))
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun NoFaults(scan: DtcScanner) = Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Text("Brak zapisanych błędów", style = ts(24.sp(), weight = FontWeight.Medium))
    Text("Wszystkie sterowniki, które odpowiedziały (${scan.found.size}), mają pustą pamięć błędów.", style = ts(16.sp(), C.text2), modifier = Modifier.width(900.dp))
    Text("Nie widać stąd sterowników, które nie odpowiadają z K-CAN (np. silnika) – ich błędy czyta się przez gniazdo OBD.",
        style = ts(14.sp(), C.text3), modifier = Modifier.width(900.dp))
}

@Composable
private fun ClearPopup(scan: DtcScanner, addr: Int, parked: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    val one = scan.found.firstOrNull { it.addr == addr }
    val n = if (one != null) one.faults?.size ?: 0 else scan.faultCount
    KnobBlock("popup", Modifier.fillMaxSize(), modal = true, frame = false) { km ->
        Box(km.background(Color.Black.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss),
            contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(720.dp).shadow(24.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
                    .background(C.surface2).clickable(remember { MutableInteractionSource() }, null) {}.padding(36.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Text(if (one != null) "Skasować błędy: ${one.module.name.lowercase()}?" else "Skasować wszystkie błędy?", style = ts(20.sp(), weight = FontWeight.Medium))
                Text("Usuwa ${DtcScanner.plural(n, "błąd", "błędy", "błędów")} z pamięci sterownika. Jeśli usterka nadal jest, błąd wróci przy następnym sprawdzeniu.",
                    style = ts(16.sp(), C.text2))
                Text(if (parked) "Tylko na postoju." else "Zatrzymaj auto – kasowanie tylko na postoju.", style = ts(14.sp(), if (parked) C.text3 else C.warning))
                Row(horizontalArrangement = Arrangement.spacedBy(36.dp), modifier = Modifier.padding(top = 18.dp)) {
                    if (parked) PrimaryButton("Skasuj", Modifier.weight(1f), accent = true, onClick = onConfirm)
                    PrimaryButton("Anuluj", Modifier.weight(1f), onClick = onDismiss)
                }
            }
        }
    }
}

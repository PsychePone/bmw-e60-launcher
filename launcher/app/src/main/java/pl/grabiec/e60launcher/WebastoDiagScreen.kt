package pl.grabiec.e60launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** „Diagnostyka ›” w nagłówku Komfort › Webasto; kropka, gdy ostatni odczyt coś znalazł. */
@Composable
fun WebastoDiagButton(diag: WebastoDiag, onClick: () -> Unit) {
    Row(
        Modifier.height(72.dp).clip(RoundedCornerShape(16.dp)).background(C.surface2).knobItem(onClick)
            .clickable(onClick = onClick).padding(horizontal = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (diag.attention) { Box(Modifier.size(12.dp).clip(CircleShape).background(C.warning)); Spacer(Modifier.width(18.dp)) }
        Text("Diagnostyka  ›", style = ts(18.sp(), weight = FontWeight.Medium))
    }
}

/**
 * Komfort › Webasto › Diagnostyka (FigCraft „Komfort › Webasto › Diagnostyka – …”, rząd y 12558). Wejście = odczyt
 * (tylko odczyt). Odblokowanie i test pracy za potwierdzeniem, tylko na postoju. Logika: WebastoDiag.kt.
 */
@Composable
fun WebastoDiagScreen(diag: WebastoDiag, parked: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val preview = LocalInspectionMode.current
    LaunchedEffect(Unit) {
        if (preview) return@LaunchedEffect
        if (diag.db == null) diag.db = withContext(Dispatchers.IO) { DtcDb.load(ctx) }
        if (!diag.busy) { diag.clearTest(); diag.read() }
    }
    var confirm by remember { mutableStateOf<String?>(null) }   // "unlock" / "test"
    val testView = diag.phase == WebastoDiag.Phase.TESTING || diag.testResult != null

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.at(0, 0).width(1920.dp).height(TILE_H.dp).background(C.surface).padding(56.dp),
            verticalArrangement = Arrangement.spacedBy(36.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SubHeader("Webasto", "Diagnostyka Webasto", onBack)
                Spacer(Modifier.width(36.dp))
                Column(Modifier.weight(1f)) {
                    val (sub, col) = subtitle(diag)
                    Text(sub, style = ts(14.sp(), col), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val frac = when (diag.phase) {
                        WebastoDiag.Phase.TESTING -> diag.testElapsedMs / WebastoDiag.TEST_MS.toFloat()
                        WebastoDiag.Phase.IDLE -> null
                        else -> 0.4f
                    }
                    frac?.let {
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.width(540.dp).height(4.5.dp).clip(RoundedCornerShape(2.dp)).background(C.track)) {
                            Box(Modifier.fillMaxWidth(it.coerceIn(0f, 1f)).height(4.5.dp).background(C.accent))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    when {
                        diag.busy -> PrimaryButton("Zatrzymaj") { diag.stop() }
                        else -> {
                            if (diag.responding == true && !diag.locked && (testView || diag.faults.orEmpty().isNotEmpty()))
                                PrimaryButton("Test: 3 min") { confirm = "test" }
                            PrimaryButton("Sprawdź ponownie") { diag.clearTest(); diag.read() }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                when {
                    diag.responding == null -> Checking()
                    diag.responding == false -> NoAnswer()
                    testView -> { TestLeft(diag, Modifier.weight(1f)); TestRight(diag, Modifier.weight(1f)) }
                    else -> { StateLeft(diag, Modifier.weight(1f)) { confirm = "unlock" }; StateRight(diag, Modifier.weight(1f)) { confirm = "test" } }
                }
            }
        }
        when (confirm) {
            "unlock" -> ConfirmPopup(
                "Odblokować Webasto?",
                "Zdejmuję blokadę po nieudanych uruchomieniach. Webasto samo się nie zapali – ruszy z pilota, timera albo testu.",
                "Jeśli przyczyna zostanie (np. mało paliwa), po kolejnych nieudanych próbach zablokuje się znowu.",
                "Odblokuj", parked, { confirm = null },
            ) { confirm = null; diag.unlock() }
            "test" -> ConfirmPopup(
                "Uruchomić Webasto na 3 minuty?",
                "Webasto zapali się jak przy ogrzewaniu postojowym i samo zgaśnie. Przez ten czas nie słucha poleceń z auta.",
                "Spaliny wychodzą pod autem – nie w zamkniętym garażu. Paliwo: co najmniej ¼ baku.",
                "Uruchom", parked, { confirm = null },
            ) { confirm = null; diag.clearTest(); diag.startTest() }
        }
    }
}

private fun subtitle(d: WebastoDiag): Pair<String, Color> = when {
    d.phase == WebastoDiag.Phase.READING -> "Łączę z modułem Webasto (adres 0x7A)…" to C.text3
    d.phase == WebastoDiag.Phase.ACTION -> "Odblokowuję…" to C.text3
    d.phase == WebastoDiag.Phase.TESTING -> "Test pracy · ${mmss(d.testElapsedMs)} z ${mmss(WebastoDiag.TEST_MS)}" to C.text3
    d.testResult == WebastoDiag.TestResult.NO_FLAME -> "Test przerwany po ${mmss(d.testElapsedMs)}" to C.warning
    d.testResult == WebastoDiag.TestResult.REFUSED -> "Webasto nie przyjęło polecenia testu" to C.warning
    d.testResult != null -> "Test zakończony po ${mmss(d.testElapsedMs)}" to C.text3
    d.responding == false -> "Moduł nie odpowiada · adres 0x7A" to C.warning
    d.message != null -> d.message!! to C.text3
    d.responding == true -> "Moduł odpowiada · adres 0x7A · " + whenText(d.time) to C.text3
    else -> "" to C.text3
}

private fun mmss(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

private fun whenText(t: Long): String {
    if (t == 0L) return ""
    val today = SimpleDateFormat("yyyyMMdd", Locale.ROOT).let { it.format(Date(t)) == it.format(Date()) }
    return (if (today) "dziś " else SimpleDateFormat("d.MM ", Locale.ROOT).format(Date(t))) +
        SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(t))
}

@Composable
private fun Checking() = Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
    Text("Sprawdzam ogrzewanie postojowe", style = ts(24.sp(), weight = FontWeight.Medium))
    Text("Pytam moduł Webasto o stan pracy, ustawienie (ogrzewanie czy tylko dogrzewacz), pamięć błędów i liczniki.",
        style = ts(16.sp(), C.text2), modifier = Modifier.width(1050.dp))
    Text("Tylko odczyt – nic w aucie się nie zmienia. Zapłon włączony.", style = ts(14.sp(), C.text3))
}

@Composable
private fun NoAnswer() = Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
    Text("Webasto nie odpowiada", style = ts(24.sp(), weight = FontWeight.Medium))
    Text("Moduł nie odpowiedział na trzy zapytania. Dlatego w błędach sterowników go nie widać – nie ma też jego błędów.",
        style = ts(16.sp(), C.text2), modifier = Modifier.width(1050.dp))
    Spacer(Modifier.height(6.dp))
    SectionLabel("Co sprawdzić")
    Text("1. Bezpiecznik Webasto (skrzynka w bagażniku).\n2. Zasilanie i masa przy nagrzewnicy (prawe nadkole z przodu).\n" +
        "3. Przewody K-CAN do Webasto – przy zerwanym CAN-Low moduł działa, ale nie odpowiada.",
        style = ts(16.sp(), C.text2), modifier = Modifier.width(1050.dp))
}

/** Wiersz 72 px jak ListRow, z kolorem wartości. */
@Composable
private fun InfoRow(label: String, value: String, valueColor: Color = C.text2) {
    Row(Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(16.dp)).background(C.surface2).knobItem({}).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = ts(18.sp()), maxLines = 1, modifier = Modifier.weight(1f))
        Text(value, style = ts(18.sp(), valueColor), maxLines = 1)
    }
}

@Composable
private fun WarningCard(title: String, body: String, note: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(16.dp)).background(C.surface2)) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(C.warning))
        Row(Modifier.padding(horizontal = 30.dp, vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(title, style = ts(20.sp(), C.warning, FontWeight.Medium))
                Text(body, style = ts(16.sp(), C.text2))
                note?.let { Text(it, style = ts(14.sp(), C.text3)) }
            }
            action?.let { Spacer(Modifier.width(30.dp)); PrimaryButton(it, Modifier.width(240.dp), accent = true, onClick = onAction) }
        }
    }
}

private fun codingText(c: WebastoParse.Coding?) = when {
    c == null -> "–"
    c.disabled -> "Wyłączone"
    !c.parking -> "Dogrzewacz"
    else -> "Ogrzewanie postojowe"
}

@Composable
private fun StateLeft(d: WebastoDiag, modifier: Modifier, onUnlock: () -> Unit) {
    val s = d.status
    val c = d.coding
    Column(modifier.fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val stateRow = @Composable {
            InfoRow("Praca", s?.let { WebastoParse.stateText(it.state) } ?: "–", if (d.locked) C.warning else C.text2)
        }
        when {
            d.locked -> {
                WarningCard("Webasto zablokowane", "Po kilku nieudanych uruchomieniach Webasto blokuje się samo i nie rusza z pilota ani z timera.",
                    action = "Odblokuj", onAction = onUnlock)
                stateRow()
                InfoRow("Napięcie", s?.let { "%.1f V".format(it.voltage).replace('.', ',') } ?: "–")
            }
            c != null && (c.disabled || !c.parking) -> {
                WarningCard(if (c.disabled) "Wyłączone w kodowaniu" else "Ustawione jako dogrzewacz",
                    if (c.disabled) "Moduł jest wyłączony w kodowaniu – nie grzeje ani przy silniku, ani na postoju."
                    else "Moduł działa tylko przy pracującym silniku. Ogrzewanie postojowe (pilot, timer) jest w nim wyłączone w kodowaniu.",
                    note = "Zmiana kodowania – w serwisie albo przez NCS.")
                stateRow()
                InfoRow("Ustawienie", codingText(c), C.warning)
            }
            else -> {
                SectionLabel("Stan")
                stateRow()
                InfoRow("Ustawienie", codingText(c))
                InfoRow("Napięcie", s?.let { "%.1f V".format(it.voltage).replace('.', ',') } ?: "–")
                InfoRow("Płyn chłodzący", s?.let { "${it.coolantC} °C" } ?: "–")
            }
        }
    }
}

@Composable
private fun StateRight(d: WebastoDiag, modifier: Modifier, onTest: () -> Unit) {
    val f = d.faults.orEmpty().sortedByDescending { it.present }
    Column(modifier.fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (f.isNotEmpty()) {
            SectionLabel("Błędy · ${f.size}")
            StaleNote(d)
            Spacer(Modifier.height(4.dp))
            f.forEach { FaultRow(d, it) }
            if (d.locked || f.any { it.code == 0x9B29 || it.code == 0x9B2A })
                Text("Najczęściej: mało paliwa (poniżej ¼ baku Webasto nie rusza), słaby akumulator albo zapowietrzony przewód paliwa po tankowaniu do zera.",
                    style = ts(14.sp(), C.text3))
        } else {
            SectionLabel("Historia i błędy")
            InfoRow("Udane uruchomienia", d.starts?.let { "%,d".format(it).replace(',', ' ') } ?: "–")
            InfoRow("Czas pracy", d.hours?.let { "$it h" } ?: "–")
            InfoRow("Błędy", when { d.faults == null -> "nie podał – sprawdź ponownie"; d.faultsStale -> "Brak (odczyt z ${hhmm(d.faultsAt)})"; else -> "Brak" })
            Spacer(Modifier.height(4.dp))
            PrimaryButton("Test: uruchom na 3 min", Modifier.width(450.dp), onClick = onTest)
            Text("Tylko na postoju. Webasto zapali się i samo zgaśnie.", style = ts(14.sp(), C.text3))
        }
    }
}

@Composable
private fun FaultRow(d: WebastoDiag, e: DtcFault) {
    val t = d.text(e.code)
    val (st, col) = when {
        e.present && e.stored -> "aktywny" to C.critical
        e.present -> "występuje" to C.warning
        else -> "zapisany" to C.text3
    }
    Column {
        Row(Modifier.fillMaxWidth().padding(bottom = 18.dp).knobItem({})) {
            Text(e.codeHex, style = ts(14.sp(), C.text3, FontWeight.Medium), modifier = Modifier.width(84.dp).padding(top = 2.dp))
            Column(Modifier.weight(1f)) {
                Text(t?.first ?: "Kod ${e.codeHex}", style = ts(16.sp()))
                Spacer(Modifier.height(6.dp))
                Text(listOfNotNull(if (e.present) "Występuje teraz" else "Teraz nie występuje", t?.second).joinToString(" · "),
                    style = ts(14.sp(), C.text3), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.width(150.dp).padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(col)); Spacer(Modifier.width(12.dp))
                Text(st, style = ts(14.sp(), col, FontWeight.Medium))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.5.dp).background(C.track))
    }
}

@Composable
private fun TestLeft(d: WebastoDiag, modifier: Modifier) {
    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (d.testResult) {
            null -> {
                val s = d.status
                Text(s?.let { WebastoParse.stateText(it.state) } ?: "Uruchamiam…", style = ts(24.sp(), weight = FontWeight.Medium))
                val step = s?.let { WebastoParse.startStep(it.state) }
                Text(when {
                    step != null -> "Rozruch · etap ${step + 1} z 4"
                    s != null -> WebastoParse.group(s.state)?.text ?: ""
                    else -> ""
                }, style = ts(16.sp(), C.text3))
                Spacer(Modifier.height(12.dp))
                WebastoParse.STEPS.forEachIndexed { i, name ->
                    val now = step == i || (i == 3 && d.flameAtMs != null)
                    val done = i in d.testSteps && !now
                    Row(Modifier.height(66.dp).width(690.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(15.dp).clip(CircleShape).background(when { now -> C.accent; done -> C.text3; else -> C.track }))
                        Spacer(Modifier.width(30.dp))
                        Text(name, style = ts(18.sp(), if (now || done) C.text else C.text3), modifier = Modifier.weight(1f))
                        Text(when { i == 3 && d.flameAtMs != null -> "po ${d.flameAtMs!! / 1000} s"; now -> "teraz"; done -> "✓"; else -> "" },
                            style = ts(16.sp(), if (now) C.accent else C.text3, FontWeight.Medium))
                    }
                }
            }
            WebastoDiag.TestResult.FLAME, WebastoDiag.TestResult.STOPPED -> {
                Text(if (d.flameAtMs != null) "Działa – płomień po ${d.flameAtMs!! / 1000} s" else "Test zatrzymany",
                    style = ts(24.sp(), weight = FontWeight.Medium))
                Text(if (d.flameAtMs != null) "Webasto zapaliło się i grzało. Jeśli nie rusza z pilota ani timera, przyczyna jest poza nagrzewnicą: ustawienie (dogrzewacz), pilot albo poziom paliwa."
                    else "Zatrzymałeś test przed zapłonem.", style = ts(16.sp(), C.text2))
            }
            WebastoDiag.TestResult.NO_FLAME -> {
                Text("Nie zapaliło się", style = ts(24.sp(), C.warning, FontWeight.Medium))
                Text("Czujnik płomienia nic nie wykrył. Etapy, które przeszło: " +
                    (d.testSteps.sorted().joinToString(" → ") { WebastoParse.STEPS[it].lowercase() }.ifEmpty { "żaden" }) + ".",
                    style = ts(16.sp(), C.text2))
                Spacer(Modifier.height(12.dp))
                SectionLabel("Co sprawdzić")
                Text("1. Paliwo: co najmniej ¼ baku.\n2. Przewód paliwa – po tankowaniu do zera bywa zapowietrzony; pomagają 2–3 próby.\n3. Świeca żarowa i filtr pompki.",
                    style = ts(16.sp(), C.text2))
            }
            WebastoDiag.TestResult.REFUSED -> {
                Text("Webasto nie przyjęło testu", style = ts(24.sp(), C.warning, FontWeight.Medium))
                Text("Najczęściej, gdy jest zablokowane albo wyłączone w kodowaniu – sprawdź stan po lewej po ponownym odczycie.",
                    style = ts(16.sp(), C.text2))
            }
        }
    }
}

@Composable
private fun TestRight(d: WebastoDiag, modifier: Modifier) {
    val s = d.status
    val f = d.faults.orEmpty()
    Column(modifier.fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (d.testResult != null && d.testResult != WebastoDiag.TestResult.FLAME && f.isNotEmpty()) {
            SectionLabel("Błędy · ${f.size}")
            Spacer(Modifier.height(4.dp))
            StaleNote(d)
            Spacer(Modifier.height(4.dp))
            f.sortedByDescending { it.present }.forEach { FaultRow(d, it) }
        } else {
            SectionLabel(if (d.testResult == null) "Na żywo" else "Ostatni odczyt")
            InfoRow("Dmuchawa spalania", s?.let { "${it.blowerPct} %" } ?: "–")
            InfoRow("Świeca żarowa", s?.let { "${it.glowPct} %" } ?: "–")
            InfoRow("Pompka paliwa", s?.let { "%.1f Hz".format(it.pumpHz).replace('.', ',') } ?: "–")
            InfoRow("Płyn · napięcie", s?.let { "${it.coolantC} °C · " + "%.1f V".format(it.voltage).replace('.', ',') } ?: "–")
            if (d.testResult == null) Text("W czasie testu Webasto nie słucha poleceń z auta.", style = ts(14.sp(), C.text3))
            else if (d.faults == null) InfoRow("Błędy", "nie podał – sprawdź ponownie")
        }
    }
}

@Composable
private fun ConfirmPopup(title: String, body: String, note: String, action: String, parked: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    KnobBlock("popup", Modifier.fillMaxSize(), modal = true, frame = false) { km ->
        Box(km.background(Color.Black.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss),
            contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(720.dp).shadow(24.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
                    .background(C.surface2).clickable(remember { MutableInteractionSource() }, null) {}.padding(36.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Text(title, style = ts(20.sp(), weight = FontWeight.Medium))
                Text(body, style = ts(16.sp(), C.text2))
                Text(if (parked) note else "Zatrzymaj auto – tylko na postoju.", style = ts(14.sp(), if (parked) C.text3 else C.warning))
                Row(horizontalArrangement = Arrangement.spacedBy(36.dp), modifier = Modifier.padding(top = 18.dp)) {
                    if (parked) PrimaryButton(action, Modifier.weight(1f), accent = true, onClick = onConfirm)
                    PrimaryButton("Anuluj", Modifier.weight(1f), onClick = onDismiss)
                }
            }
        }
    }
}

/** Ostatni odczyt błędów nie przeszedł – lista pochodzi z wcześniejszego. */
@Composable
private fun StaleNote(d: WebastoDiag) {
    if (d.faultsStale) Text("Ostatni odczyt błędów nie przeszedł – lista z ${hhmm(d.faultsAt)}", style = ts(14.sp(), C.warning))
}

private fun hhmm(t: Long) = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date(t))

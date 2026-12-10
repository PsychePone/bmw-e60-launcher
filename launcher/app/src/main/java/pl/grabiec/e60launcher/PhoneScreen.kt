package pl.grabiec.e60launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/*
 * Ekran Telefon (FigCraft rząd y 6762, docs/13): karta M 760 obok mapy, zakładki Ostatnie / Kontakty / Klawiatura,
 * rozmowa w tej samej karcie, mapa zostaje. Dane i polecenia: Phone.kt (aplikacja Bluetooth KSW).
 * Jednostki 1920 (FigCraft × 1,5); treść karty od (24, 24) – EdgeCard, więc pozycje z ramki minus 24.
 */
private const val CARD_W = 1140f
private const val IN_W = 1114f
private const val M = 32f   // margines w karcie (56 od krawędzi ekranu)

@Composable
fun PhoneScreen() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    EdgeCard(CARD_W, IN_W) {
        when {
            Phone.inCall -> CallView()
            !Phone.connected -> NoPhone()
            else -> {
                Text("Telefon", style = ts(24.sp(), weight = FontWeight.Medium), modifier = Modifier.at(M, M))
                Text("${Phone.device ?: "Telefon"} · połączony", style = ts(14.sp(), C.text3), modifier = Modifier.at(M, M + 51))
                Box(Modifier.at(IN_W - M - 3 * 168 - 2 * 12, 24)) {
                    OptionGroup(listOf("Ostatnie", "Kontakty", "Klawiatura"), tab, 168.dp) { tab = it }
                }
                Box(Modifier.at(M, 138).width((IN_W - 2 * M).dp).height((552 + 24 - 138).dp)) {
                    when (tab) {
                        0 -> Recents()
                        1 -> Contacts()
                        else -> Keypad()
                    }
                }
            }
        }
    }
}

@Composable
private fun RowCard(title: String, sub: String, right: String = "", icon: ImageVector? = null, iconTint: Color = C.text2,
                    titleColor: Color = C.text, onClick: () -> Unit) {
    val (src, pressed) = pressSource()
    Row(
        Modifier.fillMaxWidth().height(84.dp).clip(RoundedCornerShape(16.dp)).background(if (pressed) C.track else C.surface2)
            .knobItem(onClick).clickable(interactionSource = src, indication = null, onClick = onClick).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = iconTint, modifier = Modifier.size(30.dp)); Spacer(Modifier.width(24.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = ts(18.sp(), titleColor, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = ts(14.sp(), C.text3), maxLines = 1)
        }
        if (right.isNotEmpty()) Text(right, style = ts(14.sp(), C.text3))
    }
}

@Composable
private fun Recents() {
    val list = Phone.recents
    if (list.isEmpty()) { Text("Brak historii połączeń", style = ts(16.sp(), C.text3)); return }
    // zwykła przewijana kolumna, nie LazyColumn: gałka widzi tylko złożone elementy (radio 24.11.2026: nie dało się
    // zejść niżej niż ekran) – elementy pod spodem przewija bringIntoView z knobItem
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        list.forEach { c ->
            val missed = c.type == Phone.CallType.MISSED
            val name = c.name.ifBlank { Phone.nameFor(c.num) ?: c.num }
            RowCard(name,
                when (c.type) { Phone.CallType.IN -> "Przychodzące"; Phone.CallType.OUT -> "Wychodzące"; Phone.CallType.MISSED -> "Nieodebrane" } +
                    if (name != c.num) " · ${c.num}" else "",
                c.time,
                when (c.type) {
                    Phone.CallType.IN -> Icons.AutoMirrored.Filled.CallReceived; Phone.CallType.OUT -> Icons.AutoMirrored.Filled.CallMade
                    Phone.CallType.MISSED -> Icons.AutoMirrored.Filled.CallMissed
                },
                iconTint = if (missed) C.critical else C.text2, titleColor = if (missed) C.critical else C.text,
            ) { Phone.dial(c.num) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Contacts() {
    val list = Phone.contacts
    if (list.isEmpty()) { Text("Kontakty z telefonu jeszcze się nie wczytały", style = ts(16.sp(), C.text3)); return }
    // kontakt z kilkoma numerami: klik rozwija numery pod spodem (bez popupu – gałka idzie po nich dalej w dół)
    var open by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        list.groupBy { it.name.firstOrNull()?.uppercaseChar() ?: '#' }.forEach { (letter, people) ->
            Text("$letter", style = ts(14.sp(), C.text3, FontWeight.Medium), modifier = Modifier.padding(top = 6.dp))
            people.forEach { p ->
                val key = "${p.name}|${p.num}"
                androidx.compose.runtime.key(key) {
                    if (p.nums.size <= 1) RowCard(p.name, p.num) { Phone.dial(p.num) }
                    else {
                        RowCard(p.name, numbersLabel(p.nums.size) + if (open == key) " ▴" else " ›") { open = if (open == key) null else key }
                        if (open == key) p.nums.forEach { n -> RowCard(n, p.name) { Phone.dial(n) } }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** „2 numery”, „5 numerów”, „22 numery”. */
internal fun numbersLabel(n: Int): String {
    val few = n % 10 in 2..4 && n % 100 !in 12..14
    return "$n " + if (few) "numery" else "numerów"
}

@Composable
private fun Keypad(dtmf: Boolean = false) {
    var num by rememberSaveable { mutableStateOf("") }
    val keys = listOf("1" to "", "2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL", "6" to "MNO",
        "7" to "PQRS", "8" to "TUV", "9" to "WXYZ", "*" to "", "0" to "+", "#" to "")
    Row {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            keys.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (d, l) ->
                        val (src, pressed) = pressSource()
                        val click = { num += d; if (dtmf) Phone.dtmf(d[0]) }
                        Column(
                            Modifier.width(156.dp).height(84.dp).clip(RoundedCornerShape(16.dp)).background(if (pressed) C.track else C.surface2)
                                .knobItem(click).clickable(interactionSource = src, indication = null, onClick = click),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                        ) {
                            Text(d, style = ts(24.sp(), weight = FontWeight.Medium))
                            if (l.isNotEmpty()) Text(l, style = ts(11.sp(), C.text3, FontWeight.Medium))
                        }
                    }
                }
            }
        }
        if (!dtmf) Column(Modifier.padding(start = 36.dp)) {
            Text(num.ifEmpty { "Wpisz numer" }, style = ts(32.sp(), if (num.isEmpty()) C.text3 else C.text, FontWeight.Medium), maxLines = 1)
            // podpowiedź z dowolnego numeru kontaktu
            val hint = if (num.length < 3) null else Phone.contacts.firstNotNullOfOrNull { c ->
                c.nums.firstOrNull { it.filter(Char::isDigit).contains(num) }?.let { Phone.Contact(c.name, it) }
            }
            Text(hint?.let { "${it.name} · ${it.num}" } ?: "", style = ts(14.sp(), C.text3), maxLines = 1)
            Spacer(Modifier.height(170.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(Icons.Filled.Call, "Zadzwoń", C.accent, C.onAccent) { Phone.dial(hint?.num ?: num) }
                Pill(null, "⌫", C.surface2, C.text2) { num = num.dropLast(1) }
            }
        }
    }
}

@Composable
private fun Pill(icon: ImageVector?, label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Row(
        Modifier.height(84.dp).clip(RoundedCornerShape(42.dp)).background(bg).knobItem(onClick)
            .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = onClick)
            .padding(horizontal = 36.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(34.dp))
        Text(label, style = ts(18.sp(), fg, FontWeight.Medium))
    }
}

@Composable
private fun CallView() {
    val name = Phone.callerName ?: Phone.nameFor(Phone.callerNum)
    val num = Phone.callerNum.orEmpty()
    var showPad by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(android.os.SystemClock.uptimeMillis()) }
    // licznik także przy wychodzącym: na radiu stan 4 trwa całą rozmowę (docs/09) – wcześniej było „Łączenie…” do końca
    LaunchedEffect(Phone.hfp) { while (Phone.inCall && Phone.hfp != Phone.INCOMING) { now = android.os.SystemClock.uptimeMillis(); delay(500) } }
    val state = when {
        Phone.hfp == Phone.INCOMING -> "Połączenie przychodzące"
        Phone.talkSince == 0L -> "Łączenie…"
        else -> ((now - Phone.talkSince) / 1000).coerceAtLeast(0).let { "%d:%02d".format(it / 60, it % 60) }
    }
    Text("Rozmowa · ${Phone.device ?: "telefon"}", style = ts(14.sp(), C.text3), modifier = Modifier.at(M, M + 9))
    Box(Modifier.at(M, 120).size(144.dp).clip(CircleShape).background(C.surface2), contentAlignment = Alignment.Center) {
        Text((name ?: num).firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?", style = ts(36.sp(), C.text2, FontWeight.Medium))
    }
    Column(Modifier.at(M + 180, 132)) {
        Text(name ?: num.ifEmpty { "Nieznany numer" }, style = ts(32.sp(), weight = FontWeight.Medium), maxLines = 1)
        if (name != null) Text(num, style = ts(16.sp(), C.text2))
        Text(state, style = ts(20.sp(), if (Phone.hfp == Phone.ACTIVE) C.accent else C.text3, FontWeight.Medium))
    }
    // Piotr 24.11.2026: „Klawiatura nic nie robi” – na radiu rozmowa wychodząca to cały czas stan 4 (nie 6),
    // więc klawiatura nigdy się nie pokazywała; teraz w każdej trwającej rozmowie (bez przychodzącego dzwonienia)
    if (showPad && Phone.inCall && Phone.hfp != Phone.INCOMING) Box(Modifier.at(M + 600, 120).width(500.dp)) { Keypad(dtmf = true) }
    Row(Modifier.at(M, 380), horizontalArrangement = Arrangement.spacedBy(84.dp), verticalAlignment = Alignment.Top) {
        if (Phone.hfp == Phone.INCOMING) {
            Round(Icons.Filled.Call, "Odbierz", C.accent, C.onAccent, 120) { Phone.answer() }
            Round(Icons.Filled.CallEnd, "Odrzuć", C.critical, Color.White, 120) { Phone.hangUp() }
        } else {
            Round(if (Phone.micMuted) Icons.Filled.MicOff else Icons.Filled.Mic, if (Phone.micMuted) "Włącz mikrofon" else "Wycisz",
                if (Phone.micMuted) C.accent else C.surface2, if (Phone.micMuted) C.onAccent else C.text, 96) { Phone.toggleMic() }
            Round(Icons.Filled.Dialpad, "Klawiatura", if (showPad) C.accent else C.surface2, if (showPad) C.onAccent else C.text, 96) { showPad = !showPad }
            Round(Icons.Filled.PhoneAndroid, if (Phone.audioOnPhone) "W aucie" else "Na telefon",
                if (Phone.audioOnPhone) C.accent else C.surface2, if (Phone.audioOnPhone) C.onAccent else C.text, 96) { Phone.toggleAudio() }
        }
    }
    if (Phone.hfp != Phone.INCOMING) Box(Modifier.at(IN_W - M - 120, 368)) {
        Round(Icons.Filled.CallEnd, "Rozłącz", C.critical, Color.White, 120) { Phone.hangUp() }
    }
}

@Composable
private fun Round(icon: ImageVector, label: String, bg: Color, fg: Color, d: Int, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(d.dp).clip(CircleShape).background(bg).knobItem(onClick, radius = (d / 2).dp)
            .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = onClick),
            contentAlignment = Alignment.Center) { Icon(icon, label, tint = fg, modifier = Modifier.size((d * 0.4f).dp)) }
        Text(label, style = ts(14.sp(), C.text3), textAlign = TextAlign.Center)
    }
}

@Composable
private fun NoPhone() {
    Text("Telefon", style = ts(24.sp(), weight = FontWeight.Medium), modifier = Modifier.at(M, M))
    Icon(Icons.Filled.PhoneAndroid, null, tint = C.text2, modifier = Modifier.at(M, 156).size(84.dp))
    Text("Telefon nie jest połączony", style = ts(24.sp(), weight = FontWeight.Medium), modifier = Modifier.at(M, 270))
    Text("Włącz Bluetooth w telefonie – połączy się sam z ostatnio używanym.", style = ts(16.sp(), C.text2), modifier = Modifier.at(M, 318))
    PrimaryButton("Połącz telefon  ›", Modifier.at(M, 400), accent = true) { BtControl.send("HFPCONN") }
}

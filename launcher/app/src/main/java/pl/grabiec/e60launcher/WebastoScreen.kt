package pl.grabiec.e60launcher

import android.widget.Toast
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
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Komfort › Webasto (FigCraft „Komfort › Webasto”, Piotr 24.11.2026: „robimy”). Cały ekran nad dockiem, dwie kolumny:
 * tryb i czas pracy po lewej, timery po prawej.
 *
 * Co działa naprawdę: timery czytane z auta (`0x5E2`, przychodzą przy zmianie w CCC – Climate.timer1/2), wentylacja
 * postojowa wł./wył. (`0x2A2`, przycisk na Komforcie). Tryb wybiera, co uruchamia przycisk Webasto na Komforcie –
 * ogrzewanie: CCC wysyła `0x2A2` B0 `C6` (nagranie 18.11.2026, docs/03) – z launchera po naprawie Webasto i zgodzie Piotra; dziś z CCC / pilota. Czasu pracy i zapisu
 * timerów nie ma na magistrali w znanej formie – zmiana w CCC; wiersze to podgląd z podpowiedzią.
 */
@Composable
fun WebastoScreen(c: Climate, settings: CarSettings, control: KCanControl?, diag: (@Composable () -> Unit)? = null, onBack: () -> Unit) {
    val ctx = LocalContext.current
    fun hint(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()
    val mode = settings.get(K_WEBASTO_MODE, 1)   // 0 ogrzewanie, 1 wentylacja (jedyna, którą launcher umie uruchomić)
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.at(0, 0).width(1920.dp).height(TILE_H.dp).background(C.surface).padding(56.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SubHeader("Komfort", "Webasto", onBack)
                Spacer(Modifier.weight(1f))
                diag?.invoke()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                Column(Modifier.width(880.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Text("Tryb", style = ts(16.sp(), C.text3))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OptionChip("Ogrzewanie postojowe", mode == 0) { settings.set(K_WEBASTO_MODE, 0) }
                        OptionChip("Wentylacja postojowa", mode == 1) { settings.set(K_WEBASTO_MODE, 1) }
                    }
                    Text("Ogrzewanie grzeje silnik i kabinę. Wentylacja tylko przewietrza kabinę latem.",
                        style = ts(16.sp(), C.text3))
                    Text("Czas pracy", style = ts(16.sp(), C.text3))
                    ListRow("Po uruchomieniu pracuje przez", "jak w CCC") { hint("Czas pracy ustawia się w CCC (Webasto › czas pracy)") }
                    val heat = mode == 0
                    val on = if (heat) c.webastoHeat else c.webastoVent
                    val waiting = c.webastoTarget?.let { it.heat == heat && it.on != on } == true
                    ListRow(
                        (if (heat) "Ogrzewanie " else "Wentylacja ") + when { waiting -> if (on) "– wyłączam…" else "– włączam…"; on -> "pracuje"; heat -> "wyłączone"; else -> "wyłączona" },
                        if (on) "Wyłącz" else "Włącz", selected = on,
                    ) { webastoToggle(settings, c, control) }
                    WebastoAck(c)
                }
                Column(Modifier.width(880.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Text("Timery", style = ts(16.sp(), C.text3))
                    listOf(c.timer1, c.timer2).forEachIndexed { i, t ->
                        ListRow("Timer ${i + 1} · " + (t?.let { "gotowe na ${it.first}" } ?: "nieznany"),
                            when { t == null -> "–"; t.second -> "Aktywny"; else -> "Wył." }, selected = t?.second == true) {
                            hint("Timery zmienia się w CCC – launcher pokazuje ustawienie z auta")
                        }
                    }
                    Text("Godziny i stan timerów przychodzą z auta po zmianie w CCC. Zmiana z launchera – po nagraniu ramki w aucie.",
                        style = ts(16.sp(), C.text3))
                }
            }
        }
    }
}

/** Tryb przycisku Webasto (0 ogrzewanie, 1 wentylacja) – Ustawienia launchera. */
const val K_WEBASTO_MODE = "webasto_tryb"

/** Przycisk Webasto (Komfort, ekran Webasto): wentylacja albo ogrzewanie wg trybu, wł. ↔ wył. */
fun webastoToggle(settings: CarSettings, c: Climate, control: KCanControl?) {
    val heat = settings.get(K_WEBASTO_MODE, 1) == 0
    val on = !(if (heat) c.webastoHeat else c.webastoVent)
    when {
        control == null -> if (heat) c.webastoHeat = on else c.webastoVent = on      // bez K-CAN (emulator)
        heat -> control.webastoHeat(on)
        else -> control.webastoVent(on)
    }
}

/**
 * Potwierdzenie z auta (Piotr 24.11.2026): po poleceniu czekamy ~5 s na zmianę `0x2F0`; bez niej komunikat. Webasto
 * nie potwierdziło grzania też przy poleceniu z CCC (18.11.2026) – wtedy warto zajrzeć do Diagnostyki.
 */
@Composable
fun WebastoAck(c: Climate) {
    val ctx = LocalContext.current
    val t = c.webastoTarget
    val done = t != null && (if (t.heat) c.webastoHeat else c.webastoVent) == t.on
    androidx.compose.runtime.LaunchedEffect(t, done) {
        if (t == null) return@LaunchedEffect
        if (done) { c.webastoTarget = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(5000)
        if (c.webastoTarget === t) {
            c.webastoTarget = null
            android.util.Log.i("E60Webasto", "brak potwierdzenia: ${if (t.heat) "grzanie" else "wentylacja"} ${if (t.on) "wł." else "wył."}")
            Toast.makeText(ctx, "Webasto nie potwierdziło" + if (t.on && t.heat) " – sprawdź Webasto › Diagnostyka" else "", Toast.LENGTH_LONG).show()
        }
    }
}

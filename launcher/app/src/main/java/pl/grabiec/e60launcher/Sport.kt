package pl.grabiec.e60launcher

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Dane silnika na żywo z K-CAN (autor, 19.11.2026: ekran Sport – moc, moment, temperatury).
 *  - obroty: `0x0AA` B4–B5 / 4 (z nagrań: zimny start ~980, wolne obroty ~660 – zgodne z N52),
 *  - moment: `0x0A8` 12 bitów ze znakiem (starszy półbajt B3 + B4) × 0,5 Nm – **do potwierdzenia w jeździe**
 *    (w nagraniach tylko postój: od −40 do +20 Nm),
 *  - moc = moment × obroty / 9549 (kW), 1 kW = 1,36 KM,
 *  - temperatury oleju i płynu: `0x1D0` (Computer.coolantC / oilC),
 *  - temperatura skrzyni, napięcie, poziom oleju: diagnostyka silnika i skrzyni (EngineDiag, docs/15).
 * Ramki przychodzą ~27 razy/s – stan Compose odświeżany najwyżej co 100 ms.
 */
object EngineLive {
    var rpm by mutableStateOf<Int?>(null); private set
    var torqueNm by mutableStateOf<Double?>(null); private set
    var powerKw by mutableStateOf<Double?>(null); private set
    var peakPowerKw by mutableStateOf(0.0); private set
    var peakTorqueNm by mutableStateOf(0.0); private set
    var peakRpm by mutableStateOf(0); private set
    /** Dźwignia, tryb i bieg z `0x1D2` („D 3”, „DS 3”, „M3”, „P”) – KCanDecode.gearText. */
    var gearText by mutableStateOf<String?>(null)

    @Volatile private var rawRpm: Int? = null
    @Volatile private var rawTorque: Double? = null
    @Volatile private var posted = false
    private var lastUi = 0L
    private val main = Handler(Looper.getMainLooper())

    /** Wątek K-CAN. */
    fun onRpm(v: Int) { rawRpm = v; schedule() }
    fun onTorque(v: Double) { rawTorque = v; schedule() }

    private fun schedule() {
        if (posted) return
        posted = true
        val wait = (100L - (SystemClock.uptimeMillis() - lastUi)).coerceAtLeast(0L)
        main.postDelayed({
            posted = false; lastUi = SystemClock.uptimeMillis()
            val r = rawRpm; val t = rawTorque
            rpm = r; torqueNm = t
            powerKw = if (r != null && t != null) max(0.0, t) * r / 9549.0 else null
            if (r != null && r > peakRpm) peakRpm = r
            if (t != null && t > peakTorqueNm) peakTorqueNm = t
            powerKw?.let { if (it > peakPowerKw) peakPowerKw = it }
        }, wait)
    }

    fun resetPeaks() { peakPowerKw = 0.0; peakTorqueNm = 0.0; peakRpm = 0 }

    // --- 0–100 km/h (prędkość z EventCenter), liczone, gdy ekran Sport jest otwarty ---
    var sprintMs by mutableStateOf<Long?>(null); private set
    var sprintRunning by mutableStateOf(false); private set
    private var sprintStart = 0L
    private var wasStopped = false

    fun onSpeed(kmh: Int?) {
        val v = kmh ?: return
        val now = SystemClock.elapsedRealtime()
        when {
            v == 0 -> { wasStopped = true; sprintRunning = false }
            wasStopped && !sprintRunning && v > 0 -> { sprintRunning = true; sprintStart = now; wasStopped = false }
            sprintRunning && v >= 100 -> { sprintRunning = false; sprintMs = now - sprintStart }
        }
    }

    // --- dane przykładowe (Paparazzi / podgląd) ---
    fun demo() { gearText = "DS 3"; rpm = 4200; torqueNm = 288.0; powerKw = 126.6; peakPowerKw = 182.0; peakTorqueNm = 298.0; peakRpm = 6500; sprintMs = 6900 }

    // Skale dla N52B30 (530i E60 przedlift, 03/2005–03/2007): 190 kW (258 KM) przy 6600 obr/min, 300 Nm przy
    // 2500–4000 obr/min, czerwone pole od 7000 obr/min. Skala z małym zapasem, żeby maksimum nie było końcem łuku.
    const val RPM_MAX = 7500
    const val RPM_RED = 7000
    const val KW_MAX = 200.0      // 190 kW = 95 % łuku
    const val NM_MAX = 320.0      // 300 Nm = 94 % łuku
}

/**
 * Ekran Sport (Auto › Silnik ›): trzy zegary – obroty, moc, moment – ze wskaźnikiem szczytu, pod nimi temperatury
 * oleju i płynu, prędkość i pomiar 0–100 km/h. Pierwsza wersja układu (Claude, 19.11.2026) – do projektu autora
 * w FigCraft. Pełny ekran nad dockiem, płaski styl jak reszta (bez gradientów).
 */
@Composable
fun SportScreen(computer: Computer, speedKmh: Int?, gear: Gear? = null, onBack: () -> Unit) {
    val u = UnitPrefs.current
    LaunchedEffect(speedKmh) { EngineLive.onSpeed(speedKmh) }
    Box(Modifier.fillMaxSize()) {
        EdgeCard(1920f, 1920f - 25.5f) {
            BackButton("Auto", Modifier.at(32, 32), onBack)
            Text("Sport", style = ts(24.sp(), weight = FontWeight.Medium), modifier = Modifier.at(214, 46))
            // z diagnostyki silnika (EnginePoller, gdy włączony w Ustawieniach › Jazda) – napięcie i poziom oleju z czujnika
            val diagLine = listOfNotNull(
                EngineDiag.batteryV?.let { "Napięcie %.1f V".format(it).replace('.', ',') },
                EngineDiag.oilLevel?.let { "poziom oleju %.0f mm".format(it) },
            ).joinToString(" · ")
            if (diagLine.isNotEmpty()) Text(diagLine, style = ts(14.sp(), C.text3), modifier = Modifier.at(370, 56))
            Box(Modifier.at(1920 - 32 - 260, 32).width(260.dp).height(72.dp).clip(RoundedCornerShape(16.dp)).background(C.surface2)
                .press { EngineLive.resetPeaks() }, contentAlignment = Alignment.Center) {
                Text("Zeruj szczyty", style = ts(16.sp(), weight = FontWeight.Medium))
            }

            val ps = EngineLive.powerKw
            Row(Modifier.at(40, 126), horizontalArrangement = Arrangement.spacedBy(56.dp)) {
                Dial("Obroty", EngineLive.rpm?.let { "%d".format(it) } ?: "–", "obr/min",
                    (EngineLive.rpm ?: 0) / EngineLive.RPM_MAX.toFloat(), EngineLive.peakRpm / EngineLive.RPM_MAX.toFloat(),
                    red = EngineLive.RPM_RED / EngineLive.RPM_MAX.toFloat(), peakText = "max ${EngineLive.peakRpm}")
                Dial("Moc", ps?.let { "%d".format(Math.round(it * 1.36)) } ?: "–", "KM",
                    ((ps ?: 0.0) / EngineLive.KW_MAX).toFloat(), (EngineLive.peakPowerKw / EngineLive.KW_MAX).toFloat(),
                    peakText = "max ${Math.round(EngineLive.peakPowerKw * 1.36)} KM · ${ps?.let { Math.round(it) } ?: "–"} kW")
                Dial("Moment", EngineLive.torqueNm?.let { "%d".format(Math.round(max(0.0, it))) } ?: "–", "Nm",
                    (max(0.0, EngineLive.torqueNm ?: 0.0) / EngineLive.NM_MAX).toFloat(), (EngineLive.peakTorqueNm / EngineLive.NM_MAX).toFloat(),
                    peakText = "max ${Math.round(EngineLive.peakTorqueNm)} Nm")
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    fun t(c: Int?) = c?.let { "%d".format(Math.round(u.temp(it.toFloat()))) } ?: "–"
                    val tu = if (u.fahrenheit) "°F" else "°C"
                    // olej z K-CAN 0x1D0, a gdy go nie ma – z czujnika DME (EngineDiag)
                    val oil = computer.oilC ?: EngineDiag.oilC?.let { Math.round(it) }
                    SportTile("Olej", t(oil), tu, warn = (oil ?: 0) >= 130)
                    // skrzynia GS19: olej zwykle 70–90 °C, od ~120 °C tryb ochronny
                    SportTile("Skrzynia", t(EngineDiag.gearboxC), tu, warn = (EngineDiag.gearboxC ?: 0) >= 120)
                    SportTile("Płyn chłodzący", t(computer.coolantC), tu, warn = (computer.coolantC ?: 0) >= 115)
                    // bieg z EventCenter (P / N / D / R) obok prędkości – autor, 20.11.2026
                    SportTile("Prędkość · bieg", speedKmh?.let { "%d".format(Math.round(u.speed(it.toDouble()))) } ?: "–",
                        u.speedUnit + ((EngineLive.gearText ?: gear?.name)?.let { " · $it" } ?: ""))
                    SportTile("0–100 km/h", when {
                        EngineLive.sprintRunning -> "…"
                        else -> EngineLive.sprintMs?.let { "%.1f".format(it / 1000.0).replace('.', ',') } ?: "–"
                    }, "s")
                }
            }
        }
    }
}

@Composable
private fun SportTile(label: String, value: String, unit: String, warn: Boolean = false) {
    Column(
        Modifier.width(400.dp).height(80.dp).clip(RoundedCornerShape(16.dp)).background(C.surface2).padding(horizontal = 24.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = ts(14.sp(), if (warn) C.warning else C.text3, FontWeight.Medium))
        ValueWithUnit(value, unit, 24)
    }
}

/** Zegar: łuk 270°, wartość w środku, kreska szczytu, czerwone pole od `red` (obroty). */
@Composable
private fun Dial(label: String, value: String, unit: String, frac: Float, peak: Float, red: Float? = null, peakText: String) {
    val d = 380.dp
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(d), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(d)) {
                val sw = 14.dp.toPx()
                val inset = sw / 2 + 6.dp.toPx()
                val tl = Offset(inset, inset)
                val sz = Size(size.width - inset * 2, size.height - inset * 2)
                drawArc(C.track, 135f, 270f, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
                // czerwone pole: początek prosty (granica 7000), koniec zaokrąglony jak szary łuk pod spodem –
                // inaczej spod prostego końca wystawało zaokrąglenie toru (autor, 19.11.2026)
                red?.let {
                    // kolor bez przezroczystości (mieszanka z tłem karty) – nakładające się końce nie ciemnieją
                    val rc = androidx.compose.ui.graphics.lerp(C.surface, C.critical, 0.55f)
                    val start = 135f + 270f * it; val sweep = 270f * (1f - it)
                    drawArc(rc, start, sweep - 0.5f, false, tl, sz, style = Stroke(sw))
                    drawArc(rc, start + sweep - 0.5f, 0.5f, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
                }
                val f = frac.coerceIn(0f, 1f)
                if (f > 0f) drawArc(if (red != null && f >= red) C.critical else C.accent, 135f, 270f * f, false, tl, sz,
                    style = Stroke(sw, cap = StrokeCap.Round))
                val p = peak.coerceIn(0f, 1f)
                if (p > 0f) {
                    val a = Math.toRadians((135.0 + 270.0 * p))
                    val r1 = sz.width / 2 - sw; val r2 = sz.width / 2 + sw
                    val c = Offset(size.width / 2, size.height / 2)
                    drawLine(C.text, c + Offset((cos(a) * r1).toFloat(), (sin(a) * r1).toFloat()),
                        c + Offset((cos(a) * r2).toFloat(), (sin(a) * r2).toFloat()), 4.dp.toPx())
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, style = ts(16.sp(), C.text3, FontWeight.Medium))
                Text(value, style = ts(48.sp(), weight = FontWeight.Medium))
                Text(unit, style = ts(16.sp(), C.text2, FontWeight.Medium))
            }
        }
        Text(peakText, style = ts(14.sp(), C.text3, FontWeight.Medium))
    }
}

@Suppress("unused") private val unusedColor = Color.Unspecified

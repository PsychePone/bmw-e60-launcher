package pl.grabiec.e60launcher

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/*
 * Ekran Komfort 1:1 z ramki „Komfort" w FigCrafcie (18.11.2026): karta 743×368 (×1,5 =
 * 1114,5×552), auto z góry na środku, kierowca po lewej, pasażer po prawej.
 * Funkcje z CCC (docs/08): intensywność AUTO (pigułka obok AUTO/MANUAL), temperatura
 * środkowego nawiewu (pierścień od zera w dwie strony), rozdział nawiewu w 11 położeniach.
 * Wszystko klikiem (gałka = główna nawigacja, bez przytrzymania w nowych funkcjach).
 * Stan z auta: K-CAN (KCanDecode.kt), tylko odczyt. Kliknięcia zmieniają na razie stan w pamięci – sterowanie po teście nadawania.
 */
@Composable
fun KomfortScreen(state: AppState, onSeat: (SeatSide) -> Unit = {}, compact: Boolean = false, onExpand: () -> Unit = {},
                  /** Temperatura zewnętrzna z EventCenter (°C), null = brak. */
                  outside: Float? = null) {
    val c = state.climate
    var showWeather by remember { androidx.compose.runtime.mutableStateOf(false) }
    val WEATHER_X = 28f
    // od docka tyle co pigułka trybu od górnej krawędzi ekranu (24 + 28 = 52), minus wysokość karty pogody
    val WEATHER_Y = TILE_H - 24f - 52f - 72f
    // Fokus na nawigacji (dotknięcie mapy): karta 416 px – kierowca bez zmian, pasażer w kolumnie obok,
    // bez kabiny 3D, ikon stanu i Webasto (przycina je karta). Ta sama krzywa i czas co lewa krawędź mapy.
    val t by animateFloatAsState(if (compact) 1f else 0f, tween(380, easing = FastOutSlowInEasing), label = "komfortCompact")
    fun lx(normal: Float, small: Float) = normal + (small - normal) * t
    val outer = lx(1140f, 624f)
    val expandOnTouch = if (compact) Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            onExpand()
        }
    } else Modifier
    val dim = c.auto
    // OFF z panelu: nawiew przygaszony, fotele i Webasto dalej aktywne (Piotr, 20.11.2026)
    val offA = if (c.offFromPanel) 0.3f else 1f
    // Z autem (K-CAN): kliknięcia wysyłają polecenia, stan wraca z auta. Przycisków panelu klimy nie da się
    // nacisnąć przez K-CAN – wtedy tylko komunikat.
    val ctl = state.control?.takeIf { c.live }
    val ctx = LocalContext.current
    val panelOnly = { android.widget.Toast.makeText(ctx, "Tylko z panelu klimy", android.widget.Toast.LENGTH_SHORT).show() }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.at(0, 0).width(outer.dp).height(TILE_H.dp).then(expandOnTouch)) {
        EdgeCard(outer, outer - 25.5f) {
            // Kabina 3D na całej karcie: przelot z tyłu na widok z góry (CabinScene.kt). Auto celowo
            // wychodzi poza dolną krawędź karty. Zapas (Paparazzi, brak Filamentu): render z góry.
            if (!compact) CabinScene(c, Modifier.fillMaxSize(), refFrac = CARD_REF_FRAC) {
                Image(
                    painterResource(R.drawable.e60_top), null, contentScale = ContentScale.FillBounds,
                    modifier = Modifier.at(CAR_X, CAR_Y).width(CAR_W.dp).height(CAR_H.dp)
                )
            }
            // Strumienie nawiewu są przypięte do kadru z góry - pojawiają się po przelocie.
            val inspection = LocalInspectionMode.current
            val overlay = remember { Animatable(if (inspection) 1f else 0f) }
            LaunchedEffect(Unit) {
                if (!inspection) { delay(CabinCam.INTRO_MS); overlay.animateTo(1f, tween(250)) }
            }
            if (!compact) Box(Modifier.fillMaxSize().graphicsLayer { alpha = overlay.value * (1f - t) }) { CabinOverlay(c) }

            // Gałka (19.11.2026): trzy mniejsze bloki zamiast 16 elementów w jednym – kierowca (tryb, dmuchawa,
            // nawiewy, fotel), pasażer, stan klimy i Webasto. Bloki leżą na karcie w (0, 0), więc pozycje elementów
            // zostają takie jak w ramce FigCrafta.
            val vm = Climate.VENT_MAX
            KnobBlock("kf_kierowca", Modifier.at(0, 0).width(410.dp).height(TILE_H.dp)) { km ->
            Box(km) {
            Row(Modifier.at(28, 28), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ModePill(c.modeLabel()) { if (ctl != null) panelOnly() else c.auto = !c.auto }
                IntensityPill(c.autoIntensity, active = c.autoFull) {
                    val next = (c.autoIntensity + 1) % 3
                    if (ctl != null) ctl.autoProgram(next) else c.autoIntensity = next
                }
            }

            // Dmuchawa z auta: stopień 0..9 z odczytu panelu klimy (IHKA, %), AUTO dmuchawy = „A”, brak odczytu = „–”.
            val fanLive = c.live && c.fanPct >= 0
            val fanLevel = if (fanLive) Climate.fanStep(c.fanPct) else if (c.live) 0 else c.fan
            val fanMax = if (c.live) Climate.FAN_STEPS else 5
            val fanBadge = when {
                c.live && !c.on -> null
                fanLive -> if (c.fanAuto) "A" else null
                dim -> "A"; c.live -> "–"; else -> null
            }
            LevelGauge(R.drawable.ic_wentylator, fanLevel, fanMax, Modifier.at(28, 105.6).alpha(offA), dim = dim && !fanLive, badge = fanBadge) { if (ctl != null) panelOnly() else c.manual { fan = (fan % 5) + 1 } }
            CenterTempGauge(c.ventCenterTemp, Modifier.at(178, 109.2).alpha(offA), onSet = { n ->
                val v = n.coerceIn(-Climate.CENTER_TEMP_MAX, Climate.CENTER_TEMP_MAX)
                if (ctl != null) ctl.airDriver(center = v) else c.ventCenterTemp = v
            }) {
                val next = Climate.nextCenterTemp(c.ventCenterTemp)
                if (ctl != null) ctl.airDriver(center = next) else c.ventCenterTemp = next
            }

            // kierowca
            LevelGauge(R.drawable.ic_szyba, c.ventWindshield, vm, Modifier.at(301.5, 109.2).alpha(offA), dim = dim,
                onSet = { n -> if (ctl != null) ctl.airDriver(windshield = n) else c.manual { ventWindshield = n } }) {
                val n = Climate.nextVent(c.ventWindshield); if (ctl != null) ctl.airDriver(windshield = n) else c.manual { ventWindshield = n }
            }
            LevelGauge(R.drawable.ic_nawiew_twarz, c.ventFaceDriver, vm, Modifier.at(301.5, 233.2).alpha(offA), dim = dim,
                onSet = { n -> if (ctl != null) ctl.airDriver(face = n) else c.manual { ventFaceDriver = n } }) {
                val n = Climate.nextVent(c.ventFaceDriver); if (ctl != null) ctl.airDriver(face = n) else c.manual { ventFaceDriver = n }
            }
            LevelGauge(R.drawable.ic_nawiew_nogi, c.ventFeetDriver, vm, Modifier.at(301.5, 357.2).alpha(offA), dim = dim,
                onSet = { n -> if (ctl != null) ctl.airDriver(feet = n) else c.manual { ventFeetDriver = n } }) {
                val n = Climate.nextVent(c.ventFeetDriver); if (ctl != null) ctl.airDriver(feet = n) else c.manual { ventFeetDriver = n }
            }
            // klik = kolejny poziom, przytrzymanie = ekran fotela (do zmiany razem z obsługą gałki)
            LevelGauge(R.drawable.ic_fotel, c.seatDriver, 3, Modifier.at(177.5, 234.2), color = C.heat, segments = 3,
                onLongClick = { onSeat(SeatSide.DRIVER) },
                onSet = { t -> if (ctl != null) repeat((t - c.seatDriver + 4) % 4) { ctl.seatPress(true) } else c.seatDriver = t }) { if (ctl != null) ctl.seatPress(true) else c.seatDriver = (c.seatDriver + 1) % 4 }

            }
            }

            // pasażer
            val px = lx(700f, 425f)
            KnobBlock("kf_pasazer", Modifier.at(px, 90f).width(lx(260f, 120f).dp).height((TILE_H - 90).dp)) { km ->
            Box(km) {
            LevelGauge(R.drawable.ic_nawiew_twarz, c.ventFacePass, vm, Modifier.at(lx(725f, 440f) - px, 233.2f - 90f).alpha(offA), dim = dim,
                onSet = { n -> if (ctl != null) ctl.airPassenger(face = n) else c.manual { ventFacePass = n } }) {
                val n = Climate.nextVent(c.ventFacePass); if (ctl != null) ctl.airPassenger(face = n) else c.manual { ventFacePass = n }
            }
            LevelGauge(R.drawable.ic_nawiew_nogi, c.ventFeetPass, vm, Modifier.at(lx(725f, 440f) - px, 357.2f - 90f).alpha(offA), dim = dim,
                onSet = { n -> if (ctl != null) ctl.airPassenger(feet = n) else c.manual { ventFeetPass = n } }) {
                val n = Climate.nextVent(c.ventFeetPass); if (ctl != null) ctl.airPassenger(feet = n) else c.manual { ventFeetPass = n }
            }
            LevelGauge(R.drawable.ic_fotel, c.seatPass, 3, Modifier.at(lx(849f, 440f) - px, lx(233.2f, 109.2f) - 90f), color = C.heat, segments = 3,
                onLongClick = { onSeat(SeatSide.PASSENGER) },
                onSet = { t -> if (ctl != null) repeat((t - c.seatPass + 4) % 4) { ctl.seatPress(false) } else c.seatPass = t }) { if (ctl != null) ctl.seatPress(false) else c.seatPass = (c.seatPass + 1) % 4 }

            }
            }

            // stan klimy i Webasto (w karcie 416 przycięte – bez bloku)
            if (!compact) KnobBlock("kf_stan", Modifier.at(870, 0).width(270.dp).height(200.dp)) { km ->
            Box(km) {
            Row(Modifier.at(886.5 - 870, 30), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatusIcon(R.drawable.ic_ac, c.ac) { if (ctl != null) panelOnly() else c.ac = !c.ac }
                StatusIcon(R.drawable.ic_recyrkulacja, c.recirc || c.recircAuto, badge = if (c.recircAuto && !c.recirc) "A" else null) { if (ctl != null) panelOnly() else c.recirc = !c.recirc }
                StatusIcon(R.drawable.ic_tylna_szyba, c.rearDefrost) { if (ctl != null) panelOnly() else c.rearDefrost = !c.rearDefrost }
                StatusIcon(R.drawable.ic_szyba_max, c.maxDefrost) { if (ctl != null) panelOnly() else c.maxDefrost = !c.maxDefrost }
            }
            // webasto
            // klik: wentylacja postojowa Webasto wł./wył. (z autem); przytrzymanie albo klik w godzinę – Komfort › Webasto
            val openWebasto = { state.open(Sub.WEBASTO) }
            // tryb z Komfort › Webasto: wentylacja – wł./wył.; ogrzewanie – startu z launchera jeszcze nie ma (docs/09)
            val webastoClick: () -> Unit = {
                if (state.settings.get(K_WEBASTO_MODE, 1) == 0)
                    android.widget.Toast.makeText(ctx, "Ogrzewanie Webasto – z CCC albo pilota (start z launchera po nagraniu ramki)", android.widget.Toast.LENGTH_SHORT).show()
                else ctl?.webastoVent(!c.webastoVent)
            }
            Box(Modifier.at(924.5 - 870, 84).size(88.dp).clip(CircleShape).press(webastoClick, openWebasto, radius = 44.dp),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_webasto), null, tint = if (c.webastoVent) C.accent else C.text2, modifier = Modifier.size(40.dp))
            }
            val now = java.util.Calendar.getInstance()
            Text(c.webastoText(now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE)), style = ts(18.sp(), C.text2),
                modifier = Modifier.at(1016.5 - 870 - 12, 111.5 - 12).press(openWebasto).padding(12.dp))
            }
            }
            // temperatura zewnętrzna pod Webasto (Piotr, 20.11.2026: dane auta tam, gdzie mają sens) – z EventCenter
            // bez pogody z sieci – sama temperatura z auta pod Webasto; z pogodą – karta w lewym dolnym rogu (Piotr 20.11.2026)
            val wd = Weather.data
            // Piotr 24.11.2026: karta przy krawędzi i dalej w prawo niż reszta – lewa krawędź jak pigułka trybu (28),
            // od docka taki sam odstęp jak pigułka od górnej krawędzi
            if (!compact && wd != null) WeatherCard(wd, outside, showWeather, Modifier.at(WEATHER_X, WEATHER_Y)) { showWeather = true }
            if (!compact && outside != null && wd == null) {
                val u = UnitPrefs.current
                Text("${Math.round(u.temp(outside))}° na zewnątrz", style = ts(16.sp(), C.text2, FontWeight.Medium),
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    modifier = Modifier.at(1083f - 240f, 189f).width(240.dp))
            }
        }
        }
        Weather.data?.let { wd -> if (showWeather && !compact) WeatherPopup(wd, Modifier.at(WEATHER_X, WEATHER_Y - 12 - 372)) { showWeather = false } }
    }
}

// Auto z góry na karcie (FigCraft „E60 render z góry"); CabinCam celuje w ten kadr.
internal const val CAR_X = 425.5f
internal const val CAR_Y = 50f
internal const val CAR_W = 263.5f
internal const val CAR_H = 619.4f

private val LETTER = TextUnit(1.5f, TextUnitType.Sp)

/** AUTO / MANUAL / OFF / MAX (Komfort/Tryb): AUTO = wypełniona, MAX = akcent, MANUAL i OFF = obrys. */
@Composable
private fun ModePill(label: String, onClick: () -> Unit) {
    val auto = label == "AUTO"
    val max = label == "MAX"
    Box(
        Modifier.height(44.dp).clip(RoundedCornerShape(22.dp))
            .then(when {
                max -> Modifier.background(C.accent)
                auto -> Modifier.background(C.surface2)
                else -> Modifier.border(2.dp, C.track, RoundedCornerShape(22.dp))
            })
            .press(onClick).padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label,
            style = ts(14.sp(), when { max -> C.onAccent; auto -> C.text; else -> C.text2 }, FontWeight.Medium).copy(letterSpacing = LETTER))
    }
}

/** Intensywność AUTO: trzy rosnące słupki + nazwa; klik: łagodna → średnia → mocna. */
@Composable
private fun IntensityPill(level: Int, active: Boolean, onClick: () -> Unit) {
    val names = listOf("Łagodna", "Średnia", "Mocna")
    Row(
        Modifier.height(43.5.dp).alpha(if (active) 1f else 0.4f).clip(RoundedCornerShape(22.dp))
            .border(2.dp, C.track, RoundedCornerShape(22.dp)).press(onClick)
            .padding(start = 20.dp, end = 21.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
            listOf(7.5f, 12.8f, 18f).forEachIndexed { i, h ->
                Box(Modifier.width(4.5.dp).height(h.dp).clip(RoundedCornerShape(1.5.dp)).background(if (i <= level) C.text2 else C.track))
            }
        }
        Text(names[level], style = ts(14.sp(), C.text2, FontWeight.Medium))
    }
}

/**
 * Temperatura środkowego nawiewu: pierścień jak pozostałe nawiewy, ale od znacznika zera u góry –
 * w prawo cieplej (heat), w lewo zimniej (accent). Ikona: nawiew na twarz + termometr (Piotr).
 */
@Composable
private fun CenterTempGauge(value: Int, modifier: Modifier, onSet: ((Int) -> Unit)? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    Box(
        modifier.size(88.dp).clip(CircleShape).background(if (pressed) C.surface2 else Color.Transparent)
            .knobItem(onClick, radius = 44.dp, onAdjust = onSet?.let { set -> { n: Int -> set(value + n) } }).clickable(interactionSource = src, indication = null, onClick = onClick),
    ) {
        Canvas(Modifier.size(88.dp)) {
            val sw = 4.dp.toPx()
            val inset = sw / 2 + 4.dp.toPx()
            val tl = Offset(inset, inset)
            val sz = Size(size.width - inset * 2, size.height - inset * 2)
            drawArc(C.track, 135f, 270f, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            if (value != 0) drawArc(
                if (value > 0) C.heat else C.accent, 270f, 135f * value / Climate.CENTER_TEMP_MAX, false, tl, sz,
                style = Stroke(sw, cap = StrokeCap.Round)
            )
            // znacznik zera (FigCraft: 3×9 u góry pierścienia)
            drawRoundRect(C.text3, Offset(size.width / 2 - 1.5.dp.toPx(), 3.dp.toPx()), Size(3.dp.toPx(), 9.dp.toPx()),
                androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()))
        }
        Icon(painterResource(R.drawable.ic_nawiew_twarz), null, tint = C.text, modifier = Modifier.at(16.5, 22.5).size(41.dp))
        Icon(painterResource(R.drawable.ic_termometr), null, tint = C.text, modifier = Modifier.at(52.5, 34.5).width(18.dp).height(27.dp))
    }
}

/** Ikona stanu klimy; `badge` – mała litera w prawym górnym rogu (AUC: „A” przy ikonie obiegu, Piotr 20.11.2026). */
@Composable
private fun StatusIcon(icon: Int, on: Boolean, badge: String? = null, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).press(onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, tint = if (on) C.text else C.track, modifier = Modifier.size(40.dp))
        if (badge != null) Text(badge, style = ts(10.sp(), C.accent, FontWeight.Medium), modifier = Modifier.at(30.5, -4))
    }
}

/**
 * Strumienie nawiewu na widoku z góry, współrzędne z FigCrafta (ramka „Komfort"). Pasażera
 * w projekcie nie widać (ukryty) – lustro kierowcy względem osi auta. Grzanie foteli pokazuje model 3D.
 * 19.11.2026 (Piotr: słabo widać, najlepiej animować): mocniejszy kolor z konturem i fale powietrza
 * płynące od nawiewu – szybsze i gęstsze przy wyższym poziomie. Animacja tylko 2D (Canvas), kabina 3D
 * dalej stoi (zasada: 3D nie w pętli); na radiu sprawdzić koszt.
 */
@Composable
private fun CabinOverlay(c: Climate) {
    val anyOn = !c.auto && (c.ventWindshield > 0 || c.ventFaceDriver > 0 || c.ventFacePass > 0)
    // faza fal 0..1; bez nawiewu (albo w AUTO) animacja nie chodzi
    val phase = if (anyOn) {
        val inf = rememberInfiniteTransition(label = "nawiew")
        inf.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "faza").value
    } else 0f
    Canvas(Modifier.fillMaxSize()) {
        scale(density, Offset.Zero) {
            fun cone(x: Float, y: Float, w: Float, h: Float, level: Int) {
                if (level <= 0 || c.auto) return
                val k = level / Climate.VENT_MAX.toFloat()
                val p = Path().apply {
                    moveTo(x + w * 0.3f, y); lineTo(x + w * 0.7f, y)
                    lineTo(x + w, y + h); lineTo(x, y + h); close()
                }
                val a = 0.35f + 0.4f * k
                drawPath(p, Brush.verticalGradient(listOf(C.accent.copy(alpha = a), C.accent.copy(alpha = 0.05f)), y, y + h))
                drawPath(p, Brush.verticalGradient(listOf(C.accent.copy(alpha = 0.9f), C.accent.copy(alpha = 0f)), y, y + h),
                    style = Stroke(1.5f))
                // fale: łuki w poprzek strumienia, płyną od nawiewu i gasną; więcej i szybciej przy wyższym poziomie
                val waves = 2   // subtelnie (Piotr): dwie fale, wolno, blado
                val speed = 0.7f + 0.3f * k
                for (i in 0 until waves) {
                    val f = (phase * speed + i / waves.toFloat()) % 1f
                    val wy = y + f * h
                    val half = w * 0.2f + w * 0.3f * f
                    val cx = x + w / 2
                    val arc = Path().apply {
                        moveTo(cx - half, wy)
                        quadraticTo(cx, wy + 4f + 4f * f, cx + half, wy)
                    }
                    drawPath(arc, Color.White.copy(alpha = (1f - f) * (0.15f + 0.15f * k)), style = Stroke(1.5f, cap = StrokeCap.Round))
                }
            }
            val axis = CAR_X + CAR_W / 2
            cone(518.5f, 229.7f, 77.4f, 56.2f, c.ventWindshield)
            cone(485.3f, 297.4f, 55.6f, 92.4f, c.ventFaceDriver)
            cone(2 * axis - 485.3f - 55.6f, 297.4f, 55.6f, 92.4f, c.ventFacePass)
        }
    }
}

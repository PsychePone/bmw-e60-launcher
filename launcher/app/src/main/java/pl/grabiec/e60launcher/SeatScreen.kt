package pl.grabiec.e60launcher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/*
 * Komfort › Fotel kierowcy / pasażera (FigCraft: „Komfort › Fotel kierowcy").
 * Panel 743×368 (×1,5 = 1114,5×552). Po lewej fotel 3D na żywo, po prawej moc
 * i rozkład grzania. Wejście: przytrzymanie gałki fotela na ekranie Komfort
 * (krótki klik dalej zmienia poziom - częsta czynność to 0-1 akcji).
 *
 * Stan grzania jest w Climate (w pamięci) - sterowanie fotelami wymaga K-CAN.
 */
@Composable
fun SeatScreen(c: Climate, side: SeatSide, control: KCanControl? = null, onBack: () -> Unit) {
    val driver = side == SeatSide.DRIVER
    val level = if (driver) c.seatDriver else c.seatPass
    val balance = if (driver) c.seatBalanceDriver else c.seatBalancePass
    // Z autem (K-CAN): polecenie do auta, a stan wraca w ramce statusu fotela. Bez auta: stan w pamięci.
    val ctl = control?.takeIf { c.live }
    fun setLevel(v: Int) { if (ctl != null) ctl.seatLevel(driver, v) else if (driver) c.seatDriver = v else c.seatPass = v }
    // 15 położeń jak w CCC (Seat-heating distribution): suwak przeskakuje co krok
    fun setBalance(v: Float) {
        val q = Climate.snapSeat(v)
        if (ctl != null) ctl.seatBalance(driver, q)
        if (driver) c.seatBalanceDriver = q else c.seatBalancePass = q      // od razu na ekranie; auto potwierdzi stanem
    }

    // Przy wyłączonym grzaniu zmiana rozkładu nie byłaby widać – na czas zmiany fotel świeci na 3
    // i gaśnie PREVIEW_MS po ostatnim ruchu suwaka (Piotr, 18.11.2026).
    var preview by remember { mutableIntStateOf(0) }
    LaunchedEffect(preview) { if (preview > 0) { delay(PREVIEW_MS); preview = 0 } }
    val shown = if (level == 0 && preview > 0) 3 else level

    Box(Modifier.fillMaxSize()) {
        EdgeCard(1140f, 1114.5f) {
            // Canvas fotela = lewa część panelu do dolnej krawędzi karty (dock); kadr z projektu
            // zajmuje górne 552 z 576, niżej widać resztę fotela.
            SeatScene(side, shown, balance,
                // wrapContentHeight(unbounded): pudełko treści karty ma 552, canvas wychodzi pod nie do docka
                Modifier.wrapContentHeight(Alignment.Top, unbounded = true).width(477.dp).height(576.dp), refFrac = 552f / 576f) {
                Image(painterResource(R.drawable.fotel), null, contentScale = ContentScale.Fit,
                    modifier = Modifier.at(96, 146.5).width(352.dp).height(475.dp))
            }
            BackButton("Komfort", Modifier.at(32, 32), onBack)
            Text(if (driver) "Fotel kierowcy" else "Fotel pasażera", style = ts(24.sp(), weight = FontWeight.Medium),
                modifier = Modifier.at(250, 46))

            Column(Modifier.at(477, 167.5), verticalArrangement = Arrangement.spacedBy(16.5.dp)) {
                SectionLabel("Moc")
                OptionGroup(listOf("Wył.", "1", "2", "3"), level, width = 131.4.dp) { setLevel(it) }
                Spacer(Modifier.height(8.dp))
                SectionLabel("Gdzie grzeje")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Text("Siedzisko", style = ts(16.sp(), C.text2, FontWeight.Medium))
                    // suwak: lewo = siedzisko (balance 1), prawo = oparcie (balance 0)
                    BalanceSlider(1f - balance, Modifier.width(306.75.dp).height(48.dp)) { setBalance(1f - it); preview++ }
                    Text("Oparcie", style = ts(16.sp(), C.text2, FontWeight.Medium))
                }
            }
        }
    }
}

private const val PREVIEW_MS = 1200L

/** Suwak 0..1 z kreską środka; przeciąganie i klik. */
@Composable
private fun BalanceSlider(value: Float, modifier: Modifier, onChange: (Float) -> Unit) {
    val handle = 44.dp
    Canvas(
        modifier
            // gałka: klik = edycja, obrót przesuwa suwak o 10 % (w prawo = w stronę oparcia)
            .knobItem(onClick = {}, radius = 24.dp, onAdjust = { n -> onChange((value + n * 0.1f).coerceIn(0f, 1f)) })
            .pointerInput(Unit) {
                val r = handle.toPx() / 2
                fun v(x: Float) = ((x - r) / (size.width - 2 * r)).coerceIn(0f, 1f)
                detectTapGestures { onChange(v(it.x)) }
            }
            .pointerInput(Unit) {
                val r = handle.toPx() / 2
                fun v(x: Float) = ((x - r) / (size.width - 2 * r)).coerceIn(0f, 1f)
                detectHorizontalDragGestures { ch, _ -> onChange(v(ch.position.x)) }
            }
    ) {
        val r = handle.toPx() / 2
        val cy = size.height / 2
        val th = 8.dp.toPx()
        drawRoundRect(C.text3, Offset(0f, cy - th / 2), Size(size.width, th), CornerRadius(th / 2))
        drawRect(C.text2, Offset(size.width / 2 - 1.dp.toPx(), cy - 10.dp.toPx()), Size(2.dp.toPx(), 20.dp.toPx()))
        val x = r + value * (size.width - 2 * r)
        drawCircle(C.accent, r, Offset(x, cy))
        drawCircle(C.onAccent, r, Offset(x, cy), style = Stroke(2.dp.toPx()))
    }
}

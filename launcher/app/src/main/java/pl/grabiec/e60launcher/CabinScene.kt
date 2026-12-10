package pl.grabiec.e60launcher

import android.content.Context
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.filament.Camera
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/*
 * Kabina na ekranie Komfort: auto bez dachu, z wnetrzem (renders/car2/export_cabin.py
 * -> assets/car/cabin.glb), ten sam silnik, swiatlo i srodowisko co auto i fotel.
 *
 * Animacja przy kazdym otwarciu ekranu (autor): zamiast obrotu dookola auta przelot
 * w osi auta: z tylu pod katem 45 st. do lotu ptaka. Ostatnia klatka = render z gory z ramki
 * „Komfort" w FigCrafcie (18.11.2026): auto (2,02 x 4,73 m z lusterkami) wypelnia prostokat
 * CAR_W x CAR_H = 263,5 x 619,4 w (CAR_X, CAR_Y) na karcie 1114,5 x 552 - wyzszy niz karta,
 * wiec tyl auta wychodzi poza dolna krawedz. Przodem do gory, kierowca po lewej. Do tego
 * kadru sa przypiete nakladki 2D (strumienie nawiewu), wiec pokazujemy je dopiero po animacji.
 */
internal object CabinCam {
    const val FOV_Y_DEG = 24.0
    // srodek auta: Blender (0, 0.115, ~0.6) -> glTF (x, z, -y)
    const val TX = 0.0
    const val TY = 0.6
    const val TZ = -0.115
    const val CAR_LEN = 4.734           // m, z lusterkami w tym samym prostokacie co szerokosc 2,02
    const val CARD_H = 552.0
    const val CARD_W = 1114.5
    // koniec: z gory; widoczna wysokosc kadru = dlugosc auta * wysokosc karty / wysokosc auta w kadrze
    val DIST_END = CAR_LEN * CARD_H / CAR_H / (2.0 * tan(Math.toRadians(FOV_Y_DEG / 2.0)))
    // auto w projekcie nie jest na srodku karty w pionie: jego srodek jest nizej o tyle metrow.
    // Kamera z gory patrzy wiec przed srodek auta (+Z = przod). Poziomo auto jest na srodku.
    val TZ_END_SHIFT = ((CAR_Y + CAR_H / 2) - CARD_H / 2) / CAR_H * CAR_LEN
    // start (autor): prosto z tylu, w osi auta, kamera podniesiona o polowe (45 st.)
    const val ELEV_START = 45.0       // st. nad poziomem
    const val AZ_START = 0.0          // w osi auta, bez odchylenia w bok
    const val AZ_END = 0.0
    const val DIST_START_MUL = 0.9
    const val INTRO_MS = 1800L
    const val NEAR = 0.5
    const val FAR = 60.0
}

/** [refFrac]: część wysokości płótna = kadr z projektu (od góry); niżej płótno rysuje dalej w dół do docka. */
internal class CabinShot(private val refFrac: Double = 1.0) : LiveShot {
    val driver = HeatFade()
    val pass = HeatFade()
    override val tag = "kabina"
    override val introMs = CabinCam.INTRO_MS

    override fun prepare(context: Context) = if (CarEngine.ensureCabin(context)) CarEngine.cabinScene else null

    override fun beforeFrame(frameTimeNanos: Long): Boolean {
        val a = driver.step(frameTimeNanos)
        val b = pass.step(frameTimeNanos)
        CarEngine.applyCabinHeat(driver, pass)
        return a || b
    }

    override fun pose(cam: Camera, t: Double) {
        // wolny start i wolny koniec - przelot, nie najazd
        val e = if (t < 0.5) 4 * t * t * t else 1 - (-2 * t + 2).let { it * it * it } / 2
        // 89,95 zamiast 90: przy pionowym spojrzeniu wektor „w gore" swiata bylby rownolegly
        // do kierunku patrzenia. Na koncu kamera jest za autem (az = 0), wiec gora kadru = przod auta.
        val el = Math.toRadians(CabinCam.ELEV_START + (89.95 - CabinCam.ELEV_START) * e)
        val az = Math.toRadians(CabinCam.AZ_START + (CabinCam.AZ_END - CabinCam.AZ_START) * e)
        val d = CabinCam.DIST_END * (CabinCam.DIST_START_MUL + (1.0 - CabinCam.DIST_START_MUL) * e)
        // cel przesuwa sie razem z przelotem: na starcie srodek auta, na koncu kadr z projektu
        val tz = CabinCam.TZ + CabinCam.TZ_END_SHIFT * e
        // glTF: przod auta = +Z, lewa strona (kierowca) = +X; kamera z tylu = -Z
        val ex = CabinCam.TX + d * cos(el) * sin(az)
        val ey = CabinCam.TY + d * sin(el)
        val ez = tz - d * cos(el) * cos(az)
        // gora swiata: auto stoi prosto przez caly przelot (bez przechylu)
        cam.lookAt(ex, ey, ez, CabinCam.TX, CabinCam.TY, tz, 0.0, 1.0, 0.0)
    }

    override fun project(cam: Camera, width: Int, height: Int) {
        val aspect = width.toDouble() / (height * refFrac)   // proporcje kadru z projektu (karta 552)
        val halfH = CabinCam.NEAR * tan(Math.toRadians(CabinCam.FOV_Y_DEG / 2.0))
        val halfW = halfH * aspect
        cam.setProjection(Camera.Projection.PERSPECTIVE, -halfW, halfW, halfH - 2.0 * halfH / refFrac, halfH, CabinCam.NEAR, CabinCam.FAR)
    }
}

/** Kabina na żywo; grzanie foteli z [c]. */
@Composable
fun CabinScene(c: Climate, modifier: Modifier = Modifier, refFrac: Float = 1f, fallback: @Composable () -> Unit) {
    if (LocalInspectionMode.current) { fallback(); return }
    var failed by remember { mutableStateOf(CarEngine.failed) }
    if (failed) { fallback(); return }
    val shot = remember { CabinShot(refFrac.toDouble()) }
    val holder = remember { arrayOfNulls<LiveView>(1) }
    // odczyt w kompozycji: zmiana grzania przekomponowuje i dorysowuje klatke
    val ld = c.seatDriver
    val bd = c.seatBalanceDriver
    val lp = c.seatPass
    val bp = c.seatBalancePass
    fun sync(): Boolean {
        val changed = shot.driver.level != ld || shot.driver.balance != bd || shot.pass.level != lp || shot.pass.balance != bp
        shot.driver.level = ld; shot.driver.balance = bd
        shot.pass.level = lp; shot.pass.balance = bp
        return changed
    }
    SideEffect { if (sync()) holder[0]?.refresh() }
    AndroidView(
        factory = { ctx ->
            sync()
            TextureView(ctx).apply { isOpaque = false }.also { tv ->
                holder[0] = LiveView(ctx.applicationContext, tv, shot) { failed = true }
            }
        },
        modifier = modifier,
        onRelease = { holder[0]?.release(); holder[0] = null },
    )
}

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
 * Fotel 3D na zywo (Filament) - ten sam model co auto (renders/car2/export_seat.py
 * -> assets/seat/seats.glb), ten sam silnik, swiatlo i srodowisko (CarEngine).
 * Grzanie = emisja i kolor materialow `grzanie_siedzisko` / `grzanie_oparcie`.
 * Jak auto: krotki najazd przy otwarciu, potem render tylko przy zmianie stanu.
 */

enum class SeatSide(val node: String) { DRIVER("fotel_kierowca"), PASSENGER("fotel_pasazer") }

internal object SeatLook {
    val LEATHER = floatArrayOf(0.030f, 0.028f, 0.026f)   // jak w export_seat.py
    val HEAT = floatArrayOf(1.0f, 0.18f, 0.0f)           // gleboki pomaranczowy (liniowo); wiecej zielonego AgX odbarwia do bezu
    const val BASE_MIX = 0.033f                          // ile koloru grzania w kolorze skory na poziomie 3
    const val GLOW = 0.283f                              // emisja na poziomie 3 (Piotr: 3 = dawny poziom 1, dwa razy)
}

/**
 * Kamera: z przodu i od strony tunelu (kierowca: fotel patrzy w prawo kadru),
 * jak na dotychczasowym renderze fotela. glTF: fotel patrzy w +Z, lewa strona to +X.
 */
internal object SeatCam {
    const val FOV_Y_DEG = 30.0
    const val AZ = 40.0          // st. od przodu w strone drzwi
    const val ELEV = 18.0
    const val DIST = 2.3         // m
    const val TY = 0.48          // srodek fotela (wysokosc 0,957 m)
    // przesuniecie kadru: fotel na 0,57 szerokosci i 0,67 wysokosci od gory (FigCraft)
    const val SHIFT_X = -0.07
    const val SHIFT_Y = 0.17
    const val INTRO_MS = 1200L
    const val INTRO_DIST_MUL = 1.12
    const val INTRO_AZ_DELTA = 10.0
    const val NEAR = 0.05
    const val FAR = 20.0
}

/**
 * [refFrac]: jaka część wysokości canvasu to kadr z projektu (od góry). Canvas dłuższy w dół niż
 * stara karta (karta od krawędzi do docka) pokazuje dalszą część fotela, a fotel zostaje w tym samym
 * miejscu i rozmiarze – frustum wydłużone tylko w dół.
 */
internal class SeatShot(private val side: SeatSide, private val refFrac: Double = 1.0) : LiveShot {
    val fade = HeatFade()
    override val tag = "fotel"
    override val introMs = SeatCam.INTRO_MS

    override fun prepare(context: Context) = if (CarEngine.ensureSeats(context)) CarEngine.seatScene else null

    override fun beforeFrame(frameTimeNanos: Long): Boolean =
        fade.step(frameTimeNanos).also { CarEngine.applySeat(side, fade) }

    override fun pose(cam: Camera, t: Double) {
        val e = 1.0 - (1.0 - t) * (1.0 - t) * (1.0 - t)
        val rest = 1.0 - e
        val dist = SeatCam.DIST * (SeatCam.INTRO_DIST_MUL + (1.0 - SeatCam.INTRO_DIST_MUL) * e)
        val a = Math.toRadians(SeatCam.AZ + SeatCam.INTRO_AZ_DELTA * rest)
        val el = Math.toRadians(SeatCam.ELEV)
        val sx = if (side == SeatSide.DRIVER) -1.0 else 1.0   // kierowca: fotel patrzy w prawo kadru, jak w projekcie
        cam.lookAt(
            sx * dist * cos(el) * sin(a), SeatCam.TY + dist * sin(el), dist * cos(el) * cos(a),
            0.0, SeatCam.TY, 0.0,
            0.0, 1.0, 0.0,
        )
    }

    override fun project(cam: Camera, width: Int, height: Int) {
        val aspect = width.toDouble() / (height * refFrac)   // proporcje kadru z projektu
        val halfH = SeatCam.NEAR * tan(Math.toRadians(SeatCam.FOV_Y_DEG / 2.0))
        val halfW = halfH * aspect
        val ox = SeatCam.SHIFT_X * 2.0 * halfW
        val oy = SeatCam.SHIFT_Y * 2.0 * halfH
        val top = halfH + oy
        val bottom = top - 2.0 * halfH / refFrac
        cam.setProjection(Camera.Projection.PERSPECTIVE, -halfW + ox, halfW + ox, bottom, top, SeatCam.NEAR, SeatCam.FAR)
    }
}

/** Fotel na zywo; [balance] 0 = oparcie, 1 = siedzisko. */
@Composable
fun SeatScene(side: SeatSide, level: Int, balance: Float, modifier: Modifier = Modifier, refFrac: Float = 1f,
              fallback: @Composable () -> Unit) {
    if (LocalInspectionMode.current) { fallback(); return }
    var failed by remember { mutableStateOf(CarEngine.failed) }
    if (failed) { fallback(); return }
    val shot = remember(side) { SeatShot(side, refFrac.toDouble()) }
    val holder = remember(side) { arrayOfNulls<LiveView>(1) }
    SideEffect {
        if (shot.fade.level != level || shot.fade.balance != balance) {
            shot.fade.level = level
            shot.fade.balance = balance
            holder[0]?.refresh()
        }
    }
    AndroidView(
        factory = { c ->
            shot.fade.level = level
            shot.fade.balance = balance
            TextureView(c).apply { isOpaque = false }.also { tv ->
                holder[0] = LiveView(c.applicationContext, tv, shot) { failed = true }
            }
        },
        modifier = modifier,
        onRelease = { holder[0]?.release(); holder[0] = null },
    )
}

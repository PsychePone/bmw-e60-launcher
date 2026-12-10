package pl.grabiec.e60launcher

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat

/**
 * Kamera cofania w kaflu mapy, jak w Tesli (Piotr 19.11.2026, FigCraft „Kamera cofania – w kaflu mapy (bieg R)”,
 * docs/09 8m): obraz w miejscu mapy, karta i dock zostają, linie toru liczone z kąta skrętu (K-CAN 0x0C4).
 *
 * Skąd obraz: kamery radia obsługuje systemowa usługa Qualcomm (QCamxHAL3 – w logu z 19.11.2026 cztery wejścia po
 * 25 kl./s bez przerwy), więc launcher bierze obraz zwykłym Camera2. Które wejście to kamera cofania – Ustawienia ›
 * Kamera (Automatycznie = pierwsza kamera tylna / zewnętrzna, inaczej numer 0–3); do ustalenia w aucie.
 * Kiedy: bieg R (EventCenter `ZXW_ACTION_GEAR_TYPE_CHANGE`, CarData.gear) albo komunikat MCU o cofaniu
 * (`MCU_MSG_BACKCAR_START` / `_END`, EventCenter); do tego podgląd na żądanie (◆ / ✱, debug).
 * Fabryczny widok cofania EventCenter (MipiViewReverse) dalej może wyskakiwać nad launcherem – do wyłączenia w aucie.
 */
object ReverseCam {
    private const val TAG = "E60Cam"
    const val K_SOURCE = "kamera_zrodlo"
    const val K_MIRROR = "kamera_lustro"
    const val K_LINES = "kamera_linie"
    const val K_ON_REVERSE = "kamera_przy_wstecznym"
    val SOURCES = listOf("Automatycznie", "Wejście 0", "Wejście 1", "Wejście 2", "Wejście 3")

    var reverse by mutableStateOf(false); private set
    var onDemand by mutableStateOf(false)
    /** Kamera w launcherze przejmuje cofanie (EventCenter-E60 v3 ustępuje) – launcher wysuwa się na wierzch przy R. */
    var takeover = false
    private var appCtx: Context? = null
    /** Symulacja kąta skrętu na podglądzie (tylko debug: `--es cam sim`) – linie kręcą się od oporu do oporu. */
    var simulate by mutableStateOf(false)
    fun closePreview() { onDemand = false; simulate = false }
    /** Kamera launchera na ekranie (wsteczny z włączoną opcją albo podgląd na żądanie). */
    fun showing(s: CarSettings) = onDemand || (reverse && s.get(K_ON_REVERSE, 0) == 0)

    fun setReverse(on: Boolean, why: String) {
        if (on != reverse) Log.i(TAG, "wsteczny: $on ($why)")
        if (on && !reverse && takeover) appCtx?.let { LauncherTakeover.toFront(it, "bieg R") }
        reverse = on
        if (on) onDemand = false
    }

    private const val MCU = "com.choiceway.eventcenter.EventUtils."
    private var started = false
    /** Raz na proces, na kontekście aplikacji (aktywność bywa tworzona od nowa – bez wycieku odbiornika). */
    fun start(context: Context) {
        val ctx = context.applicationContext
        appCtx = ctx
        GuideCal.load(ctx)
        if (started) return
        started = true
        val f = IntentFilter().apply { addAction(MCU + "MCU_MSG_BACKCAR_START"); addAction(MCU + "MCU_MSG_BACKCAR_END") }
        ContextCompat.registerReceiver(ctx, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { setReverse(i.action?.endsWith("START") == true, "MCU") }
        }, f, ContextCompat.RECEIVER_EXPORTED)
    }

    fun hasPermission(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    /** Id kamery wg ustawienia: Automatycznie = tylna / zewnętrzna, potem pierwsza na liście. */
    fun pickCamera(cm: CameraManager, source: Int): String? {
        val ids = try { cm.cameraIdList.toList() } catch (e: Exception) { emptyList() }
        if (source in 1..4) return (source - 1).toString().takeIf { it in ids } ?: ids.getOrNull(source - 1)
        return ids.firstOrNull { id ->
            val f = try { cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) } catch (e: Exception) { null }
            f == CameraCharacteristics.LENS_FACING_BACK || f == CameraCharacteristics.LENS_FACING_EXTERNAL
        } ?: ids.firstOrNull()
    }
}

/**
 * Proporcja obrazu kamery cofania na ekranie. Kamera analogowa 4:3 w kadrze 720×480 (piksele nie są kwadratowe).
 * Radio 24.11.2026 (Piotr): wypełnienie kafla z przycięciem ucinało górę i dół, a cały kadr 4:3 nad dockiem
 * (520×400) był za mały – teraz kamera od panelu S do prawej krawędzi na całą wysokość (864×480), cały kadr
 * rozciągnięty w poziomie ×1,35 (fabryczny KSW: 917×480 = ×1,43). Linie toru w tym samym prostokącie.
 */
const val CAM_ASPECT = 4f / 3f * 1.35f   // 1,8 – kafel 864×480 (od panelu S do prawej krawędzi, cała wysokość)

/**
 * Obraz z [AisCamera] (radio KSW): TextureView na wspólnej SurfaceTexture procesu (nie zwalniana przy zniknięciu widoku –
 * onSurfaceTextureDestroyed → false). Widok ma proporcję [CAM_ASPECT] (CameraTile), bufor 720×480 rozciągnięty na
 * cały widok = obraz w prawdziwej proporcji, bez przycinania; transformacja tylko dla lustra.
 */
@Composable
private fun AisView(mirror: Boolean, modifier: Modifier) {
    fun fit(tv: TextureView) {
        val w = tv.width; val h = tv.height
        if (w == 0 || h == 0) return
        tv.setTransform(Matrix().apply { setScale(if (mirror) -1f else 1f, 1f, w / 2f, h / 2f) })
    }
    // Kalibracja (docs/09): surowa klatka 720×480 do pliku – `adb shell am broadcast -a pl.grabiec.e60launcher.CAM_SHOT
    // [--es name opis]`, plik w /sdcard/Android/data/pl.grabiec.e60launcher/files/cam/ (zrzut ekranu jest przeskalowany)
    val ctx = LocalContext.current
    val tvRef = remember { arrayOfNulls<TextureView>(1) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                val tv = tvRef[0] ?: return
                val bmp = tv.getBitmap(AisCamera.W, AisCamera.H) ?: return
                Thread {
                    try {
                        val dir = java.io.File(c.getExternalFilesDir(null), "cam").apply { mkdirs() }
                        val name = (i.getStringExtra("name") ?: "klatka").replace(Regex("[^A-Za-z0-9_-]"), "_")
                        val f = java.io.File(dir, "${name}_${System.currentTimeMillis()}.png")
                        f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                        Log.i("E60Cam", "klatka zapisana: ${f.absolutePath} (${bmp.width}×${bmp.height}, lustro=$mirror)")
                    } catch (e: Exception) { Log.w("E60Cam", "klatka: $e") }
                }.start()
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(ctx, r, android.content.IntentFilter("pl.grabiec.e60launcher.CAM_SHOT"),
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        onDispose { runCatching { ctx.unregisterReceiver(r) } }
    }
    Box(modifier) {
        AndroidView(
            factory = { c ->
                TextureView(c).also { tvRef[0] = it }.apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = fit(this@apply)
                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = fit(this@apply)
                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { AisCamera.viewGone(); return false }
                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> fit(v as TextureView) }
                    setSurfaceTexture(AisCamera.texture())
                }
            },
            update = { fit(it) },
            modifier = Modifier.fillMaxSize(),
        )
        val msg = when (AisCamera.state) {
            AisCamera.State.OPENING -> "Uruchamianie kamery…"
            AisCamera.State.BROKEN -> "Kamera nie odpowiada – przy następnym wstecznym obraz fabryczny"
            else -> null
        }
        if (msg != null) Text(msg, style = ts(16.sp(), Color.White, FontWeight.Medium),
            modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 16.dp, vertical = 10.dp))
    }
}

private var lastSteerLog = 0L
private var lastSteerVal = 0.0

/** Kafel kamery: obraz Camera2 (wypełnia i przycina), lustro, linie toru, znaczek R, komunikat o błędzie. */
@Composable
fun CameraTile(settings: CarSettings, steering: () -> Double?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    val mirror = settings.get(ReverseCam.K_MIRROR, 0) == 1
    val source = settings.get(ReverseCam.K_SOURCE, 0)
    // kąt skrętu z K-CAN (pole @Volatile, nie stan Compose) – odczyt co 100 ms, linie toru idą za kierownicą
    var steeringDeg by remember { mutableStateOf(steering()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val t0 = android.os.SystemClock.uptimeMillis()
        while (true) {
            // symulacja (debug `--es cam sim`): kierownica od oporu do oporu w 8 s
            steeringDeg = if (ReverseCam.simulate) GuideCal["lock"] * kotlin.math.sin((android.os.SystemClock.uptimeMillis() - t0) / 8000.0 * 2 * Math.PI)
                else steering()
            // log co ~1 s przy zmianie (sprawdzenie, czy kąt z K-CAN dochodzi do oporu – lock w GuideCal)
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastSteerLog > 1000 && kotlin.math.abs((steeringDeg ?: 0.0) - lastSteerVal) > 5) {
                lastSteerLog = now; lastSteerVal = steeringDeg ?: 0.0
                Log.i("E60Cam", "kierownica: ${steeringDeg?.let { Math.round(it) }}° (opór = ±${Math.round(GuideCal["lock"])}°)")
            }
            kotlinx.coroutines.delay(if (ReverseCam.simulate) 40 else 100)
        }
    }
    val inspect = LocalInspectionMode.current
    val ais = !inspect && remember { LauncherTakeover.aisCamera(ctx) }
    // przytrzymanie obrazu = surowa klatka do kalibracji (bez komputera, np. na parkingu bez Wi-Fi; ściągamy później)
    Box(modifier.background(Color(0xFF101112)).then(if (!ais) Modifier else Modifier.pointerInput(Unit) {
        detectTapGestures(onLongPress = {
            ctx.sendBroadcast(Intent("pl.grabiec.e60launcher.CAM_SHOT").setPackage(ctx.packageName).putExtra("name", "reczna"))
            android.widget.Toast.makeText(ctx, "Zapisano klatkę kamery", android.widget.Toast.LENGTH_SHORT).show()
        })
    })) {
        // AIS: cały kadr 4:3 na środku kafla (bez przycinania); obraz i linie toru w tym samym prostokącie
        Box(if (ais) Modifier.align(Alignment.Center).aspectRatio(CAM_ASPECT) else Modifier.fillMaxSize()) {
        if (!inspect) {
            if (!ReverseCam.hasPermission(ctx)) error = "Brak uprawnienia do kamery"
            else {
                if (ais) AisView(mirror, Modifier.fillMaxSize())
                else {
                val holder = remember(source, mirror) { arrayOfNulls<CamSession>(1) }
                AndroidView(
                    factory = { c -> TextureView(c).also { tv -> holder[0] = CamSession(c, tv, source, mirror) { error = it } } },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { holder[0]?.close(); holder[0] = null },
                )
                }
            }
        }
        if (settings.get(ReverseCam.K_LINES, 0) == 0 && (ReverseCam.reverse || ReverseCam.simulate)) GuideLines(steeringDeg, Modifier.fillMaxSize())
        }
        if (ReverseCam.simulate) Text("Symulacja skrętu: ${Math.round(steeringDeg ?: 0.0)}°", style = ts(16.sp(), Color.White, FontWeight.Medium),
            modifier = Modifier.align(Alignment.BottomStart).padding(24.dp).clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 14.dp, vertical = 8.dp))
        // znaczek i podpis na ciemnej pigułce – czytelne na jasnym obrazie
        Row(Modifier.padding(24.dp).clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)).background(C.surface), contentAlignment = Alignment.Center) {
                Text(if (ReverseCam.reverse) "R" else "◉", style = ts(20.sp(), weight = FontWeight.Medium))
            }
            Text(if (ReverseCam.reverse) "Kamera cofania" else "Podgląd kamery", style = ts(16.sp(), Color.White, FontWeight.Medium),
                modifier = Modifier.padding(start = 16.dp, end = 16.dp))
        }
        error?.let { Text(it, style = ts(16.sp(), Color.White), modifier = Modifier.align(Alignment.Center)) }
    }
}

/**
 * Kalibracja linii toru – strojona na żywo z adb w aucie i zapisywana na stałe (SharedPreferences „kamera_kalibracja”,
 * przeżywa restart radia):
 *   adb shell am broadcast -a pl.grabiec.e60launcher.PANEL --es cal "h=0.95,pitch=35,fov=120,cx=0.5,cy=0.5,k1=0.1,sign=-1"
 *   --es cal reset  (wartości domyślne), --es cal show (tylko log E60Cam)
 * Kamera: h – wysokość nad ziemią [m], pitch – pochylenie w dół [°], fov – kąt widzenia w poziomie [°], cx / cy – środek
 * obrazu (ułamek szerokości / wysokości), k1 – zakrzywienie szerokiego obiektywu („rybie oko”, beczka).
 * Auto (E60 sedan): width – szerokość [m], over – zwis tylny (oś tylna → zderzak / kamera) [m], lock – kąt kierownicy
 * przy pełnym skręcie [°], rmin – promień skrętu (zewnętrzne przednie koło, 5,7 m – Piotr 21.11.2026), track – rozstaw
 * kół [m], sign – kierunek skrętu (±1, znak kąta z K-CAN 0x0C4 do potwierdzenia).
 */
object GuideCal {
    private val DEF = mapOf(
        // h 1,05 m – z cofania na pełnym skręcie (środek obrotu na promieniu skrętu E60, odometria z klatek, 24.11.2026)
        "h" to 1.05, "pitch" to 35.0, "fov" to 120.0, "cx" to 0.5, "cy" to 0.5, "k1" to 0.0,
        "width" to 1.846, "over" to 1.11, "lock" to 540.0, "rmin" to 5.7, "track" to 1.56, "sign" to 1.0,
        // Model „rybie oko” z kalibracji 24.11.2026 (klatka z podwórka: łuk zderzaka, pionowe krawędzie bramy, linie
        // szerokości auta w śniegu; scratchpad car/kal_fit.py): r = fish·θ w pikselach kadru 720×480 (poziomo ×0,889 –
        // piksele 4:3), środek fpx / fpy [px kadru], fpitch – pochylenie w dół [°], yaw – skręt (+ w prawo w obrazie) [°],
        // roll [°], camz – kamera przed krawędzią zderzaka [m]. fish = 0 → stary model (pinhole + k1).
        "fish" to 310.0, "fpx" to 360.0, "fpy" to 255.0, "fpitch" to 39.7, "yaw" to -6.6, "roll" to 1.3, "camz" to 0.07,
    )
    var v by mutableStateOf(DEF); private set
    private var prefs: android.content.SharedPreferences? = null

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences("kamera_kalibracja", Context.MODE_PRIVATE); prefs = p
        v = DEF.mapValues { (k, d) -> p.getString(k, null)?.toDoubleOrNull() ?: d }
    }

    /** „pitch=30,sign=-1” / „reset” / „show” – z adb; zapis od razu. */
    fun apply(cmd: String) {
        when (cmd.trim()) {
            "reset" -> { v = DEF; prefs?.edit()?.clear()?.apply() }
            "show" -> {}
            else -> {
                val m = v.toMutableMap()
                cmd.split(',', ';', ' ').mapNotNull { it.split('=').takeIf { kv -> kv.size == 2 } }.forEach { (k, x) ->
                    val key = k.trim(); x.trim().toDoubleOrNull()?.let { if (key in DEF) m[key] = it }
                }
                v = m
                prefs?.edit()?.apply { clear(); m.forEach { (k, x) -> putString(k, x.toString()) } }?.apply()
            }
        }
        Log.i("E60Cam", "kalibracja linii: " + v.entries.joinToString { "${it.key}=${"%.3f".format(java.util.Locale.US, it.value)}" })
    }
    operator fun get(k: String) = v[k] ?: DEF.getValue(k)
}

/**
 * Linie toru jazdy wg wzoru Piotra (21.11.2026): czerwona ciągła do 0,5 m, żółta i zielona przerywane; poprzeczna
 * kreska do środka łączy się z pionową w narożniku (jeden obrys) na końcu: czerwonej, pierwszej sekcji żółtej (1 m)
 * i ostatniej sekcji zielonej (3 m).
 * Fizyka (Piotr: „linie muszą wskazywać faktyczny tor jazdy”): auto obraca się wokół chwilowego środka skrętu na
 * linii TYLNEJ OSI (promień z kąta kół; maksymalny kąt kół z promienia skrętu rmin). Linie = tory lewego i prawego
 * narożnika tylnego zderzaka (szerokość auta, zwis tylny) przy cofaniu o 0…5 m. Kamera na zderzaku, na wysokości h,
 * pochylona o pitch, kąt widzenia fov – rzut perspektywiczny + „rybie oko”.
 */
private const val WHEELBASE = 2.888        // m, E60

@Composable
private fun GuideLines(steeringDeg: Double?, modifier: Modifier) {
    val cal = GuideCal.v
    fun c(k: String) = cal[k] ?: GuideCal[k]
    val rRearMin = (kotlin.math.sqrt(maxOf(c("rmin") * c("rmin") - WHEELBASE * WHEELBASE, 1.0)) - c("track") / 2).coerceAtLeast(1.0)
    val wheelMax = Math.toDegrees(kotlin.math.atan(WHEELBASE / rRearMin))
    val wheelDeg = ((steeringDeg ?: 0.0) / c("lock")).coerceIn(-1.0, 1.0) * wheelMax * c("sign")
    // promień toru środka tylnej osi (dodatni = środek skrętu po prawej w obrazie), null = prosto
    val r = if (kotlin.math.abs(wheelDeg) < 0.3) null else WHEELBASE / kotlin.math.tan(Math.toRadians(wheelDeg))
    val half = c("width") / 2; val over = c("over")
    val red = Color(0xFFE5302A); val yellow = Color(0xFFF2D21B); val green = Color(0xFF3CC24B)
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val pitch = Math.toRadians(c("pitch")); val camH = c("h")
        val fpx = (w / 2) / kotlin.math.tan(Math.toRadians(c("fov") / 2))
        val cxp = c("cx") * w; val cyp = c("cy") * h; val k1 = c("k1")
        val cp = kotlin.math.cos(pitch); val sp = kotlin.math.sin(pitch)

        /** Punkt narożnika (x w bok od osi auta, `side` = ±½ szerokości) po cofnięciu o s [m], w układzie tylnej osi (y – w tył). */
        fun corner(s: Double, side: Double): Pair<Double, Double> {
            if (r == null) return side to (over + s)
            val phi = s / r
            val px = side - r; val py = over                                  // narożnik względem środka skrętu (r, 0)
            val cph = kotlin.math.cos(phi); val sph = kotlin.math.sin(phi)
            return (r + px * cph + py * sph) to (-px * sph + py * cph)        // obrót o −φ wokół środka skrętu
        }
        // rybie oko (kalibracja 24.11.2026): kamera → świat = Ry(yaw)·Rx(−fpitch)·Rz(roll); świat: x w prawo w obrazie,
        // y w dół, z do tyłu auta. Kafel = cały kadr 720×480 rozciągnięty (AisView), więc piksel kadru → kafel liniowo.
        val fish = c("fish")
        val rot: DoubleArray = run {
            val p = Math.toRadians(-c("fpitch")); val rl = Math.toRadians(c("roll")); val yw = Math.toRadians(c("yaw"))
            val cpp = kotlin.math.cos(p); val spp = kotlin.math.sin(p); val cr = kotlin.math.cos(rl); val sr = kotlin.math.sin(rl)
            val cy = kotlin.math.cos(yw); val sy = kotlin.math.sin(yw)
            val rx = arrayOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, cpp, -spp), doubleArrayOf(0.0, spp, cpp))
            val rz = arrayOf(doubleArrayOf(cr, -sr, 0.0), doubleArrayOf(sr, cr, 0.0), doubleArrayOf(0.0, 0.0, 1.0))
            val ry = arrayOf(doubleArrayOf(cy, 0.0, sy), doubleArrayOf(0.0, 1.0, 0.0), doubleArrayOf(-sy, 0.0, cy))
            fun mul(a: Array<DoubleArray>, b: Array<DoubleArray>) = Array(3) { i -> DoubleArray(3) { j -> (0..2).sumOf { k -> a[i][k] * b[k][j] } } }
            val m = mul(mul(ry, rx), rz)
            DoubleArray(9) { m[it / 3][it % 3] }
        }
        fun projectFish(x: Double, y: Double): Pair<Offset, Double>? {
            val z = y - (over - c("camz"))                                    // do tyłu od kamery
            val wy = camH
            // świat → kamera: Rᵀ·p
            val cxv = rot[0] * x + rot[3] * wy + rot[6] * z
            val cyv = rot[1] * x + rot[4] * wy + rot[7] * z
            val czv = rot[2] * x + rot[5] * wy + rot[8] * z
            val n = kotlin.math.sqrt(cxv * cxv + cyv * cyv + czv * czv)
            val th = kotlin.math.acos((czv / n).coerceIn(-1.0, 1.0))
            if (th > Math.toRadians(100.0)) return null
            val ph = kotlin.math.atan2(cyv, cxv); val rr = fish * th
            val u = c("fpx") + rr * kotlin.math.cos(ph) / 0.8889; val v = c("fpy") + rr * kotlin.math.sin(ph)
            return Offset((u / AisCamera.W * w).toFloat(), (v / AisCamera.H * h).toFloat()) to kotlin.math.sqrt(z * z + camH * camH)
        }
        /** Rzut punktu na ziemi (x, y w układzie tylnej osi) do obrazu; null = za kamerą. Druga wartość – głębokość. */
        fun project(x: Double, y: Double): Pair<Offset, Double>? {
            if (fish > 0) return projectFish(x, y)
            val yc = y - over                                                 // względem kamery (zderzak)
            val d = yc * cp + camH * sp                                       // głębokość wzdłuż osi kamery
            if (d < 0.15) return null
            val up = yc * sp - camH * cp
            var u = x / d; var vv = -up / d                                   // współrzędne znormalizowane
            if (k1 != 0.0) { val q = 1 - k1 * (u * u + vv * vv); u *= q; vv *= q }
            return Offset((cxp + fpx * u).toFloat(), (cyp + fpx * vv).toFloat()) to d
        }
        fun widthAt(d: Double) = (11.dp.toPx() * (1.4 / d).toFloat()).coerceIn(4.dp.toPx(), 16.dp.toPx())
        /** Kreska od `from` do `to` (metry cofania); `tick` – poprzeczna kreska do środka na końcu, jednym obrysem. */
        fun dash(side: Double, from: Double, to: Double, col: Color, tick: Boolean = false) {
            val path = androidx.compose.ui.graphics.Path()
            var started = false; var depth = 1.0
            val n = 14
            for (k in 0..n) {
                val (x, y) = corner(from + (to - from) * k / n, side)
                val p = project(x, y) ?: continue
                if (!started) { path.moveTo(p.first.x, p.first.y); started = true } else path.lineTo(p.first.x, p.first.y)
                depth = p.second
            }
            if (!started) return
            if (tick) {
                val inward = side - kotlin.math.sign(side) * 0.28
                val (x, y) = corner(to, inward)
                project(x, y)?.let { path.lineTo(it.first.x, it.first.y) }
            }
            drawPath(path, col, style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = widthAt(depth), cap = StrokeCap.Butt, join = androidx.compose.ui.graphics.StrokeJoin.Miter))
        }
        for (side in doubleArrayOf(-half, half)) {
            dash(side, 0.0, 0.5, red, tick = true)
            dash(side, 0.62, 1.0, yellow, tick = true)
            dash(side, 1.12, 1.45, yellow)
            dash(side, 1.57, 2.15, green)
            dash(side, 2.3, 3.0, green, tick = true)
            // do 5 m (Piotr 24.11.2026: „za mało się skręcają” – model skrętu dobry, ale na 3 m łuk dopiero się zaczyna)
            dash(side, 3.15, 3.9, green)
            dash(side, 4.05, 5.0, green, tick = true)
        }
    }
}

/** Sesja Camera2 w TextureView, na własnym wątku. */
private class CamSession(ctx: Context, private val tv: TextureView, source: Int, private val mirror: Boolean, private val onError: (String?) -> Unit) {
    private val thread = HandlerThread("kamera").apply { start() }
    private val h = Handler(thread.looper)
    private val main = Handler(ctx.mainLooper)
    private val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val id = ReverseCam.pickCamera(cm, source)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    @Volatile private var closed = false

    init {
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = open(st, w, h)
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { transform(w, h) }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { close(); return true }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        if (tv.isAvailable) tv.surfaceTexture?.let { open(it, tv.width, tv.height) }
    }

    private var preview = Size(1280, 720)

    @SuppressLint("MissingPermission")
    private fun open(st: SurfaceTexture, w: Int, hgt: Int) {
        // Radio KSW: Camera2 nie widzi kamer – obraz z AIS (jak fabryczny ekran cofania, com.szchoiceway.aiscamera)
        val camId = id ?: run { err("Brak kamery w systemie"); return }
        try {
            val map = cm.getCameraCharacteristics(camId).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
            preview = sizes.filter { it.width <= 1920 }.maxByOrNull { it.width * it.height } ?: sizes.firstOrNull() ?: preview
            st.setDefaultBufferSize(preview.width, preview.height)
            main.post { transform(w, hgt) }
            Log.i("E60Cam", "kamera $camId, obraz ${preview.width}×${preview.height}")
            cm.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (closed) { d.close(); return }
                    device = d
                    val surface = Surface(st)
                    @Suppress("DEPRECATION")
                    d.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (closed) { s.close(); return }
                            session = s
                            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(surface) }.build()
                            try { s.setRepeatingRequest(req, null, h); err(null) } catch (e: Exception) { err("Kamera: ${e.message}") }
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) = err("Kamera: nie udało się uruchomić obrazu")
                    }, h)
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); err("Kamera zajęta przez radio") }
                override fun onError(d: CameraDevice, e: Int) { d.close(); err(if (e == ERROR_CAMERA_IN_USE || e == ERROR_MAX_CAMERAS_IN_USE) "Kamera zajęta przez radio" else "Błąd kamery ($e)") }
            }, h)
        } catch (e: Exception) { err("Kamera: ${e.message}") }
    }

    /** Wypełnienie kafla z przycięciem (bez rozciągania) i lustro w poziomie. */
    private fun transform(w: Int, hgt: Int) {
        if (w == 0 || hgt == 0) return
        val m = Matrix()
        val sx = preview.width.toFloat() / w; val sy = preview.height.toFloat() / hgt
        val s = maxOf(1f / sx, 1f / sy)
        m.setScale(s * sx * (if (mirror) -1f else 1f), s * sy, w / 2f, hgt / 2f)
        tv.setTransform(m)
    }

    private fun err(msg: String?) { if (msg != null) Log.w("E60Cam", msg); main.post { onError(msg) } }

    fun close() {
        if (closed) return
        closed = true
        h.post { try { session?.close(); device?.close() } catch (_: Exception) {}; thread.quitSafely() }
    }
}

package pl.grabiec.e60launcher

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.SwapChainFlags
import com.google.android.filament.Texture
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import com.google.android.filament.utils.HDRLoader
import com.google.android.filament.utils.IBLPrefilterContext
import com.google.android.filament.utils.Utils
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/*
 * Auto renderowane na zywo (Filament).
 *
 * Canvas = cala karta ekranu Auto, nie wycinek. Jedyna krawedzia jest wtedy
 * krawedz karty, a tam przyciecie auta i cienia wyglada naturalnie, jak okno.
 * Tyl auta celowo wychodzi poza karte - to zabieg projektowy.
 *
 * Model, srodowisko i kamera pochodza ze skryptow w renders/car2:
 *   export_gltf.py        -> assets/car/e60.glb (seryjne 530i, cien wypalony pod autem)
 *   make_studio_hdr.py    -> assets/car/studio.hdr, env.json
 *   solve_live_camera.py  -> stale w [Cam]
 *
 * Watki: caly Filament chodzi na wlasnym watku "car-render". Przygotowanie
 * srodowiska (filtrowanie IBL) trwalo na emulatorze 1.4-1.6 s - na watku
 * glownym zamrazalo UI w srodku animacji przejscia. Silnik, model i swiatlo sa
 * wspolne dla procesu i rozgrzewane w tle przy starcie (CarEngine.warmUp), wiec
 * wejscie na ekran Auto nie kosztuje nic. Na kazdy widok tworzymy tylko tanie
 * rzeczy: View, Camera, Renderer, SwapChain.
 *
 * Renderujemy tylko w trakcie najazdu i przy zmianie rozmiaru, potem obraz
 * stoi (TextureView trzyma ostatnia klatke). Radio chlodzi sie pasywnie
 * i rownolegle obsluguje Android Auto - stale obciazenie GPU odpada.
 */

object Cam {
    // solve_live_camera.py: przod, tyl, dach i spod auta trafiaja w polozenie
    // z e60_34.png na karcie (0.565 / 1.044 / 0.843 / 0.264). Kat dobrany
    // bisekcja - to on decyduje o dlugosci auta w kadrze.
    const val FOV_X_DEG = 42.3729
    const val SHIFT_X = -0.33977      // jednostki Blendera: ulamek szerokosci kadru
    // Autor (18.11.2026): auto odrobine wieksze i nizej niz w e60_34.png. ZOOM skaluje kadr
    // wokol celu kamery (srodka auta), SHIFT_Y przesuwa obraz: wieksza wartosc = auto nizej.
    const val ZOOM = 1.07
    const val SHIFT_Y = -0.016
    const val ANGLE = 28.04           // st., 0 = widok z przodu
    const val ELEV = 11.5             // st. nad celem
    const val DIST = 9.0              // m, w poziomie
    // cel kamery w glTF (Y w gore): Blender (0, 0.05, 0.62) -> (x, z, -y)
    const val TX = 0.0
    const val TY = 0.62
    const val TZ = -0.05

    // Najazd: subtelny. Startuje dalej, obok i wyzej, dojezdza do ujecia z projektu.
    const val INTRO_MS = 1600L
    const val INTRO_DIST_MUL = 1.34
    const val INTRO_ANGLE_DELTA = -12.0   // przy kacie 28 st. start z 16 st., nie prawie z przodu
    const val INTRO_ELEV_DELTA = 4.0

    const val NEAR = 0.1
    const val FAR = 100.0
}

private object Look {
    const val EXPOSURE = 1.0f        // luminancja sceny 1.0 -> 1.0 przed tone mappingiem
    const val IBL_INTENSITY = 1.0f   // panorama studia ma radiancje wprost (srednia ok. 0.39)
    const val KEY_INTENSITY = 2.5f
    // kierunek swiecenia lampy key z render_car.py: (2.6,-3.0,5.2) -> cel; w glTF
    val KEY_DIR = floatArrayOf(-2.6f, -4.58f, -3.05f).let { v ->
        val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); floatArrayOf(v[0] / l, v[1] / l, v[2] / l)
    }
}

private const val TAG = "CarScene"

/** Kamera w chwili t najazdu: 0 = start (dalej, obok, wyzej), 1 = ujecie z projektu. */
private fun poseCamera(cam: Camera, t: Double) {
    val e = 1.0 - (1.0 - t) * (1.0 - t) * (1.0 - t)        // wyhamowanie na koncu
    val rest = 1.0 - e
    val dist = Cam.DIST * (Cam.INTRO_DIST_MUL + (1.0 - Cam.INTRO_DIST_MUL) * e)
    val a = Math.toRadians(Cam.ANGLE + Cam.INTRO_ANGLE_DELTA * rest)
    val el = Math.toRadians(Cam.ELEV + Cam.INTRO_ELEV_DELTA * rest)
    // Blender (x, y, z) -> glTF (x, z, -y)
    cam.lookAt(
        dist * sin(a), Cam.TY + dist * tan(el), dist * cos(a),
        Cam.TX, Cam.TY, Cam.TZ,
        0.0, 1.0, 0.0,
    )
}

/**
 * Frustum poza osia, jawnie: to samo co kamera w Blenderze z sensor_fit
 * HORIZONTAL i przesunieciem sensora. Nie uzywamy setShift, zeby nie
 * zgadywac jego jednostek i znaku.
 */
private fun applyProjection(cam: Camera, width: Int, height: Int, shiftX: Double = Cam.SHIFT_X, shiftY: Double = Cam.SHIFT_Y,
                            zoom: Double = Cam.ZOOM, refFrac: Double = 1.0) {
    // refFrac: górna część płótna = kadr z projektu (karta 552), niżej rysujemy dalej w dół do docka (CARD_REF_FRAC)
    val aspect = width.toDouble() / (height * refFrac)
    val halfW = Cam.NEAR * tan(Math.toRadians(Cam.FOV_X_DEG / 2.0)) / zoom
    val halfH = halfW / aspect
    val ox = shiftX * 2.0 * halfW     // oba przesuniecia w jednostkach szerokosci
    val oy = shiftY * 2.0 * halfW
    val top = halfH + oy
    cam.setProjection(
        Camera.Projection.PERSPECTIVE,
        -halfW + ox, halfW + ox, top - 2.0 * halfH / refFrac, top, Cam.NEAR, Cam.FAR,
    )
}

/**
 * Silnik, model i oswietlenie - jeden zestaw na proces, na wlasnym watku.
 * Wszystkie pola poza [failed] wolno ruszac WYLACZNIE z watku [handler].
 */
object CarEngine {
    private val thread = HandlerThread("car-render").apply { start() }
    internal val handler = Handler(thread.looper)
    internal val main = Handler(Looper.getMainLooper())

    @Volatile var failed = false
        private set

    internal var engine: Engine? = null
    internal var scene: Scene? = null
    private var materials: UbershaderProvider? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var asset: FilamentAsset? = null
    private var reflections: Texture? = null
    private var ibl: IndirectLight? = null
    private var keyLight = 0
    /** Jeden na proces - budowa ColorGrading liczy LUT na CPU, nie ma sensu przy kazdym otwarciu. */
    private var colorGrading: ColorGrading? = null

    // Fotele (SeatScene.kt): osobna scena, ten sam silnik, swiatlo i srodowisko.
    internal var seatScene: Scene? = null
    private var seatAsset: FilamentAsset? = null
    private var seatShown: SeatSide? = null

    // Kabina (CabinScene.kt): auto bez dachu, z wnetrzem - ekran Komfort.
    internal var cabinScene: Scene? = null
    private var cabinAsset: FilamentAsset? = null

    /**
     * Ustawienia widoku - JEDNO miejsce dla ekranu i dla rozgrzewki shaderow.
     * Musza byc identyczne: od nich zalezy, ktore warianty shaderow i ktore
     * materialy postprocessingu Filament skompiluje. Rozgrzewka z innymi
     * ustawieniami skompilowalaby nie to, czego potem uzywa ekran.
     */
    internal fun configureView(v: View, cam: Camera, sc: Scene? = scene) {
        cam.setExposure(Look.EXPOSURE)
        v.scene = sc
        v.camera = cam
        // Przezroczyste tlo: przez TextureView przeswituje kolor karty z Compose.
        v.blendMode = View.BlendMode.TRANSLUCENT
        // AgX jak w renderach z Cycles, zeby wyglad sie zgadzal.
        v.colorGrading = colorGrading
        v.multiSampleAntiAliasingOptions = View.MultiSampleAntiAliasingOptions().apply {
            enabled = true
            sampleCount = 4
        }
    }

    internal fun newRenderer(e: Engine): Renderer = e.createRenderer().apply {
        clearOptions = Renderer.ClearOptions().apply {
            clear = true
            clearColor = doubleArrayOf(0.0, 0.0, 0.0, 0.0)   // w 1.75.1 pole, nie setter
        }
    }

    /** Rozgrzewka w tle przy starcie aplikacji - watek glowny nie czeka. */
    fun warmUp(context: Context) {
        val app = context.applicationContext
        handler.post { if (ensureLoaded(app)) { ensureSeats(app); ensureCabin(app) } }
    }

    /**
     * Kabina z assets/car/cabin.glb (renders/car2/export_cabin.py), ok. 296 tys.
     * trojkatow. Osobny plik, bo auto na ekranie Auto ma dach i nie ma wnetrza.
     * Tylko z watku renderu.
     */
    internal fun ensureCabin(context: Context): Boolean {
        if (cabinScene != null) return true
        if (!ensureLoaded(context)) return false
        return try {
            val t0 = SystemClock.elapsedRealtime()
            val a = assetLoader!!.createAsset(readAsset(context, "car/cabin.glb")) ?: error("createAsset(cabin) zwrocil null")
            resourceLoader!!.loadResources(a)
            a.releaseSourceData()
            cabinAsset = a
            val sc = engine!!.createScene().apply {
                indirectLight = ibl
                addEntity(keyLight)
                addEntities(a.entities)
            }
            cabinScene = sc
            val t1 = SystemClock.elapsedRealtime()
            // Kabina ma materialy, ktorych auto nie ma (wnetrze) - bez rozgrzewki pierwsze
            // otwarcie Komfortu gubilo 18 klatek przelotu (49,6 fps).
            val shot = CabinShot()
            warmUpShaders(engine!!, sc, shot::pose, shot::project)
            Log.i(TAG, "kabina gotowa: ladowanie %d ms, rozgrzewka %d ms".format(t1 - t0, SystemClock.elapsedRealtime() - t1))
            true
        } catch (t: Throwable) {
            Log.e(TAG, "kabina niedostepna", t)
            false
        }
    }

    /** Grzanie obu przednich foteli w kabinie. Tylko z watku renderu. */
    internal fun applyCabinHeat(driver: HeatFade, pass: HeatFade) {
        val a = cabinAsset ?: return
        heat(a, "kierowca_", driver.cushion, driver.back)
        heat(a, "pasazer_", pass.cushion, pass.back)
    }

    /**
     * Fotele z assets/seat/seats.glb (renders/car2/export_seat.py). Maly plik
     * (0,2 MB), ladowany w tle zaraz po aucie. Tylko z watku renderu.
     */
    internal fun ensureSeats(context: Context): Boolean {
        if (seatScene != null) return true
        if (!ensureLoaded(context)) return false
        return try {
            val e = engine!!
            val a = assetLoader!!.createAsset(readAsset(context, "seat/seats.glb")) ?: error("createAsset(seats) zwrocil null")
            resourceLoader!!.loadResources(a)
            a.releaseSourceData()
            seatAsset = a
            seatScene = e.createScene().apply {
                indirectLight = ibl
                addEntity(keyLight)
            }
            Log.i(TAG, "fotele gotowe: %d encji, materialy %s".format(
                a.entities.size, a.instance.materialInstances.map { it.name }.distinct()))
            true
        } catch (t: Throwable) {
            Log.e(TAG, "fotele niedostepne", t)
            false
        }
    }

    /** Pokazuje jeden fotel (oba siedza w zerze) i ustawia grzanie. Tylko z watku renderu. */
    internal fun applySeat(side: SeatSide, fade: HeatFade) {
        val a = seatAsset ?: return
        val sc = seatScene ?: return
        if (seatShown != side) {
            for (s in SeatSide.entries) {
                val ent = a.getFirstEntityByName(s.node)
                if (ent == 0) continue
                if (s == side) sc.addEntity(ent) else sc.removeEntity(ent)
            }
            seatShown = side
        }
        heat(a, "", fade.cushion, fade.back)
    }

    /** Grzanie = kolor i emisja materialow `<prefix>grzanie_siedzisko` / `<prefix>grzanie_oparcie`, 0..1. */
    private fun heat(a: FilamentAsset, prefix: String, cushion: Float, back: Float) {
        for (mi in a.instance.materialInstances) {
            val heat = when (mi.name) {
                prefix + "grzanie_siedzisko" -> cushion
                prefix + "grzanie_oparcie" -> back
                else -> continue
            }
            val b = SeatLook.LEATHER
            val h = SeatLook.HEAT
            val m = heat * SeatLook.BASE_MIX
            mi.setParameter("baseColorFactor", b[0] + (h[0] - b[0]) * m, b[1] + (h[1] - b[1]) * m, b[2] + (h[2] - b[2]) * m, 1f)
            val g = heat * SeatLook.GLOW
            mi.setParameter("emissiveFactor", h[0] * g, h[1] * g, h[2] * g)
        }
    }

    /** Tylko z watku renderu. */
    internal fun ensureLoaded(context: Context): Boolean {
        if (engine != null) return true
        if (failed) return false
        try {
            val t0 = SystemClock.elapsedRealtime()
            Utils.init()
            val e = Engine.create().also { engine = it }
            scene = e.createScene()
            loadModel(context, e)
            val t1 = SystemClock.elapsedRealtime()
            loadEnvironment(context, e)
            addKeyLight(e)
            colorGrading = ColorGrading.Builder().toneMapper(ToneMapper.Agx()).build(e)
            val t2 = SystemClock.elapsedRealtime()
            warmUpShaders(e)
            Log.i(TAG, "silnik gotowy: model %d ms, srodowisko %d ms, rozgrzewka %d ms"
                .format(t1 - t0, t2 - t1, SystemClock.elapsedRealtime() - t2))
            return true
        } catch (t: Throwable) {
            Log.e(TAG, "Filament niedostepny, zostaje statyczny render", t)
            failed = true
            engine = null
            return false
        }
    }

    /**
     * Pierwsze otwarcie zakladki rysowalo 65 klatek najazdu zamiast 97, choc
     * zadna nie trwala dluzej niz 33 ms. Filament ma osobny watek sterownika
     * GPU: przy pierwszym renderze kompiluje tam shadery i alokuje bufory, a gdy
     * nie nadaza, beginFrame pomija klatke - na ekranie wisi poprzednia.
     * Dlatego juz przy starcie renderujemy kilka klatek najazdu do
     * niewidocznego bufora, z tymi samymi ustawieniami widoku co ekran,
     * i czekamy, az sterownik skonczy. [R]
     */
    private fun warmUpShaders(e: Engine) =
        warmUpShaders(e, scene!!, ::poseCamera, ::applyProjection)

    private fun warmUpShaders(e: Engine, target: Scene, pose: (Camera, Double) -> Unit, project: (Camera, Int, Int) -> Unit) {
        val w = 744
        val h = 368                                   // ok. rozmiar karty w pikselach
        // w 1.75.1 stala jest w SwapChainFlags, nie w SwapChain
        val sc = e.createSwapChain(w, h, SwapChainFlags.CONFIG_TRANSPARENT)
        val v = e.createView()
        val r = newRenderer(e)
        val camEntity = EntityManager.get().create()
        val cam = e.createCamera(camEntity)
        configureView(v, cam, target)
        v.viewport = Viewport(0, 0, w, h)
        project(cam, w, h)
        var drawn = 0
        var tries = 0
        while (drawn < 3 && tries < 20) {
            tries++
            pose(cam, drawn / 2.0)                   // start, srodek i koniec animacji
            if (r.beginFrame(sc, System.nanoTime())) {
                r.render(v)
                r.endFrame()
                drawn++
            }
            e.flushAndWait()                          // czekamy na watek sterownika
        }
        e.destroyRenderer(r)
        e.destroyView(v)
        e.destroyCameraComponent(camEntity)
        EntityManager.get().destroy(camEntity)
        e.destroySwapChain(sc)
        e.flushAndWait()
        if (drawn < 3) Log.w(TAG, "rozgrzewka: narysowano tylko %d klatek z 3".format(drawn))
    }

    /**
     * Najpierw plik z pamięci radia (/sdcard/Android/data/pl.grabiec.e60launcher/files/<path>), potem z APK. Wydanie
     * z GitHuba nie ma modelu 3D (cudzy mod) – na radiu wgrywa się go raz przez adb i zostaje po aktualizacjach.
     */
    private fun readAsset(context: Context, path: String): ByteBuffer {
        val f = context.getExternalFilesDir(null)?.let { java.io.File(it, path) }
        val bytes = if (f != null && f.canRead()) f.readBytes() else context.assets.open(path).use { it.readBytes() }
        return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).also { it.rewind() }
    }

    private fun loadModel(context: Context, e: Engine) {
        val mp = UbershaderProvider(e).also { materials = it }
        val loader = AssetLoader(e, mp, EntityManager.get()).also { assetLoader = it }
        val a = loader.createAsset(readAsset(context, "car/e60.glb")) ?: error("createAsset zwrocil null")
        asset = a
        val rl = ResourceLoader(e).also { resourceLoader = it }
        rl.loadResources(a)               // tu dekoduje sie Draco
        a.releaseSourceData()
        scene!!.addEntities(a.entities)
    }

    private fun loadEnvironment(context: Context, e: Engine) {
        val env = JSONObject(context.assets.open("car/env.json").bufferedReader().use { it.readText() })
        val sh = env.getJSONArray("sh0")
        val equirect = HDRLoader.createTexture(e, readAsset(context, "car/studio.hdr"))
            ?: error("HDRLoader zwrocil null")
        val ctx = IBLPrefilterContext(e)
        val toCube = IBLPrefilterContext.EquirectangularToCubemap(ctx)
        val specular = IBLPrefilterContext.SpecularFilter(ctx)
        val cube = toCube.run(equirect)
        val refl = specular.run(cube)
        e.destroyTexture(equirect)
        e.destroyTexture(cube)
        specular.destroy(); toCube.destroy(); ctx.destroy()
        reflections = refl
        // Swiatlo rozproszone jako stala (SH pasma 0) - filtra irradiancji na
        // Androida nie ma, a kierunek daje lampa key. Patrz make_studio_hdr.py.
        ibl = IndirectLight.Builder()
            .reflections(refl)
            .irradiance(1, floatArrayOf(sh.getDouble(0).toFloat(), sh.getDouble(1).toFloat(), sh.getDouble(2).toFloat()))
            .intensity(Look.IBL_INTENSITY)
            .build(e)
        scene!!.indirectLight = ibl
    }

    private fun addKeyLight(e: Engine) {
        keyLight = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1.0f, 0.97f, 0.93f)
            .intensity(Look.KEY_INTENSITY)
            .direction(Look.KEY_DIR[0], Look.KEY_DIR[1], Look.KEY_DIR[2])
            .castShadows(false)          // cien kontaktowy jest wypalony w modelu
            .build(e, keyLight)
        scene!!.addEntity(keyLight)
    }
}

/**
 * Co pokazuje widok na zywo i skad patrzy kamera. Wszystko wolane na watku renderu.
 * Auto: [CarShot]. Fotel: SeatShot w SeatScene.kt.
 */
/**
 * Płynne grzanie foteli (autor: bez ostrych zmian). Cel z UI (poziom 0..3, rozkład), wartość na ekranie
 * dochodzi do celu wykładniczo w ~0,5 s: zapalanie, gaszenie i przesuwanie rozkładu bez skoków.
 * Pierwsza klatka widoku pokazuje od razu stan docelowy (wejście na ekran ma już swoją animację). [R]
 */
internal class HeatFade {
    @Volatile var level = 0
    @Volatile var balance = 0.5f
    var cushion = 0f; private set
    var back = 0f; private set
    private var last = 0L
    private var first = true

    /** Krok animacji; true = jeszcze nie doszło do celu. */
    fun step(now: Long): Boolean {
        val k = level / 3f
        // balance: 0 = oparcie, 1 = siedzisko (jak Climate); przy 0,5 grzeją oba w pełni
        val tc = k * (balance * 2f).coerceAtMost(1f)
        val tb = k * ((1f - balance) * 2f).coerceAtMost(1f)
        if (first) { first = false; cushion = tc; back = tb; return false }
        val dt = if (last == 0L) 16f else ((now - last) / 1e6f).coerceIn(0f, 50f)
        last = now
        val a = 1f - kotlin.math.exp(-dt / TAU_MS)
        cushion += (tc - cushion) * a
        back += (tb - back) * a
        val done = kotlin.math.abs(tc - cushion) < 0.003f && kotlin.math.abs(tb - back) < 0.003f
        if (done) { cushion = tc; back = tb; last = 0L }
        return !done
    }

    private companion object { const val TAU_MS = 110f }
}

internal interface LiveShot {
    val tag: String
    val introMs: Long
    /** Laduje, co trzeba, i zwraca scene do pokazania; null = Filament niedostepny. */
    fun prepare(context: Context): Scene?
    fun pose(cam: Camera, t: Double)
    fun project(cam: Camera, width: Int, height: Int)
    /**
     * Przed kazda klatka - np. zmiana materialow wg stanu z UI. true = stan jeszcze sie animuje
     * (np. grzanie w trakcie zapalania), petla renderu dorysuje kolejna klatke.
     */
    fun beforeFrame(frameTimeNanos: Long): Boolean = false
}

private object CarShot : LiveShot {
    override val tag = "auto"
    override val introMs = Cam.INTRO_MS
    override fun prepare(context: Context) = if (CarEngine.ensureLoaded(context)) CarEngine.scene else null
    override fun pose(cam: Camera, t: Double) = poseCamera(cam, t)
    override fun project(cam: Camera, width: Int, height: Int) = applyProjection(cam, width, height)
}

/**
 * Kadr dla ekranu postoju (ParkScreen): całe auto na środku płótna, większe – na karcie Auto tył celowo wychodzi
 * poza kartę, tu auto stoi samo po lewej stronie ekranu. Ta sama poza i najazd co na karcie Auto.
 */
private class FramedCarShot(val shiftX: Double, val shiftY: Double, val zoom: Double, val refFrac: Double = 1.0,
                            override val tag: String = "auto-postoj") : LiveShot {
    override val introMs = Cam.INTRO_MS
    override fun prepare(context: Context) = CarShot.prepare(context)
    override fun pose(cam: Camera, t: Double) = poseCamera(cam, t)
    override fun project(cam: Camera, width: Int, height: Int) = applyProjection(cam, width, height, shiftX, shiftY, zoom, refFrac)
}

/** Kadr ekranu postoju: przesunięcie i powiększenie względem karty Auto. */
data class CarFraming(val shiftX: Double, val shiftY: Double, val zoom: Double) {
    companion object {
        val PARK = CarFraming(shiftX = -0.04, shiftY = Cam.SHIFT_Y, zoom = Cam.ZOOM * 1.45)
    }
}

@Composable
fun CarScene(modifier: Modifier = Modifier, framing: CarFraming? = null, refFrac: Float = 1f, fallback: @Composable () -> Unit) {
    // Paparazzi i podglad nie maja GPU ani bibliotek natywnych - silnika nie dotykamy.
    if (LocalInspectionMode.current) {
        fallback(); return
    }
    var failed by remember { mutableStateOf(CarEngine.failed) }
    if (failed) {
        fallback(); return
    }
    // Zwykly uchwyt, nie stan Compose: zapis stanu w fabryce AndroidView
    // wymuszalby ponowna kompozycje w trakcie tworzenia widoku.
    val holder = remember { arrayOfNulls<LiveView>(1) }
    AndroidView(
        factory = { c ->
            TextureView(c).apply { isOpaque = false }.also { tv ->
                val shot: LiveShot = framing?.let { FramedCarShot(it.shiftX, it.shiftY, it.zoom) }
                    ?: if (refFrac == 1f) CarShot else FramedCarShot(Cam.SHIFT_X, Cam.SHIFT_Y, Cam.ZOOM, refFrac.toDouble(), "auto")
                holder[0] = LiveView(c.applicationContext, tv, shot) { failed = true }
            }
        },
        modifier = modifier,
        onRelease = { holder[0]?.release(); holder[0] = null },
    )
}

/**
 * Jeden widok na zywo (auto albo fotel). Tworzony na watku glownym (TextureView,
 * UiHelper), cala praca z Filamentem przekazywana na watek renderu. Pola
 * oznaczone [R] tylko z watku renderu.
 */
internal class LiveView(
    private val context: Context,
    textureView: TextureView,
    private val shot: LiveShot,
    private val onFailure: () -> Unit,
) : UiHelper.RendererCallback {

    private val h = CarEngine.handler
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private val swapChainFlags: Long
    @Volatile private var released = false

    private var view: View? = null              // [R]
    private var renderer: Renderer? = null      // [R]
    private var camera: Camera? = null          // [R]
    private var cameraEntity = 0                // [R]
    private var swapChain: SwapChain? = null    // [R]
    private var choreographer: Choreographer? = null  // [R]
    private var width = 0                       // [R]
    private var height = 0                      // [R]
    private var looping = false                 // [R]
    private var pendingFrames = 0               // [R]
    private var introStart = -1L                // [R] najazd gra przy KAZDYM otwarciu zakladki
    private var introFrames = 0                 // [R] klatki narysowane w trakcie najazdu
    private var introLogged = false             // [R]
    private var lastFrame = -1L                 // [R] do pomiaru odstepow miedzy klatkami
    private var maxGapMs = 0L                   // [R] najdluzsza klatka najazdu
    private var maxGapAtMs = 0L                 // [R] kiedy wypadla, od startu najazdu
    private var slowFrames = 0                  // [R] klatki dluzsze niz 50 ms
    private var skippedFrames = 0               // [R] klatki pominiete przez beginFrame (sterownik nie nadazal)

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {    // [R]
            if (released) { looping = false; return }
            val animating = updateCamera(frameTimeNanos)
            val sc = swapChain
            val r = renderer
            val v = view
            var stateAnim = false
            if (sc != null && r != null && v != null) {
                stateAnim = shot.beforeFrame(frameTimeNanos)
                if (r.beginFrame(sc, frameTimeNanos)) {
                    r.render(v)
                    r.endFrame()
                    if (animating) introFrames++
                } else if (animating && introStart > 0L) {
                    // Klatka pominieta - na ekranie zostaje poprzednia. To jest
                    // zaciecie, ktorego nie widac w odstepach miedzy wywolaniami.
                    skippedFrames++
                }
            }
            // Odstepy miedzy klatkami najazdu: rozroznia jednorazowe przyciecie
            // (kilka dlugich klatek na starcie, np. kompilacja shaderow) od zbyt
            // wolnego GPU (rowno wolno przez caly najazd).
            if (animating && introStart > 0L) {
                if (lastFrame > 0L) {
                    val gap = (frameTimeNanos - lastFrame) / 1_000_000
                    if (gap > 50) slowFrames++
                    if (gap > maxGapMs) { maxGapMs = gap; maxGapAtMs = (lastFrame - introStart) / 1_000_000 }
                }
                lastFrame = frameTimeNanos
            }
            // Liczba klatek najazdu to miara, ktorej potrzebujemy na radiu: czy
            // Adreno 610 wyrabia przy 265 tys. trojkatow (patrz CLAUDE.md).
            if (!animating && introStart > 0L && !introLogged) {
                introLogged = true
                val ms = (frameTimeNanos - introStart) / 1_000_000
                Log.i(TAG, "${shot.tag}: najazd: %d klatek w %d ms = %.1f fps, pominietych %d, najdluzsza klatka %d ms (w %d ms), klatek >50 ms: %d"
                    .format(introFrames, ms, introFrames * 1000.0 / ms.coerceAtLeast(1), skippedFrames, maxGapMs, maxGapAtMs, slowFrames))
            }
            if (animating || stateAnim || pendingFrames-- > 0) {
                choreographer?.postFrameCallback(this)
            } else {
                looping = false
            }
        }
    }

    init {
        Log.i(TAG, "${shot.tag}: widok: tworze")
        uiHelper.isOpaque = false
        swapChainFlags = uiHelper.swapChainFlags
        uiHelper.renderCallback = this
        h.post { setUp() }
        uiHelper.attachTo(textureView)              // callbacki przyjda na watek glowny
    }

    private fun setUp() {                            // [R]
        if (released) return
        val sc = shot.prepare(context)
        if (sc == null) {
            CarEngine.main.post(onFailure)
            return
        }
        val e = CarEngine.engine!!
        choreographer = Choreographer.getInstance()  // choreographer watku renderu
        val v = e.createView().also { view = it }
        renderer = CarEngine.newRenderer(e)
        cameraEntity = EntityManager.get().create()
        val cam = e.createCamera(cameraEntity).also { camera = it }
        CarEngine.configureView(v, cam, sc)          // te same ustawienia co rozgrzewka
        if (width > 0) applySize()
        updateCamera(0L)
        requestFrames(3)
    }

    /**
     * Ustawia kamere na dana chwile najazdu. Zwraca true, dopoki najazd trwa.
     * Najazd gra przy kazdym otwarciu zakladki (kazde otwarcie to nowy widok).
     * Zegar rusza dopiero z pierwsza klatka, ktora ma gdzie sie narysowac. [R]
     */
    private fun updateCamera(frameTimeNanos: Long): Boolean {
        val cam = camera ?: return false
        val t = if (frameTimeNanos > 0L && swapChain != null) {
            if (introStart < 0L) introStart = frameTimeNanos
            ((frameTimeNanos - introStart) / 1e6 / shot.introMs).coerceIn(0.0, 1.0)
        } else 0.0
        shot.pose(cam, t)
        return t < 1.0
    }

    private fun applySize() {                         // [R]
        val v = view ?: return
        val cam = camera ?: return
        v.viewport = Viewport(0, 0, width, height)
        shot.project(cam, width, height)
    }

    /** Z dowolnego watku: stan sie zmienil (np. grzanie), dorysuj klatke. */
    fun refresh() { h.post { requestFrames(2) } }

    private fun requestFrames(n: Int) {              // [R]
        pendingFrames = maxOf(pendingFrames, n)
        val ch = choreographer ?: return
        if (!looping && !released) {
            looping = true
            ch.postFrameCallback(frame)
        }
    }

    // --- UiHelper: wywolywane na watku glownym --------------------------------

    override fun onNativeWindowChanged(surface: Surface) {
        h.post {
            if (released) return@post
            val e = CarEngine.engine ?: return@post
            swapChain?.let { e.destroySwapChain(it) }
            swapChain = e.createSwapChain(surface, swapChainFlags)
            requestFrames(3)
        }
    }

    /**
     * Powierzchnia zaraz zniknie, wiec SwapChain musi byc zniszczony, ZANIM
     * wrocimy - inaczej watek renderu moglby rysowac do zwolnionej powierzchni.
     * Czekamy na watek renderu (z limitem, zeby nie zawiesic UI).
     */
    override fun onDetachedFromSurface() {
        val done = CountDownLatch(1)
        h.post {
            val e = CarEngine.engine
            swapChain?.let { sc -> e?.destroySwapChain(sc); e?.flushAndWait() }
            swapChain = null
            done.countDown()
        }
        done.await(500, TimeUnit.MILLISECONDS)
    }

    override fun onResized(width: Int, height: Int) {
        h.post {
            this.width = width
            this.height = height
            applySize()
            requestFrames(3)
        }
    }

    /** Z watku glownego, przy zejsciu widoku z ekranu. */
    fun release() {
        Log.i(TAG, "${shot.tag}: widok: zwalniam")
        released = true
        uiHelper.detach()                            // niszczy SwapChain przez onDetachedFromSurface
        h.post {
            val e = CarEngine.engine ?: return@post
            choreographer?.removeFrameCallback(frame)
            renderer?.let { e.destroyRenderer(it) }
            view?.let { e.destroyView(it) }
            if (camera != null) {
                e.destroyCameraComponent(cameraEntity)
                EntityManager.get().destroy(cameraEntity)
            }
            renderer = null; view = null; camera = null
        }
    }
}

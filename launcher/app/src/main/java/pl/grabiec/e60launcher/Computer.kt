package pl.grabiec.e60launcher

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Komputer pokładowy (CCC: On-board Info › Journey computer, Limit, Stopwatch; docs/08).
 *
 * Wszystko liczy launcher z prędkości, którą EventCenter rozgłasza co ok. 0,5 s (CarData):
 *  - podróż: dystans = całka z prędkości, czas = czas, przez który przychodzą dane
 *    (zapłon włączony), średnia = dystans / czas, wyjazd = chwila startu albo zerowania,
 *  - limit: gong i komunikat po przekroczeniu, ponownie dopiero po zejściu poniżej limitu,
 *  - stoper: zwykły stoper z międzyczasem.
 * Spalania EventCenter nie podaje wiarygodnie (docs/04), więc do czasu K-CAN jest „–".
 * Zasięg jest z EventCenter. Stan podróży i limitu przeżywa restart (SharedPreferences).
 *
 * Działa też, gdy launcher jest w tle (np. Android Auto na wierzchu) – CarData słucha
 * od onCreate do onDestroy.
 */

/** Minimalny magazyn wartości – w aplikacji SharedPreferences, w testach mapa. */
interface Store {
    fun getLong(k: String, d: Long): Long
    fun getInt(k: String, d: Int): Int
    fun getBool(k: String, d: Boolean): Boolean
    fun put(values: Map<String, Any>)
}

class PrefsStore(ctx: Context, name: String = "komputer") : Store {
    private val p = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
    override fun getLong(k: String, d: Long) = p.getLong(k, d)
    override fun getInt(k: String, d: Int) = p.getInt(k, d)
    override fun getBool(k: String, d: Boolean) = p.getBoolean(k, d)
    override fun put(values: Map<String, Any>) {
        val e = p.edit()
        values.forEach { (k, v) ->
            when (v) {
                is Long -> e.putLong(k, v); is Int -> e.putInt(k, v); is Boolean -> e.putBoolean(k, v)
            }
        }
        e.apply()
    }
}

/** Wartości do wyświetlenia (karta Auto i zakładka Podróż). */
data class TripValues(
    val consumption: String, val avgSpeed: String, val distance: String,
    val duration: String, val range: String, val departure: String,
) {
    companion object {
        /** Jak w FigCrafcie – Paparazzi i podgląd. */
        val DEMO = TripValues("15,3", "26,7", "741", "29:45", "409", "07:42")
    }
}

class Computer(
    private val store: Store,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallClock: () -> Long = { System.currentTimeMillis() },
    private val alert: (Int) -> Unit = {},
    /** Prędkość zeszła poniżej limitu (z histerezą) – zdejmuje ostrzeżenie. */
    private val cleared: () -> Unit = {},
) {
    // --- podróż ---
    var running by mutableStateOf(store.getBool(K_RUNNING, true)); private set
    var distanceM by mutableDoubleStateOf(store.getLong(K_DIST_MM, 0L) / 1000.0); private set
    var timeMs by mutableLongStateOf(store.getLong(K_TIME, 0L)); private set
    var departure by mutableLongStateOf(store.getLong(K_DEPARTURE, wallClock())); private set
    private var lastSample = -1L
    private var lastSave = -1L

    // --- średnie z zegarów (K-CAN 0x362) – gdy są, zastępują nasze liczenie (19.11.2026: nasza średnia prędkość
    //     wychodziła za duża, bo EventCenter nie przysyła prędkości na postoju, więc postoje nie liczyły się do czasu)
    var carAvgSpeed by mutableStateOf<Double?>(null)
    var carAvgConsumption by mutableStateOf<Double?>(null)
    /** Temperatury silnika z K-CAN 0x1D0 (°C) – na ekranie Auto, bo zegary E60 ich nie pokazują. */
    var coolantC by mutableStateOf<Int?>(null)
    var oilC by mutableStateOf<Int?>(null)
    /** Kąt skrętu kierownicy z 0x0C4 (°, do linii kamery cofania; niepotwierdzony w aucie). */
    @Volatile var steeringDeg: Double? = null
    /** Napięcie akumulatora z K-CAN 0x3B4 (KCanDecode.batteryVoltage) i ostrzeżenie z niego (Battery.kt) – dock, Start, postój. */
    var batteryV by mutableStateOf<Double?>(null)
    var batteryAlert by mutableStateOf(Battery.Alert(Battery.Level.NONE, ""))
    /** Od kiedy (uptime) przy pracującym silniku napięcie jest poniżej progu ładowania; 0 = nie jest. */
    var batteryLowAt = 0L

    // --- limit ---
    var limitKmh by mutableIntStateOf(store.getInt(K_LIMIT, 90)); private set
    var limitOn by mutableStateOf(store.getBool(K_LIMIT_ON, false)); private set
    var limitExceeded by mutableStateOf(false); private set

    // --- stoper ---
    var swRunning by mutableStateOf(false); private set
    private var swBase = 0L
    private var swAccum by mutableLongStateOf(0L)
    var swInterim by mutableStateOf<Long?>(null); private set

    /** Każda nowa prędkość z EventCenter (km/h). */
    fun onSpeed(kmh: Int) {
        val now = clock()
        val dt = if (lastSample < 0) 0L else now - lastSample
        lastSample = now
        // przerwa w danych = zapłon był wyłączony albo launcher nie słuchał: nie doliczamy
        if (running && dt in 1..MAX_GAP_MS) {
            distanceM += kmh / 3.6 * dt / 1000.0
            timeMs += dt
        }
        if (lastSave < 0 || now - lastSave >= SAVE_EVERY_MS) save()
        checkLimit(kmh)
    }

    fun toggleRunning() { running = !running; lastSample = -1L; save() }

    fun resetTrip() {
        distanceM = 0.0; timeMs = 0L; departure = wallClock(); lastSample = -1L; running = true
        save()
    }

    /** Wartości w jednostkach z Ustawień ([units]; wewnętrznie zawsze km). */
    fun values(rangeKm: Int?, units: Units = UnitPrefs.current): TripValues {
        val d = units.dist(distanceM / 1000.0)
        val hours = timeMs / 3_600_000.0
        return TripValues(
            consumption = carAvgConsumption?.let { fmt1(units.consumption(it)) } ?: "–",
            avgSpeed = carAvgSpeed?.let { fmt1(units.dist(it)) } ?: if (timeMs < 60_000L) "–" else fmt1(d / hours),
            distance = if (d < 100) fmt1(d) else "%d".format(d.toInt()),
            duration = "%d:%02d".format(timeMs / 3_600_000L, timeMs / 60_000L % 60),
            range = rangeKm?.let { "%d".format(Math.round(units.dist(it.toDouble()))) } ?: "–",
            departure = units.time(departure),
        )
    }

    // --- limit ---
    fun limitTo(kmh: Int) { limitKmh = kmh.coerceIn(LIMIT_MIN, LIMIT_MAX); save() }
    fun changeLimit(delta: Int) = limitTo(limitKmh + delta)
    /** Przy milach: krok 5 mph, limit dalej zapisany w km/h (auto i ostrzeżenie liczą w km/h). */
    fun changeLimitMph(delta: Int) {
        val mph = Math.round(limitKmh / Units.KM_PER_MILE / LIMIT_STEP) * LIMIT_STEP + delta
        limitTo(Math.round(mph * Units.KM_PER_MILE).toInt())
    }
    fun enableLimit(on: Boolean) { limitOn = on; if (!on) limitExceeded = false; save() }

    private fun checkLimit(kmh: Int) {
        if (!limitOn) return
        if (!limitExceeded && kmh > limitKmh) {
            limitExceeded = true
            alert(limitKmh)
        } else if (limitExceeded && kmh < limitKmh - LIMIT_HYSTERESIS) {
            limitExceeded = false
            cleared()
        }
    }

    // --- stoper ---
    fun stopwatchMs(now: Long = clock()) = swAccum + if (swRunning) now - swBase else 0L
    fun swToggle() {
        val now = clock()
        if (swRunning) { swAccum += now - swBase; swRunning = false } else { swBase = now; swRunning = true }
    }
    fun swMarkInterim() { swInterim = stopwatchMs() }
    fun swReset() { swRunning = false; swAccum = 0L; swInterim = null }

    fun save() {
        lastSave = clock()
        store.put(mapOf(
            K_RUNNING to running, K_DIST_MM to (distanceM * 1000).toLong(), K_TIME to timeMs,
            K_DEPARTURE to departure, K_LIMIT to limitKmh, K_LIMIT_ON to limitOn,
        ))
    }

    companion object {
        const val MAX_GAP_MS = 3_000L
        const val SAVE_EVERY_MS = 10_000L
        const val LIMIT_MIN = 30
        const val LIMIT_MAX = 250
        const val LIMIT_STEP = 5
        const val LIMIT_HYSTERESIS = 3
        private const val K_RUNNING = "podroz_trwa"
        private const val K_DIST_MM = "podroz_mm"
        private const val K_TIME = "podroz_ms"
        private const val K_DEPARTURE = "podroz_wyjazd"
        private const val K_LIMIT = "limit"
        private const val K_LIMIT_ON = "limit_wl"

        fun fmt1(v: Double) = String.format(Locale.forLanguageTag("pl-PL"), "%.1f", v)

        /** Stoper: 00:12:45,3 */
        fun fmtStopwatch(ms: Long) = "%02d:%02d:%02d,%d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms / 100 % 10)

        /**
         * W aplikacji: gong i karta w strefie auta (Z1, docs/12) – zostaje, dopóki prędkość nie spadnie poniżej limitu
         * (autor 24.11.2026: ostrzeżenie o prędkości; wcześniej tylko Toast).
         */
        fun create(ctx: Context): Computer {
            return Computer(PrefsStore(ctx.applicationContext), alert = { limit ->
                Log.i("E60Computer", "limit $limit km/h przekroczony")
                try {
                    ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90).startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
                } catch (e: RuntimeException) { Log.w("E60Computer", "gong: $e") }
                val u = UnitPrefs.current
                Notifier.post(Note("car:limit", NZone.CAR, NLevel.YELLOW, "Przekroczony limit ${u.speedLimit(limit)} ${u.speedUnit}",
                    "Ostrzeżenie zniknie po zwolnieniu", showMs = Notifier.CAR_YELLOW_MS))
            }, cleared = { Notifier.clear("car:limit") })
        }
    }
}

/*
 * Auto › Komputer (FigCraft: „Auto › Komputer – Podróż / Limit / Stoper"). Panel jak
 * „Komfort › Webasto": 1248×368 (×1,5 = 1872×552), zakładki to grupa Opcji.
 */
private val TABS = listOf("Podróż", "Limit", "Stoper")

@Composable
fun ComputerScreen(computer: Computer, trip: TripValues, speed: Int?, tab: Int, onTab: (Int) -> Unit, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.at(0, 0).width(1920.dp).height(TILE_H.dp).background(C.surface)
                .padding(56.dp),   // bez zaokrągleń, od krawędzi do docka; treść jak w starej karcie (24 + 32)
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            SubHeader("Auto", "Komputer", onBack)
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                OptionGroup(TABS, tab, width = 200.dp, onSelect = onTab)
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    when (tab) {
                        0 -> TripTab(computer, trip)
                        1 -> LimitTab(computer, speed)
                        else -> StopwatchTab(computer)
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(label: String, value: String, unit: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(C.surface2).padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(label, style = ts(16.sp(), C.text3, FontWeight.Medium))
        ValueWithUnit(value, unit, 32)
    }
}

/** „15,3 l/100 km" – liczba i jednostka na wspólnej linii bazowej. */
@Composable
fun ValueWithUnit(value: String, unit: String, size: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(value, style = ts(size.sp(), weight = FontWeight.Medium), modifier = Modifier.alignByBaseline())
        if (unit.isNotEmpty()) Text(unit, style = ts((size * 9 / 16).coerceAtLeast(16).sp(), C.text2, FontWeight.Medium),
            modifier = Modifier.alignByBaseline())
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TripTab(computer: Computer, trip: TripValues) {
    val u = UnitPrefs.current
    val tiles = listOf(
        Triple("Średnie spalanie", trip.consumption, u.consUnit), Triple("Średnia prędkość", trip.avgSpeed, u.speedUnit),
        Triple("Dystans", trip.distance, u.distUnit), Triple("Czas jazdy", trip.duration, "h"),
        Triple("Wyjazd", trip.departure, ""), Triple("Zasięg", trip.range, u.distUnit),
    )
    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        tiles.chunked(3).forEach { row ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                row.forEach { (l, v, u) -> Tile(l, v, u, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
    Column(Modifier.width(390.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel(if (computer.running) "Pomiar trwa" else "Pomiar zatrzymany")
        PrimaryButton(if (computer.running) "Zatrzymaj" else "Wznów", Modifier.fillMaxWidth(), accent = true) { computer.toggleRunning() }
        PrimaryButton("Zeruj", Modifier.fillMaxWidth()) { computer.resetTrip() }
        Text("Spalanie i zasięg z zegarów auta, reszta liczona z prędkości.", style = ts(16.sp(), C.text3))
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.LimitTab(computer: Computer, speed: Int?) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.width(879.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        SectionLabel("Ostrzeżenie powyżej")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            // przy milach w Ustawieniach – mph z krokiem 5 mph (limit zapisany dalej w km/h)
            val u = UnitPrefs.current
            fun step(d: Int) = if (u.miles) computer.changeLimitMph(d) else computer.changeLimit(d)
            PrimaryButton("–", Modifier.width(96.dp)) { step(-Computer.LIMIT_STEP) }
            ValueWithUnit(u.speedLimit(computer.limitKmh).toString(), u.speedUnit, 32)
            PrimaryButton("+", Modifier.width(96.dp)) { step(Computer.LIMIT_STEP) }
        }
        OptionGroup(listOf("Wł.", "Wył."), if (computer.limitOn) 0 else 1, width = 200.dp) { computer.enableLimit(it == 0) }
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        SectionLabel("Szybko")
        PrimaryButton("Ustaw obecną prędkość") {
            if (speed == null) Toast.makeText(ctx, "Brak prędkości z auta", Toast.LENGTH_SHORT).show()
            else { computer.limitTo(speed); computer.enableLimit(true) }
        }
        Text("Po przekroczeniu limitu launcher zagra gong i pokaże komunikat. Ostrzeżenie wraca, " +
            "gdy zwolnisz poniżej limitu i znów go przekroczysz.", style = ts(16.sp(), C.text3), modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.StopwatchTab(computer: Computer) {
    var now by androidx.compose.runtime.remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(computer.swRunning) {
        while (computer.swRunning) { now = SystemClock.elapsedRealtime(); delay(50) }
    }
    val ms = computer.stopwatchMs(if (computer.swRunning) now else SystemClock.elapsedRealtime())
    Column(Modifier.width(879.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel("Czas")
        Text(Computer.fmtStopwatch(ms), style = ts(32.sp(), weight = FontWeight.Medium))
        SectionLabel("Międzyczas")
        Text(computer.swInterim?.let { Computer.fmtStopwatch(it) } ?: "–", style = ts(24.sp(), C.text2, FontWeight.Medium))
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel(if (computer.swRunning) "Stoper działa" else "Stoper zatrzymany")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PrimaryButton(if (computer.swRunning) "Stop" else "Start", Modifier.width(200.dp), accent = true) { computer.swToggle() }
            PrimaryButton("Międzyczas", Modifier.width(240.dp)) { computer.swMarkInterim() }
            PrimaryButton("Zeruj", Modifier.width(200.dp)) { computer.swReset() }
        }
        Text("Stoper liczy dalej, gdy wyjdziesz z tego ekranu.", style = ts(16.sp(), C.text3))
    }
}

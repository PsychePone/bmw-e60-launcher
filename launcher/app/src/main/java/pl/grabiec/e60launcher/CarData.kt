package pl.grabiec.e60launcher

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

/** Bieg z EventCenter (`getGearType`), mapowanie jak w fabrycznym pasku iD9. */
enum class Gear { P, N, D, R }

/**
 * Dane auta z fabrycznego EventCenter (`com.szchoiceway.eventcenter`). Szczegóły
 * i skąd to wiadomo: docs/04, sekcja „Dane auta z EventCenter".
 *
 * Dwa źródła, oba tylko do odczytu:
 * - rozgłoszenia, które EventCenter wysyła do każdego (prędkość, obroty, paliwo,
 *   zasięg, temperatura zewnętrzna, ręczny, pasy, światła, zmiana biegu, stan BT),
 * - kilka prostych wywołań jego usługi (bieg i BT na start, tytuł z radia / BT).
 *
 * Celowo NIE rejestrujemy żadnego `set*Callback`: w EventCenter każdy z nich ma
 * jeden slot, więc zabralibyśmy go fabrycznemu launcherowi albo aplikacji zegarów.
 *
 * Wszystko, co przychodzi, idzie do logu `E60Data` (`adb logcat -s E60Data`), żeby
 * w aucie porównać to z zegarami. Null = jeszcze nic nie przyszło.
 */
class CarData(private val ctx: Context) {
    var speed by mutableStateOf<Int?>(null); private set          // km/h (mph, gdy speedInMiles)
    var speedInMiles by mutableStateOf(false); private set
    var rpm by mutableStateOf<Int?>(null); private set
    var fuel by mutableStateOf<Int?>(null); private set           // surowa wartość z MCU, jednostka do sprawdzenia
    var rangeKm by mutableStateOf<Int?>(null); private set
    var outsideTemp by mutableStateOf<Float?>(null); private set  // °C
    var consumption by mutableStateOf<String?>(null); private set // surowy napis z EventCenter, patrz docs/04
    var handbrake by mutableStateOf<Boolean?>(null); private set
    var seatbelt by mutableStateOf<Boolean?>(null); private set
    var lights by mutableStateOf<Boolean?>(null); private set
    var gear by mutableStateOf<Gear?>(null); private set
    var btStatus by mutableStateOf<Int?>(null); private set       // surowa wartość, znaczenie do sprawdzenia
    var sourceMode by mutableStateOf<Int?>(null); private set     // getValidMode: która aplikacja KSW gra
    var sourceTitle by mutableStateOf<String?>(null); private set
    var sourceArtist by mutableStateOf<String?>(null); private set
    /** Czas utworu źródła KSW (getValidCurTime / getValidTotTime – surowe wartości, jednostka z pomiaru), stan odtwarzania. */
    var sourceCur by mutableStateOf<Int?>(null); private set
    var sourceTot by mutableStateOf<Int?>(null); private set
    var sourcePlay by mutableStateOf<Int?>(null); private set
    var sourceReadAt = 0L; private set
    var serviceConnected by mutableStateOf(false); private set
    /** Każda prędkość z rozgłoszenia (wątek główny) – komputer pokładowy liczy z tego dystans. */
    var onSpeed: ((Int) -> Unit)? = null

    private val thread = HandlerThread("car-data").apply { start() }
    private val bg = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var service: IBinder? = null
    private var started = false
    private var bound = false
    private var lastCarLog = ""

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = onBroadcast(i)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, b: IBinder) {
            Log.i(TAG, "EventService podlaczony")
            service = b
            serviceConnected = true
            bg.post { readInitial() }
        }
        override fun onServiceDisconnected(name: ComponentName) {
            Log.w(TAG, "EventService rozlaczony")
            service = null
            serviceConnected = false
            disconnectedAt = android.os.SystemClock.elapsedRealtime()
            bg.postDelayed(watchdog, EcWatchdog.GRACE_MS)
        }
        // proces EventCenter padł na dobre – stare powiązanie już nie wróci, wiążemy od nowa
        override fun onBindingDied(name: ComponentName) {
            Log.w(TAG, "EventService: powiązanie martwe – wiążę od nowa")
            main.post { if (started) { stop(); start() } }
        }
    }

    /**
     * Strażnik EventCenter (21.11.2026: po awarii usługi kamer EventCenter padł, a system go nie podniósł –
     * kamera, gałka i dane z MCU martwe do `am startservice`). Gdy usługa jest rozłączona dłużej niż
     * [EcWatchdog.GRACE_MS], przez adb radia: jeśli procesu nie ma – start usługi. Najwyżej raz na
     * [EcWatchdog.RETRY_MS], dopóki się nie połączy.
     */
    @Volatile private var disconnectedAt = 0L
    private var lastRestart = 0L
    private val watchdog: Runnable = object : Runnable {
        override fun run() {
            if (!started || !bound) return
            val now = android.os.SystemClock.elapsedRealtime()
            if (!EcWatchdog.shouldRestart(serviceConnected, now - disconnectedAt, now - lastRestart)) {
                if (!serviceConnected) bg.postDelayed(this, EcWatchdog.GRACE_MS)
                return
            }
            lastRestart = now
            pl.grabiec.e60launcher.mapdisplay.MapDisplay.rootShell(ctx,
                "pidof $EC_PACKAGE >/dev/null && echo proces jest || am startservice -n $EC_PACKAGE/.EventService",
                "strażnik EventCenter (${(now - disconnectedAt) / 1000} s bez usługi)")
            bg.postDelayed(this, EcWatchdog.GRACE_MS)
        }
    }

    fun start() {
        if (started) return
        started = true
        val f = IntentFilter().apply {
            addAction(ACTION_CAR); addAction(ACTION_GEAR); addAction(ACTION_BT); addAction(ACTION_SOURCE)
        }
        // EventCenter to inna aplikacja, więc odbiornik musi być eksportowany (Android 14).
        ContextCompat.registerReceiver(ctx, receiver, f, ContextCompat.RECEIVER_EXPORTED)
        bound = try {
            ctx.bindService(Intent(SERVICE_ACTION).setPackage(EC_PACKAGE), conn, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) { Log.w(TAG, "bind odrzucony: $e"); false }
        if (!bound) Log.w(TAG, "brak EventCenter (emulator albo inne radio) - tylko rozgloszenia")
        // powiązanie przyjęte, ale usługa się nie łączy (EventCenter nie działa od startu) – też strażnik
        else { disconnectedAt = android.os.SystemClock.elapsedRealtime(); bg.postDelayed(watchdog, EcWatchdog.GRACE_MS * 2) }
    }

    fun stop() {
        if (!started) return
        started = false
        try { ctx.unregisterReceiver(receiver) } catch (_: Exception) {}
        bg.removeCallbacks(watchdog)
        if (bound) { try { ctx.unbindService(conn) } catch (_: Exception) {}; bound = false }
        service = null
        serviceConnected = false
    }

    fun release() { stop(); thread.quitSafely() }

    private fun onBroadcast(i: Intent) {
        when (i.action) {
            ACTION_CAR -> {
                val log = "auto: " + (i.extras?.keySet()?.sorted()?.joinToString { k ->
                    "${k.removePrefix("$ACTION_CAR")}=${i.extras?.get(k)}"
                } ?: "")
                if (log != lastCarLog) { Log.i(TAG, log); lastCarLog = log }
                if (i.hasExtra(X_SPEED)) i.getIntExtra(X_SPEED, 0).let { speed = it; onSpeed?.invoke(it) }
                if (i.hasExtra(X_SPEED_UNIT)) speedInMiles = i.getBooleanExtra(X_SPEED_UNIT, false)
                if (i.hasExtra(X_RPM)) rpm = i.getIntExtra(X_RPM, 0)
                i.getStringExtra(X_FUEL)?.let { fuel = leadingInt(it) }
                i.getStringExtra(X_RANGE)?.let { rangeKm = leadingInt(it) }
                i.getStringExtra(X_TEMP)?.let { outsideTemp = parseTemp(it) }
                i.getStringExtra(X_CONSUMPTION)?.let { consumption = it }
                if (i.hasExtra(X_HANDBRAKE)) handbrake = i.getBooleanExtra(X_HANDBRAKE, false)
                if (i.hasExtra(X_BELT)) seatbelt = i.getBooleanExtra(X_BELT, false)
                if (i.hasExtra(X_LIGHTS)) lights = i.getBooleanExtra(X_LIGHTS, false)
            }
            ACTION_GEAR -> {
                val raw = i.getIntExtra(X_GEAR, -1)
                Log.i(TAG, "bieg: $raw")
                gear = gearOf(raw)
            }
            ACTION_BT -> {
                val raw = i.getIntExtra(X_BT, -1)
                Log.i(TAG, "BT: $raw")
                btStatus = raw
            }
            ACTION_SOURCE -> bg.post { readSource() }
        }
    }

    /** Wątek „car-data": wywołania usługi to IPC, nie chcemy ich na wątku UI. */
    private fun readInitial() {
        val g = callInt(TX_GET_GEAR_TYPE)
        val bt = callInt(TX_GET_BT_STATUS)
        Log.i(TAG, "start: getGearType=$g GetBTStatus=$bt")
        main.post {
            if (g != null) gear = gearOf(g)
            if (bt != null) btStatus = bt
        }
        readSource()
    }

    private fun readSource() {
        val mode = callInt(TX_GET_VALID_MODE)
        val title = callString(TX_GET_VALID_MODE_TITLE)
        val artist = callString(TX_GET_VALID_MODE_ARTIST)
        val cur = callInt(TX_GET_VALID_CUR_TIME); val tot = callInt(TX_GET_VALID_TOT_TIME); val play = callInt(TX_GET_VALID_PLAY_STATUS)
        val at = android.os.SystemClock.elapsedRealtime()
        Log.i(TAG, "zrodlo: mode=$mode tytul=$title wykonawca=$artist czas=$cur/$tot stan=$play")
        main.post { sourceMode = mode; sourceTitle = title; sourceArtist = artist; sourceCur = cur; sourceTot = tot; sourcePlay = play; sourceReadAt = at }
    }

    private fun <T> call(code: Int, read: (Parcel) -> T): T? {
        val b = service ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(EC_DESCRIPTOR)
            b.transact(code, data, reply, 0)
            reply.readException()
            read(reply)
        } catch (e: Exception) {
            Log.w(TAG, "transakcja $code: $e")
            null
        } finally {
            data.recycle(); reply.recycle()
        }
    }

    /**
     * Klawisz tunera KSW (`sendRadioKey`, transakcja 2: EventCenter wysyła do MCU ramkę `02 k`) – RadioScreen.kt.
     * Na wątku w tle; bez usługi EventCenter (emulator) tylko log.
     */
    fun radioKey(k: Int) = bg.post {
        val b = service ?: run { Log.i(TAG, "radio: klawisz $k – brak usługi EventCenter"); return@post }
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(EC_DESCRIPTOR); data.writeInt(k)
            b.transact(TX_SEND_RADIO_KEY, data, reply, 0); reply.readException()
            Log.i(TAG, "radio: klawisz $k")
        } catch (e: Exception) { Log.w(TAG, "radio: klawisz $k – $e") } finally { data.recycle(); reply.recycle() }
    }

    /**
     * Aktywne źródło dźwięku radia KSW (`IEventService.sendMode(int, boolean)`, transakcja 1). 20.11.2026 w aucie:
     * muzyka z telefonu przez BT od razu wracała na pauzę, bo źródłem radia była aplikacja (YT Music → `SRC_THIRD_APP`);
     * po otwarciu aplikacji Bluetooth KSW EventCenter ustawił `eSrcMode: 6` (SRC_BT) i Play z telefonu zagrał
     * (blink: `a2dp_player_play`, `ON_BLINK_MUSIC_UNMUTE`). Źródła: `EventUtils.eSrcMode` – SRC_BT 6, SRC_BTMUSIC 7.
     */
    fun sendMode(mode: Int, on: Boolean = true) = bg.post {
        val b = service ?: run { Log.i(TAG, "źródło: $mode – brak usługi EventCenter"); return@post }
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(EC_DESCRIPTOR); data.writeInt(mode); data.writeInt(if (on) 1 else 0)
            b.transact(TX_SEND_MODE, data, reply, 0); reply.readException()
            Log.i(TAG, "źródło radia: $mode")
        } catch (e: Exception) { Log.w(TAG, "źródło: $mode – $e") } finally { data.recycle(); reply.recycle() }
    }

    private fun callInt(code: Int) = call(code) { it.readInt() }
    private fun callString(code: Int) = call(code) { it.readString() }

    companion object {
        const val TAG = "E60Data"
        const val EC_PACKAGE = "com.szchoiceway.eventcenter"
        const val SERVICE_ACTION = "com.szchoiceway.eventcenter.EventService"
        const val EC_DESCRIPTOR = "com.szchoiceway.eventcenter.IEventService"

        // Kody transakcji IEventService (z dexdump, docs/04).
        const val TX_SEND_MODE = 1
        const val TX_SEND_RADIO_KEY = 2
        const val SRC_BT = 6
        const val SRC_BTMUSIC = 7
        const val TX_GET_VALID_MODE = 46
        const val TX_GET_VALID_MODE_TITLE = 83
        const val TX_GET_VALID_MODE_ARTIST = 85
        const val TX_GET_VALID_CUR_TIME = 88
        const val TX_GET_VALID_TOT_TIME = 89
        const val TX_GET_VALID_PLAY_STATUS = 94
        const val TX_GET_BT_STATUS = 108
        const val TX_GET_GEAR_TYPE = 154

        const val ACTION_CAR = "com.szchoiceway.eventcenter.EventUtils.ZXW_SENDBROADCAST8902MOD"
        const val X_SPEED = "${ACTION_CAR}_ShunShiSuDu"
        const val X_SPEED_UNIT = "${ACTION_CAR}_SpeedUnit"
        const val X_RPM = "${ACTION_CAR}_fadongjizhuansu"
        const val X_FUEL = "${ACTION_CAR}_youLiang"
        const val X_RANGE = "${ACTION_CAR}_xushilicheng"
        const val X_TEMP = "${ACTION_CAR}_huanjinwendu"
        const val X_CONSUMPTION = "${ACTION_CAR}_youhao"
        const val X_HANDBRAKE = "${ACTION_CAR}_shousha"
        const val X_BELT = "${ACTION_CAR}_anquandai"
        const val X_LIGHTS = "${ACTION_CAR}_dadeng"

        const val ACTION_GEAR = "ZXW_ACTION_GEAR_TYPE_CHANGE"
        const val X_GEAR = "ZXW_ACTION_GEAR_TYPE_CHANGE_EXTRA"
        const val ACTION_BT = "com.szchoiceway.btsuite.HBCP_EVT_HSHF_STATUS"
        const val X_BT = "com.szchoiceway.btsuite.DATA_INT"
        const val ACTION_SOURCE = "com.szchoiceway.eventcenter.EventUtils.VALID_MODE_INFOR_CHANGE"

        fun gearOf(raw: Int): Gear? = when (raw) {
            0 -> Gear.P; 1 -> Gear.N; 2 -> Gear.D; 3 -> Gear.R; else -> null
        }

        /** „123km", „77mile", „40" -> liczba z początku napisu. */
        fun leadingInt(s: String): Int? = Regex("^-?\\d+").find(s.trim())?.value?.toIntOrNull()

        /**
         * „12.5℃" albo „54.5℉". EventCenter formatuje przez DecimalFormat z językiem
         * systemu, więc przy polskim może przyjść przecinek. Wynik zawsze w °C.
         */
        fun parseTemp(s: String): Float? {
            val v = Regex("^-?\\d+(?:[.,]\\d+)?").find(s.trim())?.value?.replace(',', '.')?.toFloatOrNull()
                ?: return null
            return if (s.contains('℉')) (v - 32f) / 1.8f else v
        }
    }
}

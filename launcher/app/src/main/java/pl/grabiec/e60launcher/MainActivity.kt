package pl.grabiec.e60launcher

import androidx.lifecycle.lifecycleScope
import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import pl.grabiec.e60launcher.mapdisplay.EmbeddedMap
import pl.grabiec.e60launcher.mapdisplay.MapDisplay

/** Tło kafla mapy, zanim pojawi się obraz (ciemne jak nocna mapa). */

/** Wpis systemowej usługi pokrętła Android Automotive – włącza natywną obsługę pokrętła w Google Maps dla aut. */
const val ROTARY_SERVICE = "com.android.car.rotary/com.android.car.rotary.RotaryService"
/** K-CAN „żyje”, gdy ostatnia ramka nie starsza niż tyle (auto nadaje ~150 ramek/s). */
const val CAN_ALIVE_MS = 3_000L
/** Lewa krawędź kamery cofania (jednostki 1920): krawędź panelu S 416 × 1,5. */
const val CAM_X = 624f

class MainActivity : ComponentActivity() {
    private lateinit var media: MediaRepo
    private lateinit var car: CarData
    private lateinit var cc: CheckControl
    private lateinit var computer: Computer
    private var mapDebug: android.content.BroadcastReceiver? = null
    private lateinit var kcan: KCanLink
    private lateinit var diag: KCanDiag
    private lateinit var ihka: IhkaPoller
    private lateinit var engine: EnginePoller
    @Volatile private var engineHold = false
    @Volatile private var webastoHold = false
    private lateinit var webasto: WebastoDiag
    @Volatile private var lastGear: String? = null
    /** Błędy sterowników (Dtc.kt): skan, odczyt, zapamiętana lista. */
    private lateinit var dtc: DtcScanner
    /** Ostatni stan z 0x338 dla każdego CC-ID (02 aktywny, 04 przywołany, 01 zgaszony). */
    private val ccState = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    /** Lista aktywnych CC z 0x336 (strona → CC-ID) i ich suma. */
    private val ccPages = HashMap<Int, List<Int>>()
    private val ccListed: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private var diagDebug: android.content.BroadcastReceiver? = null
    private val knob = KnobDecoder()
    private val knobHandler = android.os.Handler(android.os.Looper.getMainLooper())
    /** Gałka → sterowanie UI (Knob.kt): krótkie / długie naciśnięcia. */
    private val knobInput = KnobInput({ r, ms -> knobHandler.postDelayed(r, ms) }, { r -> knobHandler.removeCallbacks(r) }) { e -> Knob.handle(e) }
    private val canLast = HashMap<Int, ByteArray>()
    @Volatile private var body = BodyState()
    private val state = AppState()
    /** Debug: szerokość panelu na sztywno (adb, akcja PANEL), null = wg ekranu (panelWidth). */
    private var panelOverride by mutableStateOf<Int?>(null)
    private var panelDebug: android.content.BroadcastReceiver? = null
    private var browseDebug: android.content.BroadcastReceiver? = null
    private var knobDebug: android.content.BroadcastReceiver? = null
    private var updateDebug: android.content.BroadcastReceiver? = null
    private var noteDebug: android.content.BroadcastReceiver? = null
    private var locationGranted by mutableStateOf(false)
    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        locationGranted = r.values.any { it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        media = MediaRepo(applicationContext)
        startMusicResume()
        // Aktualizacje same (autor, 20.11.2026): sprawdzenie minutę po starcie i co 6 h; gdy jest nowa wersja – powiadomienie
        // (Updater) i instalacja sama na postoju w Wi-Fi (06.12.2026) albo kliknięciem w Ustawienia › Aplikacje radia › Aktualizacja launchera
        knobHandler.postDelayed(object : Runnable {
            override fun run() {
                // Autor 06.12.2026: instalacja też sama – na postoju, w Wi-Fi bez limitu (Updater.autoInstall)
                if (Updater.state is Updater.State.Available) Updater.autoInstall(this@MainActivity, lifecycleScope, car.speed)
                else Updater.check(this@MainActivity, lifecycleScope)
                val st = Updater.state
                knobHandler.postDelayed(this, if (st is Updater.State.Available || st is Updater.State.Checking) 60_000L else 6 * 3600_000L)
            }
        }, 60_000L)
        knobHandler.post(noteRules)
        knobHandler.post(btSource)
        car = CarData(applicationContext)
        BtControl.bind(this)   // przyciski muzyki z telefonu (usługa BT KSW)
        // Usługa gałki w aplikacjach (AppA11y): Android wyłącza ją przy każdej aktualizacji launchera (20.11.2026) –
        // po starcie włączamy ją z powrotem przez adb radia (root), dopisując do już włączonych usług. Do tego wpis
        // systemowej usługi pokrętła AAOS (ROTARY_SERVICE, w radiu jej nie ma): Google Maps dla aut włączają natywną obsługę
        // pokrętła (fokus, podświetlenie, przewijanie list po pozycji) tylko, gdy ten wpis jest na liście (z kodu Map:
        // `hasRotaryController` = enabled_accessibility_services zawiera com.android.car.rotary/…RotaryService).
        Thread {
            Thread.sleep(8000)
            val me = "$packageName/${AppA11y::class.java.name}"
            val cur = android.provider.Settings.Secure.getString(contentResolver, "enabled_accessibility_services").orEmpty()
            val items = cur.split(':').filter { it.isNotBlank() }
            val hasMe = items.any { it.equals(me, true) || it.equals("$packageName/.AppA11y", true) }
            val hasRotary = items.any { it.equals(ROTARY_SERVICE, true) }
            if (!hasMe || !hasRotary) {
                val list = (items + listOfNotNull(me.takeIf { !hasMe }, ROTARY_SERVICE.takeIf { !hasRotary })).joinToString(":")
                MapDisplay.rootShell(this, "settings put secure enabled_accessibility_services '$list' && settings put secure accessibility_enabled 1", "usługa gałki")
            }
        }.start()
        computer = Computer.create(this)
        car.onSpeed = { kmh -> lastCarSpeedAt = android.os.SystemClock.uptimeMillis(); computer.onSpeed(kmh) }
        startGpsSpeed()
        // Dane auta słuchamy przez cały czas życia launchera, także w tle (np. Android Auto
        // na wierzchu): komputer pokładowy liczy podróż, a limit prędkości ma ostrzegać w jeździe.
        car.start()
        Weather.start(this, lifecycleScope)
        Phone.start(this)
        Phone.onOpenPhone = { state.openApp = null; state.screen = Screen.PHONE }
        // BMW Link (docs/14): trasa z Map w telefonie rusza w kaflu sama, muzyka z telefonu – opis i okładka
        E60Link.navEnabled = { state.settings.get(K_LINK_NAV, 0) == 0 }
        E60Link.musicEnabled = { state.settings.get(K_LINK_MUSIC, 0) == 0 }
        E60Link.onRoute = { dest, _ ->
            (canOwner ?: this).navigateTo(dest)
            Notifier.post(Note("link:nav", NZone.CONFIRM, NLevel.INFO, "Trasa z telefonu: $dest", showMs = Notifier.CONFIRM_MS))
        }
        // koniec trasy w telefonie: Mapy w kaflu od nowa (helper uruchamia je sam po pustym ekranie) – tylko gdy trasa była z telefonu
        // Koniec trasy z telefonu: Mapy nie mają polecenia „zakończ nawigację” – zamknięcie i od razu start od nowa w kaflu
        // (06.12.2026, autor: „zamknięcie nawigacji z tel wywala apkę w radiu” – kafel zostawał pusty po force-stop).
        E60Link.onRouteEnded = { Thread {
            MapDisplay.rootShell(applicationContext, "am force-stop ${MapDisplay.MAPS}", "koniec trasy z telefonu")
            Thread.sleep(700)
            try { MapDisplay.start(MapDisplay.MAPS) } catch (e: Exception) { Log.w("E60Link", "Mapy po końcu trasy: $e") }
        }.start() }
        // podwójny głos (telefon przez BT + Mapy w radiu): przy trasie z telefonu Mapy w radiu bez dźwięku (appops PLAY_AUDIO),
        // po końcu trasy / utracie telefonu z powrotem. Na starcie zawsze „allow” – zostałoby wyciszone po awarii launchera.
        fun mapsAudio(on: Boolean) = Thread { MapDisplay.rootShell(applicationContext,
            "appops set ${MapDisplay.MAPS} PLAY_AUDIO ${if (on) "allow" else "ignore"}", if (on) "głos Map w radiu" else "Mapy w radiu cicho – mówi telefon") }.start()
        E60Link.onPhoneVoice = { phone -> mapsAudio(!phone) }
        mapsAudio(true)
        // sieć Wi-Fi radia dla BMW Link (RadioNet); proxy z poprzedniego życia launchera – wyłączone na starcie
        RadioNet.enabled = { state.settings.get(K_LINK_AP, 0) == 0 }
        RadioNet.start(this)
        // Wi-Fi Direct dla BMW Link (RadioP2p): telefon dołącza sam, radio zostaje w swoim Wi-Fi; z bezpiecznikiem
        RadioP2p.enabled = { state.settings.get(K_LINK_P2P, 0) == 0 }
        RadioP2p.start(this)
        Thread { RadioNet.phoneGone() }.start()
        E60Link.start(this)
        AppOpen.open = { pkg -> runOnUiThread { openPackage(pkg) } }
        ReverseCam.start(this)   // kamera cofania w kaflu mapy (ReverseCam.kt)
        // uprawnienie do kamery bez okna: na radiu przez adb radia (root), na emulatorze – pm grant ręcznie
        if (!ReverseCam.hasPermission(this)) MapDisplay.rootShell(this, "pm grant $packageName android.permission.CAMERA", "uprawnienie kamery")   // telefon przez aplikację Bluetooth KSW (Phone.kt, docs/13)   // pogoda z Open-Meteo co 20 min (Weather.kt)
        cc = CheckControl(applicationContext).also { it.start() }
        AppCatalog.start(this, lifecycleScope)
        // K-CAN (CANable w USB radia): stan klimy z auta, tylko odczyt. Bez adaptera nic się nie dzieje.
        // Jedno połączenie na proces (24.11.2026): Android tworzy nową MainActivity, zanim zniszczy starą (zmiana trybu
        // nocnego, ponowne uruchomienie launchera), a KCanLink na aktywność sprawiał, że stara przy zamykaniu
        // resetowała adapter spod nowej – K-CAN martwy do restartu radia (radio 21.11.2026 14:08). Ramki idą do
        // bieżącej aktywności (canOwner).
        canOwner = this
        kcan = sharedKcan ?: KCanLink(applicationContext) { id, data -> canOwner?.onCan(id, data) }.also {
            sharedKcan = it
            // Zawieszony CANable (głuchy mimo ponownych otwarć): wyłączenie i włączenie tylko jego portu USB przez roota –
            // jak wyjęcie wtyczki; adapter szukany po nazwie (na radiu port 1-1.1, obok FT232R na 1-1.2, którego nie ruszamy).
            val app = applicationContext
            it.onUsbReset = {
                Thread {
                    // Radio 24.11.2026: `authorized` 0 → 1 nie odcina zasilania – firmware zostawał zawieszony, pomagało tylko
                    // przepięcie wtyczki. Najpierw wyłączenie zasilania portu huba (sysfs portN/disable – działa, gdy hub
                    // przełącza zasilanie portów), potem dawny reset jako zapas.
                    MapDisplay.rootShell(app, "for d in /sys/bus/usb/devices/*; do if [ \"\$(cat \$d/product 2>/dev/null)\" = 'candleLight USB to CAN adapter' ]; then " +
                        "p=\${d##*/}; hub=\${p%.*}; port=\${p##*.}; pf=/sys/bus/usb/devices/\$hub/\$hub:1.0/\$hub-port\$port/disable; " +
                        "if [ -w \$pf ]; then echo 1 > \$pf; sleep 3; echo 0 > \$pf; echo port \$pf wyl/wl; " +
                        "else echo 0 > \$d/authorized; sleep 2; echo 1 > \$d/authorized; echo reset \$d; fi; fi; done", "reset USB CANable")
                }.start()
            }
            it.start()
        }
        state.control = KCanControl(kcan, state.climate)
        diag = KCanDiag(kcan::send)
        diagDebug = diag.registerDebug(this)
        // Nastawy temperatur i dmuchawa z panelu klimy – stały odczyt co 0,5 s, gdy launcher widoczny (onStart / onStop)
        ihka = IhkaPoller(diag) { lid, d -> runOnUiThread { KCanDecode.ihka(lid, d, state.climate) } }
        dtc = DtcScanner(
            req = { a, p, t -> diag.request(a, p, t) }, store = DtcPrefs(this),
            // na czas skanu adapter zostaje w trybie normalnym (bez przełączania co zapytanie); potem jak przed skanem
            hold = { on -> kcan.holdNormal = on || engineHold || webastoHold || (ihka.enabled && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) },
            post = { r -> runOnUiThread(r) },
        )
        // Silnik i skrzynia na ekranie Sport (Ustawienia › Jazda, docs/15) – co 2 s, gdy Sport otwarty
        engine = EnginePoller(
            req = { a, p, t -> diag.request(a, p, t, quiet = true) },
            hold = { on -> engineHold = on; kcan.holdNormal = on || webastoHold || (ihka.enabled && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) },
            post = { r -> runOnUiThread(r) },
        )
        // Komfort › Webasto › Diagnostyka (WebastoDiag.kt) – odczyt na wejście, odblokowanie / test za potwierdzeniem
        webasto = WebastoDiag(
            req = { a, p, t -> diag.request(a, p, t, quiet = true) },
            hold = { on -> webastoHold = on; kcan.holdNormal = on || engineHold || (ihka.enabled && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) },
            post = { r -> runOnUiThread(r) },
        )
        // RPA w Ustawieniach › Opony (Rpa.kt) – odczyt przy wejściu, zerowanie z potwierdzeniem
        Rpa.req = { a, p, t -> diag.request(a, p, t, quiet = true) }
        Rpa.hold = { on -> webastoHold = on; kcan.holdNormal = on || engineHold || (ihka.enabled && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) }
        Rpa.post = { r -> runOnUiThread(r) }
        Rpa.parked = { (car.speed ?: 0) == 0 }
        state.settings.onEngineRead = { on -> engine.enabled = on }
        engine.enabled = state.settings.engineRead
        // Przełącznik w Ustawieniach › Klimatyzacja (z adb: IHKA_POLL zapisuje to samo ustawienie)
        state.settings.onClimateRead = ::setClimateRead
        // Ustawienia auta (CKM): zapis do auta dopiero po teście (Ckm.txEnabled); inaczej wartość wraca do stanu z auta
        state.settings.onCkm = { key ->
            val s = state.settings
            if (Ckm.txEnabled) kcan.send(listOf(if (key in Ckm.LIGHT_KEYS) Ckm.lightsFrame(s) else Ckm.locksFrame(s)))
            else {
                Log.i("E60Ckm", "zmiana $key w launcherze – zapis do auta wyłączony (test w aucie, docs/09)")
                Ckm.fromCar[key]?.let { v -> knobHandler.postDelayed({ s.setFromCar(key, v) }, 600) }
            }
        }
        diag.onDtcScan = { full -> runOnUiThread { dtc.start(full) } }
        diag.onPollToggle = { on -> runOnUiThread { state.settings.set(CarSettings.K_CLIMATE_READ, if (on) 1 else 0) } }
        loadTimers()
        // Ustawienia z pamięci trwałej; motyw ustawiany przy każdym starcie (tryb nocny systemu nie przetrwa
        // restartu Androida, a helper dostaje go znowu przy każdym połączeniu – MapDisplay.night).
        state.settings.onTheme = ::applyTheme
        state.settings.attach(PrefsStore(this, "ustawienia"))
        MapDisplay.pickDpi(this)
        MapDisplay.onLost = ::bringToFront
        MapDisplay.onTop = ::onMapDisplayTop
        MapDisplay.onTopMain = ::onMainDisplayTop
        MapDisplay.init(this)   // helper już kiedyś działał → czekamy na niego, bez migania MapLibre / okna
        mapDebug = MapWindow.registerDebug(this) { on ->   // prototyp: Google Maps w oknie (MapWindow.kt)
            val fl = android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            if (on) window.addFlags(fl) else window.clearFlags(fl)
            Log.i("E60Map", "okno launchera bez fokusu: $on")
        }
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            // adb shell am broadcast -a pl.grabiec.e60launcher.PANEL --ei w 800   (0 = wg ekranu)
            //   --ez live false: animacja mapy przez skalowanie zamiast zmiany rozmiaru w każdej klatce
            panelDebug = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: Intent) {
                    panelOverride = i.getIntExtra("w", 0).takeIf { it in 1..1280 }
                    if (i.hasExtra("live")) MapDisplay.liveResize = i.getBooleanExtra("live", true)
                    if (i.hasExtra("src")) { car.sendMode(i.getIntExtra("src", CarData.SRC_BTMUSIC)); return }   // --ei src 7
                    // --ei hfp 5 --es num "+48501222333" – telefon bez BTSuite (stan HFP: 3 połączony, 4 wychodzące, 5 przychodzące, 6 rozmowa)
                    if (i.hasExtra("hfp")) { Phone.simulate(i.getIntExtra("hfp", 3), i.getStringExtra("num"), i.getStringExtra("name")); return }
                    // --ei steer -300 – kąt kierownicy bez auta (linie toru kamery)
                    if (i.hasExtra("steer")) { computer.steeringDeg = i.getIntExtra("steer", 0).toDouble(); return }
                    // --es cal "f=0.42,sign=-1,…" | reset | show – kalibracja linii toru (zapis na stałe, GuideCal w ReverseCam.kt)
                    if (i.hasExtra("cal")) { GuideCal.apply(i.getStringExtra("cal").orEmpty()); return }
                    // --es cam on|off|rev|norev – kamera bez auta (podgląd / udawany wsteczny)
                    if (i.hasExtra("cam")) { when (i.getStringExtra("cam")) { "on" -> ReverseCam.onDemand = true; "sim" -> { ReverseCam.simulate = true; ReverseCam.onDemand = true }; "rev" -> ReverseCam.setReverse(true, "debug"); "norev" -> ReverseCam.setReverse(false, "debug"); else -> ReverseCam.closePreview() }; return }
                    // --es park hello|bye|off – ekran postoju bez auta
                    if (i.hasExtra("park")) { when (i.getStringExtra("park")) { "hello" -> showPark(Park.HELLO); "bye" -> showPark(Park.BYE); else -> if (state.sub == Sub.PARK) state.sub = null }; return }
                    if (i.hasExtra("dpi")) { MapDisplay.setDpi(i.getFloatExtra("dpi", 1f)); Log.i("E60MapDisplay", "gęstość ×${MapDisplay.dpiScale}"); return }
                    Log.i("E60MapDisplay", "panel na sztywno: $panelOverride")
                }
            }
            androidx.core.content.ContextCompat.registerReceiver(this, panelDebug,
                android.content.IntentFilter("pl.grabiec.e60launcher.PANEL"), androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            browseDebug = BrowseProbe.register(this)   // docs/09 punkt 26: czy YT Music wpuści obcą aplikację
            // Gałka bez auta (emulator): adb shell am broadcast -a pl.grabiec.e60launcher.KNOB --es e "right up rot:2 click"
            //   zdarzenia: rot:N, click, long, menu, menulong, up, down, left, right, dump; po każdym log E60Knob ze stanem
            knobDebug = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: Intent) {
                    val seq = (i.getStringExtra("e") ?: "dump").split(' ', ',').filter { it.isNotBlank() }
                    seq.forEachIndexed { n, tok ->
                        knobHandler.postDelayed({
                            val e: KnobInput.Event? = when {
                                tok.startsWith("rot") -> KnobInput.Event.Rotate(tok.substringAfter(':', "1").toIntOrNull() ?: 1)
                                tok == "click" -> KnobInput.Event.Click
                                tok == "long" -> KnobInput.Event.LongClick
                                tok == "menu" -> KnobInput.Event.Menu
                                tok == "menulong" -> KnobInput.Event.MenuLong
                                tok == "up" -> KnobInput.Event.Push(KnobDecoder.Tilt.UP)
                                tok == "down" -> KnobInput.Event.Push(KnobDecoder.Tilt.DOWN)
                                tok == "left" -> KnobInput.Event.Push(KnobDecoder.Tilt.LEFT)
                                tok == "right" -> KnobInput.Event.Push(KnobDecoder.Tilt.RIGHT)
                                else -> null
                            }
                            if (e != null) Knob.handle(e)
                            knobHandler.postDelayed({ Log.i("E60Knob", "[$tok] ${Knob.dump()}") }, 150)
                        }, n * 400L)
                    }
                }
            }
            // adb shell am broadcast -a pl.grabiec.e60launcher.NOTE --es z car|critical|confirm|event --es t "Tytuł" --es d "Opis" --ez red true
            noteDebug = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: Intent) {
                    val z = when (i.getStringExtra("z")) { "critical" -> NZone.CRITICAL; "confirm" -> NZone.CONFIRM; "event" -> NZone.EVENT; else -> NZone.CAR }
                    val red = i.getBooleanExtra("red", false)
                    Notifier.post(Note("test:${i.getStringExtra("k") ?: z.name}", z, if (red) NLevel.RED else if (z == NZone.CAR) NLevel.YELLOW else NLevel.INFO,
                        i.getStringExtra("t") ?: "Test", i.getStringExtra("d"),
                        showMs = when (z) { NZone.CONFIRM -> Notifier.CONFIRM_MS; NZone.EVENT -> Notifier.EVENT_MS; NZone.CAR -> if (red) null else Notifier.CAR_YELLOW_MS; else -> null },
                        keep = z == NZone.CAR || z == NZone.CRITICAL))
                }
            }
            androidx.core.content.ContextCompat.registerReceiver(this, noteDebug,
                android.content.IntentFilter("pl.grabiec.e60launcher.NOTE"), androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            // adb shell am broadcast -a pl.grabiec.e60launcher.UPDATE_TEST   (instaluje files/update.apk przez pomocnika)
            updateDebug = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: Intent) {
                    if (i.getBooleanExtra("check", false)) Updater.check(this@MainActivity, lifecycleScope)   // --ez check true
                    else Updater.installLocal(this@MainActivity)
                }
            }
            androidx.core.content.ContextCompat.registerReceiver(this, updateDebug,
                android.content.IntentFilter("pl.grabiec.e60launcher.UPDATE_TEST"), androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            androidx.core.content.ContextCompat.registerReceiver(this, knobDebug,
                android.content.IntentFilter("pl.grabiec.e60launcher.KNOB"), androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        }
        // Filament (auto na ekranie Auto) laduje sie na wlasnym watku juz teraz,
        // zeby wejscie na ekran nie czekalo na model i filtrowanie oswietlenia.
        CarEngine.warmUp(this)
        locationGranted = hasLocation(this)
        if (!locationGranted) askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        setContent {
            val s = remember { state }
            // Wstecz: z podstrony do ekranu-rodzica, z ekranu na Start
            val camWanted = ReverseCam.showing(s.settings)
            // kafel zostaje, dopóki kamera AIS się nie zamknie (AisCamera – nigdy nie piszemy do zwolnionego obrazu)
            val camOn = camWanted || AisCamera.visible
            val panelPx = panelOverride ?: panelWidth(s.screen, s.sub, s.openApp, s.musicFocus, s.mapFocus)
                // kamera cofania nad prawą częścią ekranu (od 416, CAM_X): Start / Komfort / Auto w rozmiarze S,
                // podstrony pełnoekranowe zwężone do M (prawą część zakrywa kamera)
                .let {
                    when {
                        !camWanted || s.openApp != null -> it
                        s.sub == null && s.screen in setOf(Screen.START, Screen.AUTO, Screen.KOMFORT) -> 416
                        it >= 1280 -> 760
                        else -> it
                    }
                }
            // Zamknięcie aplikacji z pełnego ekranu: Mapy z powrotem na wierzch wirtualnego ekranu.
            var hadApp by remember { mutableStateOf(false) }
            androidx.compose.runtime.LaunchedEffect(s.openApp) {
                if (s.openApp != null) hadApp = true else if (hadApp) { hadApp = false; MapDisplay.front(MapDisplay.MAPS) }
            }
            // Powiadomienia (docs/12): Check Control → Z1 (żółte 8 s, potem kropka), „zatrzymaj silnik” → Z0
            androidx.compose.runtime.LaunchedEffect(Unit) {
                androidx.compose.runtime.snapshotFlow { cc.active.toList() }.collect { list ->
                    val keys = list.map { "cc:${it.id}" }.toSet()
                    Notifier.clearPrefix("cc:", keep = keys)
                    list.forEach { m ->
                        val red = m.priority == CcPriority.RED
                        Notifier.post(Note("cc:${m.id}", if (m.id in CC_STOP) NZone.CRITICAL else NZone.CAR,
                            if (red) NLevel.RED else NLevel.YELLOW, m.title, m.detail,
                            showMs = if (red) null else Notifier.CAR_YELLOW_MS, keep = true,
                            onClick = { s.screen = Screen.AUTO }))
                    }
                }
            }
            // Z2: zmiana klimy (z panelu albo z launchera) – co się zmieniło, 2 s
            androidx.compose.runtime.LaunchedEffect(Unit) {
                var prev: List<Any?>? = null
                androidx.compose.runtime.snapshotFlow {
                    val c = s.climate
                    listOf(c.tempDriver, c.tempPass, if (c.fanPct >= 0) Climate.fanStep(c.fanPct) else c.fan, c.autoFull, c.ac, c.on)
                }.collect { cur ->
                    val p = prev; prev = cur
                    if (p == null || !s.climate.live) return@collect
                    val parts = buildList {
                        if (cur[0] != p[0]) add("Kierowca ${s.climate.tempText(s.climate.tempDriver)}")
                        if (cur[1] != p[1]) add("Pasażer ${s.climate.tempText(s.climate.tempPass)}")
                        if (cur[2] != p[2]) add("Dmuchawa ${cur[2]}")
                        if (cur[3] != p[3]) add(if (cur[3] == true) "AUTO" else "MANUAL")
                        if (cur[4] != p[4]) add(if (cur[4] == true) "A/C wł." else "A/C wył.")
                        if (cur[5] != p[5]) add(if (cur[5] == true) "Klima wł." else "Klima wył.")
                    }
                    if (parts.isNotEmpty()) Notifier.post(Note("klima", NZone.CONFIRM, NLevel.INFO, parts.first(),
                        parts.drop(1).joinToString(" · ").ifBlank { null }, showMs = Notifier.CONFIRM_MS))
                }
            }
            // Połączenie przychodzące / wychodzące – ekran Telefon (rozmowa w karcie, mapa zostaje)
            androidx.compose.runtime.LaunchedEffect(Phone.hfp, Phone.inCall) {
                if (Phone.inCall && (Phone.hfp == Phone.INCOMING || Phone.hfp == Phone.OUTGOING) && s.screen != Screen.PHONE) {
                    s.openApp = null; s.screen = Screen.PHONE
                }
            }
            // Kamera cofania: bieg R z EventCenter (obok komunikatów MCU o cofaniu – ReverseCam.start)
            androidx.compose.runtime.LaunchedEffect(car.gear) { car.gear?.let { ReverseCam.setReverse(it == Gear.R, "bieg") } }
            // Kamera AIS (radio KSW) otwierana / zamykana za biegiem R i podglądem na żądanie
            androidx.compose.runtime.LaunchedEffect(camWanted) { AisCamera.attach(this@MainActivity); AisCamera.want(camWanted) }
            // Przejęcie fabrycznych ekranów KSW (LauncherTakeover): kamera, gdy włączona w Ustawieniach › Kamera i kamera
            // AIS działa; po awarii kamery (BROKEN) oddajemy ją EventCenter do restartu launchera
            val camTakeover = remember { LauncherTakeover.aisCamera(this@MainActivity) } &&
                s.settings.get(ReverseCam.K_ON_REVERSE, 0) == 0 && AisCamera.state != AisCamera.State.BROKEN
            androidx.compose.runtime.LaunchedEffect(camTakeover) {
                ReverseCam.takeover = camTakeover
                LauncherTakeover.apply(this@MainActivity, cam = camTakeover)
            }
            // Automatyczny motyw idzie za światłami auta.
            androidx.compose.runtime.LaunchedEffect(car.lights) { applyTheme(s.settings.theme) }
            androidx.compose.runtime.LaunchedEffect(panelPx) { applyPanel(panelPx) }
            // Lewa krawędź mapy jedzie za szerokością panelu (jednostki projektu = px FigCrafta × 1,5).
            val mapX by androidx.compose.animation.core.animateFloatAsState(
                panelPx.coerceAtMost(1280) * 1.5f,
                tween(380, easing = androidx.compose.animation.core.FastOutSlowInEasing), label = "mapX")
            val embedded = MapDisplay.connected.value
            val waiting = MapDisplay.waiting.value
            // Helper nie przyszedł: dopiero wtedy zapasowe okno Google Maps (freeform).
            androidx.compose.runtime.LaunchedEffect(waiting) { if (!waiting && !embedded) openMapsWindow() }
            // Mapy jako widok launchera: launcher znowu przyjmuje fokus (gałka, klawisze), okna freeform nie ma.
            // Fokus okna launchera (19.11.2026 na radiu):
            //  - zwykły układ (Mapy w kaflu): launcher MA fokus – inaczej fokus dostaje aplikacja na wirtualnym ekranie
            //    i EventCenter wysyła do niej gałkę jako klawisze (gałka sterowała naraz dockiem i aplikacją obok),
            //  - aplikacja na pełnym ekranie (openApp): launcher BEZ fokusu – inaczej każde dotknięcie zamykało jej klawiaturę.
            androidx.compose.runtime.LaunchedEffect(embedded, s.openApp) {
                val fl = android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                if (embedded && s.openApp != null) window.addFlags(fl) else if (embedded) window.clearFlags(fl)
            }
            // po restarcie launchera stan „aplikacja na pełnym ekranie” ginie – na ekranie Map mają być znowu Mapy
            // (19.11.2026: po wgraniu nowej wersji na kaflu mapy została przeglądarka)
            androidx.compose.runtime.LaunchedEffect(embedded) { if (embedded && s.openApp == null) MapDisplay.front(MapDisplay.MAPS) }
            // Gałka: MENU = Wstecz (te same BackHandlery), przytrzymanie MENU = Home
            Knob.onBack = { onBackPressedDispatcher.onBackPressed() }
            // Fokus systemu wraca do launchera tylko, gdy go nie ma (po dotknięciu mapy). Wcześniej przy każdym ruchu
            // gałki – fokus skakał między ekranami, a z nim klawiatura ekranowa (podejrzenie ANR klawiatury, 20.11.2026).
            // w trybie natywnym Map fokus ma zostać na ekranie Map (inaczej klawisze do Map bez fokusu = „Mapy nie odpowiadają”)
            Knob.onUse = { if (MapDisplay.connected.value && s.openApp == null && !hasWindowFocus()) MapDisplay.focusMain() }
            // Obca aplikacja na pełnym ekranie: gałka steruje nią jak klawiaturą (obrót = Tab, wychylenia = strzałki,
            // klik = Enter, MENU = Wstecz w aplikacji); przytrzymanie MENU dalej wraca do Home.
            // 19.11.2026: EventCenter sam wysyła gałkę jako klawisze do aplikacji z fokusem (obca aplikacja na
            // wirtualnym ekranie), więc nasze klawisze dublowałyby ruch – launcher tylko ignoruje gałkę (APP_KEYS = false).
            Knob.passthrough = { e -> if (s.openApp != null && MapDisplay.connected.value) { if (APP_KEYS) appKey(e); true } else false }
            Knob.onHome = {
                s.openApp = null; s.sub = null; s.musicFocus = false; s.mapFocus = false; s.screen = Screen.START
                if (MapDisplay.connected.value) MapDisplay.front(MapDisplay.MAPS)   // na wypadek obcej aplikacji na ekranie Map
            }
            BackHandler(enabled = ReverseCam.onDemand) { ReverseCam.closePreview() }
            BackHandler(enabled = s.openApp != null || s.sub != null || s.musicFocus || s.mapFocus || s.screen != Screen.START) {
                when {
                    s.openApp != null -> s.openApp = null
                    s.musicFocus -> s.musicFocus = false
                    s.mapFocus -> s.mapFocus = false
                    s.sub != null -> s.sub = null
                    else -> s.screen = Screen.START
                }
            }
            DesignCanvas {
                Box(Modifier.fillMaxSize().background(C.bg)) {
                    // Prawy kafel: mapa. Z helperem (mapdisplay/) – Google Maps na wirtualnym ekranie jako zwykły
                    // widok; bez niego MapLibre, a gdy system pozwala na okna – okno Google Maps (MapWindow.kt).
                    val mapW = (1920f - mapX).coerceAtLeast(0f)
                    // Blok gałki "map": obrót = przybliżanie / oddalanie Map, klik / wejście = fokus na nawigacji (jak dotyk)
                    val mapTouch = {
                        if (s.musicFocus) s.musicFocus = false
                        if ((s.screen == Screen.AUTO || s.screen == Screen.KOMFORT) && s.sub == null) s.mapFocus = true
                    }
                    // Google Maps dla aut (docs/09 8r): klik gałki na mapie = przyciski Map (MapKnob, AppA11y.kt) – obrót
                    // chodzi po przyciskach, klik naciska, MENU / wychylenie wraca do zwykłego bloku (obrót = zoom)
                    val mapEvent: (KnobInput.Event) -> Boolean = { e ->
                        if (MapKnob.native) {
                            // tryb natywny: gałką sterują same Mapy (klawisze EventCenter do Map z fokusem) – launcher nic nie
                            // robi, tylko MENU (albo przytrzymanie MENU) wychodzi i zabiera fokus z powrotem
                            val a = AppA11y.instance; val d = MapDisplay.displayId
                            when (e) {
                                is KnobInput.Event.Rotate -> repeat(kotlin.math.abs(e.steps).coerceAtMost(8)) {
                                    a?.moveFocus(d, if (e.steps > 0) android.view.View.FOCUS_FORWARD else android.view.View.FOCUS_BACKWARD)
                                }
                                is KnobInput.Event.Push -> a?.moveFocus(d, when (e.dir) {
                                    KnobDecoder.Tilt.UP -> android.view.View.FOCUS_UP; KnobDecoder.Tilt.DOWN -> android.view.View.FOCUS_DOWN
                                    KnobDecoder.Tilt.LEFT -> android.view.View.FOCUS_LEFT; KnobDecoder.Tilt.RIGHT -> android.view.View.FOCUS_RIGHT
                                })
                                KnobInput.Event.Click, KnobInput.Event.LongClick -> a?.clickFocused(d)
                                KnobInput.Event.Menu -> MapKnob.exitNative()
                                KnobInput.Event.MenuLong -> MapKnob.exitNative()
                            }
                            true
                        } else if (!MapKnob.active) e == KnobInput.Event.Click && MapKnob.enter().also { if (it) mapTouch() }
                        else when (e) {
                            is KnobInput.Event.Rotate -> { MapKnob.rotate(e.steps); true }
                            KnobInput.Event.Click -> { MapKnob.click(); true }
                            KnobInput.Event.Menu -> { MapKnob.exit(); true }
                            else -> { MapKnob.exit(); false }
                        }
                    }
                    KnobBlock("map", Modifier.at(mapX, 0f).width(mapW.dp).height(TILE_H.dp),
                        onRotate = { n -> mapZoom(n) }, onClick = mapTouch, onEnter = mapTouch, onEvent = mapEvent) { km ->
                    Box(km.clipToBounds().background(C.mapCover)
                        // dotknięcie mapy oddaje fokus nawigacji: powiększona karta muzyki wraca do 416 (dotyk idzie dalej do Map)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                if (s.musicFocus) s.musicFocus = false
                                if ((s.screen == Screen.AUTO || s.screen == Screen.KOMFORT) && s.sub == null) s.mapFocus = true
                            }
                        }) {
                        if (embedded) {
                            if (mapW > 8f) EmbeddedMap(Modifier.fillMaxSize(), cover = C.mapCover)
                            MapKnobHighlight()
                        } else if (!waiting && !camOn) {
                            LiveMap(s, locationGranted)
                            // Pod oknem Google Maps; gdy okno zamknięte – dotknięcie kafla otwiera je znowu.
                            if (MapWindow.available(this@MainActivity)) Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { openMapsWindow(force = true) })
                        }
                    }
                    }
                    // Blok gałki "panel": lewa część ekranu (podstrony i Aplikacje – cały ekran nad dockiem); ramka rysowana na wierzchu
                    val panelW = if (panelPx >= 1280) 1920f else panelPx * 1.5f
                    // wejście gałką w panel = fokus na karcie (Start: muzyka 760, Auto / Komfort: pełna karta)
                    val panelEnter = {
                        if (s.screen == Screen.START && s.sub == null) s.musicFocus = true
                        if (s.screen == Screen.AUTO || s.screen == Screen.KOMFORT) s.mapFocus = false
                    }
                    // mniejsze bloki w panelu (Komfort: kierowca / pasażer / stan) – wejście w nie też daje fokus na karcie
                    Knob.onBlockEnter = { id -> if (id != "map" && id != "dock" && id != "panel" && id != "popup") panelEnter() }
                    KnobBlock("panel", Modifier.at(0, 0).width(panelW.dp).height(TILE_H.dp), onEnter = panelEnter) { km ->
                    Box(km) {
                    Crossfade(if (s.openApp != null) "app" else (s.sub ?: s.screen), animationSpec = tween(180), label = "screen") { sc ->
                        when (sc) {
                            Screen.START -> StartScreen(media, showNav = !embedded, expanded = s.musicFocus && !camWanted, onRadio = { s.open(Sub.RADIO) }) { s.musicFocus = it }
                            Screen.KOMFORT -> KomfortScreen(s, { side ->
                                s.open(if (side == SeatSide.DRIVER) Sub.SEAT_DRIVER else Sub.SEAT_PASS)
                            }, compact = s.mapFocus || camWanted, onExpand = { s.mapFocus = false }, outside = car.outsideTemp)
                            Screen.AUTO -> AutoScreen(
                                cc.active, computer.values(car.rangeKm),
                                onSettings = { s.open(Sub.AUTO_SETTINGS); Knob.enterSoon("ust_kategorie", delayMs = 300) },
                                onService = { s.open(Sub.AUTO_SERVICE) },
                                onComputer = { s.computerTab = 0; s.open(Sub.AUTO_COMPUTER) },
                                compact = s.mapFocus || camWanted, onExpand = { s.mapFocus = false },
                                engine = computer.coolantC to computer.oilC,
                                onSport = { s.open(Sub.AUTO_SPORT) },
                                fuel = car.fuel, rangeKm = car.rangeKm,
                            )
                            Screen.PHONE -> PhoneScreen()
                            Screen.APPS -> AppsScreen(onRadio = { s.screen = Screen.START; s.open(Sub.RADIO) }) { pkg, cls -> openApp(s, pkg, cls) }
                            Sub.SEAT_DRIVER -> SeatScreen(s.climate, SeatSide.DRIVER, s.control) { s.sub = null }
                            Sub.SEAT_PASS -> SeatScreen(s.climate, SeatSide.PASSENGER, s.control) { s.sub = null }
                            Sub.AUTO_SETTINGS -> AutoSettingsScreen(s.settings) { s.sub = null }
                            Sub.AUTO_COMPUTER -> ComputerScreen(computer, computer.values(car.rangeKm), car.speed,
                                s.computerTab, { s.computerTab = it }) { s.sub = null }
                            Sub.AUTO_SERVICE -> ServiceScreen(entry = { DtcEntryButton(dtc) { s.open(Sub.AUTO_DTC) } }) { s.sub = null }
                            Sub.AUTO_DTC -> DtcScreen(dtc, parked = (car.speed ?: 0) == 0) { s.open(Sub.AUTO_SERVICE) }
                            Sub.WEBASTO -> WebastoScreen(s.climate, s.settings, s.control, diag = { WebastoDiagButton(webasto) { s.open(Sub.WEBASTO_DIAG) } }) { s.sub = null }
                            Sub.WEBASTO_DIAG -> WebastoDiagScreen(webasto, parked = (car.speed ?: 0) == 0) { s.open(Sub.WEBASTO) }
                            Sub.AUTO_SPORT -> {
                                DisposableEffect(Unit) { engine.visible = true; onDispose { engine.visible = false } }
                                SportScreen(computer, car.speed, car.gear) { s.sub = null }
                            }
                            Sub.PARK -> KnobBlock("park", Modifier.fillMaxSize(), modal = true, frame = false,
                                // gałka na ekranie postoju: dowolny ruch = Start (autor: „opcja przejścia do pełnego”)
                                onEvent = { s.sub = null; true }) { km ->
                                Box(km) { ParkScreen(parkData(s)) { s.sub = null } }
                            }
                            Sub.RADIO -> RadioScreen(car, onOpenApp = {
                                packageManager.getLaunchIntentForPackage(KSW_RADIO_PKG)?.component?.let { openApp(s, it.packageName, it.className) }
                            }) { s.sub = null }
                            else -> {}
                        }
                    }
                    }
                    }
                    Dock(s, media, ::openAndroidAuto,
                        DockPills.pills(s.settings, computer.oilC, computer.coolantC, car.outsideTemp, car.rangeKm,
                            // karta pogody widoczna na Komforcie (KomfortScreen: bez fokusu na mapie) – pigułka pogody zbędna
                            hideWeather = s.screen == Screen.KOMFORT && s.sub == null && s.openApp == null && !s.mapFocus,
                            battery = computer.batteryAlert),
                        onOpenApp = { pkg, cls -> openApp(s, pkg, cls) })
                    // menu skrótu w docku (FigCraft „Dock – ulubione: odpinanie”) – nad dockiem, przy kaflu
                    s.dockMenu?.let { (key, r) ->
                        val pins = AppCatalog.pinned
                        val i = pins.indexOf(key)
                        val label = AppCatalog.pinnedApps().firstOrNull { "${it.pkg}/${it.cls}" == key }?.label ?: "Skrót"
                        val items = buildList<Pair<String, () -> Unit>> {
                            add("Odepnij z docka" to { AppCatalog.unpin(this@MainActivity, key) })
                            if (i > 0) add("Przesuń w lewo" to { AppCatalog.movePinned(this@MainActivity, key, -1) })
                            if (i in 0 until pins.size - 1) add("Przesuń w prawo" to { AppCatalog.movePinned(this@MainActivity, key, 1) })
                        }
                        ContextMenu(label, r, items) { s.dockMenu = null }
                    }
                    // Kamera cofania nad mapą i prawą częścią docka: od krawędzi panelu S (416) na całą wysokość ekranu,
                    // 864×480 (autor 24.11.2026: 520×400 nad dockiem za małe, szeroki kafel z przycięciem ucinał górę i dół).
                    // Po zejściu z R mapa od razu – kafel poza kadrem, aż AIS się zamknie.
                    if (camOn) Box(Modifier.at(if (camWanted) CAM_X else 4000f, 0f).width((1920f - CAM_X).dp).height(720.dp)) {
                        CameraTile(s.settings, { computer.steeringDeg }, Modifier.fillMaxSize())
                    }
                    NotificationOverlay()
                    LinkPairPopup()
                    UpdatePopup()
                }
            }
        }
    }

    /**
     * Log kazdego klawisza, ktory dociera do launchera. Gdy na wierzchu jest
     * aplikacja spoza KSW (czyli nasza), EventCenter zamienia galke iDrive na
     * zwykle klawisze (sendKeyDownUpSync), ale jakie kody wysyla przy obrocie
     * i wychyleniu, liczy w czasie dzialania - z samego APK tego nie widac.
     * Pomiar: `adb logcat -s E60Keys` i krecenie galka. Patrz docs/04.
     */
    /** Check Control „zatrzymaj silnik” → Z0 (docs/12): 30 usterka silnika, 39 przegrzanie, 212 ciśnienie oleju. */
    private val CC_STOP = setOf(30, 39, 212)

    /** Czy działa poprawiony EventCenter (obrót w lewo = NAVIGATE_PREVIOUS) – wtedy DPAD_UP to wychylenie, nie obrót. */
    private var eventCenterE60 = false

    private val MEDIA_KEYS = setOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_PLAY,
        KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)

    private val KNOB_KEYS = setOf(KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_NAVIGATE_PREVIOUS, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)

    /** Dotknięcie ekranu chowa podświetlenie gałki (wraca przy następnym ruchu gałką). */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        // stuknięcie pomocnika przenoszące fokus systemu na nasz ekran (MapHelper.focusMain) – połykamy je
        if (ev.rawX < 3f && ev.rawY > pl.grabiec.e60launcher.mapdisplay.MapHelper.FOCUS_TAP_Y - 2f) return true
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN && Knob.visible) Knob.visible = false
        return super.dispatchTouchEvent(ev)
    }

    /** Klawisze z gałki do aplikacji wysyła launcher (true) czy EventCenter (false, stan z 19.11.2026). */
    private val APP_KEYS = false

    /** Gałka → klawisze dla aplikacji na wirtualnym ekranie (openApp). */
    private fun appKey(e: KnobInput.Event) {
        fun send(code: Int, meta: Int = 0, n: Int = 1) = repeat(n.coerceAtMost(8)) {
            val t = android.os.SystemClock.uptimeMillis()
            MapDisplay.key(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, meta))
            MapDisplay.key(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0, meta))
        }
        when (e) {
            is KnobInput.Event.Rotate -> if (e.steps > 0) send(KeyEvent.KEYCODE_TAB, n = e.steps)
                else send(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON, -e.steps)
            is KnobInput.Event.Push -> send(when (e.dir) {
                KnobDecoder.Tilt.UP -> KeyEvent.KEYCODE_DPAD_UP; KnobDecoder.Tilt.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
                KnobDecoder.Tilt.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT; KnobDecoder.Tilt.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
            })
            KnobInput.Event.Click -> send(KeyEvent.KEYCODE_DPAD_CENTER)
            KnobInput.Event.LongClick -> send(KeyEvent.KEYCODE_ENTER)
            KnobInput.Event.Menu -> send(KeyEvent.KEYCODE_BACK)
            KnobInput.Event.MenuLong -> {}
        }
    }

    /** Obrót gałki na bloku mapy: przybliżanie (w prawo) / oddalanie Google Maps gestem szczypania. */
    private fun mapZoom(steps: Int) = MapDisplay.zoom(steps)

    /**
     * Emulator (tylko build debug na emulatorze – na radiu te same klawisze wysyła EventCenter i są połykane):
     * klawiatura i mysz komputera jako gałka iDrive. Strzałki = wychylenia, + / - (i kółko myszy, jeśli dochodzi) = obrót,
     * spacja = klik gałki, Enter = przytrzymanie gałki, Backspace = MENU, H albo Shift+Backspace = przytrzymanie MENU (Home).
     * Idą przez KnobInput, więc długie naciśnięcia liczą się tak samo jak z K-CAN.
     */
    private val emulatorKnob: Boolean by lazy {
        applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 &&
            (android.os.Build.HARDWARE == "ranchu" || android.os.Build.HARDWARE == "goldfish" ||
                android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.PRODUCT.contains("sdk"))
    }

    private fun emulatorKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val first = down && event.repeatCount == 0
        fun tilt(t: KnobDecoder.Tilt) { if (first) knobInput.onRaw(KnobDecoder.Event.Push(t)) }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> tilt(KnobDecoder.Tilt.UP)
            KeyEvent.KEYCODE_DPAD_DOWN -> tilt(KnobDecoder.Tilt.DOWN)
            KeyEvent.KEYCODE_DPAD_LEFT -> tilt(KnobDecoder.Tilt.LEFT)
            KeyEvent.KEYCODE_DPAD_RIGHT -> tilt(KnobDecoder.Tilt.RIGHT)
            // obrót: + / = (i plus z klawiatury numerycznej) w prawo, - w lewo; przytrzymanie powtarza
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD ->
                if (down) knobInput.onRaw(KnobDecoder.Event.Rotate(1))
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT ->
                if (down) knobInput.onRaw(KnobDecoder.Event.Rotate(-1))
            // emulator wysyła każde naciśnięcie od razu jako wciśnięty + puszczony (1 ms, 19.11.2026) – przytrzymania
            // nie da się wykryć, więc osobne klawisze: Enter = przytrzymanie gałki, Esc = przytrzymanie MENU (Home)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (first) Knob.handle(KnobInput.Event.LongClick)
            // Esc nie dochodzi (okno emulatora zabiera go dla siebie) – Home pod H i Shift+Backspace
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_H -> if (first) Knob.handle(KnobInput.Event.MenuLong)
            KeyEvent.KEYCODE_DEL -> if (event.isShiftPressed) { if (first) Knob.handle(KnobInput.Event.MenuLong) }
                else if (first) knobInput.onRaw(KnobDecoder.Event.Menu)
                else if (event.action == KeyEvent.ACTION_UP) knobInput.onRaw(KnobDecoder.Event.MenuUp)
            KeyEvent.KEYCODE_SPACE -> if (first) knobInput.onRaw(KnobDecoder.Event.Press)
                else if (event.action == KeyEvent.ACTION_UP) knobInput.onRaw(KnobDecoder.Event.PressUp)
            else -> return false
        }
        return true
    }

    /**
     * Emulator: klawiatura komputera trafia do okna z fokusem, a po starcie Map / dotknięciu mapy fokus przechodzi
     * na wirtualny ekran – strzałki szłyby do Map. Na emulatorze oddajemy sobie fokus (na radiu gałka idzie z K-CAN
     * i robi to Knob.onUse). Skutek uboczny tylko na emulatorze: klawiatura w wyszukiwaniu Map w kaflu.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Strzałki po dotknięciu: Android w trybie dotykowym zjada pierwszą strzałkę na wyjście z tego trybu
        // (ViewRootImpl, zanim klawisz dojdzie do Activity) – a stuknięcie focusMain włącza ten tryb po każdym ruchu.
        // Widok Compose z fokusem także w trybie dotykowym = strzałka nie jest zjadana (19.11.2026, emulator).
        if (emulatorKnob && hasFocus) (findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0))?.let { v ->
            if (!v.isFocusableInTouchMode) { v.isFocusable = true; v.isFocusableInTouchMode = true }
            if (!v.hasFocus()) v.requestFocus()
        }
        // Po dotknięciu mapy fokus systemu przechodzi na wirtualny ekran Map – wtedy klawisze gałki z EventCenter (TAB,
        // DPAD) szły do Map, a launcher równolegle obsługiwał ten sam obrót z K-CAN (20.11.2026 w aucie: obrót przybliżał
        // mapę i przesuwał fokus Map na „w kierunku …”). Fokus wraca do launchera po chwili – w kaflu mapy gałką steruje
        // tylko launcher (zoom, przyciski Map przez MapKnob). Wyjątek: otwarta klawiatura (wyszukiwanie w Mapach).
        // Autor 24.11.2026: klawiatura w wyszukiwaniu Map znikała po kliknięciu – po 0,8 s fokus wracał do launchera
        // (klawiatura na wirtualnym ekranie wstaje wolniej, a imeVisible zależy od usługi ułatwień dostępu). Przy przejęciu
        // gałki (EventCenter v4, LauncherTakeover.knobActive) EventCenter i tak nie wysyła klawiszy gałki – fokus zostaje w Mapach.
        if (!hasFocus && state.openApp == null && MapDisplay.connected.value && !LauncherTakeover.knobActive)
            knobHandler.postDelayed({
                if (!hasWindowFocus() && state.openApp == null && !LauncherTakeover.knobActive && !AppA11y.imeVisible()) MapDisplay.focusMain()
            }, if (emulatorKnob) 400 else 800)
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean {
        if (emulatorKnob && ev.action == android.view.MotionEvent.ACTION_SCROLL) {
            val v = ev.getAxisValue(android.view.MotionEvent.AXIS_VSCROLL)
            if (v != 0f) { knobInput.onRaw(KnobDecoder.Event.Rotate(if (v < 0) 1 else -1)); return true }   // kółko w dół = obrót w prawo
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        Log.i("E60Keys", "%s (%d) %s scan=%d zrodlo=0x%x".format(
            KeyEvent.keyCodeToString(event.keyCode), event.keyCode,
            if (event.action == KeyEvent.ACTION_DOWN) "DOWN" else "UP", event.scanCode, event.source))
        // pole tekstowe w launcherze (np. wyszukiwanie) – klawiatura pisze normalnie
        if (emulatorKnob && currentFocus !is android.widget.EditText && emulatorKey(event)) return true
        // Gałkę launcher czyta z K-CAN (Knob.kt); te same ruchy EventCenter wysyła jako klawisze (Tab, strzałki,
        // Enter – pomiar 19.11.2026, dumpsys input) – połykamy je, żeby nie ruszały fokusu Compose drugi raz.
        // Klawisze multimediów (EventCenter zamienia na nie przyciski kierownicy i radia): przy muzyce z telefonu przez BT
        // system oddałby je ostatniej sesji, która grała (np. YT Music w radiu). Następny / poprzedni robi już K-CAN 0x1D6;
        // bez K-CAN – tutaj. Play / pauza zawsze tutaj.
        if (event.keyCode in MEDIA_KEYS && media.bt != null) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val canAlive = android.os.SystemClock.uptimeMillis() - lastCanAt < CAN_ALIVE_MS
                when (event.keyCode) {
                    // następny / poprzedni robi radio KSW samo (06.12.2026) – tylko połykamy klawisz
                    KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {}
                    else -> media.playPause()
                }
                Log.i("E60Media", "klawisz ${KeyEvent.keyCodeToString(event.keyCode)} (K-CAN ${if (canAlive) "żyje" else "milczy"})")
            }
            return true
        }
        if (event.keyCode in KNOB_KEYS) {
            // Zapas (autor, 20.11.2026): główna droga gałki to K-CAN; gdy K-CAN milczy (adapter głuchy / odpięty), launcherem
            // steruje gałka z EventCenter. Wychylenie w górę i obrót w lewo dają u EventCenter ten sam DPAD_UP – w zapasie to obrót.
            val canAlive = android.os.SystemClock.uptimeMillis() - lastCanAt < CAN_ALIVE_MS
            if (!canAlive && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (event.keyCode == KeyEvent.KEYCODE_NAVIGATE_PREVIOUS) eventCenterE60 = true
                val ev = when (event.keyCode) {
                    KeyEvent.KEYCODE_TAB -> KnobInput.Event.Rotate(if (event.isShiftPressed) -1 else 1)
                    // EventCenter-E60 (łatka, tools/eventcenter): obrót w lewo = NAVIGATE_PREVIOUS, DPAD_UP = tylko wychylenie w górę
                    KeyEvent.KEYCODE_NAVIGATE_PREVIOUS -> KnobInput.Event.Rotate(-1)
                    KeyEvent.KEYCODE_DPAD_UP -> if (eventCenterE60) KnobInput.Event.Push(KnobDecoder.Tilt.UP) else KnobInput.Event.Rotate(-1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> KnobInput.Event.Push(KnobDecoder.Tilt.DOWN)
                    KeyEvent.KEYCODE_DPAD_LEFT -> KnobInput.Event.Push(KnobDecoder.Tilt.LEFT)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> KnobInput.Event.Push(KnobDecoder.Tilt.RIGHT)
                    else -> KnobInput.Event.Click
                }
                Log.i("E60Knob", "zapas EventCenter (K-CAN milczy): $ev")
                Knob.handle(ev)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Ramka z K-CAN (wątek USB albo odtwarzania): tylko znane ID i tylko gdy dane się zmieniły. */
    /** Ostatnia ramka z K-CAN (dowolna) – gałka z EventCenter jako zapas i powiadomienie o głuchym adapterze. */
    private val startedAt = android.os.SystemClock.uptimeMillis()

    @Volatile private var wheelPrev = 0
    @Volatile private var wheelSkipPrev = 0

    /** ◆ / ✱ na kierownicy – funkcja wybrana w Ustawieniach › Klawisze na kierownicy (WHEEL_KEYS). */
    private fun onWheelKey(key: String, name: String) {
        val f = WHEEL_KEYS.getOrNull(state.settings.get(key, 0)) ?: return
        Log.i("E60Knob", "klawisz $name: $f")
        if (blackView != null) { setBlackout(false); return }   // wygaszony ekran – klawisz tylko budzi
        when (f) {
            "Wyciszenie" -> (getSystemService(AUDIO_SERVICE) as android.media.AudioManager)
                .adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_TOGGLE_MUTE, android.media.AudioManager.FLAG_SHOW_UI)
            "Odtwórz / pauza" -> media.playPause()
            "Mapa" -> { state.openApp = null; state.sub = null; state.musicFocus = false
                if (state.screen == Screen.APPS) state.screen = Screen.START
                if (state.screen != Screen.START) state.mapFocus = true }
            "Komputer" -> { state.screen = Screen.AUTO; state.computerTab = 0; state.open(Sub.AUTO_COMPUTER) }
            "Sport" -> { state.screen = Screen.AUTO; state.open(Sub.AUTO_SPORT) }
            "Kamera" -> ReverseCam.onDemand = !ReverseCam.onDemand
            "Ekran wył." -> setBlackout(true)
            "Telefon" -> { state.openApp = null; state.sub = null; state.screen = Screen.PHONE }
            "Następny utwór" -> media.next()
            "Asystent Google" -> onWheelVoice()
            "Motyw jasny / ciemny" -> { state.settings.set(CarSettings.K_THEME, if (C.light) 0 else 1); applyTheme(state.settings.theme) }
            "Wentylacja Webasto" -> state.control?.webastoVent(!state.climate.webastoVent)
            "Grzanie fotela kierowcy" -> state.control?.seatPress(true)
            // „Nic” i „Funkcja CCC” – launcher nic nie robi
        }
    }

    /**
     * Ekran wył. (◆ / ✱): czarna warstwa nad launcherem; dotknięcie, gałka albo klawisz kierownicy wybudza.
     * Własny widok na wierzchu okna – niezależnie od tego, co pokazuje Compose (mapa na wirtualnym ekranie też znika).
     */
    private var blackView: android.view.View? = null
    private fun setBlackout(on: Boolean) {
        val root = window.decorView as android.view.ViewGroup
        if (on && blackView == null) {
            blackView = android.view.View(this).apply {
                setBackgroundColor(android.graphics.Color.BLACK)
                setOnClickListener { setBlackout(false) }
            }
            root.addView(blackView, android.view.ViewGroup.LayoutParams(-1, -1))
            Knob.wake = { runOnUiThread { setBlackout(false) }; true }
            Log.i("E60Knob", "ekran wył.")
        } else if (!on && blackView != null) {
            root.removeView(blackView); blackView = null; Knob.wake = null
            Log.i("E60Knob", "ekran wł.")
        }
    }

    /** Akumulator (Battery.kt): pigułka w docku, karta Z1 poniżej 11,8 V na postoju, wiersz na ekranie postoju. */
    private fun updateBattery(v: Double) {
        computer.batteryV = v
        val now = android.os.SystemClock.uptimeMillis()
        val running = ((EngineLive.rpm ?: car.rpm) ?: 0) > 400
        computer.batteryLowAt = if (running && v < Battery.CHARGE_MIN) computer.batteryLowAt.takeIf { it > 0 } ?: now else 0L
        val a = Battery.alert(v, running, if (computer.batteryLowAt > 0) now - computer.batteryLowAt else 0L)
        if (a != computer.batteryAlert) Log.i("E60Battery", "ostrzeżenie: ${a.level} ${a.pill}")
        computer.batteryAlert = a
        if (a.card && Notifier.notes.none { it.key == "car:battery" })
            Notifier.post(Note("car:battery", NZone.CAR, NLevel.RED, "${a.pill} – niskie napięcie",
                "Uruchom silnik. Przy dłuższym postoju z włączonym radiem akumulator może się rozładować.", keep = true))
        else if (!a.card && Notifier.notes.any { it.key == "car:battery" }) Notifier.clear("car:battery")
    }

    /**
     * Prędkość z GPS, gdy auto jej nie podaje (docs/09: ostrzeżenie o prędkości i komputer bez danych z EventCenter):
     * po 5 s bez prędkości z auta komputer dostaje prędkość z GPS radia.
     */
    @Volatile private var lastCarSpeedAt = 0L
    private val gpsListener = android.location.LocationListener { loc ->
        if (!loc.hasSpeed() || android.os.SystemClock.uptimeMillis() - lastCarSpeedAt < 5_000) return@LocationListener
        computer.onSpeed(Math.round(loc.speed * 3.6f))
    }
    private fun startGpsSpeed() {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        try {
            (getSystemService(LOCATION_SERVICE) as android.location.LocationManager)
                .requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER, 1000L, 0f, gpsListener, mainLooper)
        } catch (e: Exception) { Log.w("E60Computer", "GPS: $e") }
    }

    /**
     * Słuchawka na kierownicy (0x1D6 B0 0x01, autor 24.11.2026): przychodzące – odbierz, w rozmowie – zakończ,
     * poza rozmową – ekran Telefonu. Do sprawdzenia w aucie, czy MCU / BTSuite nie robią tego same (podwójne
     * odebranie nie szkodzi, ale wtedy wystarczy samo otwieranie ekranu).
     */
    private fun onWheelPhone() {
        Log.i("E60Phone", "kierownica: słuchawka (stan ${Phone.hfp})")
        when (Phone.hfp) {
            Phone.INCOMING -> Phone.answer()
            Phone.OUTGOING, Phone.ACTIVE -> Phone.hangUp()
            else -> { state.openApp = null; state.sub = null; state.screen = Screen.PHONE; Knob.enterSoon("panel") }
        }
        // Radio 24.11.2026: EventCenter na ten sam przycisk otwiera fabryczną aplikację BT (BTMainActivity, ~0,3 s po
        // naciśnięciu) – launcher wraca na wierzch. Docelowo łatka EventCenter (przejęcie, docs/09).
        val h = android.os.Handler(mainLooper)
        for (d in longArrayOf(350, 700, 1200, 2000)) h.postDelayed({
            if (!hasWindowFocus() && state.openApp == null) LauncherTakeover.toFront(this, "słuchawka na kierownicy (po $d ms)", this)
        }, d)
    }

    /**
     * Przycisk głosu na kierownicy (0x1D6 B1 0x01, autor 24.11.2026: asystent Google). Z telefonem przez BT –
     * asystent telefonu przez zestaw głośnomówiący (`HFPVR`, jak w fabrycznym BMW); bez telefonu – asystent w radiu.
     */
    private fun onWheelVoice() {
        // Własne rozpoznawanie mowy (VoiceNav): „nawiguj do X” → Mapy w kaflu; drugi przycisk w trakcie – przerwij.
        // Asystent Google w radiu na „ustaw nawigację na …” szukał frazy w Google (autor 24.11.2026).
        if (VoiceNav.cancel()) return
        if (VoiceNav.available(this)) {
            Log.i("E60Phone", "kierownica: głos → rozpoznawanie mowy w launcherze")
            VoiceNav.listen(this, onNav = { navigateTo(it) }, onOther = { text ->
                Log.i("E60Voice", "nie nawigacja – wyszukiwanie Google: $text")
                try {
                    startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, text)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) { Log.w("E60Voice", "wyszukiwanie: $e") }
            })
            return
        }
        // Radio 24.11.2026: moduł BT KSW odpowiada „ER” na `HFPVR=1` (asystent telefonu nie wstaje) – najpierw
        // Asystent Google w radiu (aplikacja Google jest, sprawdzone `am start -a VOICE_ASSIST`), zestaw głośnomówiący
        // tylko, gdy w radiu nie ma asystenta.
        val g = "com.google.android.googlequicksearchbox"
        val intents = listOf(Intent("android.intent.action.VOICE_ASSIST").setPackage(g), Intent(Intent.ACTION_VOICE_COMMAND).setPackage(g),
            Intent(Intent.ACTION_VOICE_COMMAND))
        if (intents.none { it.resolveActivity(packageManager) != null } && Phone.connected && Phone.ksw) { Phone.toggleVoiceAssistant(); return }
        val i = intents.firstOrNull { it.resolveActivity(packageManager) != null }
        if (i == null) { Log.w("E60Phone", "kierownica: głos – brak telefonu i asystenta w radiu"); return }
        Log.i("E60Phone", "kierownica: głos → asystent w radiu (${i.action})")
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Log.w("E60Phone", "asystent: $e") }
    }

    /**
     * Trasa do [dest] w Mapach dla aut na wirtualnym ekranie (intencja `google.navigation:q=` – jak „Nawiguj” z innej
     * aplikacji). Mapa na wierzch: zamyka aplikację nad dockiem, z ekranu pełnoekranowego wraca na Start.
     */
    fun navigateTo(dest: String) {
        state.openApp = null; state.sub = null
        if (panelWidth(state.screen, state.sub) >= 1280) state.screen = Screen.START
        val uri = "google.navigation:q=" + android.net.Uri.encode(dest)
        val id = MapDisplay.displayId
        Log.i("E60Voice", "nawigacja do „$dest” (ekran ${if (MapDisplay.connected.value) id else "główny"})")
        if (MapDisplay.connected.value && id >= 0) {
            val app = applicationContext
            Thread { MapDisplay.rootShell(app, "am start --display $id -a android.intent.action.VIEW -d '$uri' -p ${MapDisplay.MAPS}", "nawigacja głosem") }.start()
        } else try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).setPackage(MapDisplay.MAPS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { Log.w("E60Voice", "nawigacja: $e") }
    }

    private fun onCan(id: Int, data: ByteArray) {
        lastCanAt = android.os.SystemClock.uptimeMillis()
        if (id and 0xF00 == 0x600) { diag.onFrame(id, data); return }   // odpowiedzi diagnostyczne
        if (id == 0x2F8) { syncClock(data); return }
        if (id == 0x1D0) {   // temperatury silnika (płyn, olej) – ekran Auto
            synchronized(canLast) { if (canLast[id]?.contentEquals(data) == true) return; canLast[id] = data }
            KCanDecode.engineTemps(data)?.let { (c, o) ->
                if (c != computer.coolantC || o != computer.oilC) runOnUiThread {
                    if (computer.coolantC == null) Log.i("E60Computer", "silnik: płyn $c °C, olej $o °C")
                    computer.coolantC = c; computer.oilC = o
                }
            }
            return
        }
        if (id == 0x1D2) {   // dźwignia, tryb Sport i bieg ze skrzyni – ekran Sport (docs/03)
            val g = KCanDecode.gearText(data)
            if (g != lastGear) { lastGear = g; runOnUiThread { EngineLive.gearText = g }; Log.i("E60Gear", "skrzynia: ${g ?: "?"} (${data.joinToString(" ") { "%02X".format(it) }})") }
            return
        }
        if (id == 0x0AA) { KCanDecode.rpm(data)?.let(EngineLive::onRpm); return }        // obroty – ekran Sport
        if (id == 0x0A8) { KCanDecode.torqueNm(data)?.let(EngineLive::onTorque); return }  // moment – ekran Sport
        if (id == 0x1D6) {   // klawisze kierownicy: ◆ / ✱ z funkcją z Ustawień (B1: 0x40 ◆, 0x10 ✱; spoczynek C0)
            // B0 (docs/sesje/2026-11-18-mapa.md): 0x20 następny, 0x10 poprzedni. Muzyka z telefonu przez BT: EventCenter nie
            // przekazuje ich do telefonu (autor 22.11.2026: „brakuje kontroli z kierownicy”) – launcher wysyła sam (BtControl).
            val b0 = data.getOrNull(0)?.toInt()?.and(0xFF) ?: return
            val skip = b0 and 0x31   // 0x01 = telefon (słuchawka)
            val skipRise = skip and wheelSkipPrev.inv()
            wheelSkipPrev = skip
            if (skipRise and 0x01 != 0) runOnUiThread { onWheelPhone() }
            // Następny / poprzedni (0x20 / 0x10): od 06.12.2026 tylko radio KSW – samo wysyła je do telefonu (AVRCP).
            // Launcher wysyłał drugi raz i przeskakiwały 2 utwory (autor: „niech KSW sam steruje BT”).
            val b1 = data.getOrNull(1)?.toInt()?.and(0xFF) ?: return
            val pressed = b1 and 0x51   // 0x01 = głos (mówienie)
            val rising = pressed and wheelPrev.inv()
            wheelPrev = pressed
            if (rising != 0) runOnUiThread {
                if (rising and 0x40 != 0) onWheelKey(K_WHEEL_ROMB, "◆")
                if (rising and 0x10 != 0) onWheelKey(K_WHEEL_STAR, "✱")
                if (rising and 0x01 != 0) onWheelVoice()
            }
            return
        }
        if (id == 0x0C4) { computer.steeringDeg = KCanDecode.steeringAngle(data); return }   // kąt skrętu (kamera)
        if (id == 0x3DD || id == 0x3DC || id == 0x3D5 || id == 0x3D4) {   // ustawienia auta (CKM) – Ckm.kt
            synchronized(canLast) { if (canLast[id]?.contentEquals(data) == true) return; canLast[id] = data }
            val lights = id == 0x3DD || id == 0x3DC
            val m = if (lights) Ckm.decodeLights(data) else Ckm.decodeLocks(data)
            Ckm.log("%03X".format(id), data, m)
            runOnUiThread { m.forEach { (k, v) -> Ckm.fromCar[k] = v; state.settings.setFromCar(k, v) } }
            return
        }
        if (id == 0x367) {   // CBS – dane serwisu z zegarów (pozycje 1–6 na zmianę, starszy półbajt B0) – do odczytania
            // w aucie: zdjęcie menu serwisu w CCC obok logu E60Cbs (docs/09 sekcja 0); dziś tylko log każdej nowej ramki
            val key = 0x3670 + (data.getOrNull(0)?.toInt()?.shr(4)?.and(0xF) ?: 0)
            synchronized(canLast) { if (canLast[key]?.contentEquals(data) == true) return; canLast[key] = data }
            Log.i("E60Cbs", "pozycja ${key and 0xF}: ${data.joinToString(" ") { "%02X".format(it) }}")
            return
        }
        if (id == 0x3B4) {   // napięcie akumulatora – do potwierdzenia w aucie (log E60Battery przy każdej zmianie)
            val v = KCanDecode.batteryVoltage(data)
            if (v != null) runOnUiThread { updateBattery(v) }   // co ramkę – „brak ładowania” liczy 10 s także przy stałym napięciu
            synchronized(canLast) { if (canLast[id]?.contentEquals(data) == true) return; canLast[id] = data }
            Log.i("E60Battery", "0x3B4 ${data.joinToString(" ") { "%02X".format(it) }} → ${v?.let { "%.2f V".format(java.util.Locale.US, it) } ?: "brak wartości"}" +
                " (obroty ${EngineLive.rpm ?: "-"})")
            return
        }
        if (id == 0x362) {   // średnie z komputera zegarów (spalanie, prędkość) – Computer.carAvg*
            synchronized(canLast) { if (canLast[id]?.contentEquals(data) == true) return; canLast[id] = data }
            KCanDecode.tripAverages(data)?.let { (v, c) ->
                Log.i("E60Computer", "zegary: średnia $v km/h, spalanie $c l/100 km")
                runOnUiThread { computer.carAvgSpeed = v; computer.carAvgConsumption = c }
            }
            return
        }
        if (id == 0x338 || id == 0x336 || id == 0x5C0) {   // Check Control: 0x336 lista aktywnych, 0x338 wyświetlanie; 0x5C0 tylko log
            synchronized(canLast) { if (canLast[id]?.contentEquals(data) == true) return; canLast[id] = data }
            Log.i("E60CC", "ramka ${"%03X".format(id)}#${data.joinToString("") { "%02X".format(it) }}")
            if (id == 0x336) KCanDecode.ccList(data)?.let { (page, ids) ->
                val now: Set<Int>
                synchronized(ccPages) {
                    // strona 0 z wolnym miejscem = najwyżej 3 komunikaty, dalsze strony są nieaktualne
                    if (page == 0 && ids.size < 3) ccPages.keys.retainAll(setOf(0))
                    ccPages[page] = ids
                    now = ccPages.values.flatten().toSet()
                }
                val before = ccListed.toSet()
                ccListed.clear(); ccListed.addAll(now)
                runOnUiThread {
                    (now - before).forEach { this.cc.show(it) }
                    (before - now).forEach { this.cc.clear(it) }    // usterka zniknęła z listy zegarów
                }
            }
            if (id == 0x338) KCanDecode.checkControl(data)?.let { (cc, st) ->
                val prev = ccState.put(cc, st)
                runOnUiThread {
                    when {
                        st != 0x01 -> this.cc.show(cc)                     // aktywny albo przywołany z pamięci
                        cc in ccListed -> Log.i("E60CC", "CC-ID $cc zgaszony na zegarach, ale dalej na liście 0x336 – zostaje")
                        prev == 0x02 && ccPages.isEmpty() -> this.cc.clear(cc)   // bez listy 0x336: jak dotąd
                        else -> Log.i("E60CC", "CC-ID $cc zgaszony na zegarach – o liście decyduje 0x336")
                    }
                }
            }
            return
        }
        if (id in KCanBody.IDS) {   // nadwozie z bloku E – tylko log, niesprawdzone w aucie (KCanBody.kt)
            synchronized(canLast) {
                if (canLast[id]?.contentEquals(data) == true) return
                canLast[id] = data
                KCanBody.decode(id, data, body)?.let { if (it != body) { body = it; Log.i("E60Body", it.toString()) } }
            }
            return
        }
        if (id !in KCanDecode.IDS) return
        synchronized(canLast) {
            if (canLast[id]?.contentEquals(data) == true) return
            canLast[id] = data
            if (id == 0x1B8) {
                // Gałka z K-CAN. Tylko gdy launcher jest na wierzchu (RESUMED; Mapy na wirtualnym ekranie go nie
                // pauzują). 20.11.2026 w aucie: przy otwartym oryginalnym radiu KSW (pełny ekran, ekran 0) launcher
                // dalej obsługiwał gałkę – klik działał w launcherze, a Knob.onUse stukał w róg ekranu, żeby przejąć
                // fokus, więc radio KSW nie dało się obsłużyć. Puszczenie przycisku przechodzi zawsze (KnobInput
                // nie zostaje z wciśniętym przyciskiem i nie odpala przytrzymania).
                val ev = knob.decode(data)
                if (ev.isNotEmpty()) runOnUiThread {
                    val front = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                    ev.forEach { e ->
                        val release = e == KnobDecoder.Event.PressUp || e == KnobDecoder.Event.MenuUp
                        if (front || release) { Log.i("E60Knob", e.toString()); knobInput.onRaw(e) }
                        else Log.i("E60Knob", "$e – pominięte, launcher nie jest na wierzchu")
                    }
                }
                return
            }
        }
        if (id == 0x2F0 && data.isNotEmpty() && (data[0].toInt() and 0xff) != last2F0) {   // Webasto: który bit = grzanie (docs/03)
            last2F0 = data[0].toInt() and 0xff
            Log.i("E60Webasto", "0x2F0 B0 = %02X".format(last2F0))
        }
        runOnUiThread {
            KCanDecode.climate(id, data, state.climate)
            if (id == 0x5E2) saveTimers()
        }
    }
    @Volatile private var last2F0 = -1

    @Volatile private var clockSynced = false
    private var clockNextTry = 0L
    private var clockLastWait: String? = null

    /**
     * Potwierdzony czas: najpierw GPS (autor 24.11.2026 – zawsze w aucie, bez internetu), a bez fixa z sieci
     * (NTP / operator); null, gdy Android nie ma żadnego (API 33+). Auto i radio mają własne zegary –
     * to tylko korekta, gdy któryś się rozjedzie.
     */
    private fun trustedTimeMs(): Pair<Long, String>? {
        if (android.os.Build.VERSION.SDK_INT < 33) return null
        fun tryClock(c: () -> java.time.Clock) = try { c().millis() } catch (e: java.time.DateTimeException) { null }
        tryClock { android.os.SystemClock.currentGnssTimeClock() }?.let { return it to "GPS" }
        tryClock { android.os.SystemClock.currentNetworkTimeClock() }?.let { return it to "sieć" }
        return null
    }

    /**
     * Zegar auta z czasu Androida (autor): raz po starcie launchera, gdy Android ma **potwierdzony** czas
     * z sieci, a zegar auta (0x2F8) różni się o ponad 90 s. Bez czasu z sieci ponawiamy co 30 s
     * (radio startuje z przypadkowym czasem – ClockSync.kt). Ramka jak przy ustawianiu zegara w CCC (0x39E).
     */
    private fun syncClock(data: ByteArray) {
        if (clockSynced) return
        val nowUp = android.os.SystemClock.uptimeMillis()
        if (nowUp < clockNextTry) return
        clockNextTry = nowUp + 30_000
        val car = KCanFrames.carClock(data) ?: return
        val now = java.util.Calendar.getInstance()
        val carCal = (now.clone() as java.util.Calendar).apply {
            set(car[5], car[4] - 1, car[3], car[0], car[1], car[2]); set(java.util.Calendar.MILLISECOND, 0)
        }
        val auto = android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.AUTO_TIME, 0) == 1
        val tz = now.timeZone.let { "${it.id} UTC%+.1f".format(it.getOffset(now.timeInMillis) / 3_600_000.0) }
        val trusted = trustedTimeMs()
        val info = "auto %02d:%02d, Android %tR, strefa %s, źródło %s".format(car[0], car[1], now, tz, trusted?.second ?: "brak")
        when (val d = ClockSync.decide(state.settings.clockSync, auto, now.timeInMillis, trusted?.first, carCal.timeInMillis, trusted?.second ?: "sieć")) {
            is ClockSync.Decision.Off -> { clockSynced = true; Log.i("E60Can", "zegar: ${d.why} – nie ustawiam ($info)") }
            is ClockSync.Decision.Wait -> if (d.why != clockLastWait) { clockLastWait = d.why; Log.i("E60Can", "zegar: ${d.why} – czekam ($info)") }
            is ClockSync.Decision.InSync -> { clockSynced = true; Log.i("E60Can", "zegar: auto zgodne z Androidem (${d.diffS} s; $info)") }
            is ClockSync.Decision.Set -> {
                clockSynced = true
                Log.i("E60Can", "zegar: różnica ${d.diffS} s – ustawiam z Androida ($info)")
                state.control?.setClock(now)
            }
        }
    }

    /** Timery Webasto przychodzą tylko przy zmianie w CCC, więc ostatnie znane trzymamy w pamięci trwałej. */
    private fun saveTimers() {
        val c = state.climate
        getSharedPreferences("kcan", MODE_PRIVATE).edit().apply {
            c.timer1?.let { putString("timer1", it.first); putBoolean("timer1on", it.second) }
            c.timer2?.let { putString("timer2", it.first); putBoolean("timer2on", it.second) }
        }.apply()
    }

    private fun loadTimers() {
        val p = getSharedPreferences("kcan", MODE_PRIVATE)
        p.getString("timer1", null)?.let { state.climate.timer1 = it to p.getBoolean("timer1on", false) }
        p.getString("timer2", null)?.let { state.climate.timer2 = it to p.getBoolean("timer2on", false) }
    }

    // --- motyw (Ustawienia › Wygląd, docs/09 14e) ---

    /**
     * 0 ciemny, 1 jasny, 2 automatycznie: światła auta włączone (EventCenter) = ciemny; bez danych z auta
     * według pory dnia (7–19 jasny). Ten sam tryb idzie do systemu (helper: `cmd uimode night`), więc
     * Google Maps z kolorystyką „jak w systemie” przełączają się razem z launcherem.
     */
    private fun applyTheme(choice: Int) {
        val light = when (choice) {
            1 -> true
            2 -> car.lights?.let { !it } ?: (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) in 7..18)
            else -> false
        }
        if (C.light != light) Log.i("E60Theme", "motyw ${if (light) "jasny" else "ciemny"} (wybór $choice)")
        C.light = light
        MapDisplay.night(if (light) 0 else 1)
    }

    // --- aplikacje na pełnym ekranie nad dockiem (docs/09 14d) ---

    /**
     * Z helperem: aplikacja na wirtualnym ekranie na całą szerokość nad dockiem (dock zostaje, launcher
     * trzyma fokus). Bez helpera: zwykłe uruchomienie (zasłoni dock – zapas, do poprawy wariantem B).
     */
    private fun openApp(s: AppState, pkg: String, cls: String) {
        if (MapDisplay.connected.value) {
            s.openApp = "$pkg/$cls"
            MapDisplay.front("$pkg/$cls")
            Log.i("E60Apps", "aplikacja $pkg w launcherze")
        } else {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Log.i("E60Apps", "aplikacja $pkg na całym ekranie (bez helpera)")
        }
    }

    /**
     * Zmiana aplikacji na wierzchu wirtualnego ekranu (docs/09 8k):
     *  - obca aplikacja w kaflu mapy (np. otwarta przez inną aplikację) → pełny ekran tej aplikacji nad dockiem;
     *    tuż po połączeniu helpera to resztka po restarcie launchera → Mapy z powrotem,
     *  - Mapy na wierzchu przy otwartej aplikacji (aplikacja zamknięta własnym „wstecz”) → zwykły układ z mapą,
     *  - launcher, ekran główny systemu albo okno systemowe – bez reakcji.
     */
    private fun onMapDisplayTop(pkg: String) {
        val s = state
        if (emulatorKnob && s.openApp == null && !hasWindowFocus()) knobHandler.postDelayed({ MapDisplay.focusMain() }, 400)
        when {
            pkg == MapDisplay.MAPS -> if (s.openApp != null) { s.openApp = null; Log.i("E60Apps", "aplikacja zamknięta – Mapy w kaflu") }
            pkg == packageName || pkg == "android" || pkg.startsWith("com.android.systemui") || pkg == "com.android.launcher3" -> {}
            s.openApp?.substringBefore('/') == pkg -> {}
            s.openApp != null -> { s.openApp = pkg; Log.i("E60Apps", "w aplikacji otwarta $pkg – zostaje pełny ekran") }
            android.os.SystemClock.uptimeMillis() - MapDisplay.lastFrontAt < 2500 -> {}   // Mapy właśnie wracają na wierzch
            android.os.SystemClock.uptimeMillis() - MapDisplay.connectedAt < 6000 -> {
                Log.i("E60Apps", "$pkg w kaflu mapy po połączeniu helpera – Mapy z powrotem"); MapDisplay.front(MapDisplay.MAPS)
            }
            else -> { s.openApp = pkg; Log.i("E60Apps", "$pkg sama weszła na ekran Map – pełny ekran") }
        }
    }

    /** Helper padł: Mapy (i otwarta aplikacja) wypadły z wirtualnego ekranu na ekran radia – launcher na wierzch. */
    private fun bringToFront() {
        if (!MapDisplay.connected.value) state.openApp = null
        // System przenosi zadania z zamkniętego wirtualnego ekranu z opóźnieniem – kilka prób.
        val h = android.os.Handler(mainLooper)
        for (delay in longArrayOf(0, 400, 1200, 3000)) h.postDelayed({
            if (hasWindowFocus()) return@postDelayed
            try {
                (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).moveTaskToFront(taskId, 0)
                Log.i("E60MapDisplay", "launcher na wierzch (po $delay ms)")
            } catch (e: Exception) { Log.w("E60MapDisplay", "moveTaskToFront: $e") }
        }, delay)
    }

    // --- Google Maps w prawym kaflu (MapWindow.kt) ---
    private var mapsOpenedAt = 0L
    private var mapsBounds: android.graphics.Rect? = null
    private var panel = 640

    /**
     * Otwiera Google Maps jako okno w prawym kaflu. Okno launchera nie przyjmuje fokusu
     * (FLAG_NOT_FOCUSABLE) – inaczej dotknięcie lewego kafla wysuwa launcher na wierzch i chowa mapę.
     * Skutek: klawisze gałki idą do Map (docelowo gałka z K-CAN, KnobDecoder). Bez Map / okien – MapLibre.
     */
    fun openMapsWindow(force: Boolean = false) {
        if (MapDisplay.connected.value || MapDisplay.waiting.value || !MapWindow.available(this) || panel >= 1280) return
        val now = android.os.SystemClock.uptimeMillis()
        val dm = resources.displayMetrics
        val b = MapWindow.tileBounds(dm.widthPixels, dm.heightPixels, MapWindow.statusBarHeight(this), panel)
        val resize = mapsBounds != null && mapsBounds != b
        if (!force && !resize && now - mapsOpenedAt < 3000) return
        mapsOpenedAt = now
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        mapsBounds = b
        if (resize) {
            // Otwarte okno nie zmieni rozmiaru przez ponowne otwarcie – na radiu (root) am task resize,
            // bez roota: ponowne otwarcie z CLEAR_TASK (na emulatorze okno zostaje w starym rozmiarze).
            Thread {
                val ok = MapWindow.resizeRoot(MapWindow.MAPS, b)
                runOnUiThread { MapWindow.open(this, MapWindow.MAPS, b, recreate = !ok) }
            }.start()
        } else MapWindow.open(this, MapWindow.MAPS, b)
    }

    /**
     * Szerokość panelu dla ekranu (panelWidth): mapa obok w pozostałej części, a przy panelu na cały ekran
     * okno Map chowa się pod launcherem (nasze zadanie na wierzch) i wraca po wyjściu z ekranu.
     */
    private fun applyPanel(w: Int) {
        val was = panel
        panel = w
        if (MapDisplay.connected.value || !MapWindow.available(this)) return
        if (w >= 1280) {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            getSystemService(android.app.ActivityManager::class.java).moveTaskToFront(taskId, 0)
        } else if (was != w || was >= 1280) openMapsWindow(force = true)
    }

    // onStart, nie onResume: otwarcie okna Map nie zatrzymuje launchera (nie ma pętli), a powrót
    // z pełnoekranowej aplikacji (Android Auto, ustawienia) – tak.
    override fun onStart() { super.onStart(); engine.started = true; if (ihka.enabled) { kcan.holdNormal = true; ihka.start() }; window.decorView.postDelayed({ openMapsWindow() }, 600) }

    /** Odczyt klimy wł. / wył.; startuje od razu tylko, gdy launcher jest widoczny (inaczej w onStart). */
    private fun setClimateRead(on: Boolean) {
        if (on == ihka.enabled) return
        ihka.enabled = on
        Log.i("E60Diag", "stały odczyt klimy: ${if (on) "włączony" else "wyłączony"}")
        if (!on) { ihka.stop(); kcan.holdNormal = engineHold || webastoHold; state.climate.setpointLive = false; state.climate.fanPct = -1 }
        else if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) { kcan.holdNormal = true; ihka.start() }
    }

    // holdNormal jest wspólne (jeden K-CAN na proces) – onStop starej aktywności przychodzi po onStart nowej
    override fun onStop() { super.onStop(); ihka.stop(); engine.started = false; if (canOwner === this) kcan.holdNormal = false }

    override fun onResume() { super.onResume(); media.start() }

    /**
     * Ostatnia muzyka po uruchomieniu radia (docs/09 punkt 23): raz na start Androida (licznik startów) i po
     * wybudzeniu radia z ACC (ekran gaśnie na postoju – jeśli wtedy grało, po włączeniu ekranu wznawiamy).
     * 10 s zwłoki: Bluetooth, aplikacje i EventCenter muszą wstać. Wyłączane w Ustawienia › Radio.
     */
    /**
     * Reguły powiadomień o stanie auta (docs/12, punkty 4–10), co 1 s na wątku głównym. Każda reguła ma klucz:
     * warunek spełniony → post (ten sam tekst nie pokazuje karty drugi raz), warunek minął → clear.
     */
    /**
     * Muzyka z telefonu przez BT radia (20.11.2026 w aucie): radio KSW przepuszcza BT tylko przy źródle Bluetooth –
     * przy źródle „aplikacja” (99, np. po YT Music) Play z telefonu od razu wracał na pauzę. Gdy telefon jest połączony,
     * źródło to 99, a w radiu nic nie gra od 4 s – launcher przełącza źródło na muzykę BT (CarData.sendMode 7, bez
     * otwierania aplikacji KSW). Radio FM i inne źródła KSW (inny numer) zostają w spokoju. Do tego tytuł z telefonu
     * na karcie muzyki (MediaRepo.bt, tekst z EventCenter).
     */
    private var btIdleSince = 0L
    private val btSource = object : Runnable {
        override fun run() {
            val m = car.sourceMode; val title = car.sourceTitle
            // czas z EventCenter: sekundy albo milisekundy (do potwierdzenia w logu E60Data „czas=”) – długość < 36000 = sekundy
            fun ms(v: Int?) = v?.toLong()?.let { if (it in 1..35_999) it * 1000 else it } ?: 0L
            // bez tytułu też (część telefonów nie wysyła metadanych) – inaczej kierownica i karta nie sterowałyby telefonem
            val btRaw = if ((m == CarData.SRC_BT || m == CarData.SRC_BTMUSIC) && (!title.isNullOrBlank() || (car.btStatus ?: 0) >= 2))
                NowPlaying(title?.takeIf { it.isNotBlank() } ?: "Muzyka z telefonu", car.sourceArtist.orEmpty(), "Telefon", null, car.sourcePlay != 2,
                    ms(car.sourceTot), ms(car.sourceCur), car.sourceReadAt, 1f) else null
            // BMW Link (docs/14): przy muzyce z telefonu przez BT – opis, okładka i aplikacja prosto z telefonu
            val ln = E60Link.now
            val bt = if (btRaw != null && E60Link.connected && ln != null && !ln.title.isNullOrBlank())
                NowPlaying(ln.title, ln.artist.orEmpty(), ln.app, ln.art, ln.playing, ln.durMs ?: 0L, ln.posMs ?: -1L, ln.at, 1f)
            else btRaw
            if (bt != media.bt) { media.bt = bt; media.syncPhoneSession() }
            val idle = m == 99 && (car.btStatus ?: 0) >= 2 && !media.anyPlaying()
            val now = android.os.SystemClock.uptimeMillis()
            when {
                !idle -> btIdleSince = 0
                btIdleSince == 0L -> btIdleSince = now
                now - btIdleSince > 4000 -> {
                    btIdleSince = 0; car.sendMode(CarData.SRC_BTMUSIC)
                    Log.i("E60Media", "nic nie gra, telefon połączony – źródło radia: muzyka BT")
                }
            }
            knobHandler.postDelayed(this, 1000)
        }
    }

    // --- ekran postoju (ParkScreen.kt, docs/09 8s): tylko stan silnika ---
    /** Który wariant ekranu postoju pokazać (stan Compose – czytany w parkData). */
    private var parkMode by mutableStateOf(Park.HELLO)
    /** Stan silnika po ustabilizowaniu (2 s), null = jeszcze nie wiadomo od startu / wybudzenia radia. */
    private var engineRunning: Boolean? = null
    private var engineCandidate: Boolean? = null
    private var engineCandidateSince = 0L
    /** Od kiedy liczymy „radio wstało” (start launchera albo wybudzenie ekranu). */
    private var parkWindowFrom = android.os.SystemClock.uptimeMillis()

    /** Co sekundę (noteRules): przejścia silnika → ekran postoju. Obroty z K-CAN (0x0AA), zapasowo z EventCenter. */
    private fun parkTick() {
        val rpm = EngineLive.rpm ?: car.rpm ?: return
        val running = rpm > 300
        val now = android.os.SystemClock.uptimeMillis()
        if (running != engineCandidate) { engineCandidate = running; engineCandidateSince = now; return }
        if (now - engineCandidateSince < 2_000) return
        val prev = engineRunning
        if (prev == running) return
        engineRunning = running
        Log.i("E60Park", "silnik: ${if (running) "pracuje" else "nie pracuje"} (wcześniej $prev, obroty $rpm)")
        when {
            running -> if (state.sub == Sub.PARK) state.sub = null          // odpalenie – koniec powitania / pożegnania
            prev == null && now - parkWindowFrom < 120_000 -> showPark(Park.HELLO)   // radio wstało, silnik stoi
            prev == true -> showPark(Park.BYE)                                // zgaszony, kluczyk jeszcze w stacyjce
        }
    }

    private fun showPark(p: Park) {
        if (state.openApp != null) return
        Log.i("E60Park", "ekran postoju: $p")
        parkMode = p; state.musicFocus = false; state.mapFocus = false; state.open(Sub.PARK)
    }

    /** Dane ekranu postoju (FigCraft „Postój – wsiadanie / wysiadanie”). */
    private fun parkData(s: AppState): ParkData {
        val u = UnitPrefs.current
        val now = System.currentTimeMillis()
        val cal = java.util.Calendar.getInstance()
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val webasto = s.climate.webastoText(nowMin)
        val range = car.rangeKm?.let { Math.round(u.dist(it.toDouble())).toString() } ?: "–"
        return if (parkMode == Park.HELLO) {
            val date = java.text.SimpleDateFormat("EEE, d MMMM", java.util.Locale("pl")).format(java.util.Date(now))
                .replaceFirstChar { it.uppercase() }
            val oil = computer.oilC
            val out = car.outsideTemp
            val ccList = cc.active
            ParkData(
                title = greeting(cal.get(java.util.Calendar.HOUR_OF_DAY)),
                subtitle = "$date · ${u.time(now)}",
                stats = listOf(
                    Triple("Zasięg", range, u.distUnit),
                    Triple("Paliwo", car.fuel?.toString() ?: "–", "l"),
                    Triple("Olej", oil?.let { Math.round(u.temp(it.toFloat())).toString() } ?: "–",
                        (if (u.fahrenheit) "°F" else "°C") + if (oil != null && oil < DockPills.OIL_WARM) " · zimny" else ""),
                    Triple("Webasto", webasto, ""),
                ),
                warning = when {
                    // FigCraft „Akumulator – ekran postoju przy wsiadaniu”: napięcie poniżej normy przed wszystkim innym
                    computer.batteryAlert.level != Battery.Level.NONE -> "${computer.batteryAlert.pill} – niskie napięcie, uruchom silnik"
                    out != null && out <= DockPills.ICE_BELOW -> "Możliwe oblodzenie – na zewnątrz ${Math.round(u.temp(out))}°"
                    ccList.isNotEmpty() -> ccList.first().title
                    else -> null
                },
                footer = listOfNotNull(
                    if (computer.batteryAlert.level != Battery.Level.NONE) "Norma na postoju 12,4–12,8 V" else null,
                    Weather.summary(),
                    if (ccList.isEmpty()) "Check Control: brak komunikatów" else "Check Control: ${ccList.size}",
                ).joinToString(" · "),
            )
        } else {
            val t = computer.values(car.rangeKm)
            ParkData(
                title = "Do zobaczenia",
                subtitle = "Silnik wyłączony · ${u.time(now)}",
                stats = listOf(
                    Triple("Dystans", t.distance, u.distUnit), Triple("Czas jazdy", t.duration, "h"),
                    Triple("Średnie spalanie", t.consumption, u.consUnit), Triple("Zasięg", t.range, u.distUnit),
                ),
                warning = if (car.lights == true) "Światła mijania włączone" else null,
                footer = "Webasto: $webasto",
            )
        }
    }

    private val noteRules = object : Runnable {
        private var iceShown = false
        private var rangeShown = false
        override fun run() {
            if (canOwner === this@MainActivity) LauncherTakeover.knob(this@MainActivity,
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                    android.os.SystemClock.uptimeMillis() - lastCanAt < CAN_ALIVE_MS)
            parkTick()
            val v = car.speed ?: 0
            Notifier.speed = v
            fun rule(key: String, on: Boolean, n: () -> Note) { if (on) Notifier.post(n()) else Notifier.clear(key) }
            // Adapter K-CAN nie odpowiada (autor, 20.11.2026): 20 s bez ramek, po 40 s od startu launchera (radio wstaje z zapłonem,
            // więc cisza = adapter głuchy albo odpięty). Znika, gdy ramki wrócą.
            val canDead = !emulatorKnob && android.os.SystemClock.uptimeMillis() - startedAt > 40_000 && android.os.SystemClock.uptimeMillis() - lastCanAt > 20_000
            if (canDead && Notifier.notes.none { it.key == "car:kcan" }) {
                Log.w("E60Can", "powiadomienie: adapter K-CAN nie odpowiada")
                Notifier.post(Note("car:kcan", NZone.CAR, NLevel.YELLOW, "Adapter K-CAN nie odpowiada",
                    "Gałka działa przez radio, klima i dane auta nie. Wyjmij i włóż CANable albo uruchom radio ponownie.", keep = true))
            } else if (!canDead && Notifier.notes.any { it.key == "car:kcan" }) Notifier.clear("car:kcan")
            val doors = body.doors
            val open = listOf("kierowcy", "pasażera", "lewe tylne", "prawe tylne").filterIndexed { i, _ -> doors.getOrElse(i) { false } }
            rule("car:drzwi", v > 5 && open.isNotEmpty()) {
                Note("car:drzwi", NZone.CAR, NLevel.RED, "Otwarte drzwi ${open.joinToString(", ")}", "Auto jest w ruchu", keep = true)
            }
            rule("car:reczny", v > 5 && car.handbrake == true) {
                Note("car:reczny", NZone.CAR, NLevel.YELLOW, "Zaciągnięty hamulec ręczny", "Zwolnij przed jazdą", keep = true)
            }
            val oil = computer.oilC ?: 0; val cool = computer.coolantC ?: 0
            rule("car:temp", oil >= 130 || cool >= 115) {
                Note("car:temp", NZone.CAR, NLevel.RED, "Silnik za gorący", "Olej $oil °C · płyn $cool °C – jedź spokojnie", keep = true)
            }
            val out = car.outsideTemp
            if (out != null && out <= 3f && !iceShown) {
                iceShown = true
                Notifier.post(Note("car:lod", NZone.CAR, NLevel.YELLOW, "Możliwe oblodzenie", "Na zewnątrz ${"%.0f".format(out)} °C",
                    showMs = Notifier.CAR_YELLOW_MS))
            }
            val range = car.rangeKm
            if (range != null && range in 1..49 && !rangeShown) {
                rangeShown = true
                Notifier.post(Note("car:paliwo", NZone.CAR, NLevel.YELLOW, "Niski poziom paliwa", "Zasięg $range km",
                    showMs = Notifier.CAR_YELLOW_MS, keep = true))
            }
            if (range != null && range >= 80) { rangeShown = false; Notifier.clear("car:paliwo") }
            knobHandler.postDelayed(this, 1000)
        }
    }

    private fun startMusicResume() {
        fun enabled() = state.settings.get(K_MUSIC_RESUME, 0) == 0
        fun resume(why: String) = knobHandler.postDelayed({
            if (enabled()) Log.i("E60Media", "wznowienie ($why): ${media.resumeLast()}")
        }, 10_000)
        val boot = android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
        val prefs = getSharedPreferences("muzyka", MODE_PRIVATE)
        if (boot != prefs.getInt("start", -2)) { prefs.edit().putInt("start", boot).apply(); resume("start radia $boot") }
        var playingAtOff = false
        musicScreen = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> playingAtOff = media.anyPlaying() || media.now?.playing == true
                    Intent.ACTION_SCREEN_ON -> {
                        // wybudzenie radia (ACC) = nowe „radio wstało” dla ekranu postoju
                        engineRunning = null; engineCandidate = null; parkWindowFrom = android.os.SystemClock.uptimeMillis()
                        if (playingAtOff) { playingAtOff = false; resume("wybudzenie") }
                    }
                }
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(this, musicScreen,
            android.content.IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) },
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    private var musicScreen: android.content.BroadcastReceiver? = null
    override fun onPause() {
        super.onPause(); media.stop(); computer.save()
        if (canOwner === this) LauncherTakeover.knob(this, false)   // inna aplikacja na wierzchu – gałka znów przez EventCenter
    }
    override fun onDestroy() {
        mapDebug?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        diagDebug?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        panelDebug?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        browseDebug?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        knobDebug?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        updateDebug?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        noteDebug?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        musicScreen?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        // reguły powiadomień i inne zadania tej instancji – inaczej stara (zamknięta) instancja dalej co sekundę
        // sprawdza swój zatrzymany K-CAN i miga „Adapter K-CAN nie odpowiada” (radio 21.11.2026)
        knobHandler.removeCallbacksAndMessages(null)
        // K-CAN zostaje otwarty (jeden na proces) – tylko odpinamy tę instancję od ramek
        if (canOwner === this) { canOwner = null; kcan.holdNormal = false }
        try { (getSystemService(LOCATION_SERVICE) as android.location.LocationManager).removeUpdates(gpsListener) } catch (_: Exception) {}
        computer.save(); car.release(); cc.stop(); super.onDestroy()
    }

    companion object {
        /** Połączenie K-CAN wspólne dla procesu (patrz onCreate). */
        private var sharedKcan: KCanLink? = null
        /** Aktywność, która dostaje ramki – zawsze najnowsza (onCreate nowej przychodzi przed onDestroy starej). */
        @Volatile var canOwner: MainActivity? = null
            private set
        /**
         * Ostatnia ramka K-CAN – wspólna dla procesu. Radio 24.11.2026: dwie aktywności naraz (HomeAlias + MainActivity
         * z `am start`) – ramki dostawała tylko jedna, druga co sekundę wystawiała „Adapter K-CAN nie odpowiada”,
         * a pierwsza je kasowała (miganie).
         */
        @Volatile private var lastCanAt = 0L
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        state.screen = Screen.START // przycisk HOME wraca na Start (zamyka też podstronę)
    }

    private fun openAndroidAuto() {
        val candidates = listOf(
            "com.zjinnova.zlink", "com.zjinnova.zlink.android", // ZLink na radiu
            "com.google.android.projection.gearhead",          // Android Auto na telefonie
        )
        val intent = candidates.firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }
        if (intent == null) { Toast.makeText(this, "Brak ZLink / Android Auto", Toast.LENGTH_SHORT).show(); return }
        // jak z ekranu Aplikacje: nad dockiem na wirtualnym ekranie (autor 24.11.2026), bez helpera – cały ekran
        val c = intent.component
        if (c != null) openApp(state, c.packageName, c.className) else startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * Na ekranie głównym pojawiła się inna aplikacja (otwarta przez inną aplikację, powiadomienie systemowe, ZLink –
     * autor 24.11.2026: ma być jak z ekranu Aplikacje). Przenosimy tylko aplikacje z listy Aplikacje (bez systemowych
     * KSW: kamera, okno BT, tryb CCC zostają na całym ekranie) – helper przesuwa zadanie bez restartu (move-stack).
     */
    private fun onMainDisplayTop(pkg: String) {
        if (!shouldMoveOverDock(pkg, packageName, AppCatalog.apps.filterNot { it.system }.map { it.pkg }.toSet())) return
        val c = packageManager.getLaunchIntentForPackage(pkg)?.component
        Log.i("E60Apps", "$pkg otwarta na ekranie głównym – przenoszę nad dock")
        state.openApp = c?.let { "${it.packageName}/${it.className}" } ?: pkg
        MapDisplay.front(pkg)
    }

    /** Aplikacja po nazwie pakietu (powiadomienie, ◆ / ✱) – tak samo jak z ekranu Aplikacje, nad dockiem. */
    fun openPackage(pkg: String) {
        val c = packageManager.getLaunchIntentForPackage(pkg)?.component ?: run { Log.w("E60Apps", "brak aktywności startowej $pkg"); return }
        openApp(state, c.packageName, c.className)
    }
}

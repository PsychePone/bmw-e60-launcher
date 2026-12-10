package pl.grabiec.e60launcher

import kotlin.math.roundToInt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Screen { START, KOMFORT, AUTO, APPS, /** Telefon przez Bluetooth KSW (PhoneScreen.kt) – karta M 760 obok mapy. */ PHONE }

/** Podstrona otwarta w obrębie ekranu z docka. Dock dalej podświetla ekran-rodzica. */
enum class Sub(val parent: Screen) {
    SEAT_DRIVER(Screen.KOMFORT),
    SEAT_PASS(Screen.KOMFORT),
    /** Komfort › Webasto (WebastoScreen.kt) – cały ekran. */
    WEBASTO(Screen.KOMFORT),
    /** Komfort › Webasto › Diagnostyka (WebastoDiagScreen.kt). */
    WEBASTO_DIAG(Screen.KOMFORT),
    AUTO_SETTINGS(Screen.AUTO),
    AUTO_COMPUTER(Screen.AUTO),
    AUTO_SERVICE(Screen.AUTO),
    /** Auto › Serwis › Błędy sterowników (DtcScreen.kt). */
    AUTO_DTC(Screen.AUTO),
    /** Ekran Sport: obroty, moc, moment, temperatury (Sport.kt). */
    AUTO_SPORT(Screen.AUTO),
    /** Radio FM / AM (tuner KSW), RadioScreen.kt – rozmiar M obok mapy. */
    RADIO(Screen.START),
    /** Ekran postoju z autem 3D – „Dzień dobry” / „Do zobaczenia” (ParkScreen.kt), cały ekran nad dockiem. */
    PARK(Screen.START),
}

/** Stan klimy – na razie atrapa; docelowo z CAN/CCC. */
class Climate {
    var auto by mutableStateOf(false)
    /** Intensywność AUTO (CCC: Automatic programmes): 0 łagodna, 1 średnia, 2 mocna. */
    var autoIntensity by mutableIntStateOf(1)
    var fan by mutableIntStateOf(3)          // 0..5
    // Rozdział nawiewu jak w CCC (Air distribution): 11 położeń, 0..VENT_MAX.
    var ventWindshield by mutableIntStateOf(2)
    var ventFaceDriver by mutableIntStateOf(6)
    var ventFeetDriver by mutableIntStateOf(4)
    var ventFacePass by mutableIntStateOf(4)
    var ventFeetPass by mutableIntStateOf(4)
    /** Temperatura środkowego nawiewu względem strefy (CCC: cieplej / zimniej), -4..+4. */
    var ventCenterTemp by mutableIntStateOf(0)
    var seatDriver by mutableIntStateOf(2)   // 0..3
    var seatPass by mutableIntStateOf(0)
    // 0 = oparcie, 1 = siedzisko; CCC ma 15 położeń (Seat-heating distribution), patrz SEAT_STEPS
    var seatBalanceDriver by mutableStateOf(9f / 14f)
    var seatBalancePass by mutableStateOf(0.5f)
    var ac by mutableStateOf(true)
    var recirc by mutableStateOf(false)
    var rearDefrost by mutableStateOf(false)
    var maxDefrost by mutableStateOf(false)
    var tempDriver by mutableStateOf(21.5f)
    var tempPass by mutableStateOf(21.5f)
    var webastoTime by mutableStateOf("07:15")

    // --- stan z K-CAN (KCanDecode.kt) ---
    /** true, gdy przyszła choć jedna ramka klimy z auta: od tej chwili stan jest prawdziwy. */
    var live by mutableStateOf(false)
    /** Nastawy temperatur przyszły z panelu klimy (diagnostyka IHKA, IhkaPoller) – od tej chwili prawdziwe. */
    var setpointLive by mutableStateOf(false)
    /** Dmuchawa z IHKA w % (0..100), -1 = nieznana. */
    var fanPct by mutableIntStateOf(-1)
    /** AUTO dmuchawy z IHKA (LID 03 B3 bit 0x80). */
    var fanAuto by mutableStateOf(false)
    /**
     * AUTO jak lampka na panelu: rozdział nawiewu w AUTO (0x2E6) i – gdy znamy odczyt z IHKA – dmuchawa w AUTO.
     * Ręczna zmiana dmuchawy gasi AUTO na panelu, a rozdział nawiewu zostaje w AUTO (Piotr, 19.11.2026).
     */
    val autoFull get() = auto && (fanPct < 0 || fanAuto)
    /** Klima włączona (OFF na panelu = false). */
    var on by mutableStateOf(true)
    /** Tryb MAX (maksymalne chłodzenie). */
    var maxCool by mutableStateOf(false)
    /** Obieg zamknięty automatyczny (AUC, czujnik zanieczyszczeń); `recirc` = na stałe. */
    var recircAuto by mutableStateOf(false)
    /** Wentylacja postojowa (Webasto „Independent ventilation") pracuje. */
    var webastoVent by mutableStateOf(false)
    /** Ogrzewanie postojowe pracuje – z `0x2F0` B0 bity 0–1 (hipoteza, tylko wentylację widzieliśmy w nagraniu). */
    var webastoHeat by mutableStateOf(false)
    /** Ostatnie polecenie Webasto z launchera – czekamy na potwierdzenie w `0x2F0` (WebastoAck). */
    data class WebastoTarget(val heat: Boolean, val on: Boolean, val at: Long)
    var webastoTarget by mutableStateOf<WebastoTarget?>(null)
    /** Webasto pracuje (wentylacja albo grzanie). */
    val webastoOn get() = webastoVent || webastoHeat
    /** Timery Webasto: godzina i wł./wył. – znane dopiero po zmianie w CCC. */
    var timer1 by mutableStateOf<Pair<String, Boolean>?>(null)
    var timer2 by mutableStateOf<Pair<String, Boolean>?>(null)

    /** Po ręcznej zmianie klima przechodzi w MANUAL (jak w IHKA). */
    fun manual(block: Climate.() -> Unit) { auto = false; block() }

    companion object {
        const val VENT_MAX = 10
        const val CENTER_TEMP_MAX = 4   // 9 położeń, sprawdzone w aucie (docs/sesje/2026-11-18-ccc-klima.md)
        const val SEAT_STEPS = 15
        /** Stopnie dmuchawy na panelu IHKA. */
        const val FAN_STEPS = 9

        /** Procent dmuchawy z IHKA → stopień panelu 0..9 (zmierzone: 1. = 21 %, 9. = 100 %, liniowo). */
        fun fanStep(pct: Int): Int = if (pct <= 0) 0 else (((pct - 21) / 9.875f).roundToInt() + 1).coerceIn(1, FAN_STEPS)

        /** Następne położenie przy kliknięciu: 0, 1 … max, 0 … */
        fun nextVent(v: Int) = (v + 1) % (VENT_MAX + 1)

        /** Środkowy nawiew przy kliknięciu: 0, +1 … +4, -4 … -1, 0. */
        fun nextCenterTemp(v: Int) = if (v >= CENTER_TEMP_MAX) -CENTER_TEMP_MAX else v + 1

        /** Rozkład grzania fotela dociągnięty do jednego z 15 położeń CCC. */
        fun snapSeat(v: Float): Float = Math.round(v.coerceIn(0f, 1f) * (SEAT_STEPS - 1)) / (SEAT_STEPS - 1).toFloat()
    }
}

/**
 * Szerokość lewego panelu na danym ekranie, w px FigCrafta (ekran 1280). Okno mapy zajmuje resztę
 * (Piotr, 18.11.2026: „szerokość wg ekranu”). 1280 = cały ekran, okno mapy schowane.
 * Nowe szerokości z FigCrafta wpisywać tutaj – ekran musi być zaprojektowany na tę szerokość.
 */
fun panelWidth(screen: Screen, sub: Sub?, openApp: String? = null, musicFocus: Boolean = false, mapFocus: Boolean = false): Int = when {
    openApp != null -> 0                 // aplikacja na pełnym ekranie nad dockiem (wirtualny ekran, docs/09 14d)
    screen == Screen.START && musicFocus && sub == null -> 760   // fokus na muzyce: karta rośnie, mapa się zwęża
    (screen == Screen.AUTO || screen == Screen.KOMFORT) && mapFocus && sub == null -> 416   // fokus na nawigacji: karta maleje, mapa rośnie
    // Szerokości jak w ramkach sprzed układu z mapą (FigCraft „nieaktualne” / „main design”, Piotr 18.11.2026):
    sub == Sub.SEAT_DRIVER || sub == Sub.SEAT_PASS -> 760   // fotel: karta 743, jak Komfort
    sub == Sub.RADIO -> 760                                 // Radio – M (FigCraft), mapa obok
    sub != null -> 1280                // pozostałe podstrony: panel 1248 – cały ekran, mapa schowana
    screen == Screen.APPS -> 1280      // lista aplikacji na cały ekran
    screen == Screen.START -> 416      // karta muzyki 16..416
    else -> 760                        // Komfort, Auto: karta 743 (16..759)
}

class AppState {
    private var _screen by mutableStateOf(Screen.START)
    /** Zmiana ekranu z docka zamyka podstronę. */
    var screen: Screen
        get() = _screen
        set(v) { _screen = v; sub = null; openApp = null; musicFocus = false; mapFocus = false }
    var sub by mutableStateOf<Sub?>(null)
    /**
     * Aplikacja otwarta z ekranu Aplikacje („pakiet/klasa”), pokazana na wirtualnym ekranie na całą szerokość
     * nad dockiem (dock zawsze widoczny). null = zwykły ekran launchera. Zmiana ekranu z docka zamyka widok.
     */
    var openApp by mutableStateOf<String?>(null)
    /** Fokus na karcie muzyki na Starcie (klik w kartę albo fokus gałki): karta 760 zamiast 416 (Piotr, 19.11.2026). */
    var musicFocus by mutableStateOf(false)
    /** Menu skrótu w docku (przytrzymanie): klucz „pakiet/klasa” i położenie kafla (jednostki projektu). */
    var dockMenu by mutableStateOf<Pair<String, androidx.compose.ui.geometry.Rect>?>(null)
    /** Fokus na nawigacji (dotknięcie mapy) na ekranach z kartą obok mapy – dziś Auto: karta 416 zamiast 760. */
    var mapFocus by mutableStateOf(false)
    val climate = Climate()
    val settings = CarSettings()
    /** Zakładka podstrony Komputer: 0 podróż, 1 limit, 2 stoper. */
    var computerTab by mutableIntStateOf(0)
    /** Sterowanie autem przez K-CAN (KCanControl.kt); null bez launchera na radiu (Paparazzi). */
    var control: KCanControl? = null

    fun open(s: Sub) { _screen = s.parent; sub = s }
}

/** Temperatura strefy – z auta jej nie znamy (nie ma jej na K-CAN), więc przy stanie z auta kreska. */
fun Climate.tempText(t: Float): String = if (live && !setpointLive) "–" else formatTemp(t)

/** Pigułka trybu: OFF z auta (klima wyłączona), inaczej AUTO / MANUAL. */
/** Pigułka trybu na Komforcie (Piotr, 20.11.2026: OFF = nawiew przygaszony, MAX = pigułka w akcencie). */
fun Climate.modeLabel(): String = when { live && !on -> "OFF"; live && maxCool -> "MAX"; autoFull -> "AUTO"; else -> "MANUAL" }

/** Klima wyłączona z panelu (OFF) – nawiew na Komforcie przygaszony, fotele i Webasto dalej aktywne. */
val Climate.offFromPanel get() = live && !on

/**
 * Napis przy ikonie Webasto. Z auta: najbliższy włączony timer, „wył.”, gdy oba znane i wyłączone,
 * „–”, gdy jeszcze nic nie wiadomo (timery przychodzą tylko przy zmianie w CCC; ostatnie są zapamiętane).
 */
fun Climate.webastoText(nowMin: Int): String {
    if (!live && timer1 == null && timer2 == null) return webastoTime
    val on = listOfNotNull(timer1, timer2).filter { it.second }.map { it.first }
    if (on.isEmpty()) return if (timer1 != null || timer2 != null) "wył." else "–"
    fun mins(t: String) = t.split(':').let { it[0].toInt() * 60 + it[1].toInt() }
    return on.minBy { (mins(it) - nowMin + 1440) % 1440 }
}

/** Temperatura podana w °C, wyświetlana w jednostce z Ustawień. */
fun formatTemp(t: Float, units: Units = UnitPrefs.current): String =
    String.format(java.util.Locale.forLanguageTag("pl-PL"), "%.1f°", units.temp(t))

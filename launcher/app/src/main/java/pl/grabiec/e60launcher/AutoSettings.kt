package pl.grabiec.e60launcher

import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.size
import androidx.activity.compose.BackHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Alignment
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/*
 * Podstrona Auto › Ustawienia (FigCraft: ramki „Auto › Ustawienia – <kategoria>").
 *
 * Kategorie wg menu CCC (docs/08, 18.11.2026).
 * STAN (19.11.2026): wartości zapisują się na stałe (SharedPreferences „ustawienia").
 * Działa: Aplikacje radia, jednostki i formaty w launcherze (Units.kt), motyw (Theme.kt).
 * Ustawienia auta (światła, zamki, HDC, RPA, klawisze) i jednostki w liczniku czekają na
 * nadawanie po K-CAN; Radio (RDS, TP) – na tuner KSW. Pełna tabela: docs/09, punkt 14a.
 */

/** Element szczegółów kategorii. `key` = klucz wartości w [CarSettings]. */
sealed interface SettingItem {
    data class Label(val text: String) : SettingItem
    data class Desc(val text: String) : SettingItem
    /** Grupa jednokrotnego wyboru. */
    data class Options(val key: String, val options: List<String>, val default: Int = 0) : SettingItem
    /** Wiersze; klik przełącza na następną wartość z listy. */
    data class Rows(val rows: List<Row>) : SettingItem
    data class Row(val label: String, val key: String, val values: List<String>, val default: Int = 0)
    /** Wiersz tylko do odczytu, wartość liczona przy wyświetlaniu (np. godzina). */
    data class Value(val label: String, val value: () -> String) : SettingItem
    /** Akcja na aucie; do czasu K-CAN tylko komunikat. */
    data class Action(val label: String) : SettingItem
    /** Skróty do aplikacji radia: (etykieta, kandydaci na pakiet; pusty = ustawienia Androida). */
    data class Apps(val apps: List<Pair<String, List<String>>>) : SettingItem
    /** Aktualizacja launchera z GitHub Releases (Updater.kt). */
    data object Update : SettingItem
    /** Eksport / import ustawień do pliku (SettingsBackup.kt). */
    data object Backup : SettingItem
    /** Logi systemu zapisywane na dysk (logpersist) – przyczyny samoczynnych restartów radia. */
    data object Logs : SettingItem
    /** Telefon i parowanie przez aplikację Bluetooth KSW (Phone.kt, FigCraft „Auto › Ustawienia – Bluetooth”). */
    data object Bluetooth : SettingItem
    /** BMW Link – telefon, parowanie (E60Link.kt, FigCraft „Auto › Ustawienia – BMW Link”). */
    data object Link : SettingItem
    /** RPA: stan kalibracji i zerowanie przez diagnostykę DSC (Rpa.kt). */
    data object Rpa : SettingItem
}

data class SettingCategory(val name: String, val items: List<SettingItem>)

private val ON_OFF = listOf("Wł.", "Wył.")
private val OFF_ON = listOf("Wył.", "Wł.")

/**
 * Funkcje klawiszy ◆ i ✱ na kierownicy w launcherze (autor, 20.11.2026: do wyboru w Ustawieniach). Launcher widzi
 * klawisze na K-CAN (0x1D6 B1: ◆ = 0x40, ✱ = 0x10) – MainActivity.onWheelKey. CCC dalej robi swoją funkcję z menu
 * auta, więc w CCC najlepiej ustawić coś, co nic nie robi (np. głos nawigacji – auto nie ma płyty nawigacji).
 * autor 24.11.2026: lista = fabryczne, które launcher umie zrobić sam (wyciszenie, ekran wył., telefon) + nasze
 * + „Funkcja CCC” (launcher nic nie robi, działa przypisanie z CCC – recyrkulacja, HDC). Kolejność = zapisany
 * indeks w Ustawieniach: nowe pozycje tylko na końcu. Webasto i fotel nadają na K-CAN (ID już w TX_ALLOWED).
 */
val WHEEL_KEYS = listOf("Nic", "Wyciszenie", "Odtwórz / pauza", "Mapa", "Komputer", "Sport", "Kamera",
    "Funkcja CCC", "Ekran wył.", "Telefon", "Następny utwór", "Asystent Google", "Motyw jasny / ciemny",
    "Wentylacja Webasto", "Grzanie fotela kierowcy")
const val K_WHEEL_ROMB = "klawisz_romb_l"
const val K_WHEEL_STAR = "klawisz_gwiazdka_l"

/*
 * Kategorie wg menu oryginalnego CCC tego auta (zdjęcia w FigCraft „diagramy", docs/08).
 * Intensywność AUTO jest na ekranie Komfort, nie tutaj (w CCC to menu klimy).
 */
val SETTING_CATEGORIES = listOf(
    SettingCategory("Wygląd", listOf(
        SettingItem.Label("Motyw"),
        SettingItem.Options("motyw", listOf("Ciemny", "Jasny", "Automatyczny")),
        SettingItem.Desc("Automatyczny przełącza motyw razem ze światłami auta."),
        SettingItem.Label("Auto na ekranie"),
        SettingItem.Rows(listOf(
            SettingItem.Row("Lakier", "lakier", listOf("Szampan")),
            SettingItem.Row("Felgi", "felgi", listOf("Seryjne")),
            SettingItem.Row("Zderzaki", "zderzaki", listOf("Seryjne")),
        )),
        // Autor, 20.11.2026: pigułka z temperaturą oleju w docku – z wyborem, czy i co ma się tam pokazywać (DockPills)
        SettingItem.Label("Pigułki w docku"),
        SettingItem.Desc("Małe pigułki obok temperatury w docku – pokazują się tylko wtedy, gdy warunek jest spełniony."),
        SettingItem.Rows(listOf(
            SettingItem.Row("Pokazuj pigułki w docku", DockPills.K_ON, ON_OFF),
            SettingItem.Row("Temperatura oleju", DockPills.K_OIL, DockPills.WARMUP, 1),
            SettingItem.Row("Oblodzenie (temperatura zewnętrzna)", DockPills.K_ICE, DockPills.ICE, 1),
            SettingItem.Row("Zasięg", DockPills.K_RANGE, DockPills.RANGE, 1),
            SettingItem.Row("Temperatura płynu chłodzącego", DockPills.K_COOLANT, DockPills.WARMUP, 0),
            SettingItem.Row("Pogoda", DockPills.K_WEATHER, DockPills.WEATHER, 1),
        )),
    )),
    SettingCategory("Jednostki", listOf(
        SettingItem.Label("Odległość"), SettingItem.Options("odleglosc", listOf("km", "mile")),
        SettingItem.Label("Temperatura"), SettingItem.Options("temperatura", listOf("°C", "°F")),
        SettingItem.Label("Zużycie paliwa"), SettingItem.Options("zuzycie", listOf("l/100 km", "km/l", "mpg (US)", "mpg (UK)")),
        // Ciśnienie usunięte (19.11.2026): auto nie ma TPMS, nic w launcherze go nie pokazuje.
        SettingItem.Desc("Na razie tylko w launcherze. Zegary auta – po podłączeniu nadawania przez K-CAN."),
    )),
    SettingCategory("Światła", listOf(
        SettingItem.Rows(listOf(
            // wartości z nagrania K-CAN (0x3DC B1 = sekundy: 0 / 10 / 20 / 30), docs/sesje/2026-11-18-mapa.md
            SettingItem.Row("Światła odprowadzające", "swiatla_odprowadzajace2", listOf("Wył.", "10 s", "20 s", "30 s"), 2),
            SettingItem.Row("Potrójne mignięcie kierunkowskazu", "kierunkowskaz", ON_OFF),
            SettingItem.Row("Światła dzienne", "swiatla_dzienne", OFF_ON),
        )),
        SettingItem.Desc("Światła odprowadzające włączasz mignięciem drogowymi po wyłączeniu silnika. Stan czytany z auta; zmiana z launchera po teście w aucie – do tego czasu w CCC."),
    )),
    SettingCategory("Zamki", listOf(
        SettingItem.Label("Pilot otwiera najpierw"),
        SettingItem.Options("otwieranie", listOf("Drzwi kierowcy", "Wszystkie drzwi"), 1),
        SettingItem.Rows(listOf(
            SettingItem.Row("Zamykanie po ruszeniu", "zamykanie_ruszenie", ON_OFF),
            SettingItem.Row("Zamknij, gdy nikt nie otworzył drzwi", "zamykanie_bez_otwarcia", OFF_ON),
            SettingItem.Row("Mignięcie przy zamknięciu", "mign_zamkniecie", ON_OFF),
            SettingItem.Row("Mignięcie przy otwarciu", "mign_otwarcie", ON_OFF),
        )),
        SettingItem.Desc("Stan czytany z auta; zmiana z launchera po teście w aucie – do tego czasu w CCC."),
    )),
    SettingCategory("Opony", listOf(
        SettingItem.Rpa,
        SettingItem.Desc("Po dopompowaniu opon albo zmianie koła. Tylko na postoju, z włączonym zapłonem lub silnikiem. Potem auto uczy się ciśnienia w czasie jazdy (kalibracja kończy się po kilkudziesięciu minutach jazdy w różnych prędkościach)."),
    )),
    SettingCategory("Klawisze na kierownicy", listOf(
        SettingItem.Rows(listOf(
            SettingItem.Row("Klawisz ◆", K_WHEEL_ROMB, WHEEL_KEYS, 0),
            SettingItem.Row("Klawisz ✱", K_WHEEL_STAR, WHEEL_KEYS, 0),
        )),
        SettingItem.Desc("Funkcję wykonuje launcher. CCC dalej robi to, co ustawiono w menu auta – przy funkcji launchera wybierz tam coś, co nic nie robi (np. głos nawigacji). „Funkcja CCC” – launcher nic nie robi, działa to, co ustawiono w CCC (np. recyrkulacja)."),
    )),
    SettingCategory("Jazda", listOf(
        SettingItem.Rows(listOf(SettingItem.Row("Asystent zjazdu ze wzniesienia (HDC)", "hdc", OFF_ON))),
        // Autor, 07.12.2026: temperatura skrzyni, napięcie i poziom oleju z diagnostyki (EnginePoller, docs/15)
        SettingItem.Rows(listOf(SettingItem.Row("Odczyt silnika i skrzyni na ekranie Sport", CarSettings.K_ENGINE_READ, OFF_ON))),
        SettingItem.Desc("Gdy ekran Sport jest otwarty, launcher co 2 s pyta silnik i skrzynię o temperaturę oleju skrzyni, napięcie i poziom oleju. Nadawanie na K-CAN potrafiło dawać fałszywe „drzwi otwarte” – jeśli to wróci, wyłącz."),
    )),
    // Autor, 19.11.2026: odczyt klimy do przełączania w trakcie jazdy (IhkaPoller, docs/07, docs/09 punkt 2a)
    SettingCategory("Klimatyzacja", listOf(
        SettingItem.Rows(listOf(SettingItem.Row("Odczyt temperatur i dmuchawy z panelu klimy", CarSettings.K_CLIMATE_READ, OFF_ON))),
        SettingItem.Desc("Launcher co pół sekundy pyta panel klimy o nastawy i dmuchawę. Przy włączonym odczycie moduły auta potrafiły widzieć otwarte drzwi pasażera (kamera 360 się włączała) – jeśli to wróci, wyłącz."),
    )),
    SettingCategory("Zegar i data", listOf(
        SettingItem.Value("Godzina") { UnitPrefs.current.time(System.currentTimeMillis()) },
        SettingItem.Value("Data") { UnitPrefs.current.date(System.currentTimeMillis()) },
        // Autor, 19.11.2026: wyrównywanie zegara auta z Androida do wyłączenia (MainActivity.syncClock)
        SettingItem.Rows(listOf(SettingItem.Row("Ustawiaj zegar auta z Androida", CarSettings.K_CLOCK_SYNC, ON_OFF))),
        SettingItem.Label("Format godziny"), SettingItem.Options("format_godziny", listOf("24 h", "12 h")),
        SettingItem.Label("Format daty"), SettingItem.Options("format_daty", listOf("DD.MM", "MM.DD")),
        SettingItem.Desc("Włączone: po starcie launcher ustawia zegar w liczniku, gdy różni się od czasu Androida o ponad 1,5 minuty. Formaty na razie tylko w launcherze."),
    )),
    SettingCategory("Bluetooth", listOf(SettingItem.Bluetooth)),
    // BMW Link (docs/14, FigCraft v2 24.11.2026): trasa i muzyka z telefonu same, bez potwierdzania
    SettingCategory("BMW Link", listOf(
        SettingItem.Link,
        SettingItem.Label("Automatycznie do auta"),
        SettingItem.Rows(listOf(
            SettingItem.Row("Nawigacja z telefonu", K_LINK_NAV, ON_OFF),
            SettingItem.Row("Muzyka z telefonu", K_LINK_MUSIC, ON_OFF),
            SettingItem.Row("Wi-Fi Direct", K_LINK_P2P, ON_OFF),
            SettingItem.Row("Własna sieć Wi-Fi", K_LINK_AP, ON_OFF),
        )),
        SettingItem.Desc("Aplikacja BMW Link na telefonie: trasa ustawiona w Mapach rusza w aucie sama, a to, co gra w telefonie, widać na ekranie. Radio ma własną sieć Wi-Fi: za pierwszym razem połącz z nią telefon (hasło niżej), otwórz aplikację i potwierdź ten sam kod – potem telefon łączy się sam po Bluetooth, a radio ma internet przez telefon."),
    )),
    // kamera cofania w kaflu mapy (ReverseCam.kt, docs/09 8m)
    SettingCategory("Kamera", listOf(
        SettingItem.Rows(listOf(
            SettingItem.Row("Kamera launchera przy wstecznym", ReverseCam.K_ON_REVERSE, ON_OFF),
            SettingItem.Row("Wejście kamery cofania", ReverseCam.K_SOURCE, ReverseCam.SOURCES, 0),
            SettingItem.Row("Lustrzane odbicie", ReverseCam.K_MIRROR, OFF_ON),
            SettingItem.Row("Linie toru jazdy", ReverseCam.K_LINES, ON_OFF),
        )),
        SettingItem.Desc("Obraz w miejscu mapy, karta i dock zostają. Podgląd bez wstecznego – klawisz ◆ / ✱ (Klawisze na kierownicy › Kamera). Linie toru liczone z kąta kierownicy."),
    )),
    // FigCraft: „Auto › Ustawienia – Radio" (19.11.2026). Zapis działa, przełączanie w tunerze KSW – niesprawdzone (docs/08).
    SettingCategory("Radio", listOf(
        SettingItem.Rows(listOf(
            SettingItem.Row("RDS – nazwa stacji i tytuł utworu", "radio_rds", ON_OFF),
            SettingItem.Row("TP – komunikaty drogowe", "radio_tp", ON_OFF),
            SettingItem.Row("Wznów muzykę po uruchomieniu radia", K_MUSIC_RESUME, ON_OFF),
        )),
        SettingItem.Desc("Bez RDS ekran Radio pokazuje tylko częstotliwość. TP przerywa każde źródło, gdy stacja nadaje komunikat drogowy."),
    )),
    SettingCategory("Aplikacje radia", listOf(
        SettingItem.Apps(listOf(
            "Dźwięk i korektor" to listOf("com.szchoiceway.equalizer"),
            "DSP" to listOf("com.szchoiceway.dsp", "com.szchoiceway.dspbox"),
            "Bluetooth" to listOf("com.szchoiceway.btsuite"),
            "Kamera i DVR" to listOf("com.szchoiceway.ksw_dvr", "com.szchoiceway.dvrplayer"),
            "Ustawienia Androida" to emptyList(),
        )),
        SettingItem.Label("Aktualizacja launchera"),
        SettingItem.Update,
        SettingItem.Label("Kopia ustawień"),
        SettingItem.Backup,
        SettingItem.Label("Diagnostyka"),
        SettingItem.Logs,
    )),
)

/** Ustawienia › Radio: wznowienie ostatniego źródła po starcie / wybudzeniu radia (0 = wł.). */
const val K_MUSIC_RESUME = "muzyka_wznow"
/** Ustawienia › BMW Link (0 = wł.). */
const val K_LINK_NAV = "link_nawigacja"
const val K_LINK_MUSIC = "link_muzyka"
const val K_LINK_AP = "link_siec"
/** Wi-Fi Direct dla BMW Link (RadioP2p) – 0 = włączone. */
const val K_LINK_P2P = "link_p2p"

/** Wartości ustawień (indeksy opcji), zapisywane w [Store] (w aplikacji SharedPreferences „ustawienia"). */
class CarSettings {
    var category by mutableIntStateOf(0)
    private val values = mutableStateMapOf<String, Int>()
    private var store: Store? = null

    /** Wczytuje zapisane wartości; od teraz każda zmiana idzie od razu do [s]. */
    fun attach(s: Store) {
        store = s
        allKeys().forEach { k -> s.getInt(k, -1).takeIf { it >= 0 }?.let { values[k] = it } }
        publish()
    }

    fun get(key: String, default: Int) = values[key] ?: default
    fun set(key: String, v: Int) {
        values[key] = v
        store?.put(mapOf(key to v))
        publish()
        if (key in Ckm.LIGHT_KEYS || key in Ckm.LOCK_KEYS) onCkm?.invoke(key)
    }

    /** Stan z auta (K-CAN, Ckm) – bez wysyłania z powrotem. */
    fun setFromCar(key: String, v: Int) {
        if (values[key] == v) return
        values[key] = v
        store?.put(mapOf(key to v))
    }

    /** Zmiana ustawienia auta (CKM) w launcherze → MainActivity wysyła ramkę albo cofa (zapis wyłączony). */
    var onCkm: ((String) -> Unit)? = null

    /** Zegar auta ustawiany z Androida (Zegar i data). */
    val clockSync get() = get(K_CLOCK_SYNC, 0) == 0

    /** Stały odczyt klimy z panelu IHKA (Klimatyzacja); domyślnie wyłączony. */
    val climateRead get() = get(K_CLIMATE_READ, 0) == 1

    /** Wywoływane po każdej zmianie ustawień z wartością odczytu klimy (MainActivity włącza / wyłącza IhkaPoller). */
    var onClimateRead: ((Boolean) -> Unit)? = null

    /** Odczyt silnika i skrzyni na ekranie Sport (Jazda); domyślnie wyłączony. */
    val engineRead get() = get(K_ENGINE_READ, 0) == 1
    var onEngineRead: ((Boolean) -> Unit)? = null

    /** Wybór motywu: 0 ciemny, 1 jasny, 2 automatyczny. */
    val theme get() = get(K_THEME, 0)

    val units get() = Units(
        miles = get("odleglosc", 0) == 1,
        fahrenheit = get("temperatura", 0) == 1,
        consumption = get("zuzycie", 0),
        hour12 = get("format_godziny", 0) == 1,
        monthFirst = get("format_daty", 0) == 1,
    )

    /** Wywoływane po każdej zmianie motywu (MainActivity przełącza motyw systemu i launchera). */
    var onTheme: ((Int) -> Unit)? = null

    private fun publish() {
        UnitPrefs.current = units
        onTheme?.invoke(theme)
        onClimateRead?.invoke(climateRead)
        onEngineRead?.invoke(engineRead)
    }

    companion object {
        const val K_THEME = "motyw"
        /** 0 = wł. (domyślnie), 1 = wył. – kolejność jak ON_OFF. */
        const val K_CLOCK_SYNC = "zegar_auto"
        /** 0 = wył. (domyślnie), 1 = wł. – kolejność jak OFF_ON. */
        const val K_CLIMATE_READ = "klima_odczyt"
        const val K_ENGINE_READ = "silnik_odczyt"
        fun allKeys(): List<String> = SETTING_CATEGORIES.flatMap { c ->
            c.items.flatMap { i ->
                when (i) {
                    is SettingItem.Options -> listOf(i.key)
                    is SettingItem.Rows -> i.rows.map { it.key }
                    else -> emptyList()
                }
            }
        }
    }
}

/** Panel jak „Komfort › Webasto": 1248×368 w FigCrafcie, w siatce 1872×552. */
@Composable
fun AutoSettingsScreen(s: CarSettings, onBack: () -> Unit) {
    val ctx = LocalContext.current
    // Lista wyboru dla opcji z więcej niż dwiema wartościami (autor, 19.11.2026: przełączanie klikiem po kolei bez sensu)
    var picker by remember { mutableStateOf<SettingItem.Row?>(null) }
    // Popup jak menu pod prawym przyciskiem myszy (autor): obok klikniętego wiersza – pozycje wierszy w siatce projektu
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val rows = remember { mutableMapOf<String, LayoutCoordinates>() }
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize().onGloballyPositioned { root = it }) {
        Column(
            Modifier.at(0, 0).width(1920.dp).height(TILE_H.dp).background(C.surface)
                // bez zaokrągleń, od krawędzi do docka; treść jak w starej karcie (24 + 32). Bez dolnego marginesu:
                // listy przewijają się do samej krawędzi karty, margines jest na końcu przewijanej treści.
                .padding(start = 56.dp, top = 56.dp, end = 56.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            SubHeader("Auto", "Ustawienia", onBack)
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                // gałka: lewo / prawo między kategoriami i opcjami, obrót po liście
                // obrót po kategoriach od razu pokazuje ich opcje (autor, 19.11.2026), wychylenie w prawo – do opcji
                KnobBlock("ust_kategorie", Modifier.width(540.dp).fillMaxHeight(), selectOnRotate = true) { km ->
                Column(
                    km.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SETTING_CATEGORIES.forEachIndexed { i, c ->
                        ListRow(c.name, selected = i == s.category) { s.category = i }
                    }
                    Spacer(Modifier.height(44.dp))
                }
                }
                KnobBlock("ust_opcje", Modifier.weight(1f).fillMaxHeight()) { km ->
                Column(
                    km.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    SETTING_CATEGORIES[s.category].items.forEach { SettingItemView(it, s, ctx, picker?.key, rows) { r -> picker = r } }
                    Spacer(Modifier.height(32.dp))
                }
                }
            }
        }
        picker?.let { r ->
            // prostokąt wiersza w jednostkach projektu (dp na płótnie 1920×720)
            val anchor = run {
                val c = rows[r.key]; val rc = root
                if (c == null || rc == null || !c.isAttached) null else with(density) {
                    val o = rc.localPositionOf(c, Offset.Zero)
                    Rect(o.x.toDp().value, o.y.toDp().value, (o.x + c.size.width).toDp().value, (o.y + c.size.height).toDp().value)
                }
            }
            PickerOverlay(r, s.get(r.key, r.default), anchor, onPick = { s.set(r.key, it); picker = null }) { picker = null }
        }
    }
}

/**
 * Lista wyboru jak menu kontekstowe (autor, 19.11.2026): przy klikniętym wierszu (pod nim, wyrównana do jego
 * prawej krawędzi; gdy brak miejsca – nad nim), wiersz źródłowy podświetlony akcentem. W siatce projektu, nie
 * osobne okno (DesignCanvas skaluje). Zamyka: wybór opcji, ✕ w nagłówku, Wstecz (też gałka), klik obok.
 */
@Composable
private fun PickerOverlay(r: SettingItem.Row, current: Int, anchor: Rect?, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    // 19.11.2026 (emulator): bez modyfikatora blok nie miał obszaru i popup nie przejmował gałki
    KnobBlock("popup", modal = true, frame = false) { km ->
    PickerBody(r, current, anchor, onPick, onDismiss, km)
    }
}

@Composable
private fun PickerBody(r: SettingItem.Row, current: Int, anchor: Rect?, onPick: (Int) -> Unit, onDismiss: () -> Unit, km: Modifier = Modifier) {
    val w = 640f
    val h = minOf(500f, 28f * 2 + 56f + 16f + r.values.size * 84f - 12f)
    // pod wierszem, a gdy się nie mieści – nad nim; gdy nigdzie w całości – tam, gdzie więcej miejsca (lista się przewija)
    var maxH = h
    val (x, y) = if (anchor == null) (1920f - w) / 2 to (TILE_H - h) / 2 else {
        val px = (anchor.right - w).coerceIn(16f, 1920f - w - 16f)
        val spaceBelow = TILE_H - 16f - (anchor.bottom + 12f)
        val spaceAbove = anchor.top - 12f - 16f
        when {
            h <= spaceBelow -> px to anchor.bottom + 12f
            h <= spaceAbove -> px to anchor.top - 12f - h
            spaceBelow >= spaceAbove -> { maxH = spaceBelow; px to anchor.bottom + 12f }
            else -> { maxH = spaceAbove; px to 16f }
        }
    }
    Box(
        km.at(0, 0).width(1920.dp).height(TILE_H.dp).background(Color.Black.copy(alpha = 0.18f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
    ) {
        Column(
            Modifier.at(x, y).width(w.dp).heightIn(max = maxH.dp)
                .shadow(24.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(C.surface)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(r.label, style = ts(20.sp(), weight = FontWeight.Medium), maxLines = 1, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(C.surface2).press(onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Text("✕", style = ts(20.sp(), C.text2, FontWeight.Medium)) }
            }
            val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 1).coerceAtLeast(0))
            LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(r.values) { i, v -> ListRow(v, if (i == current) "✓" else "", selected = i == current) { onPick(i) } }
            }
        }
    }
}

@Composable
private fun SettingItemView(
    item: SettingItem, s: CarSettings, ctx: Context, active: String?, rows: MutableMap<String, LayoutCoordinates>,
    onPicker: (SettingItem.Row) -> Unit,
) {
    when (item) {
        is SettingItem.Label -> SectionLabel(item.text)
        is SettingItem.Desc -> Text(item.text, style = ts(16.sp(), C.text3), modifier = Modifier.fillMaxWidth())
        is SettingItem.Options -> OptionGroup(item.options, s.get(item.key, item.default)) { s.set(item.key, it) }
        is SettingItem.Rows -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item.rows.forEach { r ->
                val v = s.get(r.key, r.default)
                // dwie wartości (wł. / wył.) – klik przełącza; więcej – lista wyboru
                if (r.values.size > 2) ListRow(r.label, "${r.values[v]}  ›", selected = r.key == active,
                    modifier = Modifier.onGloballyPositioned { rows[r.key] = it }) { onPicker(r) }
                else ListRow(r.label, r.values[v]) { s.set(r.key, (v + 1) % r.values.size) }
            }
        }
        is SettingItem.Value -> ListRow(item.label, item.value())
        is SettingItem.Action -> PrimaryButton(item.label) {
            Toast.makeText(ctx, "Wymaga połączenia z K-CAN (CANable)", Toast.LENGTH_SHORT).show()
        }
        is SettingItem.Update -> UpdateRows()
        is SettingItem.Backup -> BackupRows(ctx)
        is SettingItem.Logs -> LogsRows(ctx)
        is SettingItem.Bluetooth -> BluetoothRows(ctx)
        is SettingItem.Link -> LinkRows()
        is SettingItem.Rpa -> RpaRows()
        is SettingItem.Apps -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item.apps.forEach { (label, pkgs) -> ListRow(label, "›") { openApp(ctx, label, pkgs) } }
        }
    }
}

/** Telefon: połączony / brak, widoczność do parowania, połącz / rozłącz, lista sparowanych w aplikacji KSW. */
@Composable
private fun BluetoothRows(ctx: Context) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ListRow("Telefon", if (Phone.connected) "${Phone.device ?: "połączony"} · połączony" else "nie połączony", selected = Phone.connected) {
            if (Phone.connected) Phone.disconnect() else Phone.connect()
        }
        ListRow("Widoczne dla telefonów (parowanie)", if (Phone.pairing) "Wł." else "Wył.") { Phone.togglePairing(!Phone.pairing) }
        ListRow("Sparowane telefony", "›") { openApp(ctx, "Bluetooth", listOf("com.szchoiceway.btsuite")) }
        Text("Klik w telefon łączy albo rozłącza. Nowy telefon: włącz widoczność i wyszukaj radio w telefonie. Lista sparowanych – na razie w aplikacji Bluetooth KSW.",
            style = ts(16.sp(), C.text3))
    }
}

/** RPA (Rpa.kt): stan z DSC przy wejściu, zapis ciśnienia z potwierdzeniem w tym samym miejscu. */
@Composable
private fun RpaRows() {
    val preview = androidx.compose.ui.platform.LocalInspectionMode.current
    androidx.compose.runtime.LaunchedEffect(Unit) { if (!preview) { Rpa.message = null; Rpa.read() } }
    var confirm by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val st = Rpa.status
        ListRow("Wskaźnik ciśnienia (RPA)", Rpa.stateText()) { if (!Rpa.busy) Rpa.read() }
        if (st != null) ListRow("Zakresy prędkości", "${st.doneCount} z 7 · 25–110 km/h " + if (st.cityDone) "gotowe" else "w toku")
        if (!confirm) PrimaryButton("Zapisz ciśnienie w oponach") { confirm = true; Rpa.message = null }
        else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PrimaryButton("Tak, ciśnienie jest prawidłowe", accent = true) { confirm = false; Rpa.reset() }
            PrimaryButton("Anuluj") { confirm = false }
        }
        if (confirm) Text("Zapisz tylko po sprawdzeniu ciśnienia we wszystkich kołach – RPA porównuje potem z tym stanem.",
            style = ts(16.sp(), C.text3))
        Rpa.message?.let { Text(it, style = ts(16.sp(), if (it.startsWith("Zapisano")) C.text2 else C.warning)) }
    }
}

/** BMW Link: telefon (stan połączenia) i usunięcie parowania. */
@Composable
private fun LinkRows() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ListRow("Telefon", when {
            E60Link.connected -> "${E60Link.phoneName ?: "telefon"} · połączony"
            E60Link.paired -> "${E60Link.phoneName ?: "telefon"} · niepołączony"
            else -> "nie sparowano"
        }, selected = E60Link.connected)
        // sieć Wi-Fi radia: nazwa i hasło do pierwszego połączenia telefonu (potem telefon łączy się sam)
        ListRow("Sieć Wi-Fi auta", if (RadioNet.apOn) "${RadioNet.ssid} · włączona" else "${RadioNet.ssid} · wyłączona", selected = RadioNet.apOn)
        ListRow("Hasło sieci", RadioNet.pass)
        ListRow("Wi-Fi Direct", RadioP2p.status, selected = RadioP2p.on)
        if (RadioNet.proxyOn) ListRow("Internet", "przez telefon")
        if (E60Link.paired) ListRow("Usuń parowanie", "›") { E60Link.forget() }
    }
}

/**
 * logpersist (autor 24.11.2026: „jeśli nie zamuli radia i nie zje pamięci”): logcat zapisywany przez system do
 * /data/misc/logd, rotacja 32 pliki × 1 MB (najwyżej 32 MB). Radio dwa razy zrestartowało się samo, a logi giną przy
 * restarcie (docs/09). Włączenie / wyłączenie przez adb radia (root); stan czytany z właściwości systemu.
 */
@Composable
private fun LogsRows(ctx: Context) {
    var on by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Boolean?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(Unit) {
        on = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            pl.grabiec.e60launcher.mapdisplay.MapDisplay.rootOutput(ctx, "getprop persist.logd.logpersistd", "logpersist – stan")
        }?.trim()?.let { it == "logcatd" }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ListRow("Zapis logów na dysk", when (on) { null -> "…"; true -> "Wł."; false -> "Wył." }) {
            val want = on != true
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val cmd = if (want) "setprop persist.logd.logpersistd.size 32; setprop persist.logd.logpersistd.rotate_kbytes 1024; " +
                    "setprop persist.logd.logpersistd logcatd" else "setprop persist.logd.logpersistd stop; setprop persist.logd.logpersistd ''"
                val ok = pl.grabiec.e60launcher.mapdisplay.MapDisplay.rootShell(ctx, cmd, "logpersist ${if (want) "wł." else "wył."}")
                if (ok) on = want
            }
        }
        Text("Logi systemu przetrwają restart radia (najwyżej 32 MB, starsze nadpisywane) – do wyjaśnienia samoczynnych restartów.",
            style = ts(16.sp(), C.text3))
    }
}

/** Eksport i import ustawień (bez tokenu GitHuba) – plik w pamięci radia, do skopiowania przez adb. */
@Composable
private fun BackupRows(ctx: Context) {
    val f = SettingsBackup.file(ctx)
    var info by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(if (f.exists()) "Kopia z ${java.text.SimpleDateFormat("d.MM HH:mm", java.util.Locale.ROOT).format(f.lastModified())}" else "Brak kopii") }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ListRow("Eksportuj ustawienia", info) {
            info = try { SettingsBackup.export(ctx); "Zapisano teraz" } catch (e: Exception) { "Błąd: ${e.message}" }
        }
        ListRow("Importuj ustawienia", "›") {
            if (!f.exists()) { info = "Brak pliku kopii"; return@ListRow }
            try {
                SettingsBackup.import(ctx)
                Toast.makeText(ctx, "Ustawienia wczytane – launcher uruchomi się od nowa", Toast.LENGTH_SHORT).show()
                // CarSettings, komputer i reszta wczytują się przy starcie – restart procesu launchera
                ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let {
                    ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                }
                android.os.Process.killProcess(android.os.Process.myPid())
            } catch (e: Exception) { info = "Błąd importu: ${e.message}" }
        }
        Text("Plik: Android/data/pl.grabiec.e60launcher/files/${SettingsBackup.FILE} (bez tokenu GitHuba).", style = ts(16.sp(), C.text3))
    }
}

/** Wersja, stan i jeden przycisk – Sprawdź / Pobierz i zainstaluj (Updater.kt). */
@Composable
private fun UpdateRows() {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val st = Updater.state
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ListRow("Zainstalowana wersja", Updater.current(ctx))
        val status = when (st) {
            Updater.State.Idle -> null
            Updater.State.Checking -> "Sprawdzam…"
            is Updater.State.UpToDate -> "To najnowsza wersja"
            is Updater.State.Available -> "Dostępna wersja ${st.version} (${st.sizeMb} MB)"
            is Updater.State.Downloading -> "Pobieram… ${st.percent}%"
            Updater.State.Installing -> "Instaluję – launcher uruchomi się od nowa"
            is Updater.State.Error -> st.msg
        }
        if (status != null) ListRow(status)
        var auto by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Updater.autoOn(ctx)) }
        ListRow("Instaluj automatycznie", if (auto) "Wł. – na postoju sama, w jeździe pyta" else "Wył. – zawsze pyta") { auto = !auto; Updater.setAuto(ctx, auto) }
        // Token zawsze widoczny jako stan (autor 24.11.2026: na radiu nie było pola – token był już zapisany,
        // a pole znikało bez śladu); klik pozwala wkleić nowy, np. gdy GitHub odmawia dostępu.
        var hasToken by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Updater.hasToken(ctx)) }
        var editToken by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        if (Updater.repo(ctx) != Updater.DEFAULT_REPO) {   // publiczne repo – bez tokenu
            if (hasToken && !editToken) ListRow("Token GitHuba", "zapisany · zmień ›") { editToken = true }
            else TokenField(ctx) { hasToken = true; editToken = false }
        }
        when (st) {
            is Updater.State.Available -> PrimaryButton("Pobierz i zainstaluj ${st.version}") { Updater.install(ctx, scope) }
            Updater.State.Checking, is Updater.State.Downloading, Updater.State.Installing -> {}
            else -> PrimaryButton("Sprawdź aktualizację") { Updater.check(ctx, scope) }
        }
    }
}

/**
 * Token GitHuba do prywatnego repo z wydaniami (fine-grained, tylko odczyt „Contents” repo e60-launcher) – wklejany
 * na radiu (autor, 20.11.2026: bez komputera). Po zapisaniu w miejscu pola zostaje wiersz „zapisany · zmień”;
 * usunięcie tokenu – przez adb (update_token pusty).
 */
@Composable
private fun TokenField(ctx: Context, onSaved: () -> Unit) {
    var t by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    ListRow("Token GitHuba", "Wklej token tylko do odczytu – bez niego radio nie widzi wydań")
    androidx.compose.foundation.text.BasicTextField(
        value = t, onValueChange = { t = it.trim() }, singleLine = true,
        textStyle = ts(18.sp(), C.text),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(C.accent),
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.surface2).padding(horizontal = 24.dp, vertical = 20.dp),
    )
    if (t.length >= 20) PrimaryButton("Zapisz token") { Updater.setToken(ctx, t); t = ""; onSaved() }
}

private fun openApp(ctx: Context, label: String, pkgs: List<String>) {
    val intent = if (pkgs.isEmpty()) Intent(Settings.ACTION_SETTINGS)
    else pkgs.firstNotNullOfOrNull { ctx.packageManager.getLaunchIntentForPackage(it) }
    if (intent == null) {
        Toast.makeText(ctx, "Brak aplikacji: $label", Toast.LENGTH_SHORT).show()
        return
    }
    ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

package pl.grabiec.e60launcher

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import com.android.resources.Density
import org.junit.Rule
import org.junit.Test
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp

class ShotsTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(screenWidth = 1280, screenHeight = 480, density = Density.MEDIUM, xdpi = 160, ydpi = 160, orientation = com.android.resources.ScreenOrientation.LANDSCAPE),
        maxPercentDifference = 100.0,
    )

    private fun shot(screen: Screen, name: String = screen.name, pills: List<DockPills.Pill> = emptyList(), body: @Composable (AppState, MediaRepo) -> Unit) {
        val st = AppState().apply { this.screen = screen }
        val media = MediaRepo(paparazzi.context).apply { demo() }
        NavRepo.current = NavInfo("300 m", "Marszałkowska", "12 min · 4,2 km · 07:52", null)
        paparazzi.snapshot(name) {
            // Paparazzi sam nie ustawia trybu podgladu. Bez tego CarScene probuje
            // wystartowac Filament (watek renderu), a layoutlib nie umie uruchomic
            // HandlerThread - test sie wywracal.
            CompositionLocalProvider(LocalInspectionMode provides true) {
                DesignCanvas { Box(Modifier.fillMaxSize()) { MapBackground(showPosition = screen == Screen.START); body(st, media); Dock(st, media, {}, pills) } }
            }
        }
    }

    @Test fun ikony() {
        val ids = listOf(R.drawable.ic_nawiew_twarz, R.drawable.ic_nawiew_nogi, R.drawable.ic_nawiew_twarz_nogi, R.drawable.ic_szyba,
            R.drawable.ic_szyba_max, R.drawable.ic_tylna_szyba, R.drawable.ic_wentylator, R.drawable.ic_ac, R.drawable.ic_recyrkulacja, R.drawable.ic_fotel)
        paparazzi.snapshot("ikony") {
            DesignCanvas {
                androidx.compose.foundation.layout.Row(Modifier.fillMaxSize().padding(40.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(40.dp)) {
                    ids.forEach { androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(it), null, tint = C.text, modifier = Modifier.size(140.dp)) }
                }
            }
        }
    }

    @Test fun start() = shot(Screen.START) { _, m -> StartScreen(m) }
    @Test fun komfort() = shot(Screen.KOMFORT) { s, _ -> KomfortScreen(s) }
    @Test fun auto() = shot(Screen.AUTO) { _, _ -> AutoScreen() }
    @Test fun autoCheckControl() = shot(Screen.AUTO, "AUTO_CC") { _, _ ->
        AutoScreen(listOf(
            CheckControlMsg(1, "Przykładowy komunikat Check Control", "Tekst testowy, nie z katalogu", CcPriority.RED),
            CheckControlMsg(2, "Drugi komunikat"),
        ))
    }
    @Test fun autoUstawienia() = shot(Screen.AUTO, "AUTO_USTAWIENIA") { st, _ -> AutoSettingsScreen(st.settings) {} }
    @Test fun autoUstawieniaOpony() = shot(Screen.AUTO, "AUTO_USTAWIENIA_OPONY") { st, _ ->
        Rpa.demo(RpaParse.Status(calibrating = true, warning = false, active = true, ranges = listOf(15, 9, 0, 0, 0, 0, 0)))
        st.settings.category = SETTING_CATEGORIES.indexOfFirst { it.name == "Opony" }; AutoSettingsScreen(st.settings) {}
    }
    @Test fun autoUstawieniaSwiatla() = shot(Screen.AUTO, "AUTO_USTAWIENIA_SWIATLA") { st, _ ->
        st.settings.category = 2; AutoSettingsScreen(st.settings) {}
    }
    @Test fun autoSerwisWkrotce() = shot(Screen.AUTO, "AUTO_SERWIS_WKROTCE") { _, _ ->
        AutoScreen(services = SERVICE_DEMO.map { if (it.name == "Płyn hamulcowy") it.copy(due = "za miesiąc", left = .05f) else it })
    }
    @Test fun autoSerwis() = shot(Screen.AUTO, "AUTO_SERWIS") { _, _ -> ServiceScreen {} }

    // Błędy sterowników (DtcScreen.kt) – stany jak w FigCraft (rząd y 11592); baza tekstów z src/main/assets
    private fun dtc(list: String?, time: Long = 0L) = DtcScanner(req = { _, _, _ -> null }, store = object : DtcStore {
        override fun load() = list to time
        override fun save(list: String, time: Long) {}
    }, log = {}).apply {
        db = java.io.File("src/main/assets/dtc/dtc_db.json").takeIf { it.exists() }?.let { DtcDb(org.json.JSONObject(it.readText())) }
    }
    private val dtcList = "78:0791:9C5C/61,9C4E/21;70:07B0:9C10/21;00:0BD0:;01:0A70:;40:0690:;60:06E0:;72:0BB0:;63:0B10:;65:0C40:"
    @Test fun autoSerwisWejscieBledy() = shot(Screen.AUTO, "AUTO_SERWIS_BLEDY") { _, _ ->
        ServiceScreen(entry = { DtcEntryButton(dtc(dtcList, 1L)) {} }) {}
    }
    @Test fun dtcPierwsze() = shot(Screen.AUTO, "DTC_PIERWSZE") { _, _ -> DtcScreen(dtc(null), true) {} }
    @Test fun dtcSzukanie() = shot(Screen.AUTO, "DTC_SZUKANIE") { _, _ ->
        DtcScreen(dtc(null).apply {
            phase = DtcScanner.Phase.FINDING; step = 31
            found = DtcParse.decode("00:0BD0:;01:0A70:;40:0690:;60:06E0:;70:07B0:9C10/21;72:0BB0:?;78:0791:?").let { l ->
                l.mapIndexed { i, f -> if (i == 5) f.copy(reading = true) else f }
            }
        }, true) {}
    }
    @Test fun dtcLista() = shot(Screen.AUTO, "DTC_LISTA") { _, _ -> DtcScreen(dtc(dtcList, System.currentTimeMillis()), true) {} }
    @Test fun dtcBrak() = shot(Screen.AUTO, "DTC_BRAK") { _, _ ->
        DtcScreen(dtc("00:0BD0:;01:0A70:;40:0690:;60:06E0:;70:07B0:;72:0BB0:;78:0791:", System.currentTimeMillis()), true) {}
    }
    // Komfort › Webasto › Diagnostyka (WebastoDiagScreen.kt) – stany jak w FigCraft (rząd y 12558)
    private fun webasto(kind: String) = WebastoDiag({ _, _, _ -> null }, {}, {}, log = {}).apply {
        db = java.io.File("src/main/assets/dtc/dtc_db.json").takeIf { it.exists() }?.let { DtcDb(org.json.JSONObject(it.readText())) }
        demo(kind)
    }
    @Test fun webastoDiag() {
        for (k in listOf("sprawne", "zablokowane", "test", "brak", "dogrzewacz")) shot(Screen.KOMFORT, "WEBASTO_DIAG_${k.uppercase()}") { _, _ ->
            WebastoDiagScreen(webasto(k), parked = true) {}
        }
    }
    @Test fun webastoNieZapalilo() = shot(Screen.KOMFORT, "WEBASTO_DIAG_NIE_ZAPALILO") { _, _ ->
        WebastoDiagScreen(webasto("test").apply {
            phase = WebastoDiag.Phase.IDLE; testResult = WebastoDiag.TestResult.NO_FLAME; testElapsedMs = 96_000
            status = WebastoParse.Status(9, 12.0f, 0x3C, 0, 0, 0f); faults = listOf(DtcFault(0x9B29, 0x21))
        }, parked = true) {}
    }
    @Test fun webastoWejscie() = shot(Screen.KOMFORT, "WEBASTO_WEJSCIE") { s, _ ->
        WebastoScreen(s.climate, s.settings, null, diag = { WebastoDiagButton(webasto("zablokowane")) {} }) {}
    }
    @Test fun sportDiagnostyka() = shot(Screen.AUTO, "AUTO_SPORT_DIAG") { _, _ ->
        EngineLive.demo(); EngineDiag.demo()
        val c = Computer(object : Store {
            override fun getLong(k: String, d: Long) = d
            override fun getInt(k: String, d: Int) = d
            override fun getBool(k: String, d: Boolean) = d
            override fun put(values: Map<String, Any>) {}
        }).apply { oilC = 104; coolantC = 92 }
        SportScreen(c, 87, null) {}
    }
    @Test fun komputer() {
        for (tab in 0..2) shot(Screen.AUTO, "AUTO_KOMPUTER_$tab") { _, _ ->
            val c = Computer(object : Store {
                override fun getLong(k: String, d: Long) = d
                override fun getInt(k: String, d: Int) = d
                override fun getBool(k: String, d: Boolean) = d
                override fun put(values: Map<String, Any>) {}
            })
            ComputerScreen(c, TripValues.DEMO, 87, tab, {}) {}
        }
    }
    @Test fun komfortAuto() = shot(Screen.KOMFORT, "KOMFORT_AUTO") { s, _ ->
        s.climate.auto = true; s.climate.ventCenterTemp = 2; KomfortScreen(s)
    }
    // decyzje Piotra 20.11.2026: klima OFF / MAX, AUC, temperatura zewnętrzna, pigułki w docku
    @Test fun komfortOff() = shot(Screen.KOMFORT, "KOMFORT_OFF") { s, _ ->
        s.climate.live = true; s.climate.on = false; KomfortScreen(s, outside = 2f)
    }
    @Test fun komfortMaxAuc() = shot(Screen.KOMFORT, "KOMFORT_MAX_AUC", pills = listOf(
        DockPills.Pill("lod", "❄ 2°", androidx.compose.ui.graphics.Color(0xFF7FB3FF)),
        DockPills.Pill("olej", "Olej 45°", androidx.compose.ui.graphics.Color(0xFF7FB3FF)),
    )) { s, _ ->
        s.climate.live = true; s.climate.maxCool = true; s.climate.recircAuto = true; KomfortScreen(s, outside = 2f)
    }
    @Test fun fotelKierowcy() = shot(Screen.KOMFORT, "FOTEL_KIEROWCY") { st, _ -> SeatScreen(st.climate, SeatSide.DRIVER) {} }
}

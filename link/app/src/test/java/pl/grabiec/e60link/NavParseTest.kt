package pl.grabiec.e60link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavParseTest {
    // ekran trasy z telefonu autora (uiautomator, 25.11.2026)
    private val routeScreen = listOf(
        UiNode("", "Samochód", "android.view.View", 40, 520, 200, 600),
        UiNode("(16 km)", "", "android.widget.TextView", 400, 700, 560, 760),
        UiNode("Twoja lokalizacja", "Lokalizacja początkowa, Twoja lokalizacja", "android.widget.TextView", 176, 196, 587, 271),
        UiNode("Kwiatowa 7", "Kraj odbierającego, Kwiatowa 7", "android.widget.TextView", 176, 353, 591, 428),
        UiNode("", "Zamień miejsca początkowe i docelowe", "android.widget.FrameLayout", 999, 312, 1155, 468),
        UiNode("", "Rozpocznij", "android.widget.Button", 65, 2498, 471, 2654),
    )

    @Test fun celZEkranuTrasy() {
        val r = NavParse.route(routeScreen)!!
        assertEquals("Kwiatowa 7", r.dest)
        assertEquals("Twoja lokalizacja", r.start)
        assertEquals(16000, r.meters)
    }

    @Test fun ekranNawigacjiToNieEkranTrasy() {
        val nav = listOf(
            UiNode("w kierunku: Lipowa", "", "android.widget.TextView", 300, 250, 900, 320),
            UiNode("35 km  •  03:28", "Odległość do pokonania: 35 km, szacowany czas dotarcia: 03:28", "android.widget.TextView", 400, 2450, 800, 2520),
            UiNode("", "Zamknij nawigację", "android.widget.Button", 40, 2400, 200, 2560),
        )
        assertNull(NavParse.route(nav))
    }

    @Test fun bezPrzyciskuZamianyNull() {
        assertNull(NavParse.route(routeScreen.filterNot { it.desc.startsWith("Zamień") }))
    }

    @Test fun odleglosci() {
        assertEquals(16000, NavParse.distanceMeters("(16 km)"))
        assertEquals(2500, NavParse.distanceMeters("2,5 km"))
        assertEquals(800, NavParse.distanceMeters("(800 m)"))
        assertNull(NavParse.distanceMeters("16 min"))
    }

    @Test fun tasamaTrasa() {
        assertTrue(NavParse.sameRoute(16000, 15400))
        assertTrue(NavParse.sameRoute(35000, 34891))
        assertFalse(NavParse.sameRoute(16000, 34891))
        assertTrue(NavParse.sameRoute(null, 34891))
    }

    // karta miejsca z „Rozpocznij” (wybór z ostatnich, telefon autora 25.11.2026, uiautomator)
    private val placeCard = listOf(
        UiNode("Market Przykładowy", "Market Przykładowy", "android.widget.TextView", 65, 305, 674, 494),
        UiNode("", "Tryb samochodowy: 13 min", "android.widget.LinearLayout", 577, 507, 674, 576),
        UiNode("", "Wskazówki dojazdu do Market Przykładowy, Przykładowa 1", "android.widget.Button", 65, 720, 359, 876),
        UiNode("Trasa", "Wskazówki dojazdu do Market Przykładowy, Przykładowa 1", "android.view.View", 65, 733, 359, 863),
        UiNode("", "Rozpocznij", "android.widget.CompoundButton", 387, 720, 793, 876),
        UiNode("Rozpocznij", "Rozpocznij", "android.widget.Button", 387, 733, 793, 863),
        UiNode("", "Zadzwoń do: Market Przykładowy, Przykładowa 1", "android.widget.CompoundButton", 819, 720, 1188, 876),
    )

    @Test fun celZKartyMiejsca() {
        assertNull(NavParse.route(placeCard))
        val c = NavParse.candidate(placeCard)!!
        assertEquals("Market Przykładowy, Przykładowa 1", c.dest)
        assertNull(c.meters)
    }

    @Test fun listaWynikowBezRozpocznijToNieCel() {
        assertNull(NavParse.candidate(placeCard.filterNot { it.text == "Rozpocznij" || it.desc == "Rozpocznij" }))
    }

    @Test fun ekranTrasyMaPierwszenstwoIAdresZKarty() {
        val r = NavParse.candidate(routeScreen)!!
        assertEquals("Kwiatowa 7", r.dest)
        val card = RouteCandidate("Kwiatowa 7, 00-001 Warszawa", null, null)
        assertEquals("Kwiatowa 7, 00-001 Warszawa", NavParse.withAddress(r, card).dest)
        assertEquals("Kwiatowa 7", NavParse.withAddress(r, RouteCandidate("Bistro, Lipowa 23", null, null)).dest)
    }

    @Test fun odlegloscZTwardaSpacja() { assertEquals(13000, NavParse.distanceMeters("(13 km)")) }
}

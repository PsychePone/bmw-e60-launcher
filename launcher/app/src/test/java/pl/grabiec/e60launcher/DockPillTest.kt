package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class DockPillTest {
    /** Pigułki: wszystkie się mieszczą – stoją; nie – czerwone stoją, reszta rotuje (Piotr 24.11.2026). */
    @Test fun pigulkiRotacja() {
        org.junit.Assert.assertEquals(listOf(0, 1) to emptyList<Int>(), pillLayout(listOf(100, 100), listOf(false, false), 300, 10, 120))
        // akumulator czerwony + pogoda + olej w 300 px: akumulator stoi, reszta rotuje
        org.junit.Assert.assertEquals(listOf(0) to listOf(1, 2), pillLayout(listOf(150, 100, 100), listOf(true, false, false), 300, 10, 120))
        // bez czerwonych i bez miejsca na wszystkie – rotują wszystkie
        org.junit.Assert.assertEquals(emptyList<Int>() to listOf(0, 1), pillLayout(listOf(200, 200), listOf(false, false), 300, 10, 120))
        // czerwona zostaje zawsze, nawet gdy na rotację nie zostaje miejsca (reszta wtedy niewidoczna)
        org.junit.Assert.assertEquals(listOf(0) to listOf(1), pillLayout(listOf(250, 100), listOf(true, false), 300, 10, 120))
    }

    /** Które aplikacje z ekranu głównego przenosimy nad dock. */
    @Test fun przenoszenieNadDock() {
        val user = setOf("com.google.android.apps.youtube.music", "com.android.chrome")
        org.junit.Assert.assertTrue(shouldMoveOverDock("com.google.android.apps.youtube.music", "pl.grabiec.e60launcher", user))
        org.junit.Assert.assertTrue(shouldMoveOverDock("com.zjinnova.zlink", "pl.grabiec.e60launcher", user))
        org.junit.Assert.assertFalse(shouldMoveOverDock("pl.grabiec.e60launcher", "pl.grabiec.e60launcher", user))
        org.junit.Assert.assertFalse(shouldMoveOverDock("com.szchoiceway.eventcenter", "pl.grabiec.e60launcher", user))
        org.junit.Assert.assertFalse(shouldMoveOverDock("com.android.chrome", "pl.grabiec.e60launcher", user))   // com.android.* – systemowe
        org.junit.Assert.assertFalse(shouldMoveOverDock("com.google.android.permissioncontroller", "pl.grabiec.e60launcher", user))
    }

    /** Piotr 24.11.2026: stałe powiadomienie Map bez trasy nie może dawać nawigacji w docku. */
    @Test fun powiadomienieMapBezTrasy() {
        org.junit.Assert.assertFalse(isNavNotification(null, "Mapy Google", "Działa w tle"))
        org.junit.Assert.assertFalse(isNavNotification("service", "Udostępniasz lokalizację", "Kasia widzi, gdzie jesteś"))
        org.junit.Assert.assertTrue(isNavNotification(null, "300 m", "Skręć w prawo w Marszałkowską"))
        org.junit.Assert.assertTrue(isNavNotification(null, "Marszałkowska", "1,2 km · 12 min"))
        org.junit.Assert.assertTrue(isNavNotification("navigation", "Jedź prosto", "Marszałkowska"))
        org.junit.Assert.assertFalse(isNavNotification("navigation", "Rynek Główny", ""))   // radio 24.11.2026, bez trasy
    }

    private fun inp(
        onStart: Boolean = false, mapVisible: Boolean = false, navActive: Boolean = true, meters: Int? = 5000,
        navAgo: Long = 60_000, playing: Boolean = true, musicAgo: Long = 60_000,
    ) = DockPillInput(onStart, mapVisible, navActive, meters, navAgo, playing, musicAgo)

    @Test fun mapVisibleOrNoNav() {
        assertEquals(DockPill.MUSIC, dockPill(inp(mapVisible = true, meters = 100)))
        assertEquals(DockPill.MUSIC, dockPill(inp(navActive = false)))
        assertEquals(DockPill.NONE, dockPill(inp(onStart = true, mapVisible = true)))
    }

    @Test fun nearTurnAlwaysNav() {
        assertEquals(DockPill.NAV, dockPill(inp(meters = 250, musicAgo = 1000)))
        assertEquals(DockPill.NAV, dockPill(inp(meters = null)))
    }

    @Test fun newManeuverShowsNav() = assertEquals(DockPill.NAV, dockPill(inp(meters = 8000, navAgo = 3000, musicAgo = 1000)))

    @Test fun musicTouchedWinsOutsideNear() {
        assertEquals(DockPill.MUSIC, dockPill(inp(meters = 700, musicAgo = 2000)))
        assertEquals(DockPill.NAV, dockPill(inp(meters = 700)))
    }

    @Test fun longStraight() {
        assertEquals(DockPill.MUSIC, dockPill(inp(meters = 5000)))
        assertEquals(DockPill.NAV, dockPill(inp(meters = 5000, playing = false)))
    }

    @Test fun distances() {
        assertEquals(300, parseDistanceMeters("300 m"))
        assertEquals(1200, parseDistanceMeters("1,2 km"))
        assertEquals(804, parseDistanceMeters("0.5 mi"))
        assertEquals(243, parseDistanceMeters("800 ft"))
        assertEquals(null, parseDistanceMeters("Kontynuuj"))
    }
}

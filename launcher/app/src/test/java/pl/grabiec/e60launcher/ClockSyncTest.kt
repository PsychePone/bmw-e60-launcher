package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockSyncTest {
    private val now = 1_795_100_000_000L   // dowolna chwila
    private fun decide(enabled: Boolean = true, auto: Boolean = true, net: Long? = now, car: Long = now) =
        ClockSync.decide(enabled, auto, now, net, car)

    @Test fun wylaczone() {
        assertTrue(decide(enabled = false) is ClockSync.Decision.Off)
        assertTrue(decide(auto = false) is ClockSync.Decision.Off)
    }

    /** Sytuacja z 24.11.2026: czas z sieci włączony, ale jeszcze nie przyszedł – nie wolno ustawiać auta. */
    @Test fun brakCzasuZSieciCzeka() {
        assertTrue(decide(net = null, car = now + 2 * 3_600_000L) is ClockSync.Decision.Wait)
    }

    /** Radio po starcie ma zły czas (np. 01-01 01:30), a czas z sieci jest inny – czekamy, aż się wyrówna. */
    @Test fun zegarAndroidaNiezgodnyZSiecia() {
        assertTrue(decide(net = now + 2 * 3_600_000L) is ClockSync.Decision.Wait)
        assertTrue(decide(net = now - 31_000) is ClockSync.Decision.Wait)
        assertTrue(decide(net = now - 29_000) !is ClockSync.Decision.Wait)
    }

    /** Postój 2 h: EventCenter cofnął zegar Androida do ostatniego fixa GPS, a GPS / sieć znają prawdziwy czas. */
    @Test fun zegarCofnietyPrzezOstatniFix() {
        val d = ClockSync.decide(true, true, now - 7_200_000, now, now - 7_200_000, "GPS")
        assertTrue(d is ClockSync.Decision.Wait)
        assertTrue((d as ClockSync.Decision.Wait).why.contains("GPS"))
    }

    @Test fun zgodneIUstawianie() {
        assertEquals(ClockSync.Decision.InSync(60), decide(car = now + 60_000))
        assertEquals(ClockSync.Decision.InSync(-90), decide(car = now - 90_000))
        assertEquals(ClockSync.Decision.Set(-7200), decide(car = now - 7_200_000))
        assertEquals(ClockSync.Decision.Set(91), decide(car = now + 91_000))
    }
}

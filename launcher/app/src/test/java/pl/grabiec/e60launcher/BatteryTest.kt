package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryTest {
    private fun lvl(v: Double?, run: Boolean = false, low: Long = 0) = Battery.alert(v, run, low).level

    @Test fun postoj() {
        assertEquals(Battery.Level.NONE, lvl(12.5))
        assertEquals(Battery.Level.NONE, lvl(12.3))            // 12,2–12,4 tylko w Auto › Stan
        assertEquals(Battery.Level.YELLOW, lvl(12.0))
        assertEquals(Battery.Level.RED, lvl(11.7))
        assertTrue(Battery.alert(11.7, false, 0).card)
        assertEquals("Akumulator 11,9 V", Battery.alert(11.9, false, 0).pill)
    }

    @Test fun silnikPracuje() {
        assertEquals(Battery.Level.NONE, lvl(14.1, true))
        assertEquals(Battery.Level.NONE, lvl(12.3, true, 5_000))   // krócej niż 10 s
        assertEquals("Brak ładowania · 12,3 V", Battery.alert(12.3, true, 10_000).pill)
        assertEquals(Battery.Level.RED, lvl(15.2, true))
        assertEquals(Battery.Level.NONE, lvl(null))
    }
}

package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComputerTest {
    /** Ostrzeżenie: raz po przekroczeniu, zdjęte po zejściu poniżej limitu z histerezą (autor 24.11.2026). */
    @Test fun limitOstrzezenieIZdjecie() {
        val st = object : Store {
            val m = HashMap<String, Any>()
            override fun getBool(k: String, d: Boolean) = m[k] as? Boolean ?: d
            override fun getInt(k: String, d: Int) = m[k] as? Int ?: d
            override fun getLong(k: String, d: Long) = m[k] as? Long ?: d
            override fun put(values: Map<String, Any>) { m.putAll(values) }
        }
        var alerts = 0; var clears = 0
        val c = Computer(st, clock = { 0L }, wallClock = { 0L }, alert = { alerts++ }, cleared = { clears++ })
        c.enableLimit(true); c.limitTo(90)
        c.onSpeed(95); c.onSpeed(99)
        org.junit.Assert.assertEquals(1, alerts)
        c.onSpeed(70)
        org.junit.Assert.assertEquals(1, clears)
        // mile: 90 km/h ≈ 56 mph → zaokrąglone do 55, +5 = 60 mph = 97 km/h
        c.changeLimitMph(5)
        org.junit.Assert.assertEquals(97, c.limitKmh)
        org.junit.Assert.assertEquals(60, Units(miles = true).speedLimit(c.limitKmh))
        org.junit.Assert.assertEquals(28.2, Units(consumption = 3).consumption(10.0), 0.05)   // mpg UK
    }

    private class MapStore : Store {
        val m = mutableMapOf<String, Any>()
        override fun getLong(k: String, d: Long) = m[k] as? Long ?: d
        override fun getInt(k: String, d: Int) = m[k] as? Int ?: d
        override fun getBool(k: String, d: Boolean) = m[k] as? Boolean ?: d
        override fun put(values: Map<String, Any>) { m.putAll(values) }
    }

    private var now = 0L
    private val alerts = mutableListOf<Int>()
    private fun computer(store: Store = MapStore()) =
        Computer(store, clock = { now }, wallClock = { 1_700_000_000_000L }, alert = { alerts += it })

    /** n próbek co 500 ms ze stałą prędkością (jak rozgłoszenia EventCenter). */
    private fun Computer.drive(kmh: Int, samples: Int) = repeat(samples) { now += 500; onSpeed(kmh) }

    @Test fun distanceAndTimeIntegrateSpeed() {
        val c = computer()
        c.drive(72, 1 + 7200)       // 72 km/h przez godzinę = 72 km
        assertEquals(72_000.0, c.distanceM, 1.0)
        assertEquals(3_600_000L, c.timeMs)
        val v = c.values(409)
        assertEquals("72,0", v.avgSpeed)
        assertEquals("72,0", v.distance)
        assertEquals("1:00", v.duration)
        assertEquals("409", v.range)
        assertEquals("–", v.consumption)
    }

    @Test fun gapInDataIsNotCounted() {
        val c = computer()
        c.drive(50, 10)
        val before = c.timeMs
        now += 60_000                // zapłon wyłączony minutę
        c.onSpeed(50)
        assertEquals(before, c.timeMs)
    }

    @Test fun stoppedTripDoesNotCount() {
        val c = computer()
        c.drive(50, 10)
        c.toggleRunning()
        val d = c.distanceM
        c.drive(50, 10)
        assertEquals(d, c.distanceM, 0.0)
        c.resetTrip()
        assertTrue(c.running)
        assertEquals(0.0, c.distanceM, 0.0)
    }

    @Test fun limitWarnsOnceUntilBelowAgain() {
        val c = computer()
        c.limitTo(90); c.enableLimit(true)
        c.drive(95, 5)
        assertEquals(listOf(90), alerts)
        c.drive(88, 5)               // w histerezie - bez ponownego ostrzeżenia
        c.drive(95, 5)
        assertEquals(1, alerts.size)
        c.drive(80, 2)               // wyraźnie poniżej - uzbrojone
        c.drive(95, 2)
        assertEquals(2, alerts.size)
    }

    @Test fun limitOffNeverWarns() {
        val c = computer()
        c.limitTo(50)
        c.drive(120, 5)
        assertTrue(alerts.isEmpty())
        assertFalse(c.limitExceeded)
    }

    @Test fun limitClamped() {
        val c = computer()
        c.limitTo(10); assertEquals(Computer.LIMIT_MIN, c.limitKmh)
        c.limitTo(400); assertEquals(Computer.LIMIT_MAX, c.limitKmh)
    }

    @Test fun stateSurvivesRestart() {
        val store = MapStore()
        val a = computer(store)
        a.drive(100, 100)
        a.limitTo(120); a.enableLimit(true)
        a.save()
        val b = computer(store)
        assertEquals(a.distanceM, b.distanceM, 0.01)
        assertEquals(a.timeMs, b.timeMs)
        assertEquals(120, b.limitKmh)
        assertTrue(b.limitOn)
    }

    @Test fun stopwatch() {
        val c = computer()
        c.swToggle(); now += 12_345; c.swMarkInterim(); now += 1_000; c.swToggle()
        assertEquals(13_345L, c.stopwatchMs())
        assertEquals("00:00:12,3", Computer.fmtStopwatch(c.swInterim!!))
        now += 5_000
        assertEquals(13_345L, c.stopwatchMs())   // zatrzymany nie liczy
        c.swReset()
        assertEquals(0L, c.stopwatchMs())
    }

    @Test fun climateSteps() {
        assertEquals(0, Climate.nextVent(Climate.VENT_MAX))
        assertEquals(-4, Climate.nextCenterTemp(4))
        assertEquals(0, Climate.nextCenterTemp(-1))
        assertEquals(1f, Climate.snapSeat(0.99f), 0f)
        assertEquals(1f / 14f, Climate.snapSeat(0.08f), 1e-6f)
    }
}

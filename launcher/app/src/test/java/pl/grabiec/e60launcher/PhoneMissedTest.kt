package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneMissedTest {
    private fun call(key: String, type: Phone.CallType, num: String = "+48501222333") = Phone.Call("Kasia", num, type, "12:00", key)

    /** Pierwsze wczytanie historii to punkt odniesienia – bez powiadomienia o starych nieodebranych. */
    @Test fun pierwszeWczytanieBezPowiadomienia() {
        val (fresh, seen) = Phone.newMissed(listOf(call("1", Phone.CallType.MISSED), call("2", Phone.CallType.IN)), null)
        assertTrue(fresh.isEmpty())
        assertEquals(1, seen.size)
    }

    @Test fun noweNieodebrane() {
        val (_, seen) = Phone.newMissed(listOf(call("1", Phone.CallType.MISSED)), null)
        val (fresh, seen2) = Phone.newMissed(listOf(call("3", Phone.CallType.MISSED), call("2", Phone.CallType.OUT), call("1", Phone.CallType.MISSED)), seen)
        assertEquals(listOf("3"), fresh.map { it.sortKey })
        val (again, _) = Phone.newMissed(listOf(call("3", Phone.CallType.MISSED)), seen2)
        assertTrue(again.isEmpty())
    }

    @Test fun odmianaNumerow() {
        assertEquals("2 numery", numbersLabel(2))
        assertEquals("5 numerów", numbersLabel(5))
        assertEquals("12 numerów", numbersLabel(12))
        assertEquals("22 numery", numbersLabel(22))
    }
}

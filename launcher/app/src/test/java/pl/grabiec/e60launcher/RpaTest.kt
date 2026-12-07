package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RpaTest {
    private fun hex(s: String) = s.replace(" ", "").let { t -> ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }

    @Test fun stan() {
        val s = RpaParse.status(hex("61 05 01 02 00 00 00 00 00 00 F9 00 00 00 00 00"))!!
        assertTrue(s.calibrating)
        assertFalse(s.warning)
        assertTrue(s.active)
        assertEquals(listOf(15, 9, 0, 0, 0, 0, 0), s.ranges)
        assertFalse(s.cityDone)
        val g = RpaParse.status(hex("61 05 02 02 00 00 00 00 00 00 FF F0 00 00"))!!
        assertTrue(g.warning)
        assertTrue(g.cityDone)
        assertEquals(3, g.doneCount)
        assertNull(RpaParse.status(hex("61 05 01 02")))
        assertNull(RpaParse.status(hex("7F 21 12")))
    }

    @Test fun zerowanie() {
        assertTrue(RpaParse.resetOk(hex("7B 05")))
        assertFalse(RpaParse.resetOk(hex("7F 3B 22")))
    }

    @Test fun dozwoloneTylkoTeZapytania() {
        assertTrue(KCanDiag.allowed(0x29, hex("2105")))
        assertTrue(KCanDiag.allowed(0x29, hex("3B0501")))
        assertFalse(KCanDiag.allowed(0x29, hex("3B0500")))
        assertFalse(KCanDiag.allowed(0x29, hex("3B06")))        // kasowanie danych RPA – nie
        assertFalse(KCanDiag.allowed(0x29, hex("3004")))        // sterowanie ABS – nie
        assertFalse(KCanDiag.allowed(0x12, hex("2105")))
    }
}

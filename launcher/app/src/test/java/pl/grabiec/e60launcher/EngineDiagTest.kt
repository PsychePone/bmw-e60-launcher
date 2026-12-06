package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineDiagTest {
    private fun hex(s: String) = s.replace(" ", "").let { t -> ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }

    @Test fun skrzynia() {
        assertEquals(78, EngineDiag.gearbox(hex("61 01 76 00 12")))   // 0x76 = 118 − 40
        assertEquals(-40, EngineDiag.gearbox(hex("61 01 00")))
        assertNull(EngineDiag.gearbox(hex("7F 21 12")))                // odmowa
        assertNull(EngineDiag.gearbox(hex("61 02 76")))                // inny LID
        assertNull(EngineDiag.gearbox(null))
    }

    @Test fun olejZDme() {
        val o = EngineDiag.oil(hex("70 0E 01 03 C5 D2 00 10"))!!        // 0x03C5 = 965 → 96,5 °C, 0xD2 = 210 → 61,5
        assertEquals(96.5f, o.tempC, 0.01f)
        assertEquals(61.52f, o.level, 0.01f)
        assertEquals(-5.0f, EngineDiag.oil(hex("70 0E 01 FF CE 00"))!!.tempC, 0.01f)   // ze znakiem
        assertNull(EngineDiag.oil(hex("70 1C 01 00 00 8C")))
    }

    @Test fun napiecie() {
        assertEquals(14.22f, EngineDiag.voltage(hex("70 1C 01 0B 40 8C"))!!, 0.01f)   // 140 × 0,1016
        assertNull(EngineDiag.voltage(hex("70 1C 01 0B")))
    }

    @Test fun dozwoloneTylkoTeZapytania() {
        assertTrue(KCanDiag.allowed(0x12, hex("300E01")))
        assertTrue(KCanDiag.allowed(0x12, hex("301C01")))
        assertTrue(KCanDiag.allowed(0x18, hex("2101")))
        assertFalse(KCanDiag.allowed(0x12, hex("300E03")))       // sterowanie – nie
        assertFalse(KCanDiag.allowed(0x12, hex("31300010")))     // rejestracja aku – nie
        assertFalse(KCanDiag.allowed(0x18, hex("2102")))
        assertFalse(KCanDiag.allowed(0x60, hex("2101")))
    }

    @Test fun pollerTylkoGdyWlaczonyWidocznyIUruchomiony() {
        val asked = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val holds = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        val p = EnginePoller(req = { a, _, _ -> asked += a; null }, hold = { holds += it }, post = { it.run() }, log = {})
        p.enabled = true; p.started = true
        Thread.sleep(100)
        assertTrue(asked.isEmpty())                               // Sport zamknięty
        p.visible = true
        Thread.sleep(150)
        assertEquals(listOf(0x18, 0x12, 0x12), asked.take(3))
        p.visible = false
        assertEquals(listOf(true, false), holds.toList())
    }
}

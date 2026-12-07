package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** Budowane polecenia muszą być bajt w bajt jak ramki z nagrań CCC / panelu klimy (docs/sesje). */
class KCanFramesTest {
    private fun hex(t: KCanLink.Tx) = "%03X#".format(t.id) + t.data.joinToString("") { "%02X".format(it) }

    @Test fun przyciskFotela() {
        assertEquals(listOf("1E7#F1FF", "1E7#F1FF", "1E7#F0FF", "1E7#F0FF", "1E7#F0FF"), KCanFrames.seatPress(true).map(::hex))
        assertEquals("1E8#F1FF", hex(KCanFrames.seatPress(false)[0]))
        assertEquals(1, KCanFrames.seatPresses(0, 3)); assertEquals(3, KCanFrames.seatPresses(3, 0))
        assertEquals(2, KCanFrames.seatPresses(0, 2)); assertEquals(0, KCanFrames.seatPresses(1, 1))
    }

    @Test fun rozdzialNawiewu() {
        assertEquals("1D8#3200002583FFFFFF", hex(KCanFrames.airDriver(5, 0, 0, -1)))   // z nagrania CCC
        assertEquals("1D8#0000006483FFFFFF", hex(KCanFrames.airDriver(0, 0, 0, 4)))
        assertEquals("1E0#FF0A32FF83FFFFFF", hex(KCanFrames.airPassenger(1, 5)))
    }

    @Test fun rozkladGrzaniaProgramWebastoZegar() {
        assertEquals("1DC#0788", hex(KCanFrames.seatBalance(7, 0)))
        assertEquals("1DC#9988", hex(KCanFrames.seatBalance(-7, -7)))                   // z nagrania CCC
        assertEquals(-7, KCanFrames.balanceStep(0f)); assertEquals(7, KCanFrames.balanceStep(1f))
        assertEquals("3DE#55C0FC", hex(KCanFrames.autoProgram(1)))
        assertEquals("3DE#65C0FC", hex(KCanFrames.autoProgram(0)))
        assertEquals("3DE#95C0FC", hex(KCanFrames.autoProgram(2)))
        assertEquals(listOf("2A2#C9FC", "2A2#C0FC"), KCanFrames.webastoVent(true).map(::hex))
        assertEquals("2A2#C5FC", hex(KCanFrames.webastoVent(false)[0]))
        assertEquals(listOf("2A2#C6FC", "2A2#C0FC"), KCanFrames.webastoHeat(true).map(::hex))   // jak CCC, nagranie 18.11.2026
        assertEquals("2A2#C5FC", hex(KCanFrames.webastoHeat(false)[0]))
        assertEquals("39E#12330012BFEA07F2", hex(KCanFrames.clock(18, 51, 0, 18, 11, 2026)))  // z nagrania CCC
    }

    @Test fun zegarAuta() {
        val c = KCanFrames.carClock(byteArrayOf(0x10, 0x0D, 0x21, 0x12, 0xBF.toByte(), 0xEA.toByte(), 0x07, 0xFD.toByte()))!!
        assertEquals(listOf(16, 13, 33, 18, 11, 2026), c.toList())
    }
}

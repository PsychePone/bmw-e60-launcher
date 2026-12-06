package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ramki z bloku E nagrania docs/sesje/2026-11-18-mapa-2.log (znaczenia niesprawdzone w aucie). */
class KCanBodyTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun d(s: BodyState, id: Int, data: String) = KCanBody.decode(id, hex(data), s)!!

    @Test fun drzwiIOswietlenie() {
        var s = BodyState()
        s = d(s, 0x2FC, "81010CFFFFFFFF"); assertEquals(listOf(true, false, false, false), s.doors); assertEquals(false, s.locked)
        s = d(s, 0x2FC, "81040CFFFFFFFF"); assertEquals(listOf(false, true, false, false), s.doors)
        s = d(s, 0x2FC, "81100CFFFFFFFF"); assertTrue(s.doors[2])
        s = d(s, 0x2FC, "81400CFFFFFFFF"); assertTrue(s.doors[3])
        s = d(s, 0x2F6, "F4FC"); assertTrue(s.interiorLight)
        s = d(s, 0x2F6, "F0FC"); assertFalse(s.interiorLight)
    }

    @Test fun zamek() {
        var s = BodyState()
        s = d(s, 0x2FC, "21004CFFFFFFFF"); assertEquals(true, s.locked)
        s = d(s, 0x2FC, "83000CFFFFFFFF"); assertEquals(false, s.locked)
        s = d(s, 0x2FC, "12008CFFFFFFFF"); assertEquals(true, s.locked)
    }

    @Test fun kierunkowskazySwiatlaWycieraczki() {
        var s = BodyState()
        s = d(s, 0x1F6, "91F2"); assertEquals(1, s.indicator)
        s = d(s, 0x1F6, "A1F2"); assertEquals(2, s.indicator)
        s = d(s, 0x1F6, "B3F2"); assertEquals(3, s.indicator)
        s = d(s, 0x1F6, "80F0"); assertEquals(0, s.indicator)
        s = d(s, 0x2A6, "03FC"); assertEquals(3, s.wiperMode); assertEquals(4, s.wiperSensitivity)
    }

    /** 0x314 to nie drogowe (zmienia się przy wycieraczkach) – tylko surowa wartość. */
    @Test fun fahrlicht314TylkoSurowo() {
        var s = d(BodyState(), 0x314, "1106FF"); assertEquals(0x06, s.fahrlicht314); assertFalse(s.highBeam)
        s = d(s, 0x314, "1102FF"); assertEquals(0x02, s.fahrlicht314)
    }

    /** Manetka 0x1EE, sekwencja z nagrania 177–194 s i 246–253 s. */
    @Test fun manetka() {
        var s = BodyState()
        s = d(s, 0x1EE, "04FF"); assertEquals(1, s.stalkTurn); assertFalse(s.stalkTurnFull)
        s = d(s, 0x1EE, "08FF"); assertEquals(1, s.stalkTurn); assertTrue(s.stalkTurnFull)
        s = d(s, 0x1EE, "01FF"); assertEquals(2, s.stalkTurn); assertFalse(s.stalkTurnFull)
        s = d(s, 0x1EE, "02FF"); assertEquals(2, s.stalkTurn); assertTrue(s.stalkTurnFull)
        s = d(s, 0x1EE, "10FF"); assertTrue(s.stalkPush); assertEquals(0, s.stalkTurn)
        s = d(s, 0x1EE, "20FF"); assertTrue(s.stalkPull); assertFalse(s.stalkPush)
        s = d(s, 0x1EE, "00FF")
        assertEquals(0, s.stalkTurn); assertFalse(s.stalkTurnFull); assertFalse(s.stalkPush); assertFalse(s.stalkPull)
    }

    /** Światła 0x21A, wartości z nagrania 141–171 s i 246–253 s. */
    @Test fun swiatla21A() {
        var s = d(BodyState(), 0x21A, "0030BC")
        assertFalse(s.lowBeam); assertFalse(s.highBeam); assertFalse(s.parkingLights)
        s = d(s, 0x21A, "0432DC"); assertTrue(s.parkingLights); assertFalse(s.lowBeam)
        s = d(s, 0x21A, "0532CC"); assertTrue(s.lowBeam); assertTrue(s.parkingLights); assertFalse(s.highBeam)
        s = d(s, 0x21A, "07324C"); assertTrue(s.highBeam); assertTrue(s.lowBeam)
        s = d(s, 0x21A, "25320C"); assertTrue(s.fogFront); assertFalse(s.fogRear); assertFalse(s.highBeam)
        s = d(s, 0x21A, "45321C"); assertTrue(s.fogRear); assertFalse(s.fogFront)
        s = d(s, 0x21A, "02303C"); assertTrue(s.highBeam); assertFalse(s.lowBeam)   // mignięcie bez świateł
    }

    /** Czujnik deszczu 0x226 (nagranie 3 s, 216–219 s). */
    @Test fun deszcz() {
        var s = d(BodyState(), 0x226, "FFFEFF20FF"); assertEquals(false, s.rainAuto); assertNull(s.rainLevel)
        s = d(s, 0x226, "00000001FF"); assertEquals(true, s.rainAuto); assertEquals(0, s.rainLevel)
        s = d(s, 0x226, "FFFDFF01FF"); assertEquals(true, s.rainAuto); assertNull(s.rainLevel)
    }

    @Test fun przebiegPaliwoZasieg() {
        val s = d(BodyState(), 0x330, "405B05281C382017")
        assertEquals(351_040, s.odometerKm)
        assertEquals(40, s.fuelLiters)
        assertEquals(0x1720 shr 4, s.rangeKm)   // 370 km
    }

    @Test fun zasieg366() {
        var s = d(BodyState(), 0x366, "5F9017FC"); assertEquals(377, s.rangeKm)
        s = d(s, 0x366, "AA3017FD"); assertEquals(377, s.rangeKm)   // inny tryb – bez zmiany
        s = d(s, 0x366, "5F2017FC"); assertEquals(370, s.rangeKm)
    }

    @Test fun minuty35E() {
        assertEquals(7, d(BodyState(), 0x35E, "1EF007E502F1D8FF").tripMinutes)
    }

    @Test fun obceIKrotkie() {
        assertNull(KCanBody.decode(0x123, hex("00"), BodyState()))
        assertNull(KCanBody.decode(0x330, hex("40"), BodyState()))
        assertNull(KCanBody.decode(0x226, hex("FFFE"), BodyState()))
        assertNull(KCanBody.decode(0x1EE, hex(""), BodyState()))
    }
}

package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ramki wzięte z nagrań z auta (docs/sesje/2026-11-18-*.log). */
class KCanDecodeTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun apply(c: Climate, id: Int, data: String) = KCanDecode.climate(id, hex(data), c)

    @Test fun statusKlimy() {
        val c = Climate()
        apply(c, 0x242, "01F1FCFFFF")
        assertTrue(c.live); assertTrue(c.ac); assertTrue(c.on); assertFalse(c.recirc); assertFalse(c.maxDefrost)
        apply(c, 0x242, "11F1FCFFFF"); assertTrue(c.recircAuto); assertFalse(c.recirc)
        apply(c, 0x242, "21F1FCFFFF"); assertTrue(c.recirc); assertFalse(c.recircAuto)
        apply(c, 0x242, "01F5FCFFFF"); assertTrue(c.maxDefrost)
        apply(c, 0x242, "00F0FCFFFF"); assertFalse(c.on); assertFalse(c.ac)
        apply(c, 0x242, "25F1FCFFFF"); assertTrue(c.maxCool); assertTrue(c.recirc); assertTrue(c.ac)
    }

    @Test fun tylnaSzyba() {
        val c = Climate()
        apply(c, 0x2D5, "FDFF"); assertTrue(c.rearDefrost)
        apply(c, 0x2D5, "FCFF"); assertFalse(c.rearDefrost)
    }

    @Test fun fotele() {
        val c = Climate()
        apply(c, 0x232, "3F40F0"); assertEquals(3, c.seatDriver); assertEquals(0.5f, c.seatBalanceDriver, 1e-6f)
        apply(c, 0x232, "1F40F7"); assertEquals(1, c.seatDriver); assertEquals(1f, c.seatBalanceDriver, 1e-6f)
        apply(c, 0x22A, "0FC0F9"); assertEquals(0, c.seatPass); assertEquals(0f, c.seatBalancePass, 1e-6f)
    }

    @Test fun rozdzialNawiewu() {
        val c = Climate()
        apply(c, 0x2E6, "0A64003280FFFFFF")
        assertEquals(1, c.ventWindshield); assertEquals(10, c.ventFaceDriver); assertEquals(0, c.ventFeetDriver)
        assertEquals(0, c.ventCenterTemp)
        apply(c, 0x2E6, "0000006480FFFFFF"); assertEquals(4, c.ventCenterTemp)
        apply(c, 0x2E6, "0000000080FFFFFF"); assertEquals(-4, c.ventCenterTemp)
        apply(c, 0x2E6, "000000257FFFFFFF"); assertEquals(-1, c.ventCenterTemp)
        apply(c, 0x2EA, "FF1764FF23FFFFFF"); assertEquals(2, c.ventFacePass); assertEquals(10, c.ventFeetPass)
    }

    @Test fun programAutoWebastoTimery() {
        val c = Climate()
        apply(c, 0x3DF, "6FB9FC"); assertEquals(0, c.autoIntensity)
        apply(c, 0x3DF, "5FB9FC"); assertEquals(1, c.autoIntensity)
        apply(c, 0x3DF, "9FB9FC"); assertEquals(2, c.autoIntensity)
        apply(c, 0x2F0, "78F0"); assertTrue(c.webastoVent)
        apply(c, 0x2F0, "74F0"); assertFalse(c.webastoVent)
        assertFalse(c.webastoHeat)
        apply(c, 0x2F0, "34F0"); assertFalse(c.webastoHeat)
        apply(c, 0x5E2, "1103000104 04FCFF".replace(" ", "")); assertEquals("04:04" to false, c.timer1)
        apply(c, 0x5E2, "110300020202FDFF"); assertEquals("02:02" to true, c.timer2)
    }

    @Test fun autoManual() {
        val c = Climate()
        apply(c, 0x2E6, "141E643220FFFFFF"); assertTrue(c.auto)
        apply(c, 0x2E6, "0A64003280FFFFFF"); assertFalse(c.auto)     // nawiew ustawiony w CCC
        apply(c, 0x2E6, "64000032A0FFFFFF"); assertFalse(c.auto)     // rozmrażanie szyby
    }

    @Test fun napisWebasto() {
        val c = Climate()
        assertEquals("07:15", c.webastoText(600))                    // bez auta: makieta
        c.live = true
        assertEquals("–", c.webastoText(600))
        c.timer1 = "04:04" to false; c.timer2 = "02:02" to false
        assertEquals("wył.", c.webastoText(600))
        c.timer1 = "07:15" to true; c.timer2 = "16:30" to true
        assertEquals("16:30", c.webastoText(600))                    // 10:00 → najbliższy 16:30
        assertEquals("07:15", c.webastoText(17 * 60))                // 17:00 → jutro 07:15
    }

    @Test fun obcaRamkaNieRuszaStanu() {
        val c = Climate()
        assertFalse(apply(c, 0x1A0, "008000C0FD00A081")); assertFalse(c.live)
    }

    @Test fun galka() {
        val k = KnobDecoder()
        assertEquals(emptyList<KnobDecoder.Event>(), k.decode(hex("0FC00000F428")))
        assertEquals(listOf(KnobDecoder.Event.Rotate(1)), k.decode(hex("0FC00100F428")))
        assertEquals(listOf(KnobDecoder.Event.Rotate(-2)), k.decode(hex("0FC0FFFFF428")))
        assertEquals(listOf(KnobDecoder.Event.Press), k.decode(hex("0FC1FFFFF428")))
        assertEquals(listOf(KnobDecoder.Event.PressUp, KnobDecoder.Event.Push(KnobDecoder.Tilt.DOWN)), k.decode(hex("04C0FFFFF428")))
        assertEquals(listOf(KnobDecoder.Event.Menu), k.decode(hex("0FC4FFFFF428")))
    }

    @Test fun candump() {
        val f = KCanLink.parseCandump("(1795014779.609494) kcan 0A8#23B7F9B0F90F0F00")!!
        assertEquals(0x0A8, f.second); assertEquals(8, f.third.size)
    }

    /** Odpowiedzi IHKA z auta 19.11.2026 (docs/sesje/diag/poll-20261119.log), dane po `70 lid 01`. */
    @Test fun ihka() {
        val c = Climate()
        KCanDecode.ihka(0x03, hex("302C005003FE"), c)
        assertTrue(c.setpointLive); assertEquals(24.0f, c.tempDriver); assertEquals(22.0f, c.tempPass); assertFalse(c.fanAuto)
        KCanDecode.ihka(0x03, hex("2C2D00D003FE"), c)
        assertEquals(22.5f, c.tempPass); assertTrue(c.fanAuto)
        KCanDecode.ihka(0x02, hex("2C2C620710131500"), c)
        assertEquals(0x15, c.fanPct); assertEquals(1, Climate.fanStep(c.fanPct))
        assertEquals(9, Climate.fanStep(0x64)); assertEquals(0, Climate.fanStep(0)); assertEquals(5, Climate.fanStep(0x3C))
        c.live = true; assertTrue(c.tempText(22.5f) != "–")   // z auta, ale nastawa znana – bez kreski
    }

    /** 0x338 z nagrania 18.11.2026 (docs/sesje/2026-11-18-mapa-2.log, blok E). */
    @Test fun rpmAndTorque() {
        assertEquals(983, KCanDecode.rpm(hex("87B301005C0F803C")))   // zimny start
        assertEquals(0, KCanDecode.rpm(hex("EB50FB000000F400")))
        assertEquals(13.0, KCanDecode.torqueNm(hex("0EA201A0010F0F02"))!!, 0.01)   // 0x1A × 0,5
        assertEquals(-40.0, KCanDecode.torqueNm(hex("00000000FB0F0F02"))!!, 0.01)
    }

    @Test fun engineTemps() {
        assertEquals(12 to 13, KCanDecode.engineTemps(hex("3C3D66B6C6B00DC3")))   // zimny start
        assertEquals(87 to 84, KCanDecode.engineTemps(hex("878463B60E390D84")))   // po jeździe
        assertEquals(null to 84, KCanDecode.engineTemps(hex("FF8463B6")))
    }

    @Test fun steeringAngle() {
        assertEquals(-11.8, KCanDecode.steeringAngle(hex("F4FEFC0000FFF1"))!!, 0.05)
        assertEquals(0.0, KCanDecode.steeringAngle(hex("0000FC0000FFF1"))!!, 0.001)
    }

    @Test fun ccList() {
        assertEquals(0 to listOf(164), KCanDecode.ccList(hex("00A400FEFFFEFF")))
        assertEquals(0 to listOf(164, 40), KCanDecode.ccList(hex("00A4002800FEFF")))
        assertEquals(0 to emptyList<Int>(), KCanDecode.ccList(hex("00FEFFFEFFFEFF")))
        assertEquals(null, KCanDecode.ccList(hex("00A400")))
    }

    @Test fun checkControl() {
        assertEquals(0x28 to 0x02, KCanDecode.checkControl(hex("280002F000FEFEFE")))
        assertEquals(0x28 to 0x01, KCanDecode.checkControl(hex("280001F000FEFEFE")))
        assertEquals(164 to 0x04, KCanDecode.checkControl(hex("A40004F000FEFEFE")))   // płyn do spryskiwaczy, 19.11.2026
        assertEquals(null, KCanDecode.checkControl(hex("FFFF02F000FEFEFE")))
    }

    /** 0x362 z nagrania 19.11.2026 (docs/sesje/diag/kcan-20261119-150105.log). */
    @Test fun tripAverages() {
        assertEquals(25.1 to 19.0, KCanDecode.tripAverages(hex("FBE00BFDC009E5")))
    }
    /** 0x1D2: P z nagrania 18.11.2026, reszta wg opendbc E9x (docs/03). */
    @Test fun skrzyniaBieg() {
        assertEquals("P", KCanDecode.gearText(hex("E10FFFDCF0FF")))
        assertEquals("D 3", KCanDecode.gearText(hex("787FFF0CF0FF")))
        assertEquals("DS 4", KCanDecode.gearText(hex("788FFF0CF1FF")))
        assertEquals("M2", KCanDecode.gearText(hex("786FFF0CF2FF")))
        assertEquals("D", KCanDecode.gearText(hex("780FFF0CF0FF")))
        assertEquals("R", KCanDecode.gearText(hex("D20FFF0CF0FF")))
        assertEquals(null, KCanDecode.gearText(hex("710FFF0CF0FF")))   // zła negacja
    }
}

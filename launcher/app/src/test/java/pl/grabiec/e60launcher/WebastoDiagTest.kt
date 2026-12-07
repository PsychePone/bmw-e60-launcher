package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebastoDiagTest {
    private fun hex(s: String) = s.replace(" ", "").let { t -> ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }

    @Test fun stan() {
        val s = WebastoParse.status(hex("61 04 30 B6 13 00 00 00"))!!   // 0x30 = 48 − 40; 0xB6 = 182 × 0,06826
        assertEquals(8, s.coolantC)
        assertEquals(12.42f, s.voltage, 0.01f)
        assertEquals(0x13, s.state)
        assertEquals(0f, s.pumpHz, 0f)
        assertEquals(2.0f, WebastoParse.status(hex("61 04 30 B6 1D 40 50 32"))!!.pumpHz, 0.001f)   // 10000/50/100
        assertNull(WebastoParse.status(hex("61 04 30 B6")))
        assertNull(WebastoParse.status(hex("7F 21 12")))
    }

    @Test fun kodowanieLicznikiPrzekazniki() {
        assertEquals(WebastoParse.Coding(true, false, false), WebastoParse.coding(hex("62 30 00 01")))
        assertEquals(WebastoParse.Coding(false, false, false), WebastoParse.coding(hex("62 30 00 00")))
        assertTrue(WebastoParse.coding(hex("62 30 00 81"))!!.disabled)
        assertEquals(0x0348, WebastoParse.starts(hex("61 03 00 00 00 48 03")))
        assertEquals(312, WebastoParse.hours(hex("61 02 00 00 00 00 38 01")))
        assertEquals(0x80, WebastoParse.relays(hex("70 02 01 80")))
        assertNull(WebastoParse.relays(hex("70 03 01 80")))
    }

    @Test fun stanyPoPolsku() {
        assertEquals(WebastoParse.Group.LOCK, WebastoParse.group(0x2F))
        assertEquals("Zablokowane", WebastoParse.stateText(0x2F))
        assertEquals("Żarzenie świecy", WebastoParse.stateText(0x2A))
        assertEquals(1, WebastoParse.startStep(0x2A))
        assertEquals(3, WebastoParse.startStep(0x24))
        assertNull(WebastoParse.startStep(0x13))
        assertEquals("Stan 99", WebastoParse.stateText(0x99))
    }

    @Test fun dozwoloneTylkoTeZapytania() {
        assertTrue(KCanDiag.allowed(0x7A, hex("2104")))
        assertTrue(KCanDiag.allowed(0x7A, hex("3125")))
        assertTrue(KCanDiag.allowed(0x7A, hex("3121")))
        assertTrue(KCanDiag.allowed(0x7A, hex("3122")))
        assertFalse(KCanDiag.allowed(0x7A, hex("3123")))       // inne testy wykonawcze – nie
        assertFalse(KCanDiag.allowed(0x7A, hex("2E3000")))     // zapis kodowania – nie
        assertFalse(KCanDiag.allowed(0x78, hex("3121")))
    }

    private fun answers(map: Map<String, String>, sent: MutableList<String>) = { _: Int, p: ByteArray, _: Long ->
        val k = p.joinToString("") { "%02X".format(it) }
        sent += k
        map[k]?.let(::hex)
    }

    private fun waitIdle(d: WebastoDiag) { var n = 0; while (d.busy && n++ < 200) Thread.sleep(10) }

    @Test fun odczytZablokowanego() {
        val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
        val d = WebastoDiag(answers(mapOf(
            "2104" to "61 04 30 B6 2F 00 00 00", "300201" to "70 02 01 00", "223000" to "62 30 00 01",
            "2103" to "61 03 00 00 00 48 03", "2102" to "61 02 00 00 00 00 38 01", "1802FFFF" to "58 01 9B 2E 61",
        ), sent), hold = {}, post = { it.run() }, log = {})
        d.read(); waitIdle(d)
        assertEquals(true, d.responding)
        assertTrue(d.locked)
        assertTrue(d.attention)
        assertEquals(840, d.starts)
        assertFalse(sent.any { it.startsWith("31") })           // odczyt niczego nie uruchamia
    }

    @Test fun nieudanyOdczytBledowZostawiaOstatniaListe() {
        val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
        var faultsOk = true
        val base = mapOf("2104" to "61 04 BE A3 31 6C 00 00", "300201" to "70 02 01 10")
        val d = WebastoDiag({ a, p, t ->
            val k = p.joinToString("") { "%02X".format(it) }
            if (k == "1802FFFF") { sent += k; hex(if (faultsOk) "58 02 9B 32 61 9B 28 61" else "7F 18 21") }
            else answers(base, sent)(a, p, t)
        }, hold = {}, post = { it.run() }, log = {}, tickMs = 1)
        d.read(); waitIdle(d)
        assertEquals(listOf(0x9B32, 0x9B28), d.faults!!.map { it.code })
        assertFalse(d.faultsStale)
        faultsOk = false; sent.clear()
        d.read(); waitIdle(d)
        assertEquals(3, sent.count { it == "1802FFFF" })            // trzy próby
        assertEquals(listOf(0x9B32, 0x9B28), d.faults!!.map { it.code })   // lista nie znika
        assertTrue(d.faultsStale)
        assertEquals(150, d.status!!.coolantC)                      // 0xBE − 40, jak w aucie 07.12.2026
    }

    @Test fun brakOdpowiedzi() {
        val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
        val d = WebastoDiag(answers(emptyMap(), sent), hold = {}, post = { it.run() }, log = {})
        d.read(); waitIdle(d)
        assertEquals(false, d.responding)
        assertEquals(listOf("2104", "2104", "2104"), sent.toList())
    }

    @Test fun testPracyZPlomieniem() {
        var t = 0L
        var tick = -1
        val states = listOf("40", "2A", "1D", "24", "15")      // żarzenie → paliwo → płomień → pełna moc, potem AUS
        val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
        val d = WebastoDiag({ _, p, _ ->
            val k = p.joinToString("") { "%02X".format(it) }; sent += k
            when (k) {
                "3121", "3122" -> hex("71 ${k.substring(2)}")
                "2104" -> { tick++; t += 10_000; hex("61 04 30 B6 ${states.getOrElse(tick) { if (tick > 8) "13" else "15" }} 40 50 32") }
                "300201" -> hex(if (tick >= 3) "70 02 01 80" else "70 02 01 30")
                else -> null
            }
        }, hold = {}, post = { it.run() }, now = { t }, log = {}, tickMs = 1).also { it.startTest() }
        waitIdle(d)
        assertEquals(WebastoDiag.TestResult.FLAME, d.testResult)
        assertEquals(30_000L, d.flameAtMs)
        assertTrue(d.testSteps.containsAll(listOf(1, 2, 3)))
        assertFalse(sent.contains("3122"))                       // zgasło samo, bez polecenia stop
    }

    @Test fun testOdrzucony() {
        val d = WebastoDiag({ _, p, _ -> if (p[0] == 0x31.toByte()) hex("7F 31 22") else null }, hold = {}, post = { it.run() }, log = {})
        d.startTest(); waitIdle(d)
        assertEquals(WebastoDiag.TestResult.REFUSED, d.testResult)
    }
}

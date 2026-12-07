package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Błędy sterowników: identyfikacja, odpowiedź 18, status, zapis listy, skan z udawanymi sterownikami. */
class DtcTest {
    private fun hex(s: String) = s.replace(" ", "").let { t -> ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }

    @Test fun indeksZIdentyfikacjiIhka() {
        // odpowiedź panelu klimy z auta (docs/sesje/diag/diag-scan-20261119-135747.txt)
        assertEquals(0x0791, DtcParse.diagIndex(hex("5A 80 00 00 09 12 23 98 09 09 07 91 47 4E 20 05 03 07 21 00")))
        assertNull(DtcParse.diagIndex(hex("7F 1A 12")))
        assertNull(DtcParse.diagIndex(null))
    }

    @Test fun bledyIStatus() {
        val f = DtcParse.faults(hex("58 02 9C 5C 61 9C 4E 21"))!!
        assertEquals(listOf(0x9C5C, 0x9C4E), f.map { it.code })
        assertTrue(f[0].present && f[0].stored && !f[0].lamp)
        assertTrue(!f[1].present && f[1].stored)
        assertEquals(emptyList<DtcFault>(), DtcParse.faults(hex("58 00")))
        assertNull(DtcParse.faults(hex("7F 18 11")))
        assertEquals(1, DtcParse.faults(hex("58 02 9C 5C E1 9C"))!!.size)          // ucięta odpowiedź – bez śmieci
        assertTrue(DtcParse.faults(hex("58 01 9C 5C E1"))!![0].lamp)
    }

    @Test fun zapisListy() {
        val l = listOf(DtcFound(0x78, 0x0791, listOf(DtcFault(0x9C5C, 0x61))), DtcFound(0x60, 0x06E0, emptyList()), DtcFound(0x40, 0x0690))
        val s = DtcParse.encode(l)
        assertEquals("78:0791:9C5C/61;60:06E0:;40:0690:?", s)
        assertEquals(l, DtcParse.decode(s))
        assertEquals(emptyList<DtcFound>(), DtcParse.decode(null))
    }

    private class MemStore(var list: String? = null) : DtcStore {
        override fun load() = list to 0L
        override fun save(list: String, time: Long) { this.list = list }
    }

    private fun scanner(store: MemStore, asked: MutableList<String>) = DtcScanner(
        req = { a, p, _ ->
            val q = "%02X:%s".format(a, p.joinToString("") { "%02X".format(it) }); asked += q
            when (q) {
                "78:1A80" -> hex("5A 80 00 00 09 12 23 98 09 09 07 91")
                "78:1802FFFF" -> hex("58 01 9C 5C 61")
                "60:1A80" -> hex("5A 80 00 00 06 98 31 25 01 01 06 E0")
                "60:1802FFFF" -> hex("58 00")
                "12:1A80" -> hex("7F 1A 12")                     // odmowa identyfikacji – sterownik i tak jest
                "12:1802FFFF" -> hex("58 00")
                else -> null
            }
        },
        store = store, now = { 1000L }, addresses = listOf(0x12, 0x60, 0x78), log = {},
    )

    private fun waitIdle(s: DtcScanner) { val end = System.currentTimeMillis() + 3000; Thread.sleep(50); while (s.busy && System.currentTimeMillis() < end) Thread.sleep(10) }

    @Test fun skanZnajdujeIZapamietuje() {
        val store = MemStore(); val asked = mutableListOf<String>()
        val s = scanner(store, asked)
        s.start(); waitIdle(s)
        assertEquals(listOf(0x12, 0x60, 0x78), s.found.map { it.addr })   // 0x12 odmówił 1A 80, ale jest
        assertEquals(1, s.faultCount)
        assertEquals("12:0000:;60:06E0:;78:0791:9C5C/61", store.list)
        assertEquals(1000L, s.time)
        // drugie sprawdzenie: tylko zapamiętane sterowniki, bez szukania
        asked.clear()
        val s2 = scanner(store, asked)
        assertEquals(3, s2.found.size)
        s2.start(); waitIdle(s2)
        assertEquals(listOf("12:1802FFFF", "60:1802FFFF", "78:1802FFFF"), asked)
    }

    @Test fun kasowanieIPonownyOdczyt() {
        if (!DtcScanner.CLEAR_ENABLED) return
        val store = MemStore("78:0791:9C5C/61,9C4E/21;60:06E0:"); val asked = mutableListOf<String>()
        var cleared = false
        val s = DtcScanner(req = { a, p, _ ->
            val q = "%02X:%s".format(a, p.joinToString("") { "%02X".format(it) }); asked += q
            when (q) {
                "78:14FFFF" -> { cleared = true; hex("54 FF FF") }
                "78:1802FFFF" -> if (cleared) hex("58 01 9C 5C 61") else hex("58 02 9C 5C 61 9C 4E 21")
                else -> null
            }
        }, store = store, now = { 2000L }, log = {})
        s.clear(null); waitIdle(s)
        assertEquals(listOf("78:14FFFF", "78:1802FFFF"), asked)          // tylko sterowniki z błędami
        assertEquals(1, s.faultCount)
        assertEquals("Skasowano 2 błędy · 1 wrócił – usterka trwa", s.clearInfo)
        assertEquals("78:0791:9C5C/61;60:06E0:", store.list)
    }
}

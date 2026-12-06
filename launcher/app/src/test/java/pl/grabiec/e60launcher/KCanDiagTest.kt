package pl.grabiec.e60launcher

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Klient diagnostyki: format ramek BMW (adres w pierwszym bajcie), składanie ISO-TP, blokady odczytu. */
class KCanDiagTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun h(b: ByteArray) = b.joinToString("") { "%02X".format(it) }

    @Test fun zapytanieIOdpowiedzWielokrotna() {
        val sent = mutableListOf<String>()
        lateinit var d: KCanDiag
        d = KCanDiag { frames ->
            frames.forEach { f ->
                sent += "%03X#%s".format(f.id, h(f.data))
                // „sterownik” odpowiada: First Frame 10 bajtów, po Flow Control dwie ramki kolejne
                if (h(f.data) == "78033013" + "01") Thread {
                    Thread.sleep(20); d.onFrame(0x678, hex("F1100A7013010102"))
                }.start()
                if (h(f.data) == "78300000") Thread {
                    Thread.sleep(20); d.onFrame(0x678, hex("F1210304050607"))
                }.start()
            }
            true
        }
        val r = d.request(0x78, hex("301301"), 2000)!!
        assertEquals("7013010102030405", h(r).take(16))
        assertEquals(10, r.size)
        assertEquals(listOf("6F1#7803301301", "6F1#78300000"), sent)
    }

    @Test fun odpowiedzPojedynczaIOczekiwanie() {
        lateinit var d: KCanDiag
        d = KCanDiag {
            Thread {
                Thread.sleep(10); d.onFrame(0x678, hex("F1037F1A78"))                // „chwileczkę”
                Thread.sleep(10); d.onFrame(0x123, hex("F1025A80"))                  // obca ramka
                Thread.sleep(10); d.onFrame(0x678, hex("F1035A8001"))
            }.start(); true
        }
        assertArrayEquals(hex("5A8001"), d.request(0x78, hex("1A80"), 2000))
    }

    @Test fun brakOdpowiedzi() {
        assertNull(KCanDiag { true }.request(0x78, hex("1A80"), 100))
    }

    @Test(expected = IllegalArgumentException::class) fun sterowanieZablokowane() {
        KCanDiag { true }.request(0x78, hex("301307"), 100)                         // $30 … $07 = sterowanie
    }

    @Test(expected = IllegalArgumentException::class) fun innySterownikTylkoIdentIBledy() {
        KCanDiag { true }.request(0x12, hex("2101"), 100)                           // $21 tylko do panelu klimy
    }

    @Test fun dozwoloneZapytania() {
        assertEquals(true, KCanDiag.allowed(0x12, hex("1A80")))
        assertEquals(true, KCanDiag.allowed(0x60, hex("1802FFFF")))
        assertEquals(DtcScanner.CLEAR_ENABLED, KCanDiag.allowed(0x78, hex("14FFFF")))   // kasowanie = zapis, za zgodą
        assertEquals(false, KCanDiag.allowed(0x60, hex("301307")))
        assertEquals(false, KCanDiag.allowed(0x78, hex("301307")))
    }
}

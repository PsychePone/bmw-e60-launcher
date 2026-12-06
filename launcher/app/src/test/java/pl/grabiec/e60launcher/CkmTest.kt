package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** CKM świateł i zamków – bajty z nagrania docs/sesje/2026-11-18-mapa (blok C: zmiany w CCC i statusy modułów). */
class CkmTest {
    private fun b(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun hex(t: KCanLink.Tx) = "%03X#".format(t.id) + t.data.joinToString("") { "%02X".format(it) }

    @Test fun odczytSwiatel() {
        // status 0x3DD: potrójne wł., mignięcia wł., 30 s, dzienne wł.
        assertEquals(mapOf(Ckm.K_TRIPLE to 0, Ckm.K_FLASH_LOCK to 0, Ckm.K_FLASH_UNLOCK to 0, Ckm.K_FOLLOW to 3, Ckm.K_DRL to 1),
            Ckm.decodeLights(b("AA1EF6")))
        assertEquals(1, Ckm.decodeLights(b("9A1EF5"))[Ckm.K_TRIPLE])       // potrójne wył.
        assertEquals(1, Ckm.decodeLights(b("A61EF5"))[Ckm.K_FLASH_LOCK])   // mignięcie przy zamknięciu wył.
        assertEquals(1, Ckm.decodeLights(b("A91EF5"))[Ckm.K_FLASH_UNLOCK]) // mignięcie przy otwarciu wył.
        assertEquals(0, Ckm.decodeLights(b("AA00F5"))[Ckm.K_FOLLOW])
        // konfiguracja CCC 0x3DC z polami „bez zmian” (11) – pomijane
        assertEquals(null, Ckm.decodeLights(b("AF14F5"))[Ckm.K_FLASH_LOCK])
        assertEquals(2, Ckm.decodeLights(b("AF14F5"))[Ckm.K_FOLLOW])
    }

    @Test fun odczytZamkow() {
        assertEquals(mapOf(Ckm.K_LOCK_DRIVE to 0, Ckm.K_RELOCK to 0, Ckm.K_UNLOCK to 1), Ckm.decodeLocks(b("65FF")))
        assertEquals(0, Ckm.decodeLocks(b("66FF"))[Ckm.K_UNLOCK])          // pilot: drzwi kierowcy
        assertEquals(1, Ckm.decodeLocks(b("69FF"))[Ckm.K_RELOCK])          // zamknij, gdy nikt nie otworzył
        assertEquals(1, Ckm.decodeLocks(b("55FF"))[Ckm.K_LOCK_DRIVE])      // zamykanie po ruszeniu wył.
    }

    @Test fun ramkiJakZCcc() {
        val s = CarSettings()
        Ckm.decodeLights(b("AA1EF6")).forEach { (k, v) -> s.setFromCar(k, v) }
        Ckm.decodeLocks(b("65FF")).forEach { (k, v) -> s.setFromCar(k, v) }
        assertEquals("3DC#AA1EF6", hex(Ckm.lightsFrame(s)))
        assertEquals("3D4#65FF", hex(Ckm.locksFrame(s)))
        s.setFromCar(Ckm.K_FLASH_LOCK, 1); assertEquals("3DC#A61EF6", hex(Ckm.lightsFrame(s)))
        s.setFromCar(Ckm.K_UNLOCK, 0); s.setFromCar(Ckm.K_RELOCK, 1)
        assertEquals("3D4#6AFF", hex(Ckm.locksFrame(s)))
        s.setFromCar(Ckm.K_LOCK_DRIVE, 1); s.setFromCar(Ckm.K_RELOCK, 0); s.setFromCar(Ckm.K_UNLOCK, 1)
        assertEquals("3D4#55FF", hex(Ckm.locksFrame(s)))
    }
}

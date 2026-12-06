package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class CheckControlTest {
    @Test fun parsesCatalogEntries() {
        val c = CcCatalog.parse("""{"codes": {
            "10": {"title": "Tytuł", "detail": "Opis", "priority": "red", "en": "Title"},
            "11": {"en": "Only english"},
            "x": {"title": "zly klucz"}
        }}""")
        assertEquals(2, c.size)
        assertEquals(CheckControlMsg(10, "Tytuł", "Opis", CcPriority.RED), c.lookup(10))
        assertEquals("Only english", c.lookup(11).title)
        assertEquals(CcPriority.YELLOW, c.lookup(11).priority)
        assertNull(c.lookup(11).detail)
    }

    @Test fun unknownCodeStillShows() {
        val m = CcCatalog.parse("""{"codes": {}}""").lookup(999)
        assertEquals(999, m.id)
        assertEquals("CC-ID 999", m.detail)
    }

    /** Plik z aplikacji musi się parsować, inaczej katalog po cichu byłby pusty. */
    @Test fun bundledCatalogIsValid() {
        val c = CcCatalog.parse(File("src/main/assets/check_control.json").readText())
        assertEquals(393, c.size)
        assertEquals(CheckControlMsg(15, "Otwarte drzwi przednie lewe", null, CcPriority.RED), c.lookup(15))
        assertEquals(CcPriority.YELLOW, c.lookup(164).priority) // płyn do spryskiwaczy
    }
}

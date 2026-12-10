package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceNavTest {
    /** Polecenia nawigacji z przycisku głosu (autor 24.11.2026: „ustaw nawigację na …”). */
    @Test fun polecenia() {
        assertEquals("Manufakturę", VoiceNav.parse("ustaw nawigację na Manufakturę"))
        assertEquals("Marszałkowska 100", VoiceNav.parse("Nawiguj do Marszałkowska 100"))
        assertEquals("Orlen", VoiceNav.parse("jedź do Orlen"))
        assertEquals("Warszawy Centralnej", VoiceNav.parse("prowadź mnie do Warszawy Centralnej."))
        assertEquals("Dom", VoiceNav.parse("jedź do domu"))
        assertEquals("Praca", VoiceNav.parse("nawiguj do pracy"))
        assertEquals("najbliższej stacji", VoiceNav.parse("wyznacz trasę do najbliższej stacji"))
        assertEquals("Galerii Łódzkiej", VoiceNav.parse("jak dojechać do Galerii Łódzkiej?"))
    }

    @Test fun inne() {
        assertNull(VoiceNav.parse("jaka jest pogoda"))
        assertNull(VoiceNav.parse("zadzwoń do mamy"))
        assertNull(VoiceNav.parse("nawiguj"))
    }
}

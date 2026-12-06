package pl.grabiec.e60launcher

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Które elementy gałka może wybrać – karta Auto: blok 32..552 × 120..552 z przewijaną listą. */
class KnobReachTest {
    private val block = Rect(32f, 120f, 552f, 552f)

    @Test fun widocznyElement() {
        val r = Rect(32f, 150f, 552f, 400f)
        assertTrue(Knob.isReachable(r, r, block))
    }

    /** Blok „Silnik” przewinięty pod kartę – widoczna część pusta, ale jest w kolumnie listy. */
    @Test fun przewinietyPodKarte() {
        assertTrue(Knob.isReachable(Rect(32f, 600f, 552f, 700f), Rect.Zero, block))
        assertTrue(Knob.isReachable(Rect(32f, 0f, 552f, 100f), Rect.Zero, block))
    }

    /** Element schowany za krawędzią zwężonej karty (w poziomie) – nie do wybrania, jak dotąd. */
    @Test fun schowanyWPoziomie() {
        assertFalse(Knob.isReachable(Rect(700f, 150f, 800f, 300f), Rect.Zero, block))
    }

    /** Niewidoczny, choć leży w obszarze bloku (przykryty / zwinięty) – nie do wybrania. */
    @Test fun niewidocznyWObszarze() {
        assertFalse(Knob.isReachable(Rect(32f, 200f, 552f, 300f), Rect.Zero, block))
        assertFalse(Knob.isReachable(Rect.Zero, Rect.Zero, block))
    }
}

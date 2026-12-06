package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Parsowanie napisów, które EventCenter wkłada do rozgłoszenia z danymi auta. */
class CarDataTest {
    @Test fun range() {
        assertEquals(412, CarData.leadingInt("412km"))
        assertEquals(256, CarData.leadingInt("256mile"))
        assertEquals(40, CarData.leadingInt("40"))
        assertNull(CarData.leadingInt("km"))
    }

    @Test fun temperature() {
        assertEquals(12.5f, CarData.parseTemp("12.5℃")!!, 0.001f)
        assertEquals(12.5f, CarData.parseTemp("12,5℃")!!, 0.001f)   // DecimalFormat z polskim językiem
        assertEquals(-3.0f, CarData.parseTemp("-3.0℃")!!, 0.001f)
        assertEquals(12.5f, CarData.parseTemp("54.5℉")!!, 0.001f)
        assertNull(CarData.parseTemp("℃"))
    }

    @Test fun gear() {
        assertEquals(Gear.P, CarData.gearOf(0))
        assertEquals(Gear.N, CarData.gearOf(1))
        assertEquals(Gear.D, CarData.gearOf(2))
        assertEquals(Gear.R, CarData.gearOf(3))
        assertNull(CarData.gearOf(7))
    }
}

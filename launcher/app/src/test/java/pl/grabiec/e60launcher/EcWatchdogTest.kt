package pl.grabiec.e60launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EcWatchdogTest {
    @Test fun polaczonyNicNieRobi() = assertFalse(EcWatchdog.shouldRestart(true, 60_000, 60_000))
    @Test fun krotkieRozlaczenieCzeka() = assertFalse(EcWatchdog.shouldRestart(false, 4_000, 60_000))
    @Test fun dlugieRozlaczenieRestart() = assertTrue(EcWatchdog.shouldRestart(false, 5_000, 60_000))
    @Test fun nieCzesciejNizCo30s() = assertFalse(EcWatchdog.shouldRestart(false, 20_000, 10_000))
}

package pl.grabiec.e60link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    @Test fun porownanieWersji() {
        assertTrue(AppUpdater.newer("v0.5", "0.4"))
        assertTrue(AppUpdater.newer("v1.0", "0.9"))
        assertTrue(AppUpdater.newer("v0.4.1", "0.4"))
        assertTrue(AppUpdater.newer("v0.10", "0.9"))
        assertFalse(AppUpdater.newer("v0.4", "0.4"))
        assertFalse(AppUpdater.newer("v0.3", "0.4"))
        assertFalse(AppUpdater.newer("", "0.4"))
    }
}

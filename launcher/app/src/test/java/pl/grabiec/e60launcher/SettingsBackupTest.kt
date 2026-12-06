package pl.grabiec.e60launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SettingsBackupTest {
    @Test fun eksportImportZachowujeTypy() {
        val src = mapOf(
            "ustawienia" to mapOf("motyw" to 1, "klawisz_romb_l" to 8),
            "komputer" to mapOf("limit_wl" to true, "dystans" to 12.5f, "start" to 1_700_000_000_000L, "x" to "a"),
            "aplikacje" to mapOf("ukryte" to setOf("com.a", "com.b")),
        )
        val back = SettingsBackup.fromJson(org.json.JSONObject(SettingsBackup.toJson(src).toString()))
        assertEquals(src, back)
    }

    @Test fun bezTokenu() = assertFalse("aktualizacja" in SettingsBackup.FILES)
}

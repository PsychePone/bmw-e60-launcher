package pl.grabiec.e60launcher

import android.util.Log

/**
 * Ustawienia auta (CKM) przez K-CAN – światła i zamki (Piotr 22.11.2026, docs/09 sekcja 0; ramki z nagrania
 * docs/sesje/2026-11-18-mapa.md, blok C). CCC wysyła `Konfiguration_…` tylko przy zmianie, moduł odpowiada `Status_…`
 * z tymi samymi danymi. Pola wł./wył. 2-bitowe: `10` = wł. / pierwsza opcja, `01` = wył., `11` = brak / bez zmian.
 *
 *  - Światła `0x3DC` (CCC) / `0x3DD` (status), 3 bajty, np. `AA 0A F6`:
 *    B0 bity 4–5 potrójne mignięcie kierunkowskazu, 2–3 mignięcie przy zamknięciu, 0–1 przy otwarciu (bity 6–7 = `10`);
 *    B1 światła odprowadzające w sekundach (0 / 10 / 20 / 30); B2 bity 0–1 światła dzienne (`F5` wył., `F6` wł.).
 *  - Zamki `0x3D4` / `0x3D5`, 2 bajty, np. `65 FF`: B0 bity 4–5 zamykanie po ruszeniu, 2–3 zamknij, gdy nikt nie otworzył
 *    drzwi, 0–1 pilot otwiera (`01` wszystkie drzwi, `10` drzwi kierowcy); bity 6–7 = `01`.
 *
 * **Odczyt** (status → Ustawienia) – działa od razu. **Zapis** – ID 0x3DC / 0x3D4 spoza `KCanLink.TX_ALLOWED`
 * (każde nowe ID: zgoda Piotra, test w aucie – procedura w docs/09) → [txEnabled] = false, zmiana w Ustawieniach wraca
 * do stanu auta.
 */
object Ckm {
    private const val TAG = "E60Ckm"
    /** Zapis do auta – dopiero po teście w aucie i dopisaniu 0x3DC / 0x3D4 do TX_ALLOWED. */
    val txEnabled get() = 0x3DC in KCanLink.TX_ALLOWED && 0x3D4 in KCanLink.TX_ALLOWED

    // klucze Ustawień (AutoSettings): wartość = indeks opcji
    const val K_FOLLOW = "swiatla_odprowadzajace2"   // Wył. / 10 s / 20 s / 30 s
    const val K_TRIPLE = "kierunkowskaz"             // Wł. / Wył.
    const val K_DRL = "swiatla_dzienne"              // Wył. / Wł.
    const val K_UNLOCK = "otwieranie"                // Drzwi kierowcy / Wszystkie drzwi
    const val K_LOCK_DRIVE = "zamykanie_ruszenie"    // Wł. / Wył.
    const val K_RELOCK = "zamykanie_bez_otwarcia"    // Wył. / Wł.
    const val K_FLASH_LOCK = "mign_zamkniecie"       // Wł. / Wył.
    const val K_FLASH_UNLOCK = "mign_otwarcie"       // Wł. / Wył.
    val LIGHT_KEYS = setOf(K_FOLLOW, K_TRIPLE, K_DRL, K_FLASH_LOCK, K_FLASH_UNLOCK)
    val LOCK_KEYS = setOf(K_UNLOCK, K_LOCK_DRIVE, K_RELOCK)

    private fun f(b: Int, shift: Int): Boolean? = when ((b shr shift) and 3) { 2 -> true; 1 -> false; else -> null }
    private fun bits(on: Boolean) = if (on) 2 else 1
    private val FOLLOW_S = intArrayOf(0, 10, 20, 30)

    /** Status świateł → (klucz, indeks opcji); pola `11` pomijane. */
    fun decodeLights(d: ByteArray): Map<String, Int> {
        if (d.size < 3) return emptyMap()
        val b0 = d[0].toInt() and 0xFF; val b1 = d[1].toInt() and 0xFF; val b2 = d[2].toInt() and 0xFF
        val m = mutableMapOf<String, Int>()
        f(b0, 4)?.let { m[K_TRIPLE] = if (it) 0 else 1 }
        f(b0, 2)?.let { m[K_FLASH_LOCK] = if (it) 0 else 1 }
        f(b0, 0)?.let { m[K_FLASH_UNLOCK] = if (it) 0 else 1 }
        FOLLOW_S.indexOf(b1).takeIf { it >= 0 }?.let { m[K_FOLLOW] = it }
        f(b2, 0)?.let { m[K_DRL] = if (it) 1 else 0 }
        return m
    }

    fun decodeLocks(d: ByteArray): Map<String, Int> {
        if (d.isEmpty()) return emptyMap()
        val b0 = d[0].toInt() and 0xFF
        val m = mutableMapOf<String, Int>()
        f(b0, 4)?.let { m[K_LOCK_DRIVE] = if (it) 0 else 1 }
        f(b0, 2)?.let { m[K_RELOCK] = if (it) 1 else 0 }
        when (b0 and 3) { 1 -> m[K_UNLOCK] = 1; 2 -> m[K_UNLOCK] = 0 }
        return m
    }

    /** Pełna konfiguracja świateł z Ustawień (jak CCC – wszystkie pola). */
    fun lightsFrame(s: CarSettings): KCanLink.Tx {
        val b0 = (2 shl 6) or (bits(s.get(K_TRIPLE, 0) == 0) shl 4) or (bits(s.get(K_FLASH_LOCK, 0) == 0) shl 2) or bits(s.get(K_FLASH_UNLOCK, 0) == 0)
        val b1 = FOLLOW_S[s.get(K_FOLLOW, 2).coerceIn(0, 3)]
        val b2 = 0xF4 or bits(s.get(K_DRL, 0) == 1)
        return KCanLink.Tx(0x3DC, byteArrayOf(b0.toByte(), b1.toByte(), b2.toByte()))
    }

    fun locksFrame(s: CarSettings): KCanLink.Tx {
        val b0 = (1 shl 6) or (bits(s.get(K_LOCK_DRIVE, 0) == 0) shl 4) or (bits(s.get(K_RELOCK, 0) == 1) shl 2) or
            (if (s.get(K_UNLOCK, 1) == 1) 1 else 2)
        return KCanLink.Tx(0x3D4, byteArrayOf(b0.toByte(), 0xFF.toByte()))
    }

    /** Ostatni stan z auta (do cofnięcia zmiany, gdy zapis wyłączony). */
    val fromCar = mutableMapOf<String, Int>()

    fun log(what: String, d: ByteArray, m: Map<String, Int>) =
        Log.i(TAG, "$what ${d.joinToString(" ") { "%02X".format(it) }} → $m")
}

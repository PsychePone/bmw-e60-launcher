package pl.grabiec.e60launcher

import java.util.Locale

/**
 * Napięcie akumulatora → ostrzeżenie (FigCraft „Akumulator – …”, zaakceptowane przez autora 24.11.2026; progi z legendy
 * ramek). Źródło: K-CAN `0x3B4` (KCanDecode.batteryVoltage – do potwierdzenia w aucie, docs/09).
 *  - postój (silnik zgaszony): < 12,2 V żółte, < 11,8 V czerwone (+ karta Z1 na ekranie startowym),
 *  - silnik pracuje: < 13,0 V przez 10 s „Brak ładowania” (czerwone), > 15,0 V „Przeładowanie” (czerwone).
 * Wariant „obie”: pigułka w docku zawsze, karta tylko < 11,8 V; ekran postoju pokazuje wiersz przy napięciu poniżej normy.
 */
object Battery {
    enum class Level { NONE, YELLOW, RED }
    data class Alert(val level: Level, val pill: String, val card: Boolean = false)

    const val LOW = 12.2
    const val CRITICAL = 11.8
    const val CHARGE_MIN = 13.0
    const val CHARGE_MAX = 15.0
    const val NO_CHARGE_MS = 10_000L

    fun volts(v: Double) = String.format(Locale.forLanguageTag("pl-PL"), "%.1f V", v)

    /**
     * @param lowSinceMs od ilu ms przy pracującym silniku napięcie jest poniżej [CHARGE_MIN] (0 = nie jest)
     */
    fun alert(v: Double?, engineRunning: Boolean, lowSinceMs: Long): Alert {
        if (v == null) return Alert(Level.NONE, "")
        return if (engineRunning) when {
            v > CHARGE_MAX -> Alert(Level.RED, "Przeładowanie · ${volts(v)}")
            v < CHARGE_MIN && lowSinceMs >= NO_CHARGE_MS -> Alert(Level.RED, "Brak ładowania · ${volts(v)}")
            else -> Alert(Level.NONE, "")
        } else when {
            v < CRITICAL -> Alert(Level.RED, "Akumulator ${volts(v)}", card = true)
            v < LOW -> Alert(Level.YELLOW, "Akumulator ${volts(v)}")
            else -> Alert(Level.NONE, "")
        }
    }
}

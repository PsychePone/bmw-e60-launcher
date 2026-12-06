package pl.grabiec.e60launcher

/**
 * Co pokazuje kafel w docku obok ikony Start: muzykę („Teraz gra”), nawigację (manewr) czy nic
 * (Piotr, 19.11.2026: „wykminić logikę, kiedy wyświetla się muzyka, a kiedy navi”). Zasady, od najważniejszej:
 *  1. Nawigacja nieaktywna albo mapa widoczna (manewr widać na mapie) → muzyka; na Starcie nic (karta muzyki jest na ekranie).
 *  2. Mapa schowana (podstrona / aplikacja na pełnym ekranie) i manewr bliżej niż 300 m (albo odległość nieznana) → nawigacja.
 *  3. Nowy manewr (zmiana instrukcji) w ostatnich 10 s → nawigacja.
 *  4. Kierowca przed chwilą (5 s) ruszył muzyką (następny utwór, pauza) → muzyka – widać, co się zmieniło.
 *  5. Manewr bliżej niż 1 km → nawigacja.
 *  6. Nic nie gra → nawigacja; gra, a do manewru daleko → muzyka.
 */
enum class DockPill { NONE, MUSIC, NAV }

data class DockPillInput(
    val onStart: Boolean,
    val mapVisible: Boolean,
    val navActive: Boolean,
    /** Odległość do manewru w metrach (null = nie udało się odczytać). */
    val navMeters: Int?,
    val navChangedAgoMs: Long,
    val musicPlaying: Boolean,
    val musicTouchedAgoMs: Long,
)

fun dockPill(i: DockPillInput): DockPill {
    val music = if (i.onStart) DockPill.NONE else DockPill.MUSIC
    if (!i.navActive || i.mapVisible) return music
    val m = i.navMeters
    return when {
        m == null || m <= NEAR_M -> DockPill.NAV
        i.navChangedAgoMs < NAV_NEW_MS -> DockPill.NAV
        i.musicTouchedAgoMs < MUSIC_TOUCH_MS -> DockPill.MUSIC
        m <= SOON_M -> DockPill.NAV
        !i.musicPlaying -> DockPill.NAV
        else -> DockPill.MUSIC
    }
}

const val NEAR_M = 300
const val SOON_M = 1000
const val NAV_NEW_MS = 10_000L
const val MUSIC_TOUCH_MS = 5_000L

/** „300 m”, „1,2 km”, „0.5 mi”, „800 ft” (powiadomienie Google Maps) → metry; null, gdy brak liczby. */
fun parseDistanceMeters(s: String): Int? {
    val m = Regex("""(\d+(?:[.,]\d+)?)\s*(km|m|mi|ft|yd)\b""", RegexOption.IGNORE_CASE).find(s) ?: return null
    val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
    return when (m.groupValues[2].lowercase()) {
        "km" -> v * 1000
        "mi" -> v * 1609.344
        "ft" -> v * 0.3048
        "yd" -> v * 0.9144
        else -> v
    }.toInt()
}

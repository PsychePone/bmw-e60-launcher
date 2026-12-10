package pl.grabiec.e60link

/*
 * Czyste funkcje (testy JVM): cel z ekranu trasy w Mapach Google i dane z powiadomienia nawigacji.
 * Sprawdzone na telefonie autora 25.11.2026 (docs/14): powiadomienie nawigacji nie ma celu; ekran trasy przed
 * „Rozpocznij” ma dwa pola lokalizacji (start, cel) obok przycisku „Zamień miejsca początkowe i docelowe”.
 * Mapy są w Compose – bez resource-id, więc rozpoznanie po układzie i opisach dostępności.
 */

/** Węzeł drzewa dostępności sprowadzony do tego, czego potrzebujemy. */
data class UiNode(val text: String, val desc: String, val cls: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

/** Trasa przygotowana w Mapach (ekran z „Rozpocznij”). */
data class RouteCandidate(val dest: String, val start: String?, val meters: Int?)

object NavParse {
    private val START_WORDS = setOf("rozpocznij", "start")
    private val KM = Regex("""^\(?\s*(\d+(?:[.,]\d+)?)\s*km\s*\)?$""")
    private val M = Regex("""^\(?\s*(\d+)\s*m\s*\)?$""")

    private fun isSwap(n: UiNode) = n.desc.lowercase().let { "zamień" in it || "swap" in it }
    private fun isStart(n: UiNode) = n.desc.trim().lowercase() in START_WORDS || n.text.trim().lowercase() in START_WORDS

    /** Pole lokalizacji: tekst, a opis = „<etykieta>, <tekst>” (np. „Lokalizacja początkowa, Twoja lokalizacja”). */
    private fun isLocationField(n: UiNode) =
        n.text.isNotBlank() && n.desc.endsWith(", " + n.text) && n.cls.endsWith("TextView")

    fun distanceMeters(s: String): Int? {
        val t = s.trim().replace(' ', ' ').replace(' ', ' ')
        KM.matchEntire(t)?.let { return (it.groupValues[1].replace(',', '.').toDouble() * 1000).toInt() }
        M.matchEntire(t)?.let { return it.groupValues[1].toInt() }
        return null
    }

    /** Cel z ekranu trasy albo null, gdy to nie ten ekran. */
    fun route(nodes: List<UiNode>): RouteCandidate? {
        if (nodes.none(::isStart)) return null
        val swap = nodes.firstOrNull(::isSwap) ?: return null
        val fields = nodes.filter { isLocationField(it) && it.right <= swap.left && it.bottom >= swap.top - 260 && it.top <= swap.bottom + 120 }
            .sortedBy { it.top }
        if (fields.isEmpty()) return null
        val dest = fields.last().text.trim()
        val start = if (fields.size >= 2) fields.first().text.trim() else null
        // „(16 km)” – długość wybranej trasy (pierwsza pasująca)
        val meters = nodes.firstNotNullOfOrNull { distanceMeters(it.text) }
        return RouteCandidate(dest, start, meters)
    }

    private const val DIRECTIONS = "wskazówki dojazdu do "

    /**
     * Cel z karty miejsca z przyciskiem „Rozpocznij” (wybór z ostatnich / z listy wyników – bez ekranu trasy, autor
     * 25.11.2026). Przycisk „Trasa” ma opis „Wskazówki dojazdu do <nazwa>, <adres>” – pełny adres, lepszy dla radia.
     */
    fun placeCard(nodes: List<UiNode>): RouteCandidate? {
        if (nodes.none(::isStart)) return null
        val d = nodes.firstNotNullOfOrNull { n ->
            val desc = n.desc.trim()
            if (desc.lowercase().startsWith(DIRECTIONS)) desc.substring(DIRECTIONS.length).trim().takeIf { it.isNotEmpty() } else null
        } ?: return null
        return RouteCandidate(d, null, null)
    }

    /** Ekran trasy (pierwszeństwo – wybrany wariant i długość), inaczej karta miejsca. */
    fun candidate(nodes: List<UiNode>): RouteCandidate? = route(nodes) ?: placeCard(nodes)

    /**
     * Ekran trasy pokazuje samą nazwę („Bistro”) – jeśli chwilę wcześniej była karta tego miejsca z adresem
     * („Bistro, Lipowa 23”), bierzemy pełny cel.
     */
    fun withAddress(route: RouteCandidate, card: RouteCandidate?): RouteCandidate {
        val full = card?.dest ?: return route
        return if (full.startsWith(route.dest + ",") ) route.copy(dest = full) else route
    }

    /** Czy długość z ekranu trasy pasuje do długości z powiadomienia (ta sama trasa). */
    fun sameRoute(routeM: Int?, notifM: Int?): Boolean {
        if (routeM == null || notifM == null || notifM <= 0) return true
        return kotlin.math.abs(routeM - notifM) <= maxOf(1500, routeM / 4)
    }
}

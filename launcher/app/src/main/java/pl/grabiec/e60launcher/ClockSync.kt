package pl.grabiec.e60launcher

/**
 * Decyzja, czy ustawić zegar auta (0x39E) z czasu Androida.
 *
 * Radio nie ma zegara z baterią: po starcie Android ma przypadkowy czas (log 21.11.2026: `01-01 01:30`),
 * a fabryczny EventCenter dodatkowo ustawia czas Androida z zegara auta („set original time”). Samo
 * `Settings.Global.AUTO_TIME = 1` znaczy tylko, że czas z sieci jest *włączony*, nie że już *przyszedł* –
 * stąd 24.11.2026 zegar auta przestawiony o 2 h. Ustawiamy więc auto tylko wtedy, gdy Android ma
 * potwierdzony czas – z sieci (NTP / operator, `SystemClock.currentNetworkTimeClock`) albo z GPS
 * (`SystemClock.currentGnssTimeClock`, liczony od ostatniego fixa, więc nie „starzeje się”) – i zegar
 * systemowy się z nim zgadza. GPS daje UTC, godzinę lokalną liczy strefa czasowa Androida.
 *
 * Uwaga: EventCenter (`GPSMonitor.refreshTime`) ustawia czas Androida z `getLastKnownLocation().getTime()`,
 * czyli z chwili *ostatniego* fixa – po postoju może cofnąć zegar o czas postoju. Porównanie z czasem
 * z sieci / GPS poniżej to wyłapuje.
 */
object ClockSync {
    /** Najwyższa dopuszczalna różnica zegara systemowego od potwierdzonego czasu (sieć / GPS). */
    const val NETWORK_TOLERANCE_S = 30L
    /** Poniżej tej różnicy zegar auta zostawiamy. */
    const val CAR_TOLERANCE_S = 90L

    sealed class Decision {
        /** Wyłączone w Ustawieniach albo w Androidzie – nie pytamy więcej do restartu launchera. */
        data class Off(val why: String) : Decision()
        /** Brak pewnego czasu – spróbować przy następnej ramce zegara auta. */
        data class Wait(val why: String) : Decision()
        data class InSync(val diffS: Long) : Decision()
        data class Set(val diffS: Long) : Decision()
    }

    /**
     * @param systemMs  `System.currentTimeMillis()`
     * @param trustedMs potwierdzony czas (sieć albo GPS) w tej samej chwili, null gdy Android go jeszcze nie ma
     * @param source    skąd `trustedMs` („sieć” / „GPS”) – do logu
     * @param carMs     zegar auta (0x2F8) zamieniony na epoch w strefie czasowej radia
     */
    fun decide(enabled: Boolean, autoTime: Boolean, systemMs: Long, trustedMs: Long?, carMs: Long, source: String = "sieć"): Decision {
        if (!enabled) return Decision.Off("wyłączone w Ustawieniach")
        if (!autoTime) return Decision.Off("Android bez automatycznego czasu")
        if (trustedMs == null) return Decision.Wait("brak czasu z sieci i z GPS (jeszcze nie przyszedł)")
        val skew = (systemMs - trustedMs) / 1000
        if (kotlin.math.abs(skew) > NETWORK_TOLERANCE_S) return Decision.Wait("zegar Androida różni się od czasu z $source o $skew s")
        val diff = (carMs - systemMs) / 1000
        return if (kotlin.math.abs(diff) <= CAR_TOLERANCE_S) Decision.InSync(diff) else Decision.Set(diff)
    }
}

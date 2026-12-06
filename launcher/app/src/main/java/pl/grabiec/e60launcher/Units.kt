package pl.grabiec.e60launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Jednostki i formaty z Ustawień (Auto › Ustawienia › Jednostki / Zegar i data).
 * Na razie działają tylko w launcherze; licznik auta (K-CAN 0x2F7) – docs/09, punkt 14a.
 * Wartości wewnętrzne launchera są zawsze metryczne (km, km/h, °C, l/100 km) – tu tylko wyświetlanie.
 */
data class Units(
    val miles: Boolean = false,
    val fahrenheit: Boolean = false,
    /** 0 l/100 km, 1 km/l, 2 mpg (US), 3 mpg (UK) – jak w CCC. */
    val consumption: Int = 0,
    val hour12: Boolean = false,
    val monthFirst: Boolean = false,
) {
    val distUnit get() = if (miles) "mi" else "km"
    val speedUnit get() = if (miles) "mph" else "km/h"
    val consUnit get() = CONS_UNITS[consumption.coerceIn(0, CONS_UNITS.size - 1)]

    fun dist(km: Double) = if (miles) km / KM_PER_MILE else km
    fun speed(kmh: Double) = dist(kmh)
    fun temp(c: Float) = if (fahrenheit) c * 9f / 5f + 32f else c

    /** Spalanie podane w l/100 km przeliczone na wybraną jednostkę. */
    fun consumption(l100: Double): Double = when (consumption) {
        1 -> 100.0 / l100
        2 -> MPG_US / l100
        3 -> MPG_UK / l100
        else -> l100
    }

    /** Limit prędkości w jednostce z Ustawień (km/h albo mph, w mph zaokrąglony do 1). */
    fun speedLimit(kmh: Int): Int = if (miles) Math.round(kmh / KM_PER_MILE).toInt() else kmh

    fun time(ms: Long): String = SimpleDateFormat(if (hour12) "h:mm a" else "HH:mm", Locale.US).format(Date(ms))
    fun date(ms: Long): String = SimpleDateFormat(if (monthFirst) "MM.dd.yyyy" else "dd.MM.yyyy", Locale.ROOT).format(Date(ms))

    companion object {
        const val KM_PER_MILE = 1.609344
        const val MPG_US = 235.214583
        const val MPG_UK = 282.480936
        val CONS_UNITS = listOf("l/100 km", "km/l", "mpg", "mpg")
    }
}

/** Bieżące jednostki – ustawia [CarSettings]; odczyt w Compose odświeża ekran przy zmianie. */
object UnitPrefs {
    var current by mutableStateOf(Units())
}

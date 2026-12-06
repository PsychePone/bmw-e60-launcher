package pl.grabiec.e60launcher

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import android.util.Log
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Dehaze
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.Umbrella
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar

/**
 * Pogoda z Open-Meteo (bez klucza i konta; docs/09 8n, FigCraft „Komfort – pogoda”, „Dock – pigułka pogody”).
 * Lokalizacja z GPS radia zaokrąglona do 0,01° (~1 km) – do serwera nie idzie dokładna pozycja. Odświeżanie co 20 min,
 * tylko gdy jest internet; ostatni wynik zostaje w pamięci. Temperatura na zewnątrz na ekranach – z auta, gdy jest.
 */
object Weather {
    private const val TAG = "E60Weather"
    private const val REFRESH_MS = 20 * 60_000L

    data class Hour(val label: String, val tempC: Float, val code: Int, val precipMm: Float, val day: Boolean = true)
    data class Day(val label: String, val minC: Float, val maxC: Float, val code: Int)
    data class Data(
        val tempC: Float, val code: Int,
        /** Dzień / noc teraz (ikona słońca albo księżyca). */
        val day: Boolean = true,
        /** Najbliższe 6 godzin, pierwsza = „Teraz”. */
        val hours: List<Hour>,
        val days: List<Day>,
        /** Minuty do opadu w ciągu najbliższej godziny (co 15 min), 0 = pada teraz, null = bez opadu. */
        val precipInMin: Int?,
        /** Godzina pierwszego opadu w ciągu 12 h („15:00”), null = bez opadu. */
        val precipFrom: String?,
        /** Kod pogody przy pierwszym opadzie (deszcz / śnieg). */
        val precipCode: Int,
        val at: Long,
    )

    var data by mutableStateOf<Data?>(null); private set

    fun start(ctx: Context, scope: CoroutineScope) {
        scope.launch {
            while (true) {
                val wait = try { refresh(ctx); REFRESH_MS } catch (e: Exception) {
                    Log.w(TAG, "brak pogody: ${e.message}"); 2 * 60_000L
                }
                delay(wait)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun refresh(ctx: Context) {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val loc = try {
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
                ?: currentLocation(lm)
        } catch (e: SecurityException) { null } ?: throw IllegalStateException("brak lokalizacji")
        val lat = "%.2f".format(java.util.Locale.US, loc.latitude)
        val lon = "%.2f".format(java.util.Locale.US, loc.longitude)
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,weather_code,is_day&hourly=temperature_2m,weather_code,precipitation,is_day" +
            "&minutely_15=precipitation&daily=weather_code,temperature_2m_max,temperature_2m_min" +
            "&timezone=auto&forecast_days=3&forecast_hours=12&forecast_minutely_15=8"
        val json = withContext(Dispatchers.IO) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
        }
        data = parse(JSONObject(json), System.currentTimeMillis())
        Log.i(TAG, "pogoda: ${summary()} (${data?.tempC}°, kod ${data?.code})")
    }

    /** Brak ostatniej pozycji (świeży start) – jednorazowy odczyt z GPS / sieci, najwyżej 30 s. */
    @SuppressLint("MissingPermission")
    private suspend fun currentLocation(lm: LocationManager): android.location.Location? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        val provider = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER)
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) } ?: return null
        return kotlinx.coroutines.withTimeoutOrNull(30_000) {
            kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                val cancel = android.os.CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                lm.getCurrentLocation(provider, cancel, java.util.concurrent.Executors.newSingleThreadExecutor()) { cont.resume(it) {} }
            }
        }
    }

    /** Odpowiedź Open-Meteo → [Data]; czysta funkcja (testy). */
    fun parse(j: JSONObject, now: Long): Data {
        val cur = j.getJSONObject("current")
        val h = j.getJSONObject("hourly")
        val ht = h.getJSONArray("time"); val htemp = h.getJSONArray("temperature_2m")
        val hcode = h.getJSONArray("weather_code"); val hpre = h.getJSONArray("precipitation")
        val hday = h.optJSONArray("is_day")
        val hours = (0 until minOf(6, ht.length())).map { i ->
            Hour(if (i == 0) "Teraz" else ht.getString(i).substringAfter('T').take(5),
                htemp.getDouble(i).toFloat(), hcode.getInt(i), hpre.optDouble(i, 0.0).toFloat(), hday?.optInt(i, 1) != 0)
        }
        var precipFrom: String? = null; var precipCode = 61
        for (i in 0 until ht.length()) if (hpre.optDouble(i, 0.0) >= 0.1) {
            precipFrom = ht.getString(i).substringAfter('T').take(5); precipCode = hcode.getInt(i); break
        }
        var inMin: Int? = null
        j.optJSONObject("minutely_15")?.let { m ->
            val p = m.getJSONArray("precipitation")
            for (i in 0 until minOf(4, p.length())) if (p.optDouble(i, 0.0) >= 0.1) { inMin = i * 15; break }
        }
        val d = j.getJSONObject("daily")
        val dc = d.getJSONArray("weather_code"); val dmax = d.getJSONArray("temperature_2m_max"); val dmin = d.getJSONArray("temperature_2m_min")
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val names = listOf("Niedz.", "Pon.", "Wt.", "Śr.", "Czw.", "Pt.", "Sob.")
        val days = (1 until minOf(3, dc.length())).map { i ->
            val c = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, i) }
            Day(if (i == 1) "Jutro" else names[c.get(Calendar.DAY_OF_WEEK) - 1],
                dmin.getDouble(i).toFloat(), dmax.getDouble(i).toFloat(), dc.getInt(i))
        }
        return Data(cur.getDouble("temperature_2m").toFloat(), cur.getInt("weather_code"), cur.optInt("is_day", 1) != 0, hours, days, inMin, precipFrom, precipCode, now)
    }

    /** Opis kodu WMO po polsku (krótko). */
    fun describe(code: Int): String = when (code) {
        0 -> "bezchmurnie"; 1 -> "słonecznie"; 2 -> "małe zachmurzenie"; 3 -> "pochmurno"
        45, 48 -> "mgła"; in 51..57 -> "mżawka"; in 61..67 -> "deszcz"; in 71..77 -> "śnieg"
        in 80..82 -> "przelotny deszcz"; 85, 86 -> "przelotny śnieg"; in 95..99 -> "burza"; else -> "–"
    }

    private fun isSnow(code: Int) = code in 71..77 || code == 85 || code == 86

    fun icon(code: Int, day: Boolean = true): ImageVector = when (code) {
        0, 1 -> if (day) Icons.Filled.WbSunny else Icons.Filled.NightsStay; 2 -> Icons.Filled.WbCloudy; 3 -> Icons.Filled.Cloud
        45, 48 -> Icons.Filled.Dehaze; in 71..77, 85, 86 -> Icons.Filled.AcUnit; in 95..99 -> Icons.Filled.Thunderstorm
        in 51..67, in 80..82 -> Icons.Filled.Umbrella; else -> Icons.Filled.Cloud
    }

    /** „Deszcz od 15:00” / „Pada śnieg” / „Bez opadów” – druga linia karty. */
    fun precipLine(d: Data): String {
        val what = if (isSnow(d.precipCode)) "Śnieg" else "Deszcz"
        return when {
            d.precipInMin == 0 -> if (isSnow(d.precipCode)) "Pada śnieg" else "Pada deszcz"
            d.precipFrom != null -> "$what od ${d.precipFrom}"
            else -> "Bez opadów"
        }
    }

    /** Pigułka w docku: „Deszcz za 20 min” – tylko przy opadzie w ciągu godziny. */
    fun soonPill(d: Data): String? {
        val m = d.precipInMin ?: return null
        val what = if (isSnow(d.precipCode)) "Śnieg" else "Deszcz"
        return if (m == 0) "Pada" else "$what za $m min"
    }

    /** „Pochmurno, deszcz od 15:00” – stopka ekranu postoju. */
    fun summary(): String? = data?.let { d ->
        describe(d.code).replaceFirstChar { it.uppercase() } + ", " + precipLine(d).replaceFirstChar { it.lowercase() }
    }
}

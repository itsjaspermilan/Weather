package dev.weather

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.text.util.LocalePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Temperatures are in °C and wind in km/h; [Units] converts for display. Times are local to the forecast location. */
data class Current(
    val time: LocalDateTime,
    val temperature: Double,
    val feelsLike: Double,
    val humidity: Int,
    val code: Int,
    val isDay: Boolean,
    val wind: Double,
    val windDirection: Int,
)

data class Hour(val time: LocalDateTime, val temperature: Double, val code: Int, val rainChance: Int, val isDay: Boolean)

data class Day(
    val date: LocalDate,
    val code: Int,
    val high: Double,
    val low: Double,
    val rainChance: Int,
    val sunrise: LocalDateTime?,
    val sunset: LocalDateTime?,
    val uv: Double,
)

data class Forecast(val current: Current, val hours: List<Hour>, val days: List<Day>, val utcOffsetSeconds: Int, val fetchedAt: Long) {
    /** "Now" at the forecast location. */
    fun localNow(): LocalDateTime = LocalDateTime.now(ZoneOffset.ofTotalSeconds(utcOffsetSeconds))

    fun upcomingHours(count: Int = 24): List<Hour> {
        val start = localNow().truncatedTo(ChronoUnit.HOURS)
        return hours.filter { !it.time.isBefore(start) }.take(count)
    }

    fun upcomingDays(): List<Day> {
        val today = localNow().toLocalDate()
        return days.filter { !it.date.isBefore(today) }
    }

    companion object {
        fun parse(text: String, fetchedAt: Long): Forecast {
            val json = JSONObject(text)
            val c = json.getJSONObject("current")
            val current = Current(
                time = LocalDateTime.parse(c.getString("time")),
                temperature = c.getDouble("temperature_2m"),
                feelsLike = c.getDouble("apparent_temperature"),
                humidity = c.optInt("relative_humidity_2m"),
                code = c.getInt("weather_code"),
                isDay = c.optInt("is_day", 1) == 1,
                wind = c.optDouble("wind_speed_10m", 0.0),
                windDirection = c.optInt("wind_direction_10m"),
            )
            val h = json.getJSONObject("hourly")
            val hourTimes = h.getJSONArray("time")
            val hours = (0 until hourTimes.length()).mapNotNull { i ->
                val temp = h.getJSONArray("temperature_2m").optDouble(i)
                if (temp.isNaN()) return@mapNotNull null
                Hour(
                    time = LocalDateTime.parse(hourTimes.getString(i)),
                    temperature = temp,
                    code = h.getJSONArray("weather_code").optInt(i),
                    rainChance = h.getJSONArray("precipitation_probability").optInt(i, 0),
                    isDay = h.getJSONArray("is_day").optInt(i, 1) == 1,
                )
            }
            val d = json.getJSONObject("daily")
            val dates = d.getJSONArray("time")
            val days = (0 until dates.length()).mapNotNull { i ->
                val high = d.getJSONArray("temperature_2m_max").optDouble(i)
                val low = d.getJSONArray("temperature_2m_min").optDouble(i)
                if (high.isNaN() || low.isNaN()) return@mapNotNull null
                Day(
                    date = LocalDate.parse(dates.getString(i)),
                    code = d.getJSONArray("weather_code").optInt(i),
                    high = high,
                    low = low,
                    rainChance = d.getJSONArray("precipitation_probability_max").optInt(i, 0),
                    sunrise = d.getJSONArray("sunrise").timeOrNull(i),
                    sunset = d.getJSONArray("sunset").timeOrNull(i),
                    uv = d.getJSONArray("uv_index_max").optDouble(i, 0.0),
                )
            }
            return Forecast(current, hours, days, json.optInt("utc_offset_seconds"), fetchedAt)
        }

        private fun JSONArray.timeOrNull(i: Int) =
            optString(i).takeIf { it.isNotEmpty() && it != "null" }?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
    }
}

enum class Problem { LOCATION_OFF, NO_LOCATION, UNREACHABLE }

/**
 * Forecasts from Open-Meteo (free, no key; CC BY 4.0, credited in the app) for the phone's approximate
 * location. The last response, position and place name are cached so the app opens instantly and works offline.
 */
object Weather {
    private const val PREFS = "forecast"
    private const val REFRESH_MS = 30 * 60_000L
    private const val FRESH_FIX_MS = 60 * 60_000L

    private val _forecast = MutableStateFlow<Forecast?>(null)
    val forecast: StateFlow<Forecast?> = _forecast
    private val _place = MutableStateFlow<String?>(null)
    val place: StateFlow<String?> = _place
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing
    private val _problem = MutableStateFlow<Problem?>(null)
    val problem: StateFlow<Problem?> = _problem
    private val lock = Mutex()

    fun hasPermission(context: Context) =
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val text = p.getString("json", null)
        _forecast.value = text?.let { runCatching { Forecast.parse(it, p.getLong("at", 0)) }.getOrNull() }
        _place.value = p.getString("place", null)
    }

    /** Fetches a new forecast if the cached one is older than 30 minutes (or [force]). Failures keep the cache. */
    suspend fun refresh(context: Context, force: Boolean = false) = lock.withLock {
        val app = context.applicationContext
        if (_forecast.value == null) load(app)
        val cached = _forecast.value
        if (!force && cached != null && System.currentTimeMillis() - cached.fetchedAt < REFRESH_MS) return@withLock
        _refreshing.value = true
        try {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lm = app.getSystemService(LocationManager::class.java)
            val location = if (lm?.isLocationEnabled == true) locate(app, lm) else null
            val lat: Double
            val lon: Double
            if (location != null) {
                lat = location.latitude
                lon = location.longitude
            } else if (prefs.contains("lat")) {
                lat = prefs.getFloat("lat", 0f).toDouble()
                lon = prefs.getFloat("lon", 0f).toDouble()
            } else {
                _problem.value = if (lm?.isLocationEnabled == true) Problem.NO_LOCATION else Problem.LOCATION_OFF
                return@withLock
            }
            val text = withContext(Dispatchers.IO) { runCatching { fetch(lat, lon) }.getOrNull() }
            val now = System.currentTimeMillis()
            val forecast = text?.let { runCatching { Forecast.parse(it, now) }.getOrNull() }
            if (forecast == null) {
                _problem.value = Problem.UNREACHABLE
                return@withLock
            }
            _problem.value = if (location == null && lm?.isLocationEnabled != true) Problem.LOCATION_OFF else null
            _forecast.value = forecast
            val edit = prefs.edit().putString("json", text).putLong("at", now)
            if (location != null) {
                val moved = !prefs.contains("lat") || FloatArray(1).also {
                    Location.distanceBetween(prefs.getFloat("lat", 0f).toDouble(), prefs.getFloat("lon", 0f).toDouble(), lat, lon, it)
                }[0] > 2_000 || !prefs.contains("place")
                edit.putFloat("lat", lat.toFloat()).putFloat("lon", lon.toFloat())
                if (moved) {
                    val name = placeName(app, lat, lon)
                    _place.value = name
                    if (name != null) edit.putString("place", name) else edit.remove("place")
                }
            }
            edit.apply()
        } finally {
            _refreshing.value = false
        }
    }

    /** Newest last-known fix if it's recent; otherwise one fresh approximate fix (at most 20 s). */
    private suspend fun locate(context: Context, lm: LocationManager): Location? {
        if (!hasPermission(context)) return null
        val providers = lm.getProviders(true)
        val last = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < FRESH_FIX_MS) return last
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { it in providers } ?: return last
        val fresh = withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine { cont ->
                val cancel = CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                try {
                    lm.getCurrentLocation(provider, cancel, context.mainExecutor) { cont.resume(it) }
                } catch (_: SecurityException) {
                    cont.resume(null)
                }
            }
        }
        return fresh ?: last
    }

    /** Town name from the system geocoder, when the phone has one (many de-Googled phones don't). */
    private suspend fun placeName(context: Context, lat: Double, lon: Double): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())
        val address = withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine<android.location.Address?> { cont ->
                try {
                    geocoder.getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<android.location.Address>) = cont.resume(addresses.firstOrNull())
                        override fun onError(errorMessage: String?) = cont.resume(null)
                    })
                } catch (_: Exception) {
                    cont.resume(null)
                }
            }
        } ?: return null
        return address.locality ?: address.subAdminArea ?: address.adminArea
    }

    private fun fetch(lat: Double, lon: Double): String {
        val url = URL(
            String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f" +
                    "&current=temperature_2m,apparent_temperature,relative_humidity_2m,is_day,weather_code,wind_speed_10m,wind_direction_10m" +
                    "&hourly=temperature_2m,weather_code,precipitation_probability,is_day" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset,uv_index_max" +
                    "&timezone=auto&forecast_days=7",
                lat, lon,
            ),
        )
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("User-Agent", "Weather (github.com/itsjaspermilan/Weather)")
        try {
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** WMO weather interpretation codes, as used by Open-Meteo. */
    fun describe(code: Int): String = when (code) {
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61 -> "Light rain"
        63 -> "Rain"
        65 -> "Heavy rain"
        66, 67 -> "Freezing rain"
        71 -> "Light snow"
        73 -> "Snow"
        75 -> "Heavy snow"
        77 -> "Snow grains"
        80, 81 -> "Showers"
        82 -> "Heavy showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "—"
    }
}

/** The phone's regional temperature unit (Settings > System > Languages > Regional preferences). */
fun systemPrefersFahrenheit() =
    LocalePreferences.getTemperatureUnit() == LocalePreferences.TemperatureUnit.FAHRENHEIT

/** °F goes with mph; °C with km/h. */
data class Units(val fahrenheit: Boolean) {
    /** "−3°" with a true minus sign. */
    fun degrees(celsius: Double): String {
        val value = (if (fahrenheit) celsius * 9 / 5 + 32 else celsius).roundToInt()
        return if (value < 0) "\u2212${-value}°" else "$value°"
    }

    fun speed(kmh: Double): String =
        if (fahrenheit) "${(kmh / 1.609344).roundToInt()} mph" else "${kmh.roundToInt()} km/h"
}

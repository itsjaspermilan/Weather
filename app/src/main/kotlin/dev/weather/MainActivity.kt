package dev.weather

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var prefs: SharedPreferences
    private var hasLocation by mutableStateOf(false)
    private var fahrenheit by mutableStateOf(false)

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasLocation = granted
        if (granted) refresh(force = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(navigationBarStyle = androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT))
        window.isNavigationBarContrastEnforced = false
        prefs = getSharedPreferences("settings", MODE_PRIVATE)
        fahrenheit = if (prefs.contains(KEY_FAHRENHEIT)) prefs.getBoolean(KEY_FAHRENHEIT, false) else systemPrefersFahrenheit()
        hasLocation = Weather.hasPermission(this)
        Weather.load(this)
        setContent {
            WeatherTheme {
                val forecast by Weather.forecast.collectAsState()
                val place by Weather.place.collectAsState()
                val refreshing by Weather.refreshing.collectAsState()
                val problem by Weather.problem.collectAsState()
                WeatherScreen(
                    hasLocation = hasLocation,
                    forecast = forecast,
                    place = place,
                    refreshing = refreshing,
                    problem = problem,
                    units = Units(fahrenheit),
                    onFahrenheit = { fahrenheit = it; prefs.edit().putBoolean(KEY_FAHRENHEIT, it).apply() },
                    onRefresh = { refresh(force = true) },
                    onAllowLocation = ::requestLocation,
                    onAppInfo = ::openAppInfo,
                    onLocationSettings = { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasLocation = Weather.hasPermission(this)
        if (hasLocation) refresh(force = false)
    }

    private fun refresh(force: Boolean) {
        lifecycleScope.launch { Weather.refresh(this@MainActivity, force) }
    }

    /** After a permanent denial Android won't show the prompt again, so open App info instead. */
    private fun requestLocation() {
        val asked = prefs.getBoolean(KEY_ASKED, false)
        if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            openAppInfo()
        } else {
            prefs.edit().putBoolean(KEY_ASKED, true).apply()
            permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    private companion object {
        const val KEY_FAHRENHEIT = "fahrenheit"
        const val KEY_ASKED = "asked_location"
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WeatherTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialExpressiveTheme(colorScheme = colors, motionScheme = MotionScheme.expressive(), content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeatherScreen(
    hasLocation: Boolean,
    forecast: Forecast?,
    place: String?,
    refreshing: Boolean,
    problem: Problem?,
    units: Units,
    onFahrenheit: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onAllowLocation: () -> Unit,
    onAppInfo: () -> Unit,
    onLocationSettings: () -> Unit,
) {
    Scaffold { padding ->
        when {
            !hasLocation -> Message(
                padding,
                title = "Weather for where you are",
                body = "Allow approximate location so Weather can fetch your local forecast from Open-Meteo. " +
                    "Your location is only sent to Open-Meteo, rounded to about 100 m.",
                primary = "Allow location" to onAllowLocation,
            )
            forecast == null && refreshing -> Message(padding, title = "Finding your forecast…", body = null)
            forecast == null -> when (problem) {
                Problem.LOCATION_OFF -> Message(
                    padding, "Location is off", "Turn on location so Weather can find your forecast.",
                    primary = "Location settings" to onLocationSettings, secondary = "Try again" to onRefresh,
                )
                Problem.UNREACHABLE -> Message(
                    padding, "Can't reach Open-Meteo",
                    "If you're online, check that Network access is allowed for Weather in App info.",
                    primary = "Try again" to onRefresh, secondary = "App info" to onAppInfo,
                )
                else -> Message(
                    padding, "Couldn't find your location", "Give it a moment and try again.",
                    primary = "Try again" to onRefresh,
                )
            }
            else -> PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
                ForecastList(forecast, place, problem, units, padding, onFahrenheit, onAppInfo, onLocationSettings)
            }
        }
    }
}

@Composable
private fun Message(
    padding: PaddingValues,
    title: String,
    body: String?,
    primary: Pair<String, () -> Unit>? = null,
    secondary: Pair<String, () -> Unit>? = null,
) {
    Column(
        Modifier.fillMaxSize().padding(padding).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        WeatherGlyph(code = 2, isDay = true, cutout = MaterialTheme.colorScheme.background, modifier = Modifier.size(96.dp))
        Spacer(Modifier.height(24.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        if (body != null) {
            Spacer(Modifier.height(12.dp))
            Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            secondary?.let { (label, action) -> OutlinedButton(onClick = action) { Text(label) } }
            primary?.let { (label, action) -> Button(onClick = action) { Text(label) } }
        }
    }
}

@Composable
private fun ForecastList(
    forecast: Forecast,
    place: String?,
    problem: Problem?,
    units: Units,
    padding: PaddingValues,
    onFahrenheit: (Boolean) -> Unit,
    onAppInfo: () -> Unit,
    onLocationSettings: () -> Unit,
) {
    val context = LocalContext.current
    val is24 = DateFormat.is24HourFormat(context)
    val clock = DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", Locale.getDefault())
    val hourLabel = DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h a", Locale.getDefault())
    val c = forecast.current
    val hours = forecast.upcomingHours()
    val days = forecast.upcomingDays()
    val today = days.firstOrNull()
    val card = MaterialTheme.colorScheme.surfaceContainer

    LazyColumn(
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp,
            top = padding.calculateTopPadding() + 8.dp,
            bottom = padding.calculateBottomPadding() + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "header") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(place ?: "Weather", style = MaterialTheme.typography.titleLarge)
                    val status = status(forecast.fetchedAt, problem)
                    Text(
                        status,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = when (problem) {
                            Problem.UNREACHABLE -> Modifier.clickable(onClick = onAppInfo)
                            Problem.LOCATION_OFF -> Modifier.clickable(onClick = onLocationSettings)
                            else -> Modifier
                        },
                    )
                }
                SingleChoiceSegmentedButtonRow {
                    listOf(false to "°C", true to "°F").forEachIndexed { i, (f, label) ->
                        SegmentedButton(
                            selected = units.fahrenheit == f,
                            onClick = { onFahrenheit(f) },
                            shape = SegmentedButtonDefaults.itemShape(i, 2),
                        ) { Text(label) }
                    }
                }
            }
        }
        item(key = "now") {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                WeatherGlyph(c.code, c.isDay, MaterialTheme.colorScheme.background, Modifier.size(112.dp))
                Text(units.degrees(c.temperature), fontSize = 96.sp, fontWeight = FontWeight.Light, lineHeight = 104.sp)
                Text(Weather.describe(c.code), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                Text(
                    buildString {
                        append("Feels like ${units.degrees(c.feelsLike)}")
                        if (today != null) append("  ·  H ${units.degrees(today.high)}  L ${units.degrees(today.low)}")
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (hours.isNotEmpty()) item(key = "hours") {
            val showRain = hours.any { it.rainChance >= 20 }
            Surface(shape = RoundedCornerShape(28.dp), color = card) {
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 16.dp)) {
                    items(hours, key = { it.time.toString() }) { h ->
                        Column(Modifier.width(60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                if (h === hours.first()) "Now" else h.time.format(hourLabel),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            WeatherGlyph(h.code, h.isDay, card, Modifier.size(32.dp))
                            Spacer(Modifier.height(8.dp))
                            Text(units.degrees(h.temperature), style = MaterialTheme.typography.titleMedium)
                            if (showRain) Text(
                                if (h.rainChance >= 20) "${h.rainChance}%" else "",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
        if (days.isNotEmpty()) item(key = "days") {
            val weekLow = days.minOf { it.low }
            val weekHigh = days.maxOf { it.high }
            Surface(shape = RoundedCornerShape(28.dp), color = card) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    days.forEachIndexed { i, d ->
                        Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (i == 0) "Today" else d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.width(64.dp),
                            )
                            WeatherGlyph(d.code, true, card, Modifier.size(28.dp))
                            Text(
                                if (d.rainChance >= 20) "${d.rainChance}%" else "",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(44.dp),
                            )
                            Text(
                                units.degrees(d.low),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(44.dp),
                            )
                            RangeBar(
                                weekLow, weekHigh, d.low, d.high,
                                now = if (i == 0) c.temperature else null,
                                modifier = Modifier.weight(1f).padding(horizontal = 12.dp).height(6.dp),
                            )
                            Text(units.degrees(d.high), style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(40.dp))
                        }
                    }
                }
            }
        }
        item(key = "details") {
            val tiles = buildList {
                val compass = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[((c.windDirection + 22.5) / 45).toInt().mod(8)]
                add("Wind" to "${units.speed(c.wind)} $compass")
                add("Humidity" to "${c.humidity}%")
                if (today != null) {
                    add("Chance of rain" to "${today.rainChance}%")
                    add("UV index" to "${Math.round(today.uv)} · ${uvLabel(today.uv)}")
                    today.sunrise?.let { add("Sunrise" to it.format(clock)) }
                    today.sunset?.let { add("Sunset" to it.format(clock)) }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                tiles.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { (label, value) ->
                            Surface(shape = RoundedCornerShape(24.dp), color = card, modifier = Modifier.weight(1f)) {
                                Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                                    Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.height(4.dp))
                                    Text(value, style = MaterialTheme.typography.titleLarge)
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        item(key = "credit") {
            Text(
                "Weather data by Open-Meteo.com (CC BY 4.0)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://open-meteo.com/"))) }
                    .padding(12.dp),
            )
        }
    }
}

/** The day's low–high span on a track covering the whole week, with a dot at the current temperature. */
@Composable
private fun RangeBar(weekLow: Double, weekHigh: Double, low: Double, high: Double, now: Double?, modifier: Modifier) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val dot = MaterialTheme.colorScheme.onSurface
    val cutout = MaterialTheme.colorScheme.surfaceContainer
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val span = (weekHigh - weekLow).coerceAtLeast(1.0)
            fun x(t: Double) = ((t - weekLow) / span).toFloat().coerceIn(0f, 1f) * size.width
            val r = CornerRadius(size.height / 2)
            drawRoundRect(track, cornerRadius = r)
            val start = x(low)
            val end = maxOf(x(high), start + size.height)
            drawRoundRect(
                Brush.horizontalGradient(listOf(tempColor(low), tempColor(high)), startX = start, endX = end),
                topLeft = Offset(start, 0f),
                size = Size(end - start, size.height),
                cornerRadius = r,
            )
            if (now != null) {
                val center = Offset(x(now).coerceIn(start, end), size.height / 2)
                drawCircle(cutout, size.height * 0.95f, center)
                drawCircle(dot, size.height * 0.6f, center)
            }
        }
    }
}

private fun tempColor(celsius: Double): Color = when {
    celsius < 0 -> Color(0xFF6CB8FF)
    celsius < 10 -> Color(0xFF5FD3C6)
    celsius < 20 -> Color(0xFF9BDB5A)
    celsius < 28 -> Color(0xFFFFC53D)
    else -> Color(0xFFFF7A45)
}

private fun uvLabel(uv: Double) = when {
    uv < 3 -> "Low"
    uv < 6 -> "Moderate"
    uv < 8 -> "High"
    uv < 11 -> "Very high"
    else -> "Extreme"
}

private fun status(fetchedAt: Long, problem: Problem?): String {
    val minutes = ((System.currentTimeMillis() - fetchedAt) / 60_000).coerceAtLeast(0)
    val age = when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 48 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} days ago"
    }
    return when (problem) {
        Problem.UNREACHABLE -> "Offline · updated $age"
        Problem.LOCATION_OFF -> "Location off · updated $age"
        else -> "Updated $age"
    }
}

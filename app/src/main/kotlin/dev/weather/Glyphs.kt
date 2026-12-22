package dev.weather

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.cos
import kotlin.math.sin

private enum class Sky { CLEAR, PARTLY, CLOUDY, FOG, RAIN, SNOW, STORM }

private fun sky(code: Int) = when (code) {
    0 -> Sky.CLEAR
    1, 2 -> Sky.PARTLY
    3 -> Sky.CLOUDY
    45, 48 -> Sky.FOG
    in 51..67, in 80..82 -> Sky.RAIN
    in 71..77, 85, 86 -> Sky.SNOW
    in 95..99 -> Sky.STORM
    else -> Sky.CLOUDY
}

private val SunColor = Color(0xFFFFC53D)
private val RainColor = Color(0xFF4FA3FF)
private val SnowColor = Color(0xFFB4D7FF)

/**
 * A small weather icon for a WMO [code], drawn on a canvas. [cutout] should be the colour behind the icon:
 * it outlines the cloud where it overlaps the sun or moon.
 */
@Composable
fun WeatherGlyph(code: Int, isDay: Boolean, cutout: Color, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val cloud = if (dark) Color(0xFFDCE3EC) else Color(0xFF8E9AA8)
    val moon = if (dark) Color(0xFFE8ECF4) else Color(0xFF7D8BA6)
    val kind = sky(code)
    Canvas(modifier) {
        val s = size.minDimension
        when (kind) {
            Sky.CLEAR -> if (isDay) sun(Offset(0.5f, 0.5f) * s, 0.3f * s) else moon(Offset(0.5f, 0.5f) * s, 0.32f * s, moon)
            Sky.PARTLY -> {
                if (isDay) sun(Offset(0.38f, 0.36f) * s, 0.24f * s) else moon(Offset(0.4f, 0.36f) * s, 0.24f * s, moon)
                cloud(s, 0.06f, 0.1f, 0.82f, cloud, cutout)
            }
            Sky.CLOUDY -> cloud(s, 0f, 0f, 1f, cloud, cutout)
            Sky.FOG -> {
                listOf(0.36f to 0.2f..0.8f, 0.52f to 0.12f..0.7f, 0.68f to 0.28f..0.88f).forEach { (y, x) ->
                    drawLine(cloud, Offset(x.start * s, y * s), Offset(x.endInclusive * s, y * s), 0.08f * s, StrokeCap.Round)
                }
            }
            Sky.RAIN, Sky.SNOW, Sky.STORM -> {
                cloud(s, 0f, -0.12f, 1f, cloud, cutout)
                when (kind) {
                    Sky.RAIN -> listOf(0.36f, 0.52f, 0.68f).forEach { x ->
                        drawLine(RainColor, Offset(x * s, 0.7f * s), Offset((x - 0.05f) * s, 0.86f * s), 0.065f * s, StrokeCap.Round)
                    }
                    Sky.SNOW -> listOf(0.34f to 0.74f, 0.5f to 0.84f, 0.66f to 0.74f).forEach { (x, y) ->
                        drawCircle(SnowColor, 0.05f * s, Offset(x * s, y * s))
                    }
                    else -> {
                        val bolt = Path().apply {
                            moveTo(0.56f * s, 0.58f * s)
                            lineTo(0.4f * s, 0.78f * s)
                            lineTo(0.5f * s, 0.78f * s)
                            lineTo(0.44f * s, 0.95f * s)
                            lineTo(0.64f * s, 0.72f * s)
                            lineTo(0.54f * s, 0.72f * s)
                            lineTo(0.6f * s, 0.58f * s)
                            close()
                        }
                        drawPath(bolt, SunColor)
                    }
                }
            }
        }
    }
}

private fun DrawScope.sun(center: Offset, r: Float) {
    drawCircle(SunColor, r * 0.58f, center)
    for (i in 0 until 8) {
        val a = Math.toRadians(i * 45.0)
        val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
        drawLine(SunColor, center + dir * (r * 0.8f), center + dir * r * 1.05f, r * 0.15f, StrokeCap.Round)
    }
}

private fun DrawScope.moon(center: Offset, r: Float, color: Color) {
    val disc = Path().apply { addOval(Rect(center, r)) }
    val bite = Path().apply { addOval(Rect(center + Offset(r * 0.55f, -r * 0.4f), r * 0.85f)) }
    drawPath(Path.combine(PathOperation.Difference, disc, bite), color)
}

/** A cloud in the unit box, moved by ([dx], [dy]) and scaled about its centre. */
private fun DrawScope.cloud(s: Float, dx: Float, dy: Float, scale: Float, color: Color, cutout: Color) {
    fun p(x: Float, y: Float) = Offset(((x - 0.5f) * scale + 0.5f + dx) * s, ((y - 0.5f) * scale + 0.5f + dy) * s)
    val k = scale * s
    val base = Path().apply {
        addRoundRect(RoundRect(Rect(p(0.16f, 0.5f), p(0.86f, 0.76f)), CornerRadius(0.13f * k)))
    }
    val left = Path().apply { addOval(Rect(p(0.36f, 0.52f), 0.17f * k)) }
    val top = Path().apply { addOval(Rect(p(0.58f, 0.46f), 0.23f * k)) }
    val shape = Path.combine(PathOperation.Union, Path.combine(PathOperation.Union, base, left), top)
    drawPath(shape, cutout, style = Stroke(width = 0.08f * k))
    drawPath(shape, color)
}

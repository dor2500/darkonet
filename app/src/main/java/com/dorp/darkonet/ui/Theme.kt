@file:OptIn(ExperimentalTextApi::class)

package com.dorp.darkonet.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dorp.darkonet.R
import kotlin.math.PI
import kotlin.math.sin

/** Passport page: security paper, navy ink and three stamp inks. */
data class Inks(
    val paper: Color,
    val ink: Color,
    val soft: Color,
    val line: Color,
    val pattern: Color,
    val green: Color,
    val amber: Color,
    val red: Color,
)

private val Day = Inks(
    paper = Color(0xFFE8EEE6), ink = Color(0xFF17264A), soft = Color(0xFF4C5973), line = Color(0x3317264A),
    pattern = Color(0x1A2F6F7A), green = Color(0xFF1B6E45), amber = Color(0xFF8F4F00), red = Color(0xFFAB2218),
)
private val Night = Inks(
    paper = Color(0xFF111B35), ink = Color(0xFFE9EDF5), soft = Color(0xFFA9B4CA), line = Color(0x33E9EDF5),
    pattern = Color(0x1F8FB6D9), green = Color(0xFF74D3A0), amber = Color(0xFFF2B85F), red = Color(0xFFFF9184),
)

val LocalInks = staticCompositionLocalOf { Day }

private fun variable(id: Int, vararg weights: Int) = FontFamily(
    weights.map { Font(id, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) },
)

val Serif = variable(R.font.frank_ruhl, 500, 700, 900)
val Sans = variable(R.font.heebo, 400, 500, 700)
val Mono = FontFamily(Font(R.font.b612_mono))

@Composable
fun DarkonetTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val inks = if (dark) Night else Day
    val scheme = if (dark) {
        darkColorScheme(primary = inks.ink, onPrimary = inks.paper, surface = inks.paper, onSurface = inks.ink, background = inks.paper)
    } else {
        lightColorScheme(primary = inks.ink, onPrimary = inks.paper, surface = inks.paper, onSurface = inks.ink, background = inks.paper)
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalInks provides inks,
            LocalContentColor provides inks.ink,
            LocalLayoutDirection provides LayoutDirection.Rtl,
            LocalTextStyle provides TextStyle(fontFamily = Sans, fontSize = 16.sp, lineHeight = 23.sp),
            content = content,
        )
    }
}

/** Guilloche: the woven wave pattern printed on passport pages. */
fun Modifier.guilloche(color: Color) = drawWithCache {
    val step = 6.dp.toPx()
    val waves = List(26) { i ->
        Path().apply {
            val shift = i * 0.24f
            val mid = size.height * 0.30f + (i - 13) * 5.dp.toPx()
            var x = 0f
            while (x <= size.width + step) {
                val t = x / size.width * 2 * PI.toFloat()
                val y = mid + sin(t * 1.5f + shift) * 54.dp.toPx() + sin(t * 4f - shift * 1.7f) * 13.dp.toPx()
                if (x == 0f) moveTo(x, y) else lineTo(x, y)
                x += step
            }
        }
    }
    val stroke = Stroke(1.dp.toPx())
    onDrawBehind { waves.forEach { drawPath(it, color, style = stroke) } }
}

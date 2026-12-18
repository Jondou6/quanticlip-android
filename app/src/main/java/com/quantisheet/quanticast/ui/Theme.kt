package com.quantisheet.quanticast.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.quantisheet.quanticast.R

/** Quanti red, used only for recording, the main action and the chosen tab. */
val Red = Color(0xFFD6302A)
val RedTop = Color(0xFFE8463E)
val RedBottom = Color(0xFFB81F1E)

@Immutable
data class Palette(
    val page: Color, val card: Color, val raised: Color, val ink: Color, val soft: Color, val faint: Color,
    val hairline: Color, val fill: Color, val shadow: Color, val dark: Boolean,
)

private val Light = Palette(
    page = Color(0xFFF5F5F7), card = Color.White, raised = Color.White, ink = Color(0xFF1D1D1F), soft = Color(0xFF6E6E73), faint = Color(0xFFAEAEB2),
    hairline = Color(0x14000000), fill = Color(0x0F000000), shadow = Color(0x1F000000), dark = false,
)
private val Dark = Palette(
    page = Color.Black, card = Color(0xFF161618), raised = Color(0xFF222225), ink = Color(0xFFF5F5F7), soft = Color(0xFF98989D), faint = Color(0xFF636366),
    hairline = Color(0x1FFFFFFF), fill = Color(0x1AFFFFFF), shadow = Color(0x66000000), dark = true,
)

val LocalPalette = staticCompositionLocalOf { Light }

val Inter = FontFamily(Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_semibold, FontWeight.SemiBold), Font(R.font.inter_semibold, FontWeight.Bold))

/** A tight scale: 34 / 22 / 17 / 15 / 13, semibold titles with slightly negative tracking. */
object Type {
    private val trim = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
    val large = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.022).em, lineHeightStyle = trim)
    val title = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.017).em, lineHeightStyle = trim)
    val headline = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.01).em, lineHeightStyle = trim)
    val body = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 24.sp, letterSpacing = (-0.01).em, lineHeightStyle = trim)
    val callout = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp, letterSpacing = (-0.005).em, lineHeightStyle = trim)
    val footnote = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp, lineHeightStyle = trim)
    val caption = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 13.sp, letterSpacing = 0.01.em, lineHeightStyle = trim)
}

@Composable
fun QuantiTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme(); val p = if (dark) Dark else Light
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = Red, onPrimary = Color.White, background = p.page, surface = p.card, onSurface = p.ink, onBackground = p.ink,
        surfaceVariant = p.raised, onSurfaceVariant = p.soft, outline = p.hairline, surfaceContainer = p.raised, surfaceContainerHigh = p.raised,
    )
    CompositionLocalProvider(LocalPalette provides p) { MaterialTheme(colorScheme = scheme, content = content) }
}

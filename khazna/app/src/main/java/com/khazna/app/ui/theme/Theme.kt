package com.khazna.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.khazna.app.R
import com.khazna.app.ui.Lang

val Plex = FontFamily(
    Font(R.font.plex_arabic_400, FontWeight.Normal),
    Font(R.font.plex_arabic_500, FontWeight.Medium),
    Font(R.font.plex_arabic_600, FontWeight.SemiBold),
    Font(R.font.plex_arabic_700, FontWeight.Bold),
)

/** Money colours. Never used alone: always paired with an arrow or a sign. */
@Immutable
data class MoneyColors(val inColor: Color, val outColor: Color, val warn: Color, val inBg: Color, val outBg: Color, val warnBg: Color)

val LocalMoneyColors = staticCompositionLocalOf {
    MoneyColors(Color(0xFF1B7A43), Color(0xFFB42318), Color(0xFF9A6700), Color(0xFFE3F3E8), Color(0xFFFBE7E5), Color(0xFFFFF4D6))
}

private val Petrol = Color(0xFF0B4A5A)

private val LightColors = lightColorScheme(
    primary = Petrol,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E8ED),
    onPrimaryContainer = Color(0xFF032A33),
    secondary = Color(0xFF475A66),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE1E8EC),
    onSecondaryContainer = Color(0xFF1C2A32),
    tertiary = Color(0xFF6B5B2E),
    background = Color(0xFFF5F6F7),
    onBackground = Color(0xFF15191C),
    surface = Color(0xFFF5F6F7),
    onSurface = Color(0xFF15191C),
    surfaceVariant = Color(0xFFE4E8EB),
    onSurfaceVariant = Color(0xFF475057),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEEF1F3),
    surfaceContainerHigh = Color(0xFFE8ECEF),
    surfaceContainerHighest = Color(0xFFE1E6E9),
    outline = Color(0xFF8A949B),
    outlineVariant = Color(0xFFD5DBDF),
    error = Color(0xFFB42318),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF86C8D6),
    onPrimary = Color(0xFF003641),
    primaryContainer = Color(0xFF0E4E5E),
    onPrimaryContainer = Color(0xFFD3E8ED),
    secondary = Color(0xFFB4C6D0),
    onSecondary = Color(0xFF1F333C),
    secondaryContainer = Color(0xFF2E3E46),
    onSecondaryContainer = Color(0xFFD9E5EB),
    background = Color(0xFF0F1417),
    onBackground = Color(0xFFE2E6E9),
    surface = Color(0xFF0F1417),
    onSurface = Color(0xFFE2E6E9),
    surfaceVariant = Color(0xFF2A3237),
    onSurfaceVariant = Color(0xFFBCC5CB),
    surfaceContainerLowest = Color(0xFF0A0E10),
    surfaceContainerLow = Color(0xFF171D21),
    surfaceContainer = Color(0xFF1B2226),
    surfaceContainerHigh = Color(0xFF242C31),
    surfaceContainerHighest = Color(0xFF2E373C),
    outline = Color(0xFF86929A),
    outlineVariant = Color(0xFF3A444A),
    error = Color(0xFFFF8A80),
)

private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.p() = copy(fontFamily = Plex)
    return Typography(
        displayLarge = base.displayLarge.p().copy(fontWeight = FontWeight.SemiBold),
        displayMedium = base.displayMedium.p().copy(fontWeight = FontWeight.SemiBold),
        displaySmall = base.displaySmall.p().copy(fontWeight = FontWeight.SemiBold),
        headlineLarge = base.headlineLarge.p().copy(fontWeight = FontWeight.SemiBold),
        headlineMedium = base.headlineMedium.p().copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = base.headlineSmall.p().copy(fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.p().copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
        titleMedium = base.titleMedium.p().copy(fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.p().copy(fontWeight = FontWeight.Medium),
        bodyLarge = base.bodyLarge.p(),
        bodyMedium = base.bodyMedium.p(),
        bodySmall = base.bodySmall.p(),
        labelLarge = base.labelLarge.p().copy(fontWeight = FontWeight.SemiBold),
        labelMedium = base.labelMedium.p(),
        labelSmall = base.labelSmall.p(),
    )
}

@Composable
fun KhaznaTheme(content: @Composable () -> Unit) {
    val dark = when (Lang.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val money = if (dark) MoneyColors(Color(0xFF7DD3A0), Color(0xFFFF9A8F), Color(0xFFE8C46A), Color(0xFF173A27), Color(0xFF45201C), Color(0xFF3D3214))
    else MoneyColors(Color(0xFF1B7A43), Color(0xFFB42318), Color(0xFF8A5D00), Color(0xFFE3F3E8), Color(0xFFFBE7E5), Color(0xFFFFF1CC))
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = typography()) {
        CompositionLocalProvider(
            LocalMoneyColors provides money,
            LocalLayoutDirection provides if (Lang.isAr) LayoutDirection.Rtl else LayoutDirection.Ltr,
        ) { content() }
    }
}

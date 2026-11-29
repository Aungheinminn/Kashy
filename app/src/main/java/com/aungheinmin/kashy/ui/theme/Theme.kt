package com.aungheinmin.kashy.ui.theme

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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.ThemeMode

@Immutable
data class CashColors(
    val cashIn: Color,
    val cashOut: Color,
    val cashInBg: Color,
    val cashOutBg: Color,
    val isDark: Boolean,
)

val LocalCashColors = staticCompositionLocalOf {
    CashColors(Color.Unspecified, Color.Unspecified, Color.Unspecified, Color.Unspecified, false)
}

private val LightCash = CashColors(
    cashIn = Color(0xFF2E7D32),
    cashOut = Color(0xFFC62828),
    cashInBg = Color(0xFFDDEFD9),
    cashOutBg = Color(0xFFF9DEDC),
    isDark = false,
)
private val DarkCash = CashColors(
    cashIn = Color(0xFF81C784),
    cashOut = Color(0xFFEF9A9A),
    cashInBg = Color(0xFF1F3A20),
    cashOutBg = Color(0xFF46201F),
    isDark = true,
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF386A20),
    onPrimary = Color.White,
    secondaryContainer = Color(0xFFD6E8C6),
    onSecondaryContainer = Color(0xFF1A1C19),
    background = Color(0xFFFBFDF7),
    onBackground = Color(0xFF1A1C19),
    surface = Color(0xFFFBFDF7),
    onSurface = Color(0xFF1A1C19),
    onSurfaceVariant = Color(0xFF5E6A5C),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF3F7EE),
    surfaceContainer = Color(0xFFEDF3E7),
    surfaceContainerHigh = Color(0xFFE7EEE1),
    surfaceContainerHighest = Color(0xFFE1E8DC),
    outline = Color(0xFF75796F),
    outlineVariant = Color(0xFFE1E8DC),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF9CD67D),
    onPrimary = Color(0xFF10380A),
    secondaryContainer = Color(0xFF2C2E31),
    onSecondaryContainer = Color(0xFFE4E4E6),
    background = Color.Black,
    onBackground = Color(0xFFE4E4E6),
    surface = Color.Black,
    onSurface = Color(0xFFE4E4E6),
    surfaceVariant = Color(0xFF2D2E31),
    onSurfaceVariant = Color(0xFFA5A7AB),
    surfaceDim = Color.Black,
    surfaceBright = Color(0xFF2D2E31),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF141516),
    surfaceContainer = Color(0xFF1E1F21),
    surfaceContainerHigh = Color(0xFF252629),
    surfaceContainerHighest = Color(0xFF2D2E31),
    outline = Color(0xFF8B8D91),
    outlineVariant = Color(0xFF2D2E31),
)

@Composable
fun KashyTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    CompositionLocalProvider(LocalCashColors provides if (dark) DarkCash else LightCash) {
        val burmese = LocalConfiguration.current.locales[0].language == "my"
        MaterialTheme(
            colorScheme = if (dark) DarkScheme else LightScheme,
            typography = if (burmese) BurmeseTypography else DefaultTypography,
            content = content,
        )
    }
}

/**
 * The font only has Myanmar glyphs, so Latin and Japanese text still falls back to the system font. Bundling it keeps
 * Burmese readable on phones whose system Myanmar font is a custom one (such as Yamin) that misplaces Unicode marks.
 */
val NotoSansMyanmar = FontFamily(
    Font(R.font.noto_sans_myanmar_regular, FontWeight.Normal),
    Font(R.font.noto_sans_myanmar_medium, FontWeight.Medium),
    Font(R.font.noto_sans_myanmar_semibold, FontWeight.SemiBold),
    Font(R.font.noto_sans_myanmar_bold, FontWeight.Bold),
)

private fun Typography.withFontFamily(family: FontFamily) = copy(
    displayLarge = displayLarge.copy(fontFamily = family),
    displayMedium = displayMedium.copy(fontFamily = family),
    displaySmall = displaySmall.copy(fontFamily = family),
    headlineLarge = headlineLarge.copy(fontFamily = family),
    headlineMedium = headlineMedium.copy(fontFamily = family),
    headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family),
    titleMedium = titleMedium.copy(fontFamily = family),
    titleSmall = titleSmall.copy(fontFamily = family),
    bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family),
    bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family),
    labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family),
)

private val DefaultTypography = Typography().withFontFamily(NotoSansMyanmar)

private fun TextStyle.naturalLineHeight() = copy(lineHeight = TextUnit.Unspecified)

/** Material's fixed line heights are sized for Latin text and cut off the stacked marks in Burmese words. */
private val BurmeseTypography = DefaultTypography.run {
    copy(
        displayLarge = displayLarge.naturalLineHeight(),
        displayMedium = displayMedium.naturalLineHeight(),
        displaySmall = displaySmall.naturalLineHeight(),
        headlineLarge = headlineLarge.naturalLineHeight(),
        headlineMedium = headlineMedium.naturalLineHeight(),
        headlineSmall = headlineSmall.naturalLineHeight(),
        titleLarge = titleLarge.naturalLineHeight(),
        titleMedium = titleMedium.naturalLineHeight(),
        titleSmall = titleSmall.naturalLineHeight(),
        bodyLarge = bodyLarge.naturalLineHeight(),
        bodyMedium = bodyMedium.naturalLineHeight(),
        bodySmall = bodySmall.naturalLineHeight(),
        labelLarge = labelLarge.naturalLineHeight(),
        labelMedium = labelMedium.naturalLineHeight(),
        labelSmall = labelSmall.naturalLineHeight(),
    )
}

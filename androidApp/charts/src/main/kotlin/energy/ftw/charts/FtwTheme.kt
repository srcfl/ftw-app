package energy.ftw.charts

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.TextStyle

/**
 * FTW's look for the app: Material 3's parts in the Phosphor roles. Dark by
 * default, as the app opens dark; light when the person picks it. No
 * dynamic colour: colour means energy here, so the phone's wallpaper never
 * tints the app. [Theme] reads the same look.
 */
@Composable
public fun FtwTheme(
    dark: Boolean = true,
    highContrast: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = Palette.of(dark, highContrast)
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(
            colorScheme = if (dark) darkSchemes.of(highContrast) else lightSchemes.of(highContrast),
            typography = typography,
            content = content,
        )
    }
}

/** The two schemes of one look, made once. */
private class Schemes(val normal: ColorScheme, val high: ColorScheme) {
    fun of(highContrast: Boolean): ColorScheme = if (highContrast) high else normal
}

private val darkSchemes = Schemes(Palette.Dark.colorScheme(dark = true), Palette.DarkHighContrast.colorScheme(dark = true))
private val lightSchemes = Schemes(Palette.Light.colorScheme(dark = false), Palette.LightHighContrast.colorScheme(dark = false))

/**
 * Material's roles from FTW's. The system tint is ink, with the ground for
 * the words on it (inverse video). Sheets, menus and rows are raised.
 * Live and alarm stay states: only an error takes the alarm, and nothing in
 * Material's scheme takes live. The surface tint is the ground, so raised
 * parts never take a tone.
 */
internal fun Palette.colorScheme(dark: Boolean): ColorScheme {
    val scheme = if (dark) darkColorScheme() else lightColorScheme()
    return scheme.copy(
        primary = ink,
        onPrimary = ground,
        primaryContainer = raised,
        onPrimaryContainer = ink,
        inversePrimary = ground,
        secondary = ink2,
        onSecondary = ground,
        secondaryContainer = hairline,
        onSecondaryContainer = ink,
        tertiary = ink2,
        onTertiary = ground,
        tertiaryContainer = raised,
        onTertiaryContainer = ink,
        background = ground,
        onBackground = ink,
        surface = ground,
        onSurface = ink,
        surfaceVariant = raised,
        onSurfaceVariant = ink2,
        surfaceTint = ground,
        inverseSurface = ink,
        inverseOnSurface = ground,
        error = alarm,
        onError = ground,
        errorContainer = raised,
        onErrorContainer = alarm,
        outline = ink3,
        outlineVariant = hairline,
        surfaceBright = raised,
        surfaceDim = ground,
        surfaceContainerLowest = ground,
        surfaceContainerLow = raised,
        surfaceContainer = raised,
        surfaceContainerHigh = raised,
        surfaceContainerHighest = raised,
    )
}

/** Material's type scale on FTW's figure face, so a new face is one change in [FtwFonts]. */
private val typography: Typography = Typography().run {
    fun TextStyle.face(): TextStyle = copy(fontFamily = FtwFonts.figure)
    Typography(
        displayLarge = displayLarge.face(),
        displayMedium = displayMedium.face(),
        displaySmall = displaySmall.face(),
        headlineLarge = headlineLarge.face(),
        headlineMedium = headlineMedium.face(),
        headlineSmall = headlineSmall.face(),
        titleLarge = titleLarge.face(),
        titleMedium = titleMedium.face(),
        titleSmall = titleSmall.face(),
        bodyLarge = bodyLarge.face(),
        bodyMedium = bodyMedium.face(),
        bodySmall = bodySmall.face(),
        labelLarge = labelLarge.face(),
        labelMedium = labelMedium.face(),
        labelSmall = labelSmall.face(),
    )
}

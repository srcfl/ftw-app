package energy.ftw.charts

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring as springSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.kit.format.Flow
import energy.ftw.shared.PriceStrip
import kotlin.math.PI
import kotlin.math.pow

/**
 * The two type families, named here and nowhere else. Figures use the
 * phone's own face with even digits; the mono layer is the terminal's.
 * Apple's SF Pro and SF Mono do not ship on Android and the mono face is
 * not chosen yet, so both are the system's for now: change them here.
 */
public object FtwFonts {
    /** Figures and every other word: the phone's own face. */
    public val figure: FontFamily = FontFamily.Default

    /** The terminal layer: the status line, kickers, axes, receipts and the scrub tag. */
    public val mono: FontFamily = FontFamily.Monospace
}

/** The palette [FtwTheme] provides; dark until one says otherwise. */
internal val LocalPalette = staticCompositionLocalOf { Palette.Dark }

/**
 * FTW's palette, type and motion as the screens read them, the twin of
 * `Theme` in the iPhone's FTWCharts/Palette.swift and FTW/UI/Theme.swift.
 * The colours resolve to the look [FtwTheme] provides.
 */
public object Theme {
    /** The palette of the look on screen. */
    public val palette: Palette
        @Composable @ReadOnlyComposable
        get() = LocalPalette.current

    /** Whether the look on screen is dark. Only the dark look glows. */
    public val dark: Boolean
        @Composable @ReadOnlyComposable
        get() = palette.ground == Palette.Dark.ground

    public val ground: Color
        @Composable @ReadOnlyComposable
        get() = palette.ground

    public val raised: Color
        @Composable @ReadOnlyComposable
        get() = palette.raised

    public val hairline: Color
        @Composable @ReadOnlyComposable
        get() = palette.hairline

    public val ink: Color
        @Composable @ReadOnlyComposable
        get() = palette.ink

    public val ink2: Color
        @Composable @ReadOnlyComposable
        get() = palette.ink2

    public val ink3: Color
        @Composable @ReadOnlyComposable
        get() = palette.ink3

    public val solar: Color
        @Composable @ReadOnlyComposable
        get() = palette.solar

    public val gives: Color
        @Composable @ReadOnlyComposable
        get() = palette.gives

    public val stores: Color
        @Composable @ReadOnlyComposable
        get() = palette.stores

    public val grid: Color
        @Composable @ReadOnlyComposable
        get() = palette.grid

    public val car: Color
        @Composable @ReadOnlyComposable
        get() = palette.car

    public val live: Color
        @Composable @ReadOnlyComposable
        get() = palette.live

    public val alarm: Color
        @Composable @ReadOnlyComposable
        get() = palette.alarm

    /** One hue per energy kind ([Palette.color]). */
    @Composable
    @ReadOnlyComposable
    public fun color(tone: Flow.Tone): Color = palette.color(tone)

    /** A price by its level, in ink ([Palette.price]). */
    @Composable
    @ReadOnlyComposable
    public fun price(tone: PriceStrip.Tone): Color = palette.price(tone)

    /** An old plan's marks ([Palette.oldPlan]). */
    public val oldPlan: Color
        @Composable @ReadOnlyComposable
        get() = palette.oldPlan

    /**
     * A plan's marks, wherever it is drawn: their hue at this strength,
     * weaker than the full one that says live; nearer full with increased
     * contrast. 3:1 or more on the ground in both looks. Words keep full
     * strength.
     */
    public fun plan(increasedContrast: Boolean): Float = if (increasedContrast) 0.9f else 0.75f

    /**
     * The sun's forecast on the dial, a thin dashed arc: stronger than the
     * other plan marks, since at their strength it falls under 3:1 in light.
     * Full with increased contrast, where its dashes still say it is a guess.
     */
    public fun planSun(increasedContrast: Boolean): Float = if (increasedContrast) 1f else 0.9f

    /** The corner radius of a button or a sheet's grip. */
    public val radius: Dp = 14.dp

    /** The smaller radius, for buttons. */
    public val radiusSmall: Dp = 10.dp

    // Type

    /** The mono caption's size at the default font scale, as iOS's caption 2. */
    public val monoSize: TextUnit = 11.sp

    /**
     * The font scale past which mono stops growing. iOS stops the mono layer
     * at accessibility 1, where caption 2 is 20 pt against 11 at the
     * default size, so about 1.8 times.
     */
    public const val MONO_MOST_SCALE: Float = 1.8f

    /**
     * A figure: the phone's face with even digits, so a value that changes
     * does not shift the line. [size] in sp follows the font scale.
     */
    public fun figure(size: TextUnit, weight: FontWeight = FontWeight.SemiBold): TextStyle =
        TextStyle(fontFamily = FtwFonts.figure, fontWeight = weight, fontSize = size, fontFeatureSettings = "tnum")

    /** A percentage: [style] with even digits. */
    public fun percent(style: TextStyle, weight: FontWeight = FontWeight.SemiBold): TextStyle =
        style.copy(fontWeight = weight, fontFeatureSettings = "tnum")

    /**
     * The terminal layer only: status line, kickers, axis labels, footers,
     * receipts and the scrub tag. It follows the font scale up to
     * [MONO_MOST_SCALE], then holds, as on iPhone.
     */
    @Composable
    @ReadOnlyComposable
    public fun mono(size: TextUnit = monoSize, weight: FontWeight = FontWeight.Medium): TextStyle {
        val density = LocalDensity.current
        val most = (size.value * MONO_MOST_SCALE).dp
        val capped = with(density) { if (size.toDp() > most) most.toSp() else size }
        return TextStyle(fontFamily = FtwFonts.mono, fontWeight = weight, fontSize = capped, fontFeatureSettings = "tnum")
    }

    // Motion

    /**
     * `Theme.spring` on iPhone is `spring(duration: 0.35, bounce: 0.15)`.
     * SwiftUI reads that as a response of 0.35 s at a damping ratio of
     * 1 − bounce, so on Compose's unit mass the damping ratio is 0.85 and the
     * stiffness (2π / 0.35)², about 322.
     */
    public const val SPRING_DAMPING_RATIO: Float = 0.85f

    /** The spring's stiffness: (2π / response)² for a response of 0.35 s. */
    public val SPRING_STIFFNESS: Float = (2 * PI / 0.35).pow(2).toFloat()

    /**
     * One spring for everything that moves, so the app moves as one thing.
     * The phosphor's own ignite and decay run in [Flow.Light] on the same
     * response and damping; nothing else in the iPhone's Theme is a spring
     * or a fade.
     */
    public fun <T> spring(visibilityThreshold: T? = null): SpringSpec<T> =
        springSpec(dampingRatio = SPRING_DAMPING_RATIO, stiffness = SPRING_STIFFNESS, visibilityThreshold = visibilityThreshold)
}

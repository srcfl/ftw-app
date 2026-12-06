package energy.ftw.charts

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import energy.ftw.kit.format.Flow
import energy.ftw.shared.PriceStrip

/**
 * FTW's palette: the Phosphor roles, one set per look, in Display P3 with
 * the exact components of the iPhone's `appleApp/FTWCharts/Theme.xcassets`.
 * That catalog is the one source; PaletteTests reads it in place and fails
 * when any role here differs from it.
 *
 * Light means live: only a reading the box has confirmed live may glow or
 * move. Colour is energy and the interface is ink. Each energy kind has one
 * hue, the battery two ([gives] and [stores]). [live] and [alarm] are
 * states, never levels.
 */
@Immutable
public data class Palette(
    /** Every screen, and the body of every sheet: a blue-black void in dark. */
    val ground: Color,
    /** Sheets, menus and list rows. */
    val raised: Color,
    /** Only where two lists meet. */
    val hairline: Color,
    /** Figures, chrome, the system tint and the home. */
    val ink: Color,
    /** Units, words and second lines. */
    val ink2: Color,
    /** Axes, footers and idle strokes. Increase contrast makes it ink2. */
    val ink3: Color,
    /** The sun. */
    val solar: Color,
    /** The battery giving power. */
    val gives: Color,
    /** The battery storing power, and its level. */
    val stores: Color,
    /** The grid, both ways. The side of zero and the word say buying or selling. */
    val grid: Color,
    /** The car. */
    val car: Color,
    /** A state: live, or confirmed. */
    val live: Color,
    /** A state: dispatch blocked, refused, failed. */
    val alarm: Color,
    /** A price in the cheaper third of its hours, as the drawing colours a bar. */
    val priceCheap: Color,
    /** A price in the middle third. */
    val priceNormal: Color,
    /** A price in the dearer third. */
    val priceDear: Color,
    /** A warning: a goal the car will not reach, a car not plugged in. */
    val warn: Color,
    /** The drawing's amber on Now: the pass card's kicker, a grid near its fuse, a meter that empties, a card's warning. */
    val amber: Color,
    /** A button's fill and edge on the ground. */
    val control: Color,
    val controlEdge: Color,
    /** Now's day line, from the cheapest quarter's blue to the dearest's gold. */
    val dayLow: Color,
    val dayHigh: Color,
    /** The car on the night sheet's lanes. */
    val nightCar: Color,
    /** The battery as a node: label, meter, trace and pass bar. */
    val batteryNode: Color,
    /** The power peak's trace (`K.effekttopp`). */
    val peak: Color,
    /** Savings on the detail page (`K.besparing.up`). */
    val savings: Color,
    /** The grid's trace while the home sells (`K.elnat.down`). */
    val gridSold: Color,
) {
    /** One hue per energy kind. The grid is magenta both ways and the home is ink. */
    public fun color(tone: Flow.Tone): Color = when (tone) {
        Flow.Tone.MUTED -> ink3
        Flow.Tone.IMPORTING, Flow.Tone.EXPORTING -> grid
        Flow.Tone.SOLAR -> solar
        Flow.Tone.BATTERY, Flow.Tone.CHARGING -> stores
        Flow.Tone.DISCHARGING -> gives
        Flow.Tone.EV -> car
        Flow.Tone.HOUSE -> ink
    }

    /**
     * A price by its level against the hours around it, in ink: the dearer,
     * the stronger (0.32, 0.50, 0.80). No red and no green: a price is a
     * level, not a state.
     */
    public fun price(tone: PriceStrip.Tone): Color = when (tone) {
        PriceStrip.Tone.CHEAP, PriceStrip.Tone.NEGATIVE -> ink.copy(alpha = 0.32f)
        PriceStrip.Tone.FLAT -> ink.copy(alpha = 0.5f)
        PriceStrip.Tone.DEAR -> ink.copy(alpha = 0.8f)
    }

    /** An old plan's marks, or one the box could not make: ink3, weaker than a plan's. */
    public val oldPlan: Color get() = ink3.copy(alpha = 0.45f)

    public companion object {
        /** The light look. */
        public val Light: Palette = Palette(
            ground = p3(0xF5, 0xF6, 0xF8),
            raised = p3(0xFF, 0xFF, 0xFF),
            hairline = p3(0xDC, 0xE0, 0xE7),
            ink = p3(0x0A, 0x0F, 0x1A),
            ink2 = p3(0x54, 0x5E, 0x70),
            ink3 = p3(0x67, 0x71, 0x84),
            solar = p3(0x8A, 0x6C, 0x00),
            gives = p3(0x93, 0x66, 0x22),
            stores = p3(0x30, 0x78, 0x8F),
            grid = p3(0x75, 0x70, 0x54),
            car = p3(0x57, 0x73, 0x82),
            live = p3(0x2F, 0x7A, 0x00),
            alarm = p3(0xD7, 0x00, 0x15),
            priceCheap = p3(0x2A, 0x7A, 0x8D),
            priceNormal = p3(0xB4, 0xBC, 0xCB),
            priceDear = p3(0x84, 0x6C, 0x24),
            warn = p3(0xB0, 0x4A, 0x00),
            amber = p3(0x8B, 0x65, 0x22),
            control = p3(0xE3, 0xE7, 0xEE),
            controlEdge = p3(0xC3, 0xCB, 0xD8),
            dayLow = p3(0x30, 0x78, 0x8F),
            dayHigh = p3(0x8A, 0x6C, 0x00),
            nightCar = p3(0x42, 0x76, 0x8E),
            batteryNode = p3(0x1C, 0x78, 0x93),
            peak = p3(0x51, 0x77, 0x6A),
            savings = p3(0x3A, 0x7F, 0x30),
            gridSold = p3(0x9C, 0x97, 0x7A),
        )

        /** The dark look, the one the app opens in. */
        public val Dark: Palette = Palette(
            ground = p3(0x05, 0x08, 0x0F),
            raised = p3(0x0B, 0x11, 0x1C),
            hairline = p3(0x1B, 0x24, 0x33),
            ink = p3(0xEE, 0xF3, 0xFF),
            ink2 = p3(0x9A, 0xA5, 0xB8),
            ink3 = p3(0x72, 0x7D, 0x90),
            solar = p3(0xF0, 0xC4, 0x3A),
            gives = p3(0xC0, 0x85, 0x2D),
            stores = p3(0x4A, 0xA5, 0xC2),
            grid = p3(0xA7, 0xA2, 0x85),
            car = p3(0x68, 0x89, 0x9A),
            live = p3(0x83, 0xF5, 0x2C),
            alarm = p3(0xFF, 0x45, 0x3A),
            priceCheap = p3(0x2C, 0x7F, 0x93),
            priceNormal = p3(0x3A, 0x43, 0x54),
            priceDear = p3(0xA8, 0x8A, 0x2E),
            warn = p3(0xFF, 0x8A, 0x4C),
            amber = p3(0xE8, 0xA9, 0x3A),
            control = p3(0x18, 0x20, 0x30),
            controlEdge = p3(0x2C, 0x36, 0x47),
            dayLow = p3(0x4A, 0xA5, 0xC2),
            dayHigh = p3(0xF0, 0xC4, 0x3A),
            nightCar = p3(0x9F, 0xC2, 0xD2),
            batteryNode = p3(0x33, 0xB3, 0xD8),
            peak = p3(0x7F, 0xA8, 0x9A),
            savings = p3(0x7B, 0xC9, 0x6F),
            gridSold = p3(0x6E, 0x6B, 0x58),
        )

        /** Light with increased contrast: ink3 becomes ink2. */
        public val LightHighContrast: Palette = Light.copy(ink3 = p3(0x54, 0x5E, 0x70))

        /** Dark with increased contrast: ink3 becomes ink2. */
        public val DarkHighContrast: Palette = Dark.copy(ink3 = p3(0x9A, 0xA5, 0xB8))

        /**
         * The palette for a look. A colour in a fixed look, for a place that
         * draws in one whatever the phone's, is read off that look's palette.
         */
        public fun of(dark: Boolean, highContrast: Boolean = false): Palette = when {
            dark && highContrast -> DarkHighContrast
            dark -> Dark
            highContrast -> LightHighContrast
            else -> Light
        }

        private fun p3(red: Int, green: Int, blue: Int): Color =
            Color(red / 255f, green / 255f, blue / 255f, 1f, ColorSpaces.DisplayP3)
    }
}

package energy.ftw.kit.state

import kotlin.math.max
import kotlin.math.min

/**
 * Where the plan's strip sits on Now, and so on Plan: one height and one
 * place on both, so a switch of tab leaves the strip where it was (Hannes,
 * 21 Nov 2026: the price chart the same size on Home and Plan, "so it stays
 * in the exact same spot when switching between pages").
 *
 * Now sets it. Its column runs from the bar to [FOOT] over the tab bar.
 * The plan block (the car's row where the home has a car, then the strip)
 * holds the column's foot at its least height plus what [NowLayout] grows
 * the price row by, and the flow takes the room above. Plan works the same
 * out from the same page and the same home, and puts the dial in the room
 * over the strip ([dial]), so either tab may open first. A function of the
 * page, the type sizes and the home's shape alone, so nothing moves when
 * data arrives. All lengths in dp.
 *
 * [column] runs from the bar to [FOOT] over the tab bar; [plan] is Now's
 * plan block at its least, with a 20 dp price row; [carRow] is the part of
 * that block over the strip: the car's row and [CAR_GAP], or none; [least]
 * is the height the home's shape needs ([FlowPlan.least]).
 */
public class StripPlace(column: Double, plan: Double, carRow: Double = 0.0, least: Double = NowLayout.MIN_FLOW) {
    /** Now's layout of the page: the flow, its place and the price row. */
    public val now: NowLayout

    /** From the top of the column to the top of Now's plan block. */
    public val planTop: Double

    /** The plan block's height: its least, plus what the price row grows by. */
    public val planHeight: Double

    /** From the top of the column to the top of the strip. */
    public val top: Double

    /** The strip's height: its least, plus what the price row grows by. */
    public val height: Double

    init {
        val c = max(0.0, column)
        now = NowLayout.of(room = c - plan, least = least)
        planHeight = plan + now.grow
        planTop = c - planHeight
        top = planTop + carRow
        height = planHeight - carRow
    }

    /** The height of the strip's price row. */
    public val price: Double get() = now.price

    /** The dial's side, and its top from the top of the column. */
    public data class Dial(val side: Double, val y: Double)

    /**
     * The dial over the strip on Plan, whose content starts [inset] under
     * the bar: as large as the room allows, up to [MOST_DIAL] and the width,
     * and centred in that room, at least [DIAL_GAP] over the strip. Null
     * where the room holds less than [LEAST_DIAL]: there the plan stacks
     * the dial over the strip and scrolls.
     */
    public fun dial(width: Double, inset: Double): Dial? {
        val room = top - inset - DIAL_GAP
        val side = min(MOST_DIAL, min(width, room))
        if (side < LEAST_DIAL) return null
        return Dial(side, inset + (room - side) / 2)
    }

    override fun equals(other: Any?): Boolean = other is StripPlace && now == other.now && planTop == other.planTop &&
        planHeight == other.planHeight && top == other.top && height == other.height

    override fun hashCode(): Int = listOf(now, planTop, planHeight, top, height).hashCode()

    public companion object {
        /** Under Now's plan, over the tab bar. */
        public const val FOOT: Double = 16.0

        /** Between the car's row and the strip on Now. */
        public const val CAR_GAP: Double = 18.0

        /**
         * Wider than high by this much, and Now's flow and plan stand side by
         * side: the strip has no place Plan could share.
         */
        public const val WIDE: Double = 1.2

        /**
         * The dial at its largest, and the least it may shrink to before the
         * plan stacks it over the strip and scrolls instead.
         */
        public const val MOST_DIAL: Double = 340.0
        public const val LEAST_DIAL: Double = 200.0

        /** The least ground between the dial and the strip. */
        public const val DIAL_GAP: Double = 16.0

        /** From the parts Plan measures: the strip at its least, and Now's car row where the home has a car. */
        public fun parts(column: Double, strip: Double, car: Double?, least: Double = NowLayout.MIN_FLOW): StripPlace {
            val over = car?.let { it + CAR_GAP } ?: 0.0
            return StripPlace(column, plan = strip + over, carRow = over, least = least)
        }

        /** Now stands its flow and plan side by side in a window this shape. */
        public fun sideBySide(width: Double, height: Double): Boolean = width > height * WIDE
    }
}

/**
 * What Now's drawing shows: the stream's readings, the cached home's
 * nodes before the first one, or the bare shape of a home on a phone
 * that has never heard from its box. The nodes give the flow its least
 * height and say whether the car's row stands over the strip, so Plan
 * reads them too.
 */
public fun NowFlow.drawn(site: SiteModel, loadpoints: LoadpointsModel): List<NodeReading> {
    if (site.session.fields.isEmpty() && site.kept?.nodes.isNullOrEmpty()) return skeleton
    // The stream carries the car's watts; a box that leaves them out gets
    // the charger's last answer, with its age.
    return readings(site, loadpoints)
}

package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.wire.protocol.Contract
import java.util.Locale
import kotlin.math.abs

/**
 * The grid's phases against the main fuse, from the box's extra fields 11
 * to 14.
 *
 * Null when the box sends no phase: a meter that gives none shows nothing,
 * never three idle meters. While the phases are not live the view keeps
 * their room and shows no number, because an old phase current says
 * nothing about the fuse now.
 */
public data class GridPhases(
    val phases: List<Phase>,
    /** The main fuse per phase, in amps. */
    val fuseA: Double?,
    /** The phase nearest the fuse, by its place in [phases], while live. */
    val nearest: Int?,
    val live: Boolean,
) {
    public data class Phase(
        /** "L1", "L2", "L3". */
        val name: String,
        /**
         * The current's size in amps, null while not live. The breaker
         * trips on size, whichever way the current flows.
         */
        val amps: Double?,
        /** The share of the fuse, null while not live or with no fuse. */
        val ofFuse: Double?,
    )

    /** "PHASES · FUSE 20 A", the row's kicker. */
    public val kicker: String
        get() {
            val fuse = fuseA ?: return NodeWords.text("PHASES")
            return NodeWords.format("PHASES · FUSE %@", amps(fuse, decimals = 0))
        }

    /**
     * "6,0 A", or a dash while not live. The largest standard text size
     * drops the decimal, "6 A", so three phases fit one line.
     */
    public fun reading(phase: Phase, decimals: Int = 1): String = phase.amps?.let { amps(it, decimals) } ?: "—"

    /**
     * One sentence for TalkBack: each phase, which one is nearest the
     * fuse, and the fuse.
     */
    public val spoken: String
        get() {
            if (!live) return NodeWords.text("The phases are not live.")
            return phases.mapIndexed { i, p ->
                var s = p.name + " " + reading(p)
                if (i == nearest) s += ", " + NodeWords.text("nearest the fuse")
                s
            }.joinToString("; ")
        }

    public companion object {
        public fun read(fields: Map<Int, Double>, live: Boolean): GridPhases? {
            val present = Contract.FID.GRID_PHASES.mapIndexedNotNull { i, fid -> fields[fid]?.let { "L${i + 1}" to it } }
            if (present.isEmpty()) return null
            val fuseA = fields[Contract.FID.GRID_FUSE_DA]?.let { if (it > 0) it / 10 else null }
            val phases = present.map { (name, deciamps) ->
                if (!live) return@map Phase(name, null, null)
                val amps = abs(deciamps) / 10
                Phase(name, amps, fuseA?.let { amps / it })
            }
            // The first of equals, as Swift's max(by:) keeps the earliest maximum.
            val nearest = if (live && fuseA != null) {
                var best = 0
                for (i in phases.indices) if ((phases[i].ofFuse ?: 0.0) > (phases[best].ofFuse ?: 0.0)) best = i
                best
            } else {
                null
            }
            return GridPhases(phases, fuseA, nearest, live)
        }

        internal fun amps(a: Double, decimals: Int): String = AppWords.decimal(String.format(Locale.ROOT, "%.${decimals}f", a)) + " A"
    }
}

/**
 * The grid's phases as the node view draws them, live by the site
 * meter's own freshness: the phases are its readings.
 */
public val SiteModel.gridPhases: GridPhases?
    get() {
        val fields = session.fields
        val fid = Contract.FID.GRID_PHASES.firstOrNull { fields[it] != null } ?: return null
        return GridPhases.read(fields, live = freshness(fid = fid).live)
    }

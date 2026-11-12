package energy.ftw.kit.state

import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint

// Stand-ins for the models Now reads, which later steps port whole: the
// mode model (A6), the chargers (A4) and the control check (A7). Each
// carries only what its readers read, under its iPhone name. The real
// model implements the interface, or replaces the value, and these go.

/** Stand-in for the iPhone's `LoadpointsModel`: the chargers as the box last reported them. */
public interface LoadpointsModel {
    public val points: List<Loadpoint>

    /** The last read is too old to stand for now. */
    public val stale: Boolean

    /** How fresh the chargers' own reading is. */
    public val freshness: NodeFreshness

    /** The car's level, when one is known. */
    public val carLevel: EVText.Level?
}

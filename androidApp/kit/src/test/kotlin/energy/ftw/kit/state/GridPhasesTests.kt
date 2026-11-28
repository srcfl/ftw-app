package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words.Language
import energy.ftw.wire.protocol.Contract
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The grid's phases against the main fuse: what the node view draws from
 * the box's extra fields. From GridPhasesTests.swift.
 */
class GridPhasesTests {
    private val f = Contract.FID

    /**
     * The home box on 14 October 2026: L1 and L3 sold while L2 bought,
     * under a 20 A fuse.
     */
    private val home = mapOf(f.GRID_W to 112.0, f.GRID_L1_DA to -37.0, f.GRID_L2_DA to 60.0, f.GRID_L3_DA to -29.0, f.GRID_FUSE_DA to 200.0)

    @Test
    fun eachPhaseIsItsSizeAgainstTheFuse() {
        val p = assertNotNull(GridPhases.read(home, live = true))
        assertEquals(listOf("L1", "L2", "L3"), p.phases.map { it.name })
        assertEquals(listOf(3.7, 6.0, 2.9), p.phases.map { it.amps })
        assertEquals(20.0, p.fuseA)
        assertTrue(abs((p.phases[1].ofFuse ?: 0.0) - 0.3) < 1e-9)
        assertEquals(1, p.nearest)
    }

    /** At the largest standard text size the decimal goes, never the figure: no "…". */
    @Test
    fun theLargestTextDropsTheDecimal() {
        val p = assertNotNull(GridPhases.read(mapOf(f.GRID_L1_DA to 162.0, f.GRID_FUSE_DA to 200.0), live = true))
        AppWords.withLanguage(Language.EN) {
            assertEquals("16.2 A", p.reading(p.phases[0]))
            assertEquals("16 A", p.reading(p.phases[0], decimals = 0))
        }
    }

    /** A meter that gives no phases shows nothing: not three idle meters, and not the fuse on its own. */
    @Test
    fun noPhasesNoRow() {
        assertNull(GridPhases.read(mapOf(f.GRID_W to 1200.0), live = true))
        assertNull(GridPhases.read(mapOf(f.GRID_W to 1200.0, f.GRID_FUSE_DA to 200.0), live = true))
    }

    /** While not live the row keeps its room but shows no number. */
    @Test
    fun notLiveShowsNoNumber() {
        val p = assertNotNull(GridPhases.read(home, live = false))
        assertEquals(3, p.phases.size)
        assertTrue(p.phases.all { it.amps == null && it.ofFuse == null })
        assertNull(p.nearest)
        assertEquals(listOf("—", "—", "—"), p.phases.map { p.reading(it) })
    }

    /** A one-phase site sends L1 alone, and the row draws one meter. */
    @Test
    fun onlyThePhasesTheBoxSends() {
        val p = assertNotNull(GridPhases.read(mapOf(f.GRID_L1_DA to 95.0, f.GRID_FUSE_DA to 250.0), live = true))
        assertEquals(listOf("L1"), p.phases.map { it.name })
        assertEquals(0, p.nearest)
    }

    /** Two phases equally near: the first is marked, so the mark does not flicker between them. */
    @Test
    fun theFirstOfEqualsIsNearest() {
        val p = assertNotNull(GridPhases.read(mapOf(f.GRID_L1_DA to 40.0, f.GRID_L2_DA to -60.0, f.GRID_L3_DA to 60.0, f.GRID_FUSE_DA to 160.0), live = true))
        assertEquals(1, p.nearest)
    }

    /** Without a fuse there is no scale, so nothing is marked. */
    @Test
    fun noFuseNoMark() {
        val p = assertNotNull(GridPhases.read(mapOf(f.GRID_L1_DA to 40.0), live = true))
        assertNull(p.fuseA)
        assertNull(p.nearest)
        assertNull(p.phases[0].ofFuse)
        assertEquals(4.0, p.phases[0].amps)
    }

    @Test
    fun wordsInSwedishAndEnglish() {
        val p = assertNotNull(GridPhases.read(home, live = true))
        AppWords.withLanguage(Language.SV) {
            assertEquals("FASER · SÄKRING 20 A", p.kicker)
            assertEquals("6,0 A", p.reading(p.phases[1]))
            assertEquals("L1 3,7 A; L2 6,0 A, närmast säkringen; L3 2,9 A", p.spoken)
            assertEquals("Faserna är inte live.", GridPhases.read(home, live = false)?.spoken)
        }
        AppWords.withLanguage(Language.EN) {
            assertEquals("PHASES · FUSE 20 A", p.kicker)
            assertEquals("3.7 A", p.reading(p.phases[0]))
        }
    }
}

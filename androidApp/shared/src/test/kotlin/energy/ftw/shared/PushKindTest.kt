package energy.ftw.shared

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The push catalogue, `protocol/push-catalogue.yaml`, read in place: the
 * kinds the phone knows are the kinds Core sends, in the catalogue's order.
 * The iPhone added `update.available` (iPhone #199) and Android missed it;
 * this test makes such a gap fail. Gradle declares the file an input, so a
 * changed catalogue runs the test again.
 */
class PushKindTest {
    private val catalogue: List<String> by lazy {
        val root = checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" }
        val kind = Regex("""^\s*-\s*kind:\s*([A-Za-z0-9_.]+)\s*$""")
        File(root, "protocol/push-catalogue.yaml").readLines().mapNotNull { kind.matchEntire(it)?.groupValues?.get(1) }
    }

    @Test
    fun theKindsAreTheCataloguesInItsOrder() {
        assertTrue(catalogue.isNotEmpty(), "the catalogue names no kind")
        assertEquals(catalogue, PushKind.all)
    }

    @Test
    fun aKindIsNamedOnce() {
        assertEquals(PushKind.all.size, PushKind.all.toSet().size)
    }

    @Test
    fun theNoticesAreCatalogueKinds() {
        assertTrue(catalogue.containsAll(PushKind.notices), "${PushKind.notices - catalogue.toSet()}")
        assertTrue(PushKind.UPDATE_AVAILABLE !in PushKind.notices, "update.available comes as an event")
    }
}

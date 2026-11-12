package energy.ftw.shared

import energy.ftw.shared.checks.PushVectors
import java.io.File

/**
 * FTWSharedTests' vector files, read in place under appleApp/. Gradle passes
 * the repository's root as `ftw.repoRoot`; nothing is copied into androidApp/.
 */
object VectorFiles {
    private val resources: File by lazy {
        val root = checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" }
        File(root, "appleApp/FTWKit/Tests/FTWSharedTests/Resources")
    }

    fun text(name: String): String = File(resources, name).readText()

    val push: PushVectors by lazy { PushVectors.parse(text(PushVectors.FILE)) }
}

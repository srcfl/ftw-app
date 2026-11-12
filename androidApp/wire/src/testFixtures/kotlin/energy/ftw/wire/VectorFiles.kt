package energy.ftw.wire

import energy.ftw.wire.checks.InteropVectors
import java.io.File

/**
 * The shared vector files, read in place under appleApp/. Gradle passes the
 * repository's root as `ftw.repoRoot`; nothing is copied into androidApp/.
 */
object VectorFiles {
    private val resources: File by lazy {
        val root = checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" }
        File(root, "appleApp/FTWKit/Tests/FTWKitTests/Resources")
    }

    fun text(name: String): String = File(resources, name).readText()

    val interop: InteropVectors by lazy { InteropVectors.parse(text(InteropVectors.FILE)) }
}

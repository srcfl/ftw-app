package energy.ftw.shared

import java.io.File

/**
 * The iPhone's word tables, `FTWShared/Resources/<language>.lproj/<table>.strings`,
 * read in place as `NSDictionary(contentsOf:)` reads them. Gradle passes
 * the repository's root as `ftw.repoRoot` and declares the folder an input;
 * nothing is copied into androidApp/.
 */
object StringsTables {
    private val line = Regex("""^"((?:[^"\\]|\\.)*)"\s*=\s*"((?:[^"\\]|\\.)*)";\s*$""")

    private fun unescape(s: String) = s.replace("\\\"", "\"").replace("\\\\", "\\")

    fun read(language: String, table: String): Map<String, String> {
        val root = checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" }
        return File(root, "appleApp/FTWKit/Sources/FTWShared/Resources/$language.lproj/$table.strings").readLines()
            .mapNotNull { line.matchEntire(it.trim()) }
            .associate { unescape(it.groupValues[1]) to unescape(it.groupValues[2]) }
    }

    /** A Swedish table. */
    fun sv(table: String): Map<String, String> = read("sv", table)
}

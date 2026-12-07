package energy.ftw.kit.identity

/**
 * What this build was made from, and where its source is.
 *
 * The AGPL and the app store permission in LICENSE ask that the license and
 * an offer of the exact version's source be reachable in the app. The build
 * writes its commit into the APK, and this turns that record into the links
 * and the words About FTW shows. The twin of BuildSource.swift.
 *
 * [recorded] is what the build wrote: 40 hex digits for a clean tree, the
 * same with `-dirty` for uncommitted changes, and nothing when no commit
 * was known. Anything else is a local build too.
 */
public class BuildSource(public val version: String, public val build: String, recorded: String?) {
    public sealed interface Revision {
        /** A clean tree at a known commit. The links pin it. */
        public data class Commit(val sha: String) : Revision

        /**
         * Uncommitted changes on top of [base], or no commit known at all.
         * The links go to the repository, which may not hold this code.
         */
        public data class Local(val base: String?) : Revision
    }

    public val revision: Revision = run {
        val text = (recorded ?: "").trim()
        when {
            isCommit(text) -> Revision.Commit(text)
            text.endsWith(DIRTY_SUFFIX) && isCommit(text.dropLast(DIRTY_SUFFIX.length)) -> Revision.Local(text.dropLast(DIRTY_SUFFIX.length))
            else -> Revision.Local(null)
        }
    }

    public val commit: String? get() = (revision as? Revision.Commit)?.sha

    public val isLocal: Boolean get() = commit == null

    /** The tree at this commit, whose Code menu offers the archive. A local build gets the repository. */
    public val sourceURL: String get() = commit?.let { "${Origin.SOURCE_URL}/tree/$it" } ?: Origin.SOURCE_URL

    /** The license as it stood at this commit, not on the moving branch. */
    public val licenseURL: String get() = "${Origin.SOURCE_URL}/blob/${commit ?: "main"}/LICENSE"

    /** Where a relative link in LICENSING.md points, at the same revision. */
    public val documentBaseURL: String get() = "${Origin.SOURCE_URL}/blob/${commit ?: "main"}/"

    /** "0.1.0 (1)", as Settings shows an app's version. */
    public val versionText: String get() = "$version ($build)"

    /** The commit as the screen names it. */
    public val revisionText: String
        get() = when (val r = revision) {
            is Revision.Commit -> short(r.sha)
            is Revision.Local -> AboutWords.text("Local build")
        }

    /** Why the links do not pin this build, or null when they do. */
    public val localNote: String?
        get() = when (val r = revision) {
            is Revision.Commit -> null
            is Revision.Local ->
                r.base?.let {
                    AboutWords.format("Built from uncommitted changes on top of %@. The links go to the repository, which does not hold these changes.", short(it))
                } ?: AboutWords.text("Built without a known commit. The links go to the repository, which may not hold this exact code.")
        }

    override fun equals(other: Any?): Boolean =
        other is BuildSource && version == other.version && build == other.build && revision == other.revision

    override fun hashCode(): Int = listOf(version, build, revision).hashCode()

    public companion object {
        internal const val DIRTY_SUFFIX: String = "-dirty"

        internal fun isCommit(text: String): Boolean = text.length == 40 && text.all { it in '0'..'9' || it in 'a'..'f' }

        /** Seven characters, as GitHub shows a commit. */
        public fun short(sha: String): String = sha.take(7)
    }
}

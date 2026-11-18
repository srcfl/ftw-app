package energy.ftw.kit.identity

/**
 * The build's version and revision. Future official clients use the
 * bundled client license; their source repository is private.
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

    /** Relative links in historical notices refer to the frozen public source. */
    public val documentBaseURL: String get() = "${Origin.SOURCE_ARCHIVE_URL}/blob/965c3b6644de9c91ffc9762ad91cad5cc856a9bd/"

    /** "0.1.0 (1)", as Settings shows an app's version. */
    public val versionText: String get() = "$version ($build)"

    /** The commit as the screen names it. */
    public val revisionText: String
        get() = when (val r = revision) {
            is Revision.Commit -> short(r.sha)
            is Revision.Local -> AboutWords.text("Local build")
        }

    /** Details for a local build. */
    public val localNote: String?
        get() = when (val r = revision) {
            is Revision.Commit -> null
            is Revision.Local -> r.base?.let { AboutWords.format("Built from uncommitted changes on top of %@.", short(it)) }
                ?: AboutWords.text("Built without a known commit.")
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

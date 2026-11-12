package energy.ftw.shared

/**
 * Marks a way to point the app at something other than what a release
 * pins: another FTW Cloud address or Noise key, other offer keys, another
 * offer lookup. The iPhone keeps these behind `#if DEBUG`, so a release
 * build has no such path at all; Kotlin has no such switch, so this
 * annotation stands in for it.
 *
 * The rule: `:app` opts in (`@OptIn(DebugBuildOnly::class)`) only from
 * its `debug` source set, never from `main` or `release`, and never with a
 * value that comes from outside the build, such as an intent extra. Tests
 * opt in freely. Without an opt-in, the release values (`current`) are
 * the only ones a caller can reach, and the compiler refuses the rest.
 */
@RequiresOptIn(
    message = "Points the app away from what a release pins. Opt in only from :app's debug source set and from tests.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.CONSTRUCTOR, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
public annotation class DebugBuildOnly

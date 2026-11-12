package energy.ftw.kit.support

import kotlin.math.roundToLong

/**
 * How long since this process started, and a mark logged once per
 * process. The app marks the first frame and the first content with it;
 * the site model marks the first live reading, so all three count from the
 * same moment.
 *
 * A seam: iPhone asks the kernel and logs to the unified log. `:app`
 * fills in [source] (`Process.getStartUptimeMillis` against
 * `SystemClock.uptimeMillis`) and [log] (a trace point and Logcat) at
 * start. Until then nothing is measured and nothing is logged. Touched on
 * the models' thread only.
 */
public object ProcessClock {
    /** Milliseconds since this process started, or null when the platform cannot say. */
    public fun interface Source {
        public fun sinceStartMs(): Double?
    }

    /** Where a mark goes: its name and the whole milliseconds since start, when known. */
    public fun interface Log {
        public fun mark(name: String, msSinceStart: Long?)
    }

    public var source: Source = Source { null }
    public var log: Log = Log { _, _ -> }
    private val seen = mutableSetOf<String>()

    /** Once per name: one mark with the time since start. */
    public fun markOnce(event: String) {
        if (!seen.add(event)) return
        log.mark(event, sinceStartMs()?.roundToLong())
    }

    /** The platform's record of when this process started, as an age. */
    public fun sinceStartMs(): Double? = source.sinceStartMs()
}

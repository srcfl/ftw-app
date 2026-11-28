package energy.ftw.kit.support

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

/**
 * Time, as everything above the wire sees it: a wall clock and timers.
 *
 * Injected so the carrier backoffs, the session's deadlines and every
 * retry can be tested by moving a clock rather than by waiting. The app
 * uses [LiveScheduler]; tests use `ManualScheduler`. Nothing in `:kit`
 * reads a clock any other way.
 *
 * Confined to the models' thread, as `@MainActor` confines it on iPhone:
 * every action runs there.
 */
public interface Scheduler {
    /**
     * Wall clock, in milliseconds since 1970. It can step either way when
     * the phone sets its time, so it dates things and never measures how
     * long something took: [monoMs] does.
     */
    public val nowMs: Double

    /**
     * A clock that only moves forward, in milliseconds from an arbitrary
     * start, for ages and intervals: how long since a reading arrived.
     * Android's own: Swift's `Scheduler` has the wall clock alone. A
     * scheduler that never steps its wall clock may answer [nowMs].
     */
    public val monoMs: Double get() = nowMs

    /** Run [action] once after [ms]. Cancelling is always safe, even after it has run. */
    public fun after(ms: Double, action: () -> Unit): Cancellable

    /** A number in [0, 1), for jitter. */
    public fun random(): Double
}

/** A timer from [Scheduler.after]. */
public class Cancellable(private val onCancel: (() -> Unit)? = null) {
    /** Whether [cancel] has run. */
    public var isCancelled: Boolean = false
        private set

    public fun cancel() {
        if (isCancelled) return
        isCancelled = true
        onCancel?.invoke()
    }
}

/**
 * The real clock. Each timer is a coroutine in [scope], whose dispatcher
 * is the models' thread: the app passes its main scope, so an action never
 * runs anywhere else, and ending the scope ends every timer.
 */
public class LiveScheduler(
    private val scope: CoroutineScope,
    private val random: Random = Random.Default,
    /** The app passes `SystemClock.elapsedRealtime`, which counts sleep too. */
    private val mono: () -> Double = { System.nanoTime() / 1e6 },
) : Scheduler {
    override val nowMs: Double get() = System.currentTimeMillis().toDouble()

    override val monoMs: Double get() = mono()

    override fun after(ms: Double, action: () -> Unit): Cancellable {
        val job = scope.launch {
            delay(ms.coerceAtLeast(0.0).milliseconds)
            action()
        }
        return Cancellable { job.cancel() }
    }

    override fun random(): Double = random.nextDouble()
}

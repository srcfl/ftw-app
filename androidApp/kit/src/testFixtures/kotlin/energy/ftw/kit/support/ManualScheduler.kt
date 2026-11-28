package energy.ftw.kit.support

/**
 * A clock that only moves when a test says so. The twin of Swift's
 * `ManualScheduler`; in test fixtures, so `:app`'s tests can drive time
 * the same way.
 */
public class ManualScheduler(nowMs: Double = 1_750_000_000_000.0) : Scheduler {
    private class Pending(val at: Double, val seq: Int, val token: Cancellable, val action: () -> Unit)

    /** Timers run on the monotonic clock; the wall clock is it plus a step. */
    override var monoMs: Double = 0.0
        private set
    private var wallOffsetMs: Double = nowMs

    override val nowMs: Double get() = monoMs + wallOffsetMs
    private val pending = mutableListOf<Pending>()
    private var seq = 0

    /** What [random] answers: the midpoint unless a test says otherwise. */
    public var randomValue: Double = 0.5

    override fun after(ms: Double, action: () -> Unit): Cancellable {
        val token = Cancellable()
        seq += 1
        pending += Pending(monoMs + maxOf(0.0, ms), seq, token, action)
        return token
    }

    override fun random(): Double = randomValue

    /** Move time forward, running every timer that falls due, in order. */
    public fun advance(ms: Double) {
        val target = monoMs + ms
        while (true) {
            pending.removeAll { it.token.isCancelled }
            val next = pending.filter { it.at <= target }.minWithOrNull(compareBy<Pending>({ it.at }, { it.seq })) ?: break
            pending.remove(next)
            monoMs = maxOf(monoMs, next.at)
            next.action()
        }
        monoMs = target
    }

    /**
     * The phone sets its wall clock by [ms], either way, as it does from
     * the network or by hand: no time passes and no timer runs.
     */
    public fun stepWallClock(ms: Double) {
        wallOffsetMs += ms
    }

    /** Timers waiting to run. */
    public val pendingCount: Int get() = pending.count { !it.token.isCancelled }
}

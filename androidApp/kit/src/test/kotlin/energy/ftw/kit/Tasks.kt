package energy.ftw.kit

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope

/**
 * A Swift `Task { }` in a test: started now on the test's dispatcher, run
 * as the test lets the clock move, and read with [value] once it has
 * finished. A failure stays in the task until [value] is read, as Swift's
 * `try await task.value` has it, and never fails the test on its own.
 */
class Task<T> internal constructor(private val deferred: Deferred<Result<T>>) {
    /** The result, or what it threw. Fails the test when the task is still running. */
    val value: T
        get() {
            check(deferred.isCompleted) { "the task has not finished" }
            return deferred.getCompleted().getOrThrow()
        }

    val isDone: Boolean get() = deferred.isCompleted

    /** Cancels the caller, as a screen's scope does when it goes; Swift's `task.cancel()`. */
    fun cancel() {
        deferred.cancel()
    }
}

/** Starts [block] as a [Task]. */
fun <T> TestScope.task(block: suspend () -> T): Task<T> = Task(async { runCatching { block() } })

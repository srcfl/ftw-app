package energy.ftw.shared

import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.truncate

/**
 * Rounds half away from zero, as Swift's `rounded()` does. Kotlin's
 * `round` goes to the even neighbour, which would make 2.5 kW read 2.
 */
internal fun Double.rounded(): Double {
    if (!isFinite()) return this
    val whole = truncate(this)
    return if (abs(this - whole) >= 0.5) whole + sign(this) else whole
}

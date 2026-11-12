package energy.ftw.kit

import kotlin.test.assertTrue

/** Swift's `#expect(abs(actual - expected) < tolerance)`: strictly inside. */
fun assertNear(expected: Double, actual: Double, tolerance: Double, message: String? = null) {
    assertTrue(kotlin.math.abs(actual - expected) < tolerance, message ?: "expected $expected ± $tolerance, was $actual")
}

/** Swift's `stride(from:through:by:)` over doubles: each value from the start by multiples of the step. */
fun strideThrough(from: Double, through: Double, by: Double): List<Double> {
    val out = ArrayList<Double>()
    var i = 0
    while (true) {
        val v = from + i * by
        if (v > through) break
        out += v
        i++
    }
    return out
}

/** Swift's `stride(from:to:by:)` over doubles: as [strideThrough], the end left out. */
fun strideTo(from: Double, to: Double, by: Double): List<Double> = strideThrough(from, to, by).filter { it < to }

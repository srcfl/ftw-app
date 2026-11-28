package energy.ftw.shared.charts

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// CoreGraphics' three values, which the iPhone's chart engine builds its
// geometry from. They keep Apple's names, so a line here reads as the
// Swift line beside it, and so they never clash with Compose's own Size,
// Rect and Offset where `:charts` draws them. CGFloat is a Double on every
// iPhone, so the numbers are Doubles here too and come out the same.

/**
 * A point in screen points: x grows right, y grows down. Equal as Swift's
 * `==` has it: 0 and −0 are the same point, and a NaN equals nothing.
 */
public data class CGPoint(val x: Double, val y: Double) {
    override fun equals(other: Any?): Boolean = other is CGPoint && x == other.x && y == other.y

    override fun hashCode(): Int = 31 * (x + 0.0).hashCode() + (y + 0.0).hashCode()

    public companion object {
        /** The origin. */
        public val zero: CGPoint = CGPoint(0.0, 0.0)
    }
}

/** A width and a height in screen points, equal as `CGPoint` is. */
public data class CGSize(val width: Double, val height: Double) {
    override fun equals(other: Any?): Boolean = other is CGSize && width == other.width && height == other.height

    override fun hashCode(): Int = 31 * (width + 0.0).hashCode() + (height + 0.0).hashCode()

    public companion object {
        /** No size. */
        public val zero: CGSize = CGSize(0.0, 0.0)
    }
}

/**
 * A rectangle as CoreGraphics keeps it: an origin and a size that may be
 * negative. The edges and the measures read it standardized, as
 * `CGRectGetWidth` and the rest do, so a rectangle drawn right to left has
 * the same width as one drawn left to right.
 */
public data class CGRect(val origin: CGPoint, val size: CGSize) {
    public constructor(x: Double, y: Double, width: Double, height: Double) : this(CGPoint(x, y), CGSize(width, height))

    /** Never negative. */
    public val width: Double get() = abs(size.width)

    /** Never negative. */
    public val height: Double get() = abs(size.height)
    public val minX: Double get() = min(origin.x, origin.x + size.width)
    public val maxX: Double get() = max(origin.x, origin.x + size.width)
    public val midX: Double get() = origin.x + size.width / 2
    public val minY: Double get() = min(origin.y, origin.y + size.height)
    public val maxY: Double get() = max(origin.y, origin.y + size.height)
    public val midY: Double get() = origin.y + size.height / 2
}

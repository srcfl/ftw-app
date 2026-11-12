package energy.ftw.shared.charts

/**
 * A slice of the iPhone's `FTWShared/Charts/PlanStrip.swift`: only the
 * price row's least and most height, which Now's layout reads. The strip
 * itself comes with the plan port.
 */
public object PlanStrip {
    /** The price row's height at its least, in dp. */
    public const val LEAST_PRICE: Double = 20.0

    /** The most the price row grows to when Now has room, in dp. */
    public const val MOST_PRICE: Double = 72.0
}

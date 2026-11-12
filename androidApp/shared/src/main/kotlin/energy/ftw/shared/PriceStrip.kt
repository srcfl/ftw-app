package energy.ftw.shared

/**
 * A slice of the iPhone's `FTWShared/PriceStrip.swift`: only the tone a
 * price bar takes, which the palette maps to ink. The summary, the bars and
 * the cheapest block come with the price port.
 */
public object PriceStrip {
    /** A price by its level against the hours around it. */
    public enum class Tone { DEAR, CHEAP, FLAT, NEGATIVE }
}

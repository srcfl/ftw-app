package energy.ftw.demo

import energy.ftw.kit.Kit

/**
 * The simulated box, the twin of FTWDemo on iPhone. The app links it for
 * the demo and Play's review; `:kit` never does.
 */
public object Demo {
    public const val MODULE: String = "demo"
    public const val TWIN: String = "FTWDemo"

    /** The modules this one may read. */
    public val reads: List<String> = listOf(Kit.MODULE)
}

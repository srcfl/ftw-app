package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.store.StoredSite
import energy.ftw.shared.Words

/**
 * Now's title: the home's name as this phone keeps it. A home paired
 * without a name of its own is "Home" in the phone's language.
 */
public val AppModel.homeName: String
    get() {
        if (isDemo) return HomeName.demo
        return HomeName.title(site?.siteId?.let { sites.get(it)?.label })
    }

/** The homes this phone is paired to, in the order they were paired. */
public val AppModel.homes: List<StoredSite> get() = sites.all().sortedBy { it.addedAtMs }

public object HomeName {
    /** The label pairing gives a home that names none. */
    internal const val UNNAMED: String = "Home"

    public fun title(label: String?): String {
        if (label.isNullOrEmpty() || label == UNNAMED) return if (AppWords.language == Words.Language.SV) "Hem" else "Home"
        return label
    }

    public val demo: String get() = if (AppWords.language == Words.Language.SV) "Demohem" else "Demo home"
}

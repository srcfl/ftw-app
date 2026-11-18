package energy.ftw.kit

import energy.ftw.kit.access.Approval
import energy.ftw.kit.access.Caps

// Stand-ins for Swift types this port needs but that are not ported yet.
// Each is the smallest internal piece the ported files use, named after
// the Swift type it stands for. When the real port lands, delete the
// stand-in and point the callers at it; nothing here is public.

/**
 * Stands for `AboutWords` (FTWKit/Identity/AboutWords.swift): English or
 * Swedish by the English key. Only PhoneRemoval's three sentences are
 * here. Swift reads the language from a task-local set from the phone's
 * preference; here the caller passes it.
 */
internal object AboutWords {
    enum class Language { EN, SV }

    fun text(en: String, language: Language): String = if (language == Language.SV) sv[en] ?: en else en

    /** `%@` in order, replaced with ready text. */
    fun format(en: String, language: Language, vararg args: String): String {
        var out = text(en, language)
        for (arg in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.substring(0, at) + arg + out.substring(at + 2)
        }
        return out
    }

    private val sv = mapOf(
        "Open your box's local dashboard while on your home network." to "Öppna boxens lokala sida medan du är på hemnätverket.",
        "Go to Settings → FTW app." to "Gå till Settings → FTW app.",
        "Choose Remove next to %@." to "Välj Remove bredvid %@.",
    )
}

/**
 * Stands for `Grant` (FTWKit/Access/AccessModel.swift): what the owner
 * grants. Its scopes and ops are kept sorted as Go sorts them, with no
 * repeats, as Swift's init keeps them.
 */
internal class Grant(scopes: List<String>, ops: List<String>, val caps: Caps, val lengthMs: Long) {
    val scopes: List<String> = Approval.sorted(scopes)
    val ops: List<String> = Approval.sorted(ops)

    override fun equals(other: Any?): Boolean =
        other is Grant && scopes == other.scopes && ops == other.ops && caps == other.caps && lengthMs == other.lengthMs

    override fun hashCode(): Int = listOf(scopes, ops, caps, lengthMs).hashCode()
}

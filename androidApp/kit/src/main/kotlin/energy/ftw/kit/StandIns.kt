package energy.ftw.kit

import energy.ftw.kit.access.Approval
import energy.ftw.kit.access.Caps

// Stand-ins for Swift types this port needs but that are not ported yet.
// Each is the smallest internal piece the ported files use, named after
// the Swift type it stands for. When the real port lands, delete the
// stand-in and point the callers at it; nothing here is public.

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

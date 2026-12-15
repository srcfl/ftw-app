package energy.ftw.kit.nearby

import energy.ftw.shared.nearby.NearbyNetwork
import java.text.BreakIterator

/*
 * A network its owner types, made fit for the box. A keyboard may change
 * what is typed in a plain field: two hyphens become a dash, a straight
 * quote a curly one. A Wi-Fi password holds none of those, and a network's
 * name may hold either kind.
 *
 * The twin of the iPhone's `FTWKit/Nearby/TypedNetwork.swift`.
 */

/**
 * The name as it goes to the box: no spaces around it, which a keyboard's
 * suggestion leaves and nobody means.
 */
public fun NearbyNetwork.tidied(name: String): String = name.trim { it.isWhitespace() }

/**
 * The longest start of [name] that Wi-Fi has room for (32 bytes), cut
 * between characters: the field stops there, so no name is too long.
 */
public fun NearbyNetwork.clipped(name: String): String {
    if (name.toByteArray(Charsets.UTF_8).size <= LONGEST_NAME) return name
    // Whole characters as a person sees them: a letter with its ring, an
    // emoji of several parts.
    val characters = BreakIterator.getCharacterInstance()
    characters.setText(name)
    var end = 0
    var bytes = 0
    var next = characters.next()
    while (next != BreakIterator.DONE) {
        bytes += name.substring(end, next).toByteArray(Charsets.UTF_8).size
        if (bytes > LONGEST_NAME) break
        end = next
        next = characters.next()
    }
    return name.substring(0, end)
}

/**
 * The password as it was typed: a keyboard's dash and curly quotes back as
 * the hyphens and straight quotes they were made from. A Wi-Fi password is
 * plain characters only, so none of them was meant.
 */
public fun NearbyNetwork.plain(password: String): String {
    var out = password
    for ((smart, typed) in SMART) out = out.replace(smart, typed)
    return out
}

private val SMART = listOf(
    "—" to "--", "–" to "-", "‘" to "'", "’" to "'",
    "“" to "\"", "”" to "\"", "…" to "...",
)

/**
 * Whether [password] holds only what a Wi-Fi password may: the plain
 * characters of a keyboard, no å, ä, ö and no emoji.
 */
public fun NearbyNetwork.isPlain(password: String): Boolean = password.toByteArray(Charsets.UTF_8).all { it in 0x20..0x7e }

/**
 * The same name with its apostrophes, quotes and dashes the other way:
 * "Anna's" for "Anna’s" and back. A router's name may hold either, the two
 * look alike, and the keyboard types only one. Null for a name with none
 * of them.
 */
public fun NearbyNetwork.otherSpelling(name: String): String? {
    val straight = plain(name)
    if (straight != name) return straight
    val curly = name.replace("'", "’")
    return if (curly != name) curly else null
}

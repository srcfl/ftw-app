package energy.ftw.shared.checks

/** Bytes from hex, two digits a byte, for tests; `:shared` has no hex of its own. */
public fun hexBytes(hex: String): ByteArray {
    require(hex.length % 2 == 0) { "odd hex" }
    return ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

/** Lowercase hex, two digits a byte. */
public val ByteArray.hex: String get() = joinToString("") { "%02x".format(it) }

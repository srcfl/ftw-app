package energy.ftw.wire.support

import java.security.SecureRandom

// Raw bytes are a plain ByteArray in Kotlin, where Swift has `Bytes`.
// A ByteArray is mutable and shared by reference, so every type in :wire
// copies one when it crosses the type's boundary, in or out.

private const val HEX_DIGITS = "0123456789abcdef"

private val random = SecureRandom()

/**
 * The bytes a hex string spells. Lenient, as the Swift twin is: anything
 * that is not a hex digit is skipped, and an odd last digit is dropped.
 * For tests and fixed constants, not for input from outside.
 */
public fun bytesFromHex(hex: String): ByteArray {
    val out = ByteArray(hex.length / 2)
    var size = 0
    var high = -1
    for (ch in hex) {
        val v = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> ch - 'a' + 10
            in 'A'..'F' -> ch - 'A' + 10
            else -> continue
        }
        if (high < 0) {
            high = v
        } else {
            out[size++] = (high shl 4 or v).toByte()
            high = -1
        }
    }
    return if (size == out.size) out else out.copyOf(size)
}

/** Lowercase hex, two digits a byte. */
public val ByteArray.hex: String
    get() {
        val out = CharArray(size * 2)
        for (i in indices) {
            val b = this[i].toInt() and 0xff
            out[2 * i] = HEX_DIGITS[b shr 4]
            out[2 * i + 1] = HEX_DIGITS[b and 0x0f]
        }
        return String(out)
    }

/** The parts end to end, in one allocation. */
public fun concat(vararg parts: ByteArray): ByteArray {
    val out = ByteArray(parts.sumOf { it.size })
    var at = 0
    for (p in parts) {
        p.copyInto(out, at)
        at += p.size
    }
    return out
}

/** Bytes from the system's secure random generator. */
public fun randomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

/**
 * Overwrite a buffer that held key material. Best effort: the runtime may
 * have copied it before this runs.
 */
public fun wipe(bytes: ByteArray) {
    bytes.fill(0)
}

/** Compares in time that depends only on the length, for secrets. */
public fun constantTimeEqual(a: ByteArray, b: ByteArray): Boolean {
    if (a.size != b.size) return false
    var diff = 0
    for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
    return diff == 0
}

/** The eight bytes of a counter, most significant first. */
internal fun ULong.bigEndianBytes(): ByteArray = ByteArray(8).also { writeBigEndian(it, 0) }

internal fun ULong.writeBigEndian(into: ByteArray, at: Int) {
    for (i in 0 until 8) into[at + i] = (this shr (8 * (7 - i))).toByte()
}

internal fun readBigEndian(from: ByteArray, at: Int, count: Int): ULong {
    var n = 0uL
    for (i in at until at + count) n = n shl 8 or (from[i].toULong() and 0xffuL)
    return n
}

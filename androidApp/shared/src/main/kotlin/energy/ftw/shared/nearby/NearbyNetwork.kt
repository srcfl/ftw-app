package energy.ftw.shared.nearby

/**
 * A network for a new box to join, as the bytes the box's setup service
 * takes on its network characteristic. The iPhone's twin is
 * `FTWShared/Nearby/NearbyNetwork.swift`, which its Wi-Fi extension and its
 * app both write; here the app alone writes it.
 */
public object NearbyNetwork {
    /** The box's setup service (`NearbyWire.SERVICE` in `:kit`). */
    public const val SERVICE: String = "7B1F0001-6C5E-4F2A-9D3B-F7A2E5C40B17"

    /** Write a network here. */
    public const val CHARACTERISTIC: String = "7B1F0005-6C5E-4F2A-9D3B-F7A2E5C40B17"

    /** The longest network name Wi-Fi has, in bytes. */
    public const val LONGEST_NAME: Int = 32

    /** Why a network cannot go to the box as given. */
    public enum class Trouble {
        /** No name, or one longer than Wi-Fi allows. */
        NAME,

        /** Not a WPA password: 8 to 63 plain characters, or 64 hex digits. */
        PASSWORD,
    }

    /** Swift throws the [Trouble] itself; an exception carries it here. */
    public class TroubleException(public val trouble: Trouble) : Exception("the network cannot go to the box: ${trouble.name.lowercase()}")

    internal const val VERSION: Byte = 1
    internal const val HIDDEN: Int = 1 shl 0
    internal const val WPA3_ONLY: Int = 1 shl 1

    /**
     * The bytes for a network: the version, flags, the name's length, the
     * name, then the password (none for an open network).
     */
    public fun bytes(name: ByteArray, password: String, hidden: Boolean = false, wpa3Only: Boolean = false): ByteArray {
        if (name.isEmpty() || name.size > LONGEST_NAME) throw TroubleException(Trouble.NAME)
        if (!fits(password)) throw TroubleException(Trouble.PASSWORD)
        var flags = 0
        if (hidden) flags = flags or HIDDEN
        if (wpa3Only) flags = flags or WPA3_ONLY
        return byteArrayOf(VERSION, flags.toByte(), name.size.toByte()) + name + password.toByteArray(Charsets.UTF_8)
    }

    /** The same, for a name typed as text. */
    public fun bytes(name: String, password: String, hidden: Boolean = false): ByteArray =
        bytes(name.toByteArray(Charsets.UTF_8), password, hidden)

    /**
     * No password (an open network), a WPA passphrase, or the 64 hex digits
     * of a WPA key.
     */
    internal fun fits(password: String): Boolean {
        val bytes = password.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) return true
        if (bytes.size == 64) return bytes.all { it.isHexDigit }
        return bytes.size in 8..63 && bytes.all { it in 0x20..0x7e }
    }

    private val Byte.isHexDigit: Boolean
        get() = this in 0x30..0x39 || this in 0x41..0x46 || this in 0x61..0x66
}

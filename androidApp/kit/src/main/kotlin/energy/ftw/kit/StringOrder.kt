package energy.ftw.kit

import java.text.Normalizer

/**
 * Orders text as Swift's `<` on `String` does: by Unicode scalar, after
 * canonical composition, so "é" written as one scalar or two sorts the
 * same. Kotlin's `compareTo` goes by UTF-16 unit, which puts a scalar
 * above U+FFFF before one from U+E000 to U+FFFF.
 */
internal val swiftOrder: Comparator<String> = Comparator { x, y ->
    val a = nfc(x)
    val b = nfc(y)
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val p = a.codePointAt(i)
        val q = b.codePointAt(j)
        if (p != q) return@Comparator p.compareTo(q)
        i += Character.charCount(p)
        j += Character.charCount(q)
    }
    when {
        i < a.length -> 1
        j < b.length -> -1
        else -> 0
    }
}

private fun nfc(s: String): String = if (Normalizer.isNormalized(s, Normalizer.Form.NFC)) s else Normalizer.normalize(s, Normalizer.Form.NFC)

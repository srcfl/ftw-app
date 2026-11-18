package energy.ftw.kit.format

import java.net.URI

/**
 * Markdown within one paragraph, as the license texts and a release's
 * notes use it: links, code, strong and emphasis.
 *
 * Android's own. The iPhone hands such a paragraph to Foundation's
 * `AttributedString(markdown:)` with `.inlineOnlyPreservingWhitespace`;
 * Android has no Markdown in its platform, so this reads the few marks the
 * texts use and leaves anything else as it came. `:app` turns the runs into
 * styled text.
 */
public object InlineMarkdown {
    public data class Run(
        val text: String,
        /** Where a link goes, made absolute against the base. */
        val link: String? = null,
        val strong: Boolean = false,
        val emphasis: Boolean = false,
        val code: Boolean = false,
    )

    /**
     * The runs of [text], in order: their texts joined give the words
     * without the marks. A relative link resolves against [base].
     */
    public fun runs(text: String, base: String? = null): List<Run> {
        val out = mutableListOf<Run>()
        parse(text, base, Style(), out)
        return merged(out)
    }

    /** The words without their marks. */
    public fun plain(runs: List<Run>): String = runs.joinToString("") { it.text }

    private data class Style(val link: String? = null, val strong: Boolean = false, val emphasis: Boolean = false)

    private fun parse(text: String, base: String?, style: Style, out: MutableList<Run>) {
        val plain = StringBuilder()
        fun flush() {
            if (plain.isEmpty()) return
            out += Run(plain.toString(), style.link, style.strong, style.emphasis)
            plain.clear()
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            // A backslash keeps the mark after it as text.
            if (c == '\\' && i + 1 < text.length && text[i + 1] in MARKS) {
                plain.append(text[i + 1])
                i += 2
                continue
            }
            if (c == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    flush()
                    out += Run(text.substring(i + 1, end), style.link, style.strong, style.emphasis, code = true)
                    i = end + 1
                    continue
                }
            }
            if (c == '[' && style.link == null) {
                val close = closing(text, i)
                if (close != null && close + 1 < text.length && text[close + 1] == '(') {
                    val end = text.indexOf(')', close + 2)
                    if (end > close + 1) {
                        val target = text.substring(close + 2, end).trim()
                        if (target.isNotEmpty() && ' ' !in target) {
                            flush()
                            parse(text.substring(i + 1, close), base, style.copy(link = resolve(target, base)), out)
                            i = end + 1
                            continue
                        }
                    }
                }
            }
            if (c == '*' || c == '_') {
                val double = i + 1 < text.length && text[i + 1] == c
                val mark = if (double) "$c$c" else "$c"
                val end = emphasisEnd(text, i, mark)
                if (end != null) {
                    flush()
                    val inner = text.substring(i + mark.length, end)
                    parse(inner, base, if (double) style.copy(strong = true) else style.copy(emphasis = true), out)
                    i = end + mark.length
                    continue
                }
            }
            plain.append(c)
            i += 1
        }
        flush()
    }

    /** The `]` that closes the `[` at [open], or null. */
    private fun closing(text: String, open: Int): Int? {
        var depth = 0
        for (j in open until text.length) {
            when (text[j]) {
                '[' -> depth += 1
                ']' -> {
                    depth -= 1
                    if (depth == 0) return j
                }
            }
        }
        return null
    }

    /**
     * Where the emphasis opened by [mark] at [at] ends, or null. It opens
     * before a word and closes after one; an underscore inside a word, as
     * in `snake_case`, is a letter.
     */
    private fun emphasisEnd(text: String, at: Int, mark: String): Int? {
        val after = at + mark.length
        if (after >= text.length || text[after].isWhitespace()) return null
        if (mark[0] == '_' && at > 0 && text[at - 1].isLetterOrDigit()) return null
        var j = text.indexOf(mark, after + 1)
        while (j >= 0) {
            val before = text[j - 1]
            val next = text.getOrNull(j + mark.length)
            val wordAfter = next != null && (next.isLetterOrDigit() || (mark.length == 1 && next == mark[0]))
            if (!before.isWhitespace() && !(mark[0] == '_' && wordAfter) && !(mark.length == 1 && next == mark[0])) return j
            j = text.indexOf(mark, j + 1)
        }
        return null
    }

    private fun resolve(target: String, base: String?): String {
        if (base == null) return target
        return try {
            val uri = URI(target)
            if (uri.isAbsolute) target else URI(base).resolve(uri).toString()
        } catch (_: Exception) {
            target
        }
    }

    /** Next runs of one look become one. */
    private fun merged(runs: List<Run>): List<Run> {
        val out = mutableListOf<Run>()
        for (r in runs) {
            if (r.text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && !r.code && !last.code && last.copy(text = "") == r.copy(text = "")) {
                out[out.size - 1] = last.copy(text = last.text + r.text)
            } else {
                out += r
            }
        }
        return out
    }

    private val MARKS = setOf('\\', '`', '*', '_', '[', ']', '(', ')', '#', '!')
}

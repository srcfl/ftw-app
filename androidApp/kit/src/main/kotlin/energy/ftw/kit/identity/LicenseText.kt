package energy.ftw.kit.identity

import energy.ftw.kit.format.InlineMarkdown
import kotlin.math.min

/**
 * The license files as a phone reads them.
 *
 * The files are wrapped at about 72 columns for a terminal. Shown as they
 * are, every line breaks twice on a phone: once where the file breaks it
 * and once where the screen does. This joins the lines of a paragraph and
 * keeps every word in order; it changes line breaks, never text.
 */
public object LicenseText {
    /**
     * The three files the build copies into the app from the repository
     * root. Nothing here is a copy that could drift from the original.
     */
    public enum class Document(public val rawValue: String) {
        LICENSE("LICENSE"),
        NOTICE("NOTICE"),
        LICENSING("LICENSING.md"),
        ;

        public val isMarkdown: Boolean get() = this == LICENSING

        public val title: String
            get() = when (this) {
                LICENSE -> AboutWords.text("License")
                NOTICE -> AboutWords.text("Notices")
                LICENSING -> AboutWords.text("Licensing in plain words")
            }

        public companion object {
            /** The document of that file name, or null. */
            public fun of(rawValue: String): Document? = entries.firstOrNull { it.rawValue == rawValue }
        }
    }

    public data class Block(
        val id: Int,
        val kind: Kind,
        /**
         * Lines that start a list item or end short in the file keep their
         * break as "\n". Every other break is a space.
         */
        val text: String,
    ) {
        public sealed interface Kind {
            /** 1 is a document's title, 2 a section. */
            public data class Heading(val level: Int) : Kind

            public data object Paragraph : Kind

            /** A line of dashes or equals signs between parts. */
            public data object Rule : Kind
        }
    }

    public fun blocks(text: String, markdown: Boolean): List<Block> {
        val lines = text.replace("\r\n", "\n").split("\n")
        // The column the file wraps at, so a line that ends well short of
        // it is known to end there on purpose.
        val width = min(80, lines.maxOfOrNull { count(it) } ?: 0)
        val out = mutableListOf<Block>()
        val paragraph = mutableListOf<String>()

        fun add(kind: Block.Kind, text: String) {
            out += Block(out.size, kind, text)
        }

        fun flush() {
            if (paragraph.isEmpty()) return
            try {
                if (!markdown && paragraph.size == 1) {
                    val level = plainHeading(paragraph[0])
                    if (level != null) {
                        add(Block.Kind.Heading(level), trim(paragraph[0]))
                        return
                    }
                }
                // A title block: lines set in the middle of the page, or a
                // name in capitals over a short line, such as the license's
                // name over its version.
                val titled = paragraph.size == 2 && plainHeading(paragraph[0]) == 1 && count(trim(paragraph[1])) <= 40
                if (!markdown && paragraph.size > 1 && (titled || paragraph.all(::isCentred))) {
                    add(Block.Kind.Heading(1), paragraph.joinToString("\n") { trim(it) })
                    return
                }
                add(Block.Kind.Paragraph, join(paragraph, width))
            } finally {
                paragraph.clear()
            }
        }

        for (line in lines) {
            val trimmed = trim(line)
            val heading = if (markdown) markdownHeading(trimmed) else null
            when {
                trimmed.isEmpty() -> flush()
                isRule(trimmed) -> {
                    flush()
                    add(Block.Kind.Rule, "")
                }
                heading != null -> {
                    flush()
                    add(Block.Kind.Heading(heading.first), heading.second)
                }
                else -> paragraph += line
            }
        }
        flush()
        return out
    }

    /**
     * A Markdown paragraph with its links made absolute against [base], so
     * LICENSING.md's `[LICENSE](LICENSE)` opens the file at the build's
     * commit rather than nowhere. Plain text when it does not parse.
     */
    public fun inline(text: String, base: String): List<InlineMarkdown.Run> = InlineMarkdown.runs(text, base)

    /**
     * Joins a paragraph's lines. A line keeps its break when the next one
     * starts a list item, or when it ends well short of the wrap column, as
     * an address or a title over a line does.
     */
    internal fun join(lines: List<String>, width: Int): String {
        val out = StringBuilder()
        for ((i, raw) in lines.withIndex()) {
            val line = trim(raw)
            if (i > 0) {
                val short = count(lines[i - 1]) < width - 20
                out.append(if (startsItem(line) || short) "\n" else " ")
            }
            out.append(line)
        }
        return out.toString()
    }

    private val item = Regex("""^(\(?[a-z0-9]{1,3}\)|[0-9]{1,2}\.) """)
    private val section = Regex("""^[0-9]{1,2}\. [A-Z][^.]*\.$""")

    internal fun startsItem(line: String): Boolean =
        line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") || item.containsMatchIn(line)

    internal fun isRule(line: String): Boolean =
        count(line) >= 3 && line.toSet().size == 1 && (line.first() == '-' || line.first() == '=' || line.first() == '_')

    internal fun markdownHeading(line: String): Pair<Int, String>? {
        val hashes = line.takeWhile { it == '#' }.length
        if (hashes !in 1..6 || line.getOrNull(hashes) != ' ') return null
        return min(hashes, 2) to line.substring(hashes + 1)
    }

    internal fun isCentred(line: String): Boolean =
        line.takeWhile { it == ' ' }.length >= 8 && count(trim(line)) <= 60

    /**
     * In plain text a title is a line on its own: set in capitals, centred
     * with spaces, or a numbered section such as "0. Definitions."
     */
    internal fun plainHeading(line: String): Int? {
        val trimmed = trim(line)
        if (count(trimmed) > 60) return null
        val letters = trimmed.filter { it.isLetter() }
        if (letters.isNotEmpty() && letters == letters.uppercase() && letters.length >= 4) return 1
        if (isCentred(line)) return 1
        if (section.containsMatchIn(trimmed)) return 2
        return null
    }

    /** Swift's `trimmingCharacters(in: .whitespaces)`: spaces and tabs, never a newline. */
    private fun trim(s: String): String = s.trim { it.isWhitespace() && it != '\n' && it != '\r' }

    /** Swift counts characters, not UTF-16 units. */
    private fun count(s: String): Int = s.codePointCount(0, s.length)
}

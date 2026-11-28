package energy.ftw.kit.format

import energy.ftw.kit.format.InlineMarkdown.Run
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Android's own: the iPhone reads these marks with Foundation's Markdown.
 * The marks the license texts and the release notes use, and the text
 * that has none.
 */
class InlineMarkdownTests {
    @Test
    fun codeStrongAndEmphasisKeepTheirWords() {
        val runs = InlineMarkdown.runs("Contracts in `protocol/` are **public** and *kept*.")
        assertEquals(
            listOf(
                Run("Contracts in "), Run("protocol/", code = true), Run(" are "), Run("public", strong = true),
                Run(" and "), Run("kept", emphasis = true), Run("."),
            ),
            runs,
        )
    }

    @Test
    fun anUnderscoreInsideAWordIsALetter() {
        val text = "Set FTW_VERSION in .env, then _restart_ it."
        val runs = InlineMarkdown.runs(text)
        assertEquals("Set FTW_VERSION in .env, then restart it.", InlineMarkdown.plain(runs))
        assertEquals(listOf("restart"), runs.filter { it.emphasis }.map { it.text })
    }

    @Test
    fun aMarkWithNoEndIsText() {
        val text = "A * star, a ` tick and [a bracket"
        assertEquals(listOf(Run(text)), InlineMarkdown.runs(text))
    }

    @Test
    fun aLinkResolvesAgainstItsBase() {
        val runs = InlineMarkdown.runs("Read [the notice](NOTICE) or [Core](https://github.com/srcfl/ftw).", "https://example.org/blob/abc/")
        assertEquals(listOf("https://example.org/blob/abc/NOTICE", "https://github.com/srcfl/ftw"), runs.mapNotNull { it.link })
        assertEquals("Read the notice or Core.", InlineMarkdown.plain(runs))
    }

    @Test
    fun aBackslashKeepsTheMark() {
        assertEquals("2 * 3 = 6", InlineMarkdown.plain(InlineMarkdown.runs("2 \\* 3 = 6")))
    }
}

package energy.ftw.app.about

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import energy.ftw.app.FooterText
import energy.ftw.app.Group
import energy.ftw.app.LinkRow
import energy.ftw.app.Symbol
import energy.ftw.kit.identity.AboutWords
import energy.ftw.kit.identity.Origin

/**
 * Help, the one way to it (Fredrik, 1 Dec 2026: support is community
 * support and nothing else). First the owner's own AI assistant, which can
 * read the box; then the FTW community on Discord. In Settings and in About
 * FTW, which pairing reaches too. The twin of `HelpSection` in
 * appleApp/FTW/About/HelpSection.swift.
 *
 * The iPhone's first row opens Access on an owner's phone whose box takes
 * assistants. Access comes to Android with A7, so here it always opens
 * the start page's steps for connecting one. Discord is ftw.energy's
 * address, which redirects to the current invite.
 */
@Composable
internal fun HelpSection() {
    Group(
        header = AboutWords.text("Help"),
        footer = { FooterText(AboutWords.text("Start here for setup, device connections, settings and troubleshooting.")) },
        rows = listOf(
            { Box(Modifier.testTag("help.assistant")) { LinkRow(AboutWords.text("Ask your assistant first"), Origin.assistantURL(), symbol = Symbol.SPARKLES) } },
            { Box(Modifier.testTag("help.discord")) { LinkRow(AboutWords.text("Ask the community on Discord"), Origin.discordURL(), symbol = Symbol.BUBBLES) } },
        ),
    )
}

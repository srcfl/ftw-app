package energy.ftw.app.about

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.HomeRoute
import energy.ftw.app.Page
import energy.ftw.app.READABLE
import energy.ftw.app.Symbol
import energy.ftw.app.open
import energy.ftw.app.openable
import energy.ftw.charts.Theme
import energy.ftw.kit.format.InlineMarkdown
import energy.ftw.kit.identity.AboutWords
import energy.ftw.kit.identity.LicenseText
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.HomeModels
import energy.ftw.kit.state.NodeWords

/**
 * One license file, as the build copied it into the app from the
 * repository root, with its lines joined for a phone's width. Its text can
 * be selected and shared.
 */
@Composable
internal fun LicenseView(app: AppModel, home: HomeModels, document: LicenseText.Document, back: () -> Unit) {
    val context = LocalContext.current
    val raw = remember(document) { Bundled.asset(context, document.rawValue) }
    val blocks = remember(raw) { raw?.let { LicenseText.blocks(it, document.isMarkdown) } ?: emptyList() }
    val base = bundledSource().documentBaseURL
    Page(app, home, HomeRoute.Document(document), back, actions = {
        if (raw != null) {
            IconButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, raw).putExtra(Intent.EXTRA_TITLE, document.rawValue)
                context.startActivity(Intent.createChooser(send, document.rawValue))
            }) {
                Icon(Symbol.SHARE.vector, contentDescription = NodeWords.text("Share"), tint = Theme.ink)
            }
        }
    }) {
        SelectionContainer {
            LazyColumn(
                Modifier.fillMaxSize().background(Theme.ground),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (raw == null) {
                    item { Text(AboutWords.text("This text is missing from this build."), color = Theme.alarm, modifier = readable) }
                }
                items(blocks, key = { it.id }) { block -> Row(block, document.isMarkdown, base) }
            }
        }
    }
}

private val readable = Modifier.widthIn(max = READABLE).fillMaxWidth()

@Composable
private fun Row(block: LicenseText.Block, markdown: Boolean, base: String) {
    when (val kind = block.kind) {
        is LicenseText.Block.Kind.Heading -> Text(
            block.text,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = if (kind.level == 1) 20.sp else 17.sp, fontWeight = FontWeight.SemiBold),
            color = Theme.ink,
            modifier = readable.padding(top = 8.dp).semantics { heading() },
        )
        LicenseText.Block.Kind.Rule -> HorizontalDivider(readable, color = Theme.hairline)
        LicenseText.Block.Kind.Paragraph -> Text(
            if (markdown) annotated(LicenseText.inline(block.text, base), Theme.ink, LocalUriHandler.current) else AnnotatedString(block.text),
            style = MaterialTheme.typography.bodyLarge,
            color = Theme.ink,
            modifier = readable,
        )
    }
}

/**
 * Inline Markdown as styled text: code in the terminal's face, strong and
 * emphasis, and links underlined that open in the phone's browser. A link
 * to anything but an `https` address stays plain text, and a tap the phone
 * cannot follow does nothing.
 */
internal fun annotated(runs: List<InlineMarkdown.Run>, linkColor: Color, uri: UriHandler? = null): AnnotatedString = buildAnnotatedString {
    val links = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    for (run in runs) {
        val style = SpanStyle(
            fontFamily = if (run.code) FontFamily.Monospace else null,
            fontWeight = if (run.strong) FontWeight.SemiBold else null,
            fontStyle = if (run.emphasis) FontStyle.Italic else null,
        )
        val link = run.link?.takeIf(::openable)
        if (link != null) {
            val tap = uri?.let { u -> LinkInteractionListener { open(u, link) } }
            withLink(LinkAnnotation.Url(link, links, tap)) { withStyle(style) { append(run.text) } }
        } else {
            withStyle(style) { append(run.text) }
        }
    }
}

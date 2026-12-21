package energy.ftw.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.now.TextCap
import energy.ftw.charts.Theme

/** A step of the setup: its headline, its one part, and the actions at the foot. */
@Composable
internal fun SetupPage(title: String, middle: Boolean = false, foot: @Composable () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(Theme.ground).windowInsetsPadding(WindowInsets.safeDrawing)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                    .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = SETUP_PAGE)
                    .padding(horizontal = 20.dp).padding(top = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                    color = Theme.ink,
                    modifier = Modifier.fillMaxWidth().semantics { heading() },
                )
                if (middle) Spacer(Modifier.weight(1f))
                Column(Modifier.fillMaxWidth()) { content() }
                if (middle) {
                    Spacer(Modifier.weight(1f))
                    // The headline's height again, so the middle is the
                    // page's and not what is left under it.
                    Spacer(Modifier.height(64.dp))
                }
            }
        }
        // The actions swap at once: two sets never cross on the bar.
        Column(
            Modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = SETUP_PAGE)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TextCap(FOOT_MOST) { foot() }
        }
    }
}

/** Something that did not work, in the alarm's colour. */
@Composable
internal fun Problem(text: String, modifier: Modifier = Modifier) {
    Text(text, style = CALLOUT, color = Theme.alarm, modifier = modifier.testTag("setup.problem"))
}

/** The one prominent action of a setup step. */
@Composable
internal fun SetupProminent(words: String, tag: String, enabled: Boolean = true, action: () -> Unit) {
    GlassButton(onClick = action, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag), prominent = true, enabled = enabled) {
        // The words change in place, as Turn on the plan becomes Turning on….
        AnimatedContent(words, transitionSpec = { fadeIn(tween(LABEL_MS)) togetherWith fadeOut(tween(LABEL_MS)) }, contentAlignment = Alignment.Center, label = "action") { shown ->
            Text(shown, style = Type.body.copy(fontWeight = FontWeight.SemiBold))
        }
    }
}

@Composable
internal fun SetupQuiet(label: String, tag: String, enabled: Boolean = true, action: () -> Unit) {
    TextButton(
        onClick = action,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = Theme.ink, disabledContentColor = Theme.ink.copy(alpha = 0.45f)),
        modifier = Modifier.heightIn(min = 48.dp).testTag(tag),
    ) { Text(label, style = Type.body) }
}

/** As wide as the iPhone's page reads, its padding counted. */
private val SETUP_PAGE = 520.dp

/** iOS's callout at its default size, which [Type] has no reader for but this screen. */
internal val CALLOUT: TextStyle = Type.subheadline.copy(fontSize = 16.sp)

/** The foot's text grows to about the iPhone's accessibility 1: 1.65 times. */
private const val FOOT_MOST = 1.65f

/** A button's words change over 0.2 s. */
private const val LABEL_MS = 200

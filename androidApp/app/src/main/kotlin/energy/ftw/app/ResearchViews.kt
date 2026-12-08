package energy.ftw.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.charts.Theme
import energy.ftw.kit.identity.Origin
import energy.ftw.kit.state.ResearchShare
import energy.ftw.kit.state.ResearchWords
import kotlinx.coroutines.launch

/** The research words, as the iPhone's `ResearchWords.text`. */
private fun RW(en: String): String = ResearchWords.text(en)

/**
 * The one-time ask at the top of Now, where the owner sees it: share the
 * home's energy days with FTW research (Fredrik, 1 Dec 2026: say clearly
 * that we appreciate it, and keep it a free choice). Two answers of equal
 * weight and nothing picked before the owner picks. Either answer is the
 * box's to keep, and the card goes for good; the switch in Settings stays.
 * The twin of `ResearchCard` in appleApp/FTW/UI/ResearchViews.swift.
 *
 * Now is a fixed page, so while the card stands the flow and the plan
 * share the room under it; the card folds away on the one spring once
 * answered, and the page takes its room back.
 */
@Composable
internal fun ResearchCard(research: ResearchShare, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    AnimatedVisibility(
        visible = research.asks,
        modifier = modifier,
        enter = fadeIn(Theme.spring()) + expandVertically(Theme.spring()),
        exit = fadeOut(Theme.spring()) + shrinkVertically(Theme.spring()),
    ) {
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), contentAlignment = Alignment.TopCenter) {
            Surface(color = Theme.raised, shape = RoundedCornerShape(22.dp), modifier = Modifier.widthIn(max = READABLE).fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).testTag("research.card"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        RW("Help FTW plan better"),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Theme.ink,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        RW("Share your home's energy data with FTW research. It trains better forecasts and plans for every home. We'd really appreciate it."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Theme.ink2,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Answer(RW("Share"), enabled = !research.saving, modifier = Modifier.weight(1f).testTag("research.share")) {
                            scope.launch { research.answer(true) }
                        }
                        Answer(RW("Not now"), enabled = !research.saving, modifier = Modifier.weight(1f).testTag("research.notNow")) {
                            scope.launch { research.answer(false) }
                        }
                    }
                    research.problem?.let { FooterText(it, color = Theme.alarm) }
                    WhatGoes(Modifier.testTag("research.what"))
                }
            }
        }
    }
}

/** One of the card's two answers: the same shape, ink and weight as the other, as the iPhone's `.bordered`. */
@Composable
private fun Answer(label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, Theme.ink3),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Theme.ink, disabledContentColor = Theme.ink.copy(alpha = 0.45f)),
    ) { Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
}

/** "What goes": the privacy page's research section, in the phone's browser, as a footer's link. */
@Composable
private fun WhatGoes(modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    Text(
        RW("What goes"),
        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, textDecoration = TextDecoration.Underline),
        color = Theme.ink,
        modifier = modifier.clickable(role = Role.Button) { open(uri, Origin.researchURL()) }.padding(vertical = 4.dp),
    )
}

/**
 * Settings' switch for research sharing, with one fact under it and, while
 * sharing, the research id to copy. Off asks first: it says whether the box
 * deletes what it sent or keeps it, and how to have it deleted. The twin of
 * `ResearchRow` in appleApp/FTW/UI/ResearchViews.swift.
 */
@Composable
internal fun ResearchRow(research: ResearchShare) {
    val scope = rememberCoroutineScope()
    var stopping by rememberSaveable { mutableStateOf(false) }
    Group(
        footer = {
            research.status?.let { status ->
                FooterText(ResearchShare.fact(status), color = Theme.ink2)
                ResearchShare.idLine(status)?.let { id ->
                    SelectionContainer(Modifier.testTag("research.id")) {
                        FooterText(id, color = Theme.ink2, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontFeatureSettings = "tnum"))
                    }
                }
            }
            WhatGoes()
            research.problem?.let { FooterText(it, color = Theme.alarm) }
        },
        rows = listOf {
            SwitchRow(
                RW("Share with research"),
                checked = research.on,
                enabled = research.canToggle,
                modifier = Modifier.testTag("research.toggle"),
                symbol = Symbol.CHART_BAR,
            ) { want -> if (want) scope.launch { research.set(true) } else stopping = true }
        },
    )
    if (stopping) {
        val stop = ResearchShare.stop(research.status)
        AlertDialog(
            onDismissRequest = { stopping = false },
            // Without a message the question stands alone, as before.
            title = stop.message?.let { { Text(stop.title) } },
            text = {
                val message = stop.message
                if (message == null) Text(stop.title, style = MaterialTheme.typography.bodyLarge) else Text(message, color = Theme.ink2)
            },
            confirmButton = {
                TextButton(onClick = {
                    stopping = false
                    scope.launch { research.set(false) }
                }, modifier = Modifier.testTag("research.stop")) { Text(stop.button, color = Theme.alarm, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { stopping = false }) { Text(RW("Cancel"), color = Theme.ink) } },
            containerColor = Theme.raised,
            titleContentColor = Theme.ink,
            textContentColor = Theme.ink,
        )
    }
}

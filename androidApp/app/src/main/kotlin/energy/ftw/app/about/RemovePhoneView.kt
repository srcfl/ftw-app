package energy.ftw.app.about

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.FooterText
import energy.ftw.app.Group
import energy.ftw.app.GroupedList
import energy.ftw.app.ListRow
import energy.ftw.app.TextRow
import energy.ftw.charts.Theme
import energy.ftw.kit.identity.AboutWords
import energy.ftw.kit.identity.PhoneRemoval
import energy.ftw.kit.state.AppModel

/**
 * Removing this phone: what the app deletes here, and how the owner takes
 * the phone off the box, since no op lets a phone do that itself. [close]
 * leaves the page first, as the iPhone closes its sheet.
 */
@Composable
internal fun RemovePhoneView(app: AppModel, close: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val id = remember(app.home) { runCatching { app.vault.deviceIDOnBox }.getOrNull() }
    GroupedList {
        item {
            Group(
                rows = listOf(
                    {
                        TextRow(
                            AboutWords.text(
                                "This deletes what FTW keeps on this phone: the key to your home, the pairing, the saved readings and what the widgets show. Your box and everything on it stay as they are.",
                            ),
                        )
                    },
                    {
                        TextRow(
                            AboutWords.text("FTW has no account with Sourceful. Your box keeps a row for this phone until you remove it there."),
                            color = Theme.ink2,
                        )
                    },
                ),
            )
        }
        if (id != null) {
            item {
                Group(
                    header = AboutWords.text("On your box"),
                    footer = { FooterText(AboutWords.text("Once it is gone there, the box no longer lets this phone in. Do it before or after the step below.")) },
                    rows = listOf<(@Composable () -> Unit)?>({
                        ListRow(AboutWords.text("Your box calls this phone"), trailing = {
                            SelectionContainer {
                                Text(PhoneRemoval.nameOnBox(id), style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace), color = Theme.ink)
                            }
                        })
                    }) + PhoneRemoval.boxSteps(id).mapIndexed { i, step -> { Step(i + 1, step) } },
                )
            }
        }
        item {
            Group(
                header = AboutWords.text("On this phone"),
                // The iPhone names its Passwords app; on Android a passkey
                // lives with the phone's password manager.
                footer = {
                    FooterText(
                        AboutWords.text(
                            "If you made a passkey for FTW, it stays in your password manager, where you can delete it. Keep it if another device of yours still uses FTW.",
                        ),
                    )
                },
                rows = listOf { ListRow(AboutWords.text("Remove from this phone"), titleColor = Theme.alarm) { confirming = true } },
            )
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(AboutWords.text("Remove this phone?")) },
            text = { Text(AboutWords.text("FTW forgets your home on this phone. To come back, scan a new pairing QR from your box.")) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    close()
                    app.leave()
                }) { Text(AboutWords.text("Remove"), color = Theme.alarm, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(AboutWords.text("Cancel"), color = Theme.ink) } },
            containerColor = Theme.raised,
            titleContentColor = Theme.ink,
            textContentColor = Theme.ink2,
        )
    }
}

/** One step on the box, its number in a ring, as the iPhone's `1.circle`. */
@Composable
private fun Step(n: Int, text: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(22.dp).border(1.6.dp, Theme.ink, CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", style = Theme.figure(12.sp, FontWeight.SemiBold), color = Theme.ink)
        }
        Column(Modifier.weight(1f)) { Text(text, style = MaterialTheme.typography.bodyLarge, color = Theme.ink) }
    }
}

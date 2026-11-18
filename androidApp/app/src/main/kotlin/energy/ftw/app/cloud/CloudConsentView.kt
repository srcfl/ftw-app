package energy.ftw.app.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import energy.ftw.app.FooterText
import energy.ftw.app.Group
import energy.ftw.app.GroupedList
import energy.ftw.app.LinkRow
import energy.ftw.app.ListRow
import energy.ftw.app.READABLE
import energy.ftw.app.Symbol
import energy.ftw.app.TextRow
import energy.ftw.charts.Theme
import energy.ftw.kit.identity.CloudConsent
import energy.ftw.kit.identity.CloudWords
import energy.ftw.kit.identity.Origin
import energy.ftw.kit.state.AppModel
import kotlinx.coroutines.launch

/**
 * Current Cloud terms at first start. Statistics come with Cloud; an owner
 * grants the scope, while a viewer accepts it for this phone. The two
 * choices stay under the terms while the text fits; at the largest text
 * sizes they scroll with it.
 */
@Composable
internal fun ColumnScope.CloudConsentView(app: AppModel, consent: CloudConsent, onPausedChoice: (() -> Unit)? = null) {
    val audience = app.site?.let(CloudConsent::audience) ?: CloudConsent.Audience.UNKNOWN
    val large = LocalDensity.current.fontScale >= LARGE
    Column(Modifier.weight(1f)) {
        GroupedList {
            item {
                Group(
                    rows = listOf {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Symbol.CLOUD_FILL.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(40.dp))
                            Text(CloudWords.text("The FTW app uses FTW Cloud"), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = Theme.ink)
                            Text(
                                CloudWords.text(
                                    "FTW Cloud is part of the service. It keeps a copy of your home, signed by your box, so the app opens at once and stays up to date.",
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                color = Theme.ink,
                            )
                            Text(
                                CloudWords.text("Your box still decides. Commands stay encrypted between this phone and your box."),
                                style = MaterialTheme.typography.bodyLarge,
                                color = Theme.ink2,
                            )
                        }
                    },
                )
            }
            item {
                Group(
                    rows = listOf(
                        { TextRow(CloudWords.text(CloudConsent.INCLUDED)) },
                        { TextRow(CloudWords.text(CloudConsent.STATISTICS_DETAILS)) },
                        { TextRow(CloudWords.text(CloudConsent.STATISTICS_PRIVACY)) },
                        if (consent.statisticsReady) null else { { TextRow(CloudWords.text(CloudConsent.STATISTICS_WAITING)) } },
                        (consent.help ?: app.cloudChoiceHelp)?.let { help -> { TextRow(help, color = Theme.alarm) } },
                    ),
                )
            }
            when (audience) {
                CloudConsent.Audience.VIEWER -> item {
                    Group(rows = listOf { ListRow(CloudWords.text("Ask the owner of this home to turn on FTW Cloud."), symbol = Symbol.PERSON) })
                }
                CloudConsent.Audience.OWNER_LATER -> item {
                    Group(rows = listOf { ListRow(CloudWords.text("Update your box before accepting the new Cloud terms."), symbol = Symbol.DOWN) })
                }
                else -> Unit
            }
            item {
                Group(
                    footer = { FooterText(CloudWords.text("You can turn FTW Cloud off in About.")) },
                    rows = listOf { LinkRow(CloudWords.text("Privacy policy"), Origin.privacyURL(), symbol = Symbol.PRIVACY) },
                )
            }
            if (large) item { Actions(app, consent, audience, onPausedChoice) }
        }
    }
    if (!large) Actions(app, consent, audience, onPausedChoice)
    LaunchedEffect(audience) {
        val site = app.site
        if (!app.cloudPaused && site != null && audience == CloudConsent.Audience.OWNER) consent.refreshStatisticsPolicy(site)
    }
}

/** Accept, or use the box locally, one prominent and one quiet. */
@Composable
private fun Actions(app: AppModel, consent: CloudConsent, audience: CloudConsent.Audience, onPausedChoice: (() -> Unit)?) {
    val scope = rememberCoroutineScope()
    val blocked = !app.cloudPaused &&
        (
            audience == CloudConsent.Audience.UNKNOWN || audience == CloudConsent.Audience.OWNER_LATER ||
                (audience == CloudConsent.Audience.OWNER && !consent.policyAvailable)
            )
    Column(
        Modifier.fillMaxWidth().background(Theme.ground).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Button(
            onClick = {
                val id = app.site?.siteId
                if (app.cloudPaused && id != null) {
                    consent.prepareReconnect(id)
                    onPausedChoice?.invoke()
                    app.resumeCloud()
                } else {
                    scope.launch { consent.accept(app.site) }
                }
            },
            enabled = !consent.working && !blocked,
            shape = MaterialTheme.shapes.small,
            colors = ButtonDefaults.buttonColors(containerColor = Theme.ink, contentColor = Theme.ground),
            modifier = Modifier.widthIn(max = READABLE).fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(CloudWords.text("Accept Cloud terms"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
        TextButton(onClick = {
            app.site?.siteId?.let(consent::cancelReconnect)
            app.pauseCloud()
            onPausedChoice?.invoke()
        }) { Text(CloudWords.text("Use the box locally"), style = MaterialTheme.typography.bodyLarge, color = Theme.ink) }
    }
}

/** At about the iPhone's accessibility sizes the choices scroll with the terms. */
private const val LARGE = 1.8f

package energy.ftw.app.cloud

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import energy.ftw.app.FooterText
import energy.ftw.app.Group
import energy.ftw.app.GroupedList
import energy.ftw.app.LinkRow
import energy.ftw.app.ListRow
import energy.ftw.app.SwitchRow
import energy.ftw.app.Symbol
import energy.ftw.app.TextRow
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.identity.CloudConsent
import energy.ftw.kit.identity.CloudWords
import energy.ftw.kit.identity.Origin
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.SiteModel
import energy.ftw.wire.protocol.Contract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * FTW Cloud in Settings and About: current terms and one choice for the
 * whole service. An owner changes it at the box over Noise; a viewer sees
 * it.
 */
@Composable
internal fun CloudSettingsView(app: AppModel) {
    val consent = rememberConsent()
    var stopping by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val site = app.site
    val audience = site?.let(CloudConsent::audience)
    GroupedList {
        if (app.isDemo) item { Group(rows = listOf { TextRow(CloudWords.text("Demo: no reports leave this phone.")) }) }
        if (site != null) {
            when (audience) {
                CloudConsent.Audience.OWNER -> owner(app, site, consent, scope) { stopping = true }
                CloudConsent.Audience.OWNER_LATER -> item { Group(rows = listOf { TextRow(CloudWords.text("Your box can't use FTW Cloud yet.")) }) }
                else -> item {
                    Group(
                        footer = { FooterText(CloudWords.text("Only the owner of this home can change this.")) },
                        rows = listOf { TextRow(CloudWords.text(if (site.cloudOn) "FTW Cloud is on for this home." else "FTW Cloud is off for this home.")) },
                    )
                }
            }
        }
        item { Group(rows = listOf { LinkRow(CloudWords.text("Privacy policy"), Origin.privacyURL(), symbol = Symbol.PRIVACY) }) }
    }
    if (stopping) {
        AlertDialog(
            onDismissRequest = { stopping = false },
            title = { Text(CloudWords.text("Turn FTW Cloud off?")) },
            text = {
                Text(
                    CloudWords.text(
                        "Turning FTW Cloud off stops remote access for phones and assistants. The box keeps working locally. You may need to pair phones again later. Check the local box for the deletion receipt.",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    stopping = false
                    // The box's answer and the pause run on in the site's
                    // scope if this screen goes meanwhile.
                    if (site != null) scope.launch { consent.turnOff(site, app::pauseCloud) }
                }) { Text(CloudWords.text("Turn off"), color = Theme.alarm, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { stopping = false }) { Text(CloudWords.text("Cancel"), color = Theme.ink) } },
            containerColor = Theme.raised,
            titleContentColor = Theme.ink,
            textContentColor = Theme.ink2,
        )
    }
    LaunchedEffect(audience) {
        if (site != null && audience == CloudConsent.Audience.OWNER) consent.refresh(site)
    }
}

/** The owner's switch, what the copy does now, and the terms that come with it. */
private fun androidx.compose.foundation.lazy.LazyListScope.owner(app: AppModel, site: SiteModel, consent: CloudConsent, scope: CoroutineScope, stop: () -> Unit) {
    item {
        val box = consent.box
        val on = box?.on ?: site.cloudOn
        val erasedAt = box?.erasedAtMs
        Group(
            footer = {
                FooterText(CloudWords.text("Turning it off ends remote access and requests deletion. Check the local box for the receipt."))
                (consent.help ?: app.cloudChoiceHelp)?.let { FooterText(it, color = Theme.alarm) }
            },
            rows = listOf(
                {
                    SwitchRow(CloudWords.text("FTW Cloud"), checked = on, enabled = !consent.working && box?.erasing != true) { want ->
                        if (want) scope.launch { consent.turnOn(site) } else stop()
                    }
                },
                if (on) {
                    {
                        // The transport's own name, not translated: the
                        // WebSocket, or QUIC where the iPhone races it.
                        val state = CloudWords.text(if (site.cloudStatus?.isOpen == true || box?.connected == true) "Connected" else "Not connected")
                        val transport = site.cloudTransport?.let { " · ${transportName(it)}" } ?: ""
                        ListRow(state + transport, symbol = Symbol.WAVES, titleColor = Theme.ink2)
                    }
                } else {
                    null
                },
                when {
                    box?.erasing == true -> { { ListRow(CloudWords.text("Erasing the copy"), symbol = Symbol.HOURGLASS) } }
                    !on && erasedAt != null -> {
                        {
                            val day = AppWords.day(erasedAt, site.nowMs, ZoneId.systemDefault())
                            ListRow(CloudWords.format("Copy erased %@", day), symbol = Symbol.SEAL, titleColor = Theme.ink2)
                        }
                    }
                    else -> null
                },
            ),
        )
    }
    item {
        val box = consent.box
        if (!(box?.on ?: site.cloudOn)) return@item
        Group(
            rows = listOf(
                { ListRow(CloudWords.text("Statistics are included with FTW Cloud"), symbol = Symbol.CHART_BAR) },
                if (box?.termsAccepted != true) {
                    {
                        ListRow(CloudWords.text("Accept Cloud terms"), enabled = !consent.working && consent.policyAvailable) {
                            scope.launch { consent.accept(site) }
                        }
                    }
                } else {
                    null
                },
                { TextRow(CloudWords.text(CloudConsent.INCLUDED)) },
                { TextRow(CloudWords.text(CloudConsent.STATISTICS_DETAILS)) },
                { TextRow(CloudWords.text(CloudConsent.STATISTICS_PRIVACY)) },
                if (consent.statisticsReady) null else { { TextRow(CloudWords.text(CloudConsent.STATISTICS_WAITING)) } },
            ),
        )
    }
}

/** The registry's transport names, as people write them. */
internal fun transportName(transport: String): String = if (transport == Contract.TRANSPORT_QUIC) "QUIC" else "WebSocket"

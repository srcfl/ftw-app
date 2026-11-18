package energy.ftw.app.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import energy.ftw.app.Symbol
import energy.ftw.app.platform.PreferencesDefaults
import energy.ftw.charts.Theme
import energy.ftw.kit.identity.CloudConsent
import energy.ftw.kit.identity.CloudWords
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.HomeName
import energy.ftw.kit.state.homes

/** A consent of its own for the screen that asks, kept in the app's preferences. */
@Composable
internal fun rememberConsent(): CloudConsent {
    val context = LocalContext.current
    return remember { CloudConsent(PreferencesDefaults.of(context)) }
}

/**
 * The current Cloud terms, accepted for each real home before its owner
 * grants the new scope; opening a screen never creates a grant. A phone
 * that stopped using FTW Cloud shows that instead of the home. The terms
 * stand over whatever is under them, as the iPhone's sheet does, so the
 * tabs and their stacks stay as they were; the back gesture leaves them
 * only when they were opened to read again.
 */
@Composable
internal fun CloudGate(app: AppModel, content: @Composable () -> Unit) {
    val consent = rememberConsent()
    var reviewingPaused by rememberSaveable { mutableStateOf(false) }
    val site = app.site
    val shows = GateShows.of(
        paused = app.cloudPaused,
        needsPairing = app.needsPairing,
        reviewing = reviewingPaused,
        asks = { consent.shouldAsk(site) },
    )
    if (shows.paused) Paused(app) { reviewingPaused = true } else content()
    if (shows.terms) {
        Dialog(
            onDismissRequest = { if (app.cloudPaused) reviewingPaused = false },
            properties = DialogProperties(
                dismissOnBackPress = app.cloudPaused,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            Column(Modifier.fillMaxSize().background(Theme.ground).windowInsetsPadding(WindowInsets.safeDrawing)) {
                CloudConsentView(app, consent) { reviewingPaused = false }
            }
        }
    }
    LaunchedEffect(site?.siteId, site?.heardFromBox, app.cloudPaused) {
        if (app.cloudPaused || site == null) return@LaunchedEffect
        consent.finishPendingAcceptance(site)
    }
}

/**
 * What the gate draws: the paused page in place of the home, as the
 * iPhone's gate does, and the terms over either.
 */
internal data class GateShows(val paused: Boolean, val terms: Boolean) {
    companion object {
        fun of(paused: Boolean, needsPairing: Boolean, reviewing: Boolean, asks: () -> Boolean): GateShows = GateShows(
            paused = paused && !needsPairing,
            terms = reviewing || (!paused && !needsPairing && asks()),
        )
    }
}

/**
 * This phone stopped using FTW Cloud: the terms to read again, and the
 * homes to open. "Pair a home" joins the menu with pairing's screen (A3).
 */
@Composable
private fun Paused(app: AppModel, review: () -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(Theme.ground).windowInsetsPadding(WindowInsets.safeDrawing).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Symbol.CLOUD_SLASH.vector, contentDescription = null, tint = Theme.ink2, modifier = Modifier.size(48.dp))
        Text(CloudWords.text("FTW Cloud"), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = Theme.ink)
        Text(
            CloudWords.text("This phone has stopped using FTW Cloud. Your box keeps working locally."),
            style = MaterialTheme.typography.bodyMedium,
            color = Theme.ink2,
            textAlign = TextAlign.Center,
        )
        app.cloudChoiceHelp?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Theme.alarm, textAlign = TextAlign.Center) }
        TextButton(onClick = review) { Text(CloudWords.text("Review Cloud terms"), color = Theme.ink) }
        Box {
            TextButton(onClick = { choosing = true }) { Text(CloudWords.text("Homes"), color = Theme.ink) }
            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }, containerColor = Theme.raised) {
                for (home in remember(app.home) { runCatching { app.homes }.getOrDefault(emptyList()) }) {
                    DropdownMenuItem(text = { Text(HomeName.title(home.label), color = Theme.ink) }, onClick = {
                        choosing = false
                        app.open(home.siteId)
                    })
                }
            }
        }
    }
}

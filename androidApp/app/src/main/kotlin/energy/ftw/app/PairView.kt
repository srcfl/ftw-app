package energy.ftw.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import energy.ftw.app.platform.NearbyTrace
import energy.ftw.app.platform.PreferencesDefaults
import energy.ftw.charts.Theme
import energy.ftw.kit.identity.Origin
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.PairModel
import energy.ftw.kit.state.PairModel.Stage
import kotlinx.coroutines.CoroutineScope

/**
 * Pairing with a box that is already set up, and a phone that has a home:
 * the camera and the other ways ([PairScan], [PairCode]), a link from
 * outside, which asks "Connect this box?" before anything trusts it, and a
 * phone its box no longer lets in. [NearbyPairView] is the start, and finds
 * a new box.
 *
 * The twin of appleApp/FTW/UI/PairView.swift. Android's own: the camera is
 * asked for when someone chooses to scan; the code has a Paste button of
 * its own; and the system's back gesture leaves a step as Back and Not now
 * do.
 *
 * Not ported yet: the iPhone's About link at the foot (About opens from
 * Settings once a home is paired).
 */
@Composable
internal fun PairView(app: AppModel) {
    val context = LocalContext.current
    // A rotation keeps the step and what was typed, never the house
    // password; work under way ends with the old screen (PairModel.restore).
    val model = rememberSaveable(
        saver = Saver(save = { it.saved() }, restore = { saved -> PairModel(app, PreferencesDefaults.of(context)).apply { restore(saved) } }),
    ) { PairModel(app, PreferencesDefaults.of(context)) }
    PairView(app, model, rememberCoroutineScope())
}

/** [model] and its work live as long as [scope]: the start's are the process's own, so a rotation ends nothing. */
@Composable
internal fun PairView(app: AppModel, model: PairModel, scope: CoroutineScope) {
    val focus = LocalFocusManager.current
    // Each pairing runs as the model's one piece of work, which Cancel stops.
    val read: (String) -> Unit = { raw -> model.start(scope) { pair(raw) } }
    val connect = {
        if (!model.codeBusy && model.code.isNotBlank()) {
            focus.clearFocus()
            model.start(scope) { connectCode() }
        }
    }
    val back = {
        focus.clearFocus()
        model.goBack()
    }
    val byCode = model.stage == Stage.SCANNING || model.stage == Stage.ENTERING_CODE
    BackHandler(enabled = byCode, back)
    BackHandler(enabled = model.stage == Stage.PAIRING) { model.cancel() }
    BackHandler(enabled = model.stage == Stage.INTRO && model.offeredFingerprint != null) { model.declineOffer() }
    BackHandler(enabled = model.stage == Stage.INTRO && model.offeredFingerprint == null && app.recovering) { model.dismiss() }

    Box(Modifier.fillMaxSize().background(Theme.ground).windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        if (byCode) BackCircle(Modifier.align(Alignment.TopStart), back)
        Column(Modifier.fillMaxSize()) {
            // The room over the foot, which is as tall as its words need.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val wide = maxWidth - 40.dp
                val tall = maxHeight
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
                        .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = PAGE),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    when {
                        model.stage == Stage.SCANNING -> {
                            Spacer(Modifier.height(UNDER_BACK))
                            PairScan(model, wide, tall - UNDER_BACK, read)
                        }
                        model.stage == Stage.ENTERING_CODE -> {
                            Spacer(Modifier.height(UNDER_BACK))
                            PairCode(model, connect)
                        }
                        model.offeredFingerprint != null || model.stage == Stage.PAIRING -> {
                            Spacer(Modifier.height(maxOf(0.dp, minOf(tall * 0.16f, tall - 430.dp))))
                            Linked(model)
                        }
                        // The start is NearbyPairView's: on its way back
                        // there this page fades out empty.
                        !model.noBoxYet -> Known(app, model)
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
                    .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = PAGE),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { Foot(app, model, read, connect) { step -> model.start(scope, step) } }
        }
    }
}

/**
 * A link that arrived from outside, before anything trusts it, and the
 * passkey it leads to: the mark draws itself as for a box found. It names
 * no box: six characters of a key are on no label and no page of the box,
 * so there is nothing to check them against.
 */
@Composable
private fun Linked(model: PairModel) {
    val known = model.known
    val securing = model.stage == Stage.PAIRING
    NearbyStage(
        box = null, looking = false, reaching = false, connecting = securing, trouble = null,
        title = when {
            securing -> L("Secure your box")
            model.offersKnownBox -> L("Connect this box again?")
            known != null -> L("Connect to a different box?")
            else -> L("Connect this box?")
        },
        note = when {
            securing -> L("A passkey lets only this phone in.")
            known == null -> L("Only continue if you asked for this link: from your assistant, or under Settings → FTW app on this box's page.")
            model.offersKnownBox -> L("This link is for the box this phone already has. Connect it again if the phone no longer gets in.")
            else -> NodeWords.format("This link points at a different box. Connecting it replaces %@ as the home this app shows and controls. Your key for %@ stays on this phone.", known.label, known.label)
        },
        compact = false,
        linked = true,
    )
    model.message?.let { PairTrouble(it, Modifier.padding(top = 16.dp)) }
    if (model.appBehind) Box(Modifier.padding(top = 16.dp)) { UpdateApp() }
}

/** A phone that holds a home: what it cannot do, or that nothing needs setting up again. */
@Composable
private fun Known(app: AppModel, model: PairModel) {
    val problem = if (app.recovering) app.connectHelp else null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            if (problem != null) L("Get this phone back in") else if (model.canOpen) L("Welcome back") else L("Connect FTW"),
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
            color = Theme.ink,
            modifier = Modifier.padding(top = 24.dp, bottom = 4.dp).testTag("pair.title"),
        )
        if (problem != null) {
            Text(problem, style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
        } else if (model.canOpen) {
            Text(L("Your key is still on this phone. Nothing to set up again."), style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
        }
        model.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Theme.alarm, modifier = Modifier.testTag("pair.problem")) }
        if (model.appBehind) UpdateApp()
    }
}

/** The box is newer than this app: the way on is Google Play, as the iPhone's is the App Store. */
@Composable
internal fun UpdateApp() {
    val uri = LocalUriHandler.current
    Button(
        onClick = { open(uri, Origin.PLAY_STORE_URL) },
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(containerColor = Theme.raised, contentColor = Theme.ink),
        modifier = Modifier.heightIn(min = 48.dp).testTag("pair.playStore"),
    ) { Text(L("Update on Google Play"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
}

/**
 * The pinned foot: the one prominent action for this step, and its quiet
 * way out. [run] runs a model's suspending step as its one piece of work.
 */
@Composable
private fun Foot(app: AppModel, model: PairModel, read: (String) -> Unit, connect: () -> Unit, run: (suspend PairModel.() -> Unit) -> Unit) {
    val known = model.known
    val scan = {
        NearbyTrace.say { "pair: Scan the QR code tapped" }
        model.scan()
    }
    when {
        model.stage == Stage.SCANNING -> PairScanWays(model, read)
        model.stage == Stage.ENTERING_CODE ->
            PairProminent(if (model.codeBusy) L("Connecting to your box…") else L("Connect"), "pair.connectCode", enabled = !model.codeBusy && model.code.isNotBlank(), connect)
        model.stage == Stage.PAIRING -> PairSoft(L("Cancel"), "pair.cancel", model::cancel)
        model.offeredFingerprint != null -> {
            PairProminent(L("Connect this box"), "pair.primary") { run { acceptOffer() } }
            PairQuiet(L("Not now"), "pair.notNow", model::declineOffer)
            PairTerms()
        }
        model.canOpen && known != null -> {
            PairProminent(NodeWords.format("Open %@", known.label), "pair.primary", action = model::openKnown)
            PairQuiet(L("Scan a new QR code"), "pair.scan", scan)
            // A new QR pairs again, and so accepts the terms again.
            PairTerms()
        }
        !model.noBoxYet -> {
            // A phone its box no longer lets in: a new QR is the way back.
            PairProminent(L("Scan a new QR code"), "pair.scan", action = scan)
            if (app.recovering) PairQuiet(L("Not now"), "pair.notNow", model::dismiss)
            PairTerms()
        }
    }
}

/** Back stands above the camera and the code, so their words start under it. */
private val UNDER_BACK = 44.dp

/** As wide as the iPhone's pairing page reads. */
private val PAGE = 520.dp

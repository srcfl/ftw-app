package energy.ftw.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import energy.ftw.app.now.rememberReduceMotion
import energy.ftw.app.platform.BluetoothRadio
import energy.ftw.app.platform.NearbyTrace
import energy.ftw.charts.Theme
import energy.ftw.kit.identity.CloudConsent
import energy.ftw.kit.identity.Origin
import energy.ftw.kit.nearby.clipped
import energy.ftw.shared.nearby.NearbyNetwork
import energy.ftw.kit.identity.CloudWords
import energy.ftw.kit.state.PairModel
import energy.ftw.kit.state.PairModel.Chapter
import energy.ftw.kit.state.PairModel.CameOnline
import kotlinx.coroutines.CoroutineScope

/**
 * A new box's first setup, the first thing a phone with no home sees. It
 * opens as a start screen: the mark, alive, and one button under it,
 * Discover FTW box, in the middle of the screen; nothing looks before the
 * owner taps it. Then the phone finds a new box beside it over Bluetooth,
 * and the box found connects without another tap. A box that is already set
 * up comes in by its QR: one row further down leads to the camera
 * ([PairView]). A look that ends with no
 * box comes back to the start screen. A box with no network gets one first:
 * one the owner types, or a cable.
 *
 * The one prominent action is pinned at the foot, so it is in reach
 * whatever the text size.
 *
 * The twin of the search in appleApp/FTW/UI/PairView.swift. Android's own:
 * the app looks for the box itself, where the iPhone has iOS's card; the
 * owner allows it to find nearby devices at the first Discover; Android
 * shares no Wi-Fi, so the network is typed; and the system's back gesture
 * leaves a step. [model] and its work live as long as the process ([scope]),
 * so turning the phone ends nothing.
 */
@Composable
internal fun NearbyPairView(model: PairModel, scope: CoroutineScope) {
    val still = rememberReduceMotion()
    val focus = LocalFocusManager.current
    val chapter = model.chapter
    val run: (suspend PairModel.() -> Unit) -> Unit = { step -> model.start(scope, step) }

    // The owner allows FTW to find devices near the phone at the first
    // Discover, never before. Refused, the look says what to allow.
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        NearbyTrace.say { "pair: nearby devices ${if (it.values.all { granted -> granted }) "allowed" else "refused"}" }
        model.lookNearby()
    }
    val discover = {
        NearbyTrace.say { "pair: Discover tapped" }
        allow.launch(BluetoothRadio.PERMISSIONS)
    }

    val scan = {
        NearbyTrace.say { "pair: Scan the QR code tapped" }
        model.scan()
    }

    // A look that saw no box is the start again.
    LaunchedEffect(model.nearby.phase) {
        if (model.nearby.phase == energy.ftw.kit.nearby.NearbyFinder.Phase.Nothing) model.lookEnded()
    }
    // The box found goes on by itself: Discover was the owner's yes.
    val found = model.nearby.box?.id
    LaunchedEffect(found) {
        if (found != null) run { connectFoundBox() }
    }

    val typing = chapter == Chapter.Network
    // The system's back gesture leaves a step as Back and Cancel do.
    BackHandler(enabled = chapter is Chapter.Joining) { model.stopWaiting() }
    BackHandler(enabled = model.back != null) {
        focus.clearFocus()
        model.goBack()
    }
    BackHandler(enabled = chapter == Chapter.Securing && model.reachingCloud) { model.stopSecuring() }

    val join: (Boolean) -> Unit = { hidden ->
        if (model.canJoinTyped) {
            focus.clearFocus()
            run { joinTypedNetwork(hidden) }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Theme.ground).windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        val room = maxHeight
        // The room above the search: at the start the mark and its button
        // stand in the middle of the screen; a box found stands a sixth of
        // the page down; a typed network needs the room.
        val headroom by animateDpAsState(
            when {
                typing -> 8.dp
                chapter == Chapter.Start -> centred(room)
                else -> maxOf(24.dp, minOf(room * 0.16f, room - 500.dp))
            },
            if (still) tween(0) else Theme.spring(),
            label = "headroom",
        )
        // Back stands at the top's leading edge while the owner chooses
        // and nothing is under way, as on iPhone; the system's back
        // gesture does the same.
        AnimatedVisibility(
            model.back != null, enter = fadeIn(tween(if (still) 0 else 200)), exit = fadeOut(tween(if (still) 0 else 120)),
            modifier = Modifier.align(Alignment.TopStart).zIndex(1f),
        ) {
            BackCircle {
                focus.clearFocus()
                model.goBack()
            }
        }
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
                    .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = PAGE),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (typing) 10.dp else 16.dp),
            ) {
                Spacer(Modifier.height(headroom))
                NearbyStage(
                    box = model.nearby.box,
                    looking = model.nearby.phase == energy.ftw.kit.nearby.NearbyFinder.Phase.Looking,
                    reaching = model.nearby.reaching,
                    connecting = chapter == Chapter.Pairing || chapter == Chapter.Asking || chapter is Chapter.Joining || chapter == Chapter.Securing,
                    trouble = model.nearby.trouble,
                    title = headline(chapter),
                    note = note(chapter, model.message, model.reachingCloud),
                    compact = typing,
                    start = if (model.nearby.canLook) {
                        StageStart(L("Discover FTW box"), "pair.discover", discover)
                    } else {
                        // A phone without Bluetooth has the QR alone.
                        StageStart(L("Scan the QR code"), "pair.scan", scan)
                    },
                )
                // What went wrong sits under the box's words, above the choices.
                model.message?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = Theme.alarm, textAlign = TextAlign.Center, modifier = Modifier.testTag("pair.problem"))
                }
                // A box newer than this app sends its owner to Google Play.
                if (model.appBehind) UpdateApp()
                // The box is online and FTW Cloud is not in reach from there:
                // another network may be.
                if (chapter == Chapter.Waiting && model.cloudUnreachable) {
                    TextButton(onClick = { model.chooseAnotherNetwork() }, modifier = Modifier.heightIn(min = 44.dp).testTag("pair.otherNetwork")) {
                        Text(L("Choose another network"), style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
                    }
                }
                AnimatedVisibility(typing, enter = fadeIn(tween(if (still) 0 else 250)), exit = fadeOut(tween(if (still) 0 else 120))) {
                    Network(model, join) { run { useCable() } }
                }
            }
            // The pinned foot: the one action for this moment. It keeps the
            // room of its tallest state, so the page above never moves when
            // a box comes on show.
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp).wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = PAGE).heightIn(min = if (chapter == Chapter.Start) 0.dp else 52.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    // Waiting for the box to reach FTW Cloud can be stopped.
                    // Once the passkey is made the box has its owner, and
                    // nothing stops.
                    chapter == Chapter.Securing && model.reachingCloud -> PairSoft(L("Cancel"), "pair.stopSecuring") { model.stopSecuring() }
                    chapter is Chapter.Joining -> PairSoft(L("Cancel"), "pair.stopWaiting") { model.stopWaiting() }
                    chapter == Chapter.Network -> PairProminent(L("Join this network"), "pair.joinWifi", enabled = model.canJoinTyped) { join(false) }
                    // The box went on by itself and stopped: Connect tries again.
                    chapter == Chapter.Waiting -> PairProminent(L("Connect this box"), "pair.primary") { run { connectNearby() } }
                    chapter == Chapter.Start -> StartFoot(model, scan)
                }
            }
        }
    }
}

/**
 * Under Discover: the way in for a box that is already set up, a row as wide
 * as the page so nobody who has one misses it. Then the way in without a
 * box, a home that runs in the app, for the curious and for the stores'
 * reviewers.
 */
@Composable
private fun StartFoot(model: PairModel, scan: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (model.nearby.canLook) {
            PairWays { PairWay(Symbol.QR.vector, L("Already have a box?"), L("Scan the QR code"), "pair.scan", scan) }
        }
        if (model.canDemo) {
            TextButton(onClick = model::tryDemo, modifier = Modifier.heightIn(min = 48.dp).testTag("pair.demo")) {
                Text(L("Try the live demo"), style = MaterialTheme.typography.bodyMedium, color = Theme.ink2)
            }
        }
    }
}

/**
 * The room above the start: the mark and its button stand in the middle of
 * the room over the foot. What the eye sees is the ring (127 dp across, 58
 * below the mark's top), the button under it and the terms under that, 272
 * in all; the foot is the row, the demo and the space round them, 150.
 */
private fun centred(room: Dp): Dp = maxOf(0.dp, (room - 150.dp - 272.dp) / 2 - 58.dp)

/** The headline over the box's name: each chapter has its own. */
private fun headline(chapter: Chapter): String = when (chapter) {
    Chapter.Pairing -> L("Pair with your box")
    Chapter.Network, Chapter.Asking -> L("Connect your box to Wi-Fi")
    is Chapter.Joining -> if (chapter.cable) L("Plug in a network cable") else L("Joining Wi-Fi…")
    is Chapter.Online -> if (chapter.how == CameOnline.CABLE) L("Connected by cable") else L("Connected to Wi-Fi")
    Chapter.Securing -> L("Secure your box")
    Chapter.Connected -> L("Your box is connected")
    // A link asks on a screen of its own (PairView).
    Chapter.Offer -> L("Connect this box?")
    Chapter.Start, Chapter.Looking, Chapter.Found, Chapter.Waiting -> L("FTW box found")
}

/** The line under the box's name: what happens now. */
private fun note(chapter: Chapter, message: String?, reachingCloud: Boolean): String? = when (chapter) {
    Chapter.Found -> L("Right beside you and ready to connect.")
    // Android's own question stands over this screen.
    Chapter.Pairing -> L("Allow pairing when your phone asks.")
    Chapter.Network, Chapter.Asking -> L("Type the network's name and its password.")
    is Chapter.Joining -> if (chapter.cable) L("The box connects by itself.") else L("This takes a few seconds.")
    // A box that cannot reach FTW Cloud yet is waited for, and said so.
    Chapter.Securing -> if (reachingCloud) L("Waiting for your box to reach FTW Cloud…") else L("A passkey lets only this phone in.")
    // A box that stopped says why in the sentence under it.
    Chapter.Waiting -> if (message == null) L("Ready to connect.") else null
    Chapter.Start, Chapter.Looking, Chapter.Offer, is Chapter.Online, Chapter.Connected -> null
}

/** The form for a typed network, and the other way: a cable. */
@Composable
private fun Network(model: PairModel, join: (Boolean) -> Unit, cable: () -> Unit) {
    // The Wi-Fi password shows as typed, so a slip is seen before the box
    // tries it; the eye hides it.
    var hidePassword by remember { mutableStateOf(false) }
    val name = remember { FocusRequester() }
    val password = remember { FocusRequester() }
    // The cursor goes to the field the last try's fault is in: at once
    // when the form stayed, and as it comes back after the box tried the
    // network.
    LaunchedEffect(model.faultyField) {
        when (model.faultyField) {
            PairModel.NetworkField.NAME -> runCatching { name.requestFocus() }
            PairModel.NetworkField.PASSWORD -> runCatching { password.requestFocus() }
            null -> if (model.wifiName.isEmpty()) runCatching { name.requestFocus() }
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Theme.radius)).background(Theme.raised)
                .border(1.dp, Theme.hairline, RoundedCornerShape(Theme.radius)),
        ) {
            Typed(
                // A name longer than Wi-Fi has room for stops here.
                value = model.wifiName, change = { model.wifiName = NearbyNetwork.clipped(it) }, hint = L("Network name"), tag = "pair.wifiName",
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
                actions = KeyboardActions(onNext = { runCatching { password.requestFocus() } }),
                modifier = Modifier.focusRequester(name),
            )
            HorizontalDivider(color = Theme.hairline)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Typed(
                    value = model.wifiPassword, change = { model.wifiPassword = it }, hint = L("Wi-Fi password"), tag = "pair.wifiPassword",
                    // A password keyboard never corrects or suggests, and
                    // shows what is typed while the eye is open.
                    keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    actions = KeyboardActions(onGo = { join(false) }),
                    hidden = hidePassword,
                    modifier = Modifier.weight(1f).focusRequester(password),
                )
                TextButton(onClick = { hidePassword = !hidePassword }, modifier = Modifier.testTag("pair.wifiEye")) {
                    Text(if (hidePassword) L("Show") else L("Hide"), style = MaterialTheme.typography.bodyMedium, color = Theme.ink2)
                }
            }
        }
        if (model.offersHidden) {
            TextButton(onClick = { join(true) }, modifier = Modifier.heightIn(min = 44.dp).testTag("pair.hidden")) {
                Text(L("Try as a hidden network"), style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
            }
        }
        TextButton(onClick = cable, modifier = Modifier.heightIn(min = 44.dp).testTag("pair.cable")) {
            Text(L("Use a cable"), style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
        }
    }
}

/** One line of the network form: plain, with its hint while empty. */
@Composable
private fun Typed(
    value: String,
    change: (String) -> Unit,
    hint: String,
    tag: String,
    keyboard: KeyboardOptions,
    actions: KeyboardActions,
    modifier: Modifier = Modifier,
    hidden: Boolean = false,
) {
    BasicTextField(
        value = value,
        onValueChange = change,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Theme.ink),
        cursorBrush = SolidColor(Theme.ink),
        keyboardOptions = keyboard,
        keyboardActions = actions,
        visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = modifier.fillMaxWidth().padding(14.dp).testTag(tag),
        decorationBox = { field ->
            Box {
                if (value.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = Theme.ink3)
                field()
            }
        },
    )
}

/** Back, where the iPhone has it: a circle at the top's leading edge. */
@Composable
internal fun BackCircle(modifier: Modifier = Modifier, action: () -> Unit) {
    Box(
        modifier.padding(start = 12.dp, top = 6.dp).zIndex(1f).size(40.dp).clip(CircleShape).background(Theme.raised).border(1.dp, Theme.hairline, CircleShape)
            .clickable(onClickLabel = L("Back"), role = Role.Button, onClick = action)
            .semantics { contentDescription = L("Back") }
            .testTag("pair.back"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(16.dp).rotate(180f))
    }
}

/** Pairing accepts the FTW Cloud terms; a tap opens them. */
@Composable
internal fun PairTerms() {
    val uri = LocalUriHandler.current
    Text(
        CloudWords.text(CloudConsent.PAIRING_NOTE),
        style = MaterialTheme.typography.bodySmall,
        color = Theme.ink2,
        textAlign = TextAlign.Center,
        modifier = Modifier.clickable { open(uri, Origin.termsURL()) }.padding(vertical = 6.dp).testTag("pair.terms"),
    )
}

/** The one action for this moment, as wide as the page. */
@Composable
internal fun PairProminent(label: String, tag: String, enabled: Boolean = true, action: () -> Unit) {
    Button(
        onClick = action,
        enabled = enabled,
        shape = MaterialTheme.shapes.extraLarge,
        colors = ButtonDefaults.buttonColors(containerColor = Theme.ink, contentColor = Theme.ground),
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag(tag),
    ) { Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
}

/** A quiet action in the foot's place: Cancel. */
@Composable
internal fun PairSoft(label: String, tag: String, action: () -> Unit) {
    OutlinedButton(
        onClick = action,
        shape = MaterialTheme.shapes.extraLarge,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Theme.ink),
        modifier = Modifier.heightIn(min = 46.dp).testTag(tag),
    ) { Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 10.dp)) }
}

/** The second choice, in words alone. */
@Composable
internal fun PairQuiet(label: String, tag: String, action: () -> Unit) {
    TextButton(onClick = action, modifier = Modifier.heightIn(min = 48.dp).testTag(tag)) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
    }
}

private val PAGE = 520.dp

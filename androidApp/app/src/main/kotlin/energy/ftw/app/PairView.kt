package energy.ftw.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.platform.PreferencesDefaults
import energy.ftw.app.platform.QRScanner
import energy.ftw.app.platform.QRScannerView
import energy.ftw.charts.FtwFonts
import energy.ftw.charts.Theme
import energy.ftw.kit.identity.CloudConsent
import energy.ftw.kit.identity.CloudWords
import energy.ftw.kit.identity.Origin
import energy.ftw.kit.identity.PairingImage
import energy.ftw.kit.state.AppModel
import energy.ftw.kit.state.NodeWords
import energy.ftw.kit.state.PairModel
import energy.ftw.kit.state.PairModel.Stage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pairing, the first thing anyone sees. Scan, then the phone's own unlock.
 * Everything that can fail does so before the passkey prompt.
 *
 * The twin of appleApp/FTW/UI/PairView.swift: a large title over the words,
 * and one prominent action pinned at the foot, so it is in reach whatever
 * the text size. Android's own: the camera is asked for when someone
 * chooses to scan, and a refusal names the other ways in; the photo picker
 * gives the picture of a QR; the code has a Paste button of its own; and
 * the system's back gesture leaves a step as Cancel and Not now do.
 *
 * Not ported yet: the iPhone's About link at the foot (About opens from
 * Settings once a home is paired).
 */
@Composable
internal fun PairView(app: AppModel) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    // A rotation keeps the step and what was typed, never the house
    // password; work under way ends with the old screen (PairModel.restore).
    val model = rememberSaveable(
        saver = Saver(save = { it.saved() }, restore = { saved -> PairModel(app, PreferencesDefaults.of(context)).apply { restore(saved) } }),
    ) { PairModel(app, PreferencesDefaults.of(context)) }
    val scope = rememberCoroutineScope()
    // Each pairing runs as the model's one piece of work, which Cancel stops.
    val pair: (String) -> Unit = { raw -> model.start(scope) { pair(raw) } }
    val picture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        model.start(scope) {
            val link = withContext(Dispatchers.Default) { readPicture(context, uri) }
            if (link != null) this.pair(link) else noCodeFound()
        }
    }
    val choosePicture = { picture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    // The camera is asked for when someone chooses to scan, never before.
    var cameraAllowed by remember { mutableStateOf(cameraGranted(context)) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraAllowed = granted
        // Android asks no more once the person said so, or refused twice.
        if (!granted) model.cameraRefused(forGood = activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false)
    }
    LaunchedEffect(model.stage == Stage.SCANNING) {
        if (model.stage != Stage.SCANNING) return@LaunchedEffect
        when {
            !QRScanner.hasCamera(context) -> model.cannotScan()
            !cameraAllowed -> askCamera.launch(Manifest.permission.CAMERA)
        }
    }
    BackHandler(enabled = model.stage == Stage.ENTERING_CODE || model.stage == Stage.PAIRING || model.stage == Stage.SCANNING) { model.cancel() }
    BackHandler(enabled = model.stage == Stage.INTRO && model.offeredFingerprint != null) { model.declineOffer() }
    BackHandler(enabled = model.stage == Stage.INTRO && model.offeredFingerprint == null && app.recovering) { model.dismiss() }

    Column(
        Modifier.fillMaxSize().background(Theme.ground).windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
                .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = PAGE),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                title(app, model),
                style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                color = Theme.ink,
                modifier = Modifier.padding(top = 24.dp, bottom = 4.dp).testTag("pair.title"),
            )
            Content(app, model, cameraAllowed, pair, choosePicture) { model.code = it }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
                .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = PAGE),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { Actions(app, model) { step -> model.start(scope, step) } }
    }
}

private fun title(app: AppModel, model: PairModel): String = when (model.stage) {
    Stage.SCANNING -> NodeWords.text("Scan the pairing QR")
    Stage.ENTERING_CODE -> NodeWords.text("Enter pairing code")
    Stage.PAIRING -> NodeWords.text("Securing this phone")
    Stage.DEMOING -> NodeWords.text("Starting the demo")
    Stage.INTRO -> when {
        model.offeredFingerprint != null ->
            if (model.known != null) NodeWords.text("Connect to a different box?") else NodeWords.text("Connect this box?")
        problem(app) != null -> NodeWords.text("Get this phone back in")
        model.canOpen -> NodeWords.text("Welcome back")
        else -> NodeWords.text("Connect FTW")
    }
}

/** A screen reached from a home says what this phone cannot do. */
private fun problem(app: AppModel): String? = if (app.recovering) app.connectHelp else null

@Composable
private fun ColumnScope.Content(
    app: AppModel,
    model: PairModel,
    cameraAllowed: Boolean,
    pair: (String) -> Unit,
    choosePicture: () -> Unit,
    paste: (String) -> Unit,
) {
    when (model.stage) {
        Stage.SCANNING -> {
            Box(Modifier.fillMaxWidth().height(360.dp).clip(RoundedCornerShape(Theme.radius)).background(Color.Black).testTag("pair.camera")) {
                if (cameraAllowed) QRScannerView(onCode = pair, onUnavailable = model::cannotScan, modifier = Modifier.matchParentSize())
                Box(Modifier.matchParentSize().padding(60.dp).border(3.dp, Theme.ink, RoundedCornerShape(24.dp)))
            }
            // While the system asks, the iPhone's reason for the camera.
            if (!cameraAllowed) Hint(NodeWords.text("FTW uses the camera to read the pairing code from your box."))
            Hint(NodeWords.text("On the box's page in your browser (where you set FTW up), open Settings → FTW app. Hold the pairing QR inside the frame."))
        }
        Stage.ENTERING_CODE -> Code(model, paste)
        Stage.PAIRING -> CircularProgressIndicator(color = Theme.ink)
        Stage.DEMOING -> {
            Text(NodeWords.text("Loading a simulated home."), style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
            CircularProgressIndicator(color = Theme.ink)
        }
        Stage.INTRO -> {
            val fingerprint = model.offeredFingerprint
            if (fingerprint != null) Offer(model, fingerprint) else Intro(app, model, choosePicture)
        }
    }
}

/** The short code and the box's address, on the home network. */
@Composable
private fun Code(model: PairModel, paste: (String) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Text(NodeWords.text("Stay on your home Wi-Fi."), style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
    Field(
        NodeWords.text("Box address"), model.boxAddress, { model.boxAddress = it }, "pair.address",
        KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
    )
    Field(
        NodeWords.text("Pairing code"), model.code, { model.code = it }, "pair.code",
        KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
    )
    TextButton(
        onClick = {
            scope.launch {
                val clip = clipboard.getClipEntry()?.clipData ?: return@launch
                if (clip.itemCount > 0) paste(clip.getItemAt(0).coerceToText(context).toString())
            }
        },
        modifier = Modifier.testTag("pair.paste"),
    ) { Text(NodeWords.text("Paste"), style = MaterialTheme.typography.bodyLarge, color = Theme.ink) }
    if (model.needsPassword) {
        Field(
            NodeWords.text("House password"), model.password, { model.password = it }, "pair.password",
            KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            secret = true,
        )
    }
    model.message?.let { Problem(it) }
    if (model.codeBusy) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(color = Theme.ink, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            Text(NodeWords.text("Connecting to your box"), style = MaterialTheme.typography.bodyMedium, color = Theme.ink2)
        }
    }
    How {
        Text(
            NodeWords.text("On this phone, open the box's page in the browser. In Settings → FTW app, choose Use a pairing code. Return here and enter it while on your home Wi-Fi."),
            style = MaterialTheme.typography.bodyMedium,
            color = Theme.ink,
        )
        Hint(NodeWords.text("Copying the code in the browser includes the box address. You can also paste a full pairing link here."))
    }
}

/**
 * A link that arrived from outside, shown with the box it names before
 * anything trusts it.
 */
@Composable
private fun Offer(model: PairModel, fingerprint: String) {
    val known = model.known
    val sentence = if (known != null) {
        NodeWords.format("This link points at box %@. Connecting it replaces %@ as the home this app shows and controls. Your key for %@ stays on this phone.", fingerprint, known.label, known.label)
    } else {
        NodeWords.format("This link points at box %@. Only continue if you asked for this link: from your assistant, or under Settings → FTW app on this box's page.", fingerprint)
    }
    Mono(sentence, fingerprint)
    model.message?.let { Problem(it) }
}

/**
 * A sentence with the box's fingerprint set in mono, so it reads character
 * by character against the box's own page.
 */
@Composable
private fun Mono(sentence: String, code: String) {
    val at = sentence.indexOf(code)
    val text = buildAnnotatedString {
        if (at < 0) {
            append(sentence)
        } else {
            append(sentence, 0, at)
            withStyle(SpanStyle(fontFamily = FtwFonts.mono, fontWeight = FontWeight.SemiBold)) { append(code) }
            append(sentence, at + code.length, sentence.length)
        }
    }
    Text(text, style = MaterialTheme.typography.bodyLarge, color = Theme.ink, modifier = Modifier.testTag("pair.offer"))
}

@Composable
private fun Intro(app: AppModel, model: PairModel, choosePicture: () -> Unit) {
    val problem = problem(app)
    when {
        problem != null -> Text(problem, style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
        model.canOpen -> Text(NodeWords.text("Your key is still on this phone. Nothing to set up again."), style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
    }
    model.message?.let { Problem(it) }
    if (model.appBehind) UpdateApp()
    if (model.noBoxYet) NoBoxYet()
    if (model.canOpen) {
        Hint(NodeWords.text("Use a new QR from Settings → FTW app if this key no longer works."))
    } else {
        Setup(choosePicture)
    }
    if (problem == null && !app.recovering && !model.canOpen && app.canDemo) DemoOffer(model)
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
    ) { Text(NodeWords.text("Update on Google Play"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
}

/** For someone who has the app and no FTW: what it runs on, and the one page that says how to start. */
@Composable
private fun NoBoxYet() {
    val uri = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            NodeWords.text("No FTW yet?"),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = Theme.ink,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            NodeWords.text("FTW runs on a computer at home: Home Assistant, a Raspberry Pi or another Linux computer."),
            style = MaterialTheme.typography.bodyMedium,
            color = Theme.ink2,
        )
        Button(
            onClick = { open(uri, Origin.START_URL) },
            shape = MaterialTheme.shapes.small,
            colors = ButtonDefaults.buttonColors(containerColor = Theme.raised, contentColor = Theme.ink),
            modifier = Modifier.heightIn(min = 48.dp).testTag("pair.start"),
        ) { Text(NodeWords.text("See how to start"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun DemoOffer(model: PairModel) {
    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(NodeWords.text("Interactive demo").uppercase(), style = Theme.mono(11.sp).copy(letterSpacing = 0.5.sp), color = Theme.ink2)
        Text(NodeWords.text("See a home running"), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
        Text(NodeWords.text("Simulated data. Nothing is saved."), style = MaterialTheme.typography.bodyLarge, color = Theme.ink2)
        Button(
            onClick = model::tryDemo,
            shape = MaterialTheme.shapes.small,
            colors = ButtonDefaults.buttonColors(containerColor = Theme.raised, contentColor = Theme.ink),
            modifier = Modifier.heightIn(min = 48.dp).testTag("pair.demo"),
        ) { Text(NodeWords.text("Try the live demo"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
    }
}

/** Where the QR is, in one line; the single phone and the rest behind "How?", in the box's own button names. */
@Composable
private fun Setup(choosePicture: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            NodeWords.text("Connect your own box"),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = Theme.ink,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            NodeWords.text("Ask your assistant for a phone link and open it on this phone. Or, on the box's page, open Settings → FTW app, choose Show pairing code and scan the QR here."),
            style = MaterialTheme.typography.bodyMedium,
            color = Theme.ink,
        )
        How {
            Text(
                NodeWords.text("Only this phone? Choose Show pairing code, then Open in FTW on this phone. Or choose Use a pairing code (not shown in Home Assistant) and enter it under Enter pairing code."),
                style = MaterialTheme.typography.bodyMedium,
                color = Theme.ink,
            )
            Hint(NodeWords.text("The QR code is inside FTW Settings. It is not printed on the Raspberry Pi or its case."))
            Hint(NodeWords.text("Next, your phone asks for your fingerprint, face or screen lock to protect your FTW key. There is no FTW account or password. If this phone loses its key, a new Settings QR is the way back."))
            Hint(NodeWords.text("Can't see Show pairing code? Turn on Let the FTW app connect to this box, then choose Save and restart FTW on the box's page."))
        }
        Quiet(NodeWords.text("Choose a picture of the QR"), "pair.picture", choosePicture)
    }
}

/**
 * The pinned foot: the one prominent action for this step, and its quiet
 * way out. [run] runs a model's suspending step as its one piece of work.
 */
@Composable
private fun Actions(app: AppModel, model: PairModel, run: (suspend PairModel.() -> Unit) -> Unit) {
    when (model.stage) {
        Stage.ENTERING_CODE -> {
            Prominent(NodeWords.text("Connect"), enabled = !model.codeBusy && model.code.isNotBlank()) { run { connectCode() } }
            Quiet(NodeWords.text("Cancel"), "pair.cancel", model::cancel)
            TermsNote()
        }
        Stage.SCANNING, Stage.PAIRING -> Quiet(NodeWords.text("Cancel"), "pair.cancel", model::cancel)
        Stage.DEMOING -> Unit
        Stage.INTRO -> {
            val fingerprint = model.offeredFingerprint
            val known = model.known
            when {
                fingerprint != null -> {
                    Prominent(if (known != null) NodeWords.format("Connect %@", fingerprint) else NodeWords.text("Connect this box")) { run { acceptOffer() } }
                    Quiet(NodeWords.text("Not now"), "pair.notNow", model::declineOffer)
                    TermsNote()
                }
                model.canOpen && known != null -> {
                    Prominent(NodeWords.format("Open %@", known.label)) { model.openKnown() }
                    Quiet(NodeWords.text("Scan a new pairing QR"), "pair.scan") { model.stage = Stage.SCANNING }
                    Quiet(NodeWords.text("Enter pairing code"), "pair.enterCode", model::enterCode)
                    // A new QR pairs again, and so accepts the terms again.
                    TermsNote()
                }
                else -> {
                    Prominent(NodeWords.text("Scan the pairing QR")) { model.stage = Stage.SCANNING }
                    Quiet(NodeWords.text("Enter pairing code"), "pair.enterCode", model::enterCode)
                    if (app.recovering) Quiet(NodeWords.text("Not now"), "pair.notNow", model::dismiss)
                    TermsNote()
                }
            }
        }
    }
}

/** Pairing accepts the FTW Cloud terms; a tap opens them. */
@Composable
private fun TermsNote() {
    val uri = LocalUriHandler.current
    Text(
        CloudWords.text(CloudConsent.PAIRING_NOTE),
        style = MaterialTheme.typography.bodySmall,
        color = Theme.ink2,
        textAlign = TextAlign.Center,
        modifier = Modifier.clickable { open(uri, Origin.termsURL()) }.padding(vertical = 6.dp).testTag("pair.terms"),
    )
}

@Composable
private fun Prominent(label: String, enabled: Boolean = true, action: () -> Unit) {
    Button(
        onClick = action,
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(containerColor = Theme.ink, contentColor = Theme.ground),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pair.primary"),
    ) { Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun Quiet(label: String, tag: String, action: () -> Unit) {
    TextButton(onClick = action, modifier = Modifier.heightIn(min = 48.dp).testTag(tag)) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = Theme.ink)
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    change: (String) -> Unit,
    tag: String,
    keyboard: KeyboardOptions,
    secret: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = keyboard,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Theme.ink, unfocusedTextColor = Theme.ink,
            focusedBorderColor = Theme.ink, unfocusedBorderColor = Theme.ink3,
            focusedLabelColor = Theme.ink2, unfocusedLabelColor = Theme.ink2,
            cursorColor = Theme.ink,
        ),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

/** The iPhone's `DisclosureGroup("How?")`: the steps, one tap away. */
@Composable
private fun How(content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.clickable { open = !open }.heightIn(min = 40.dp).testTag("pair.how"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(NodeWords.text("How?"), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = Theme.ink)
        Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink2, modifier = Modifier.size(14.dp).rotate(if (open) 90f else 0f))
    }
    if (open) Column(Modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = Theme.ink2)
}

/** Something that did not work, in the alarm's colour. */
@Composable
private fun Problem(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Theme.alarm, modifier = Modifier.testTag("pair.problem"))
}

/** Whether this app may use the camera now. */
private fun cameraGranted(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/**
 * The pairing link in a picture of the QR, or null: the picture decoded
 * at most [MAX_SIDE] on its long side, then read by [PairingImage]. Off
 * the main thread; a picture that does not decode holds no link.
 */
internal fun readPicture(context: Context, uri: Uri): String? = try {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longest = max(info.size.width, info.size.height)
        if (longest > MAX_SIDE) {
            val scale = MAX_SIDE.toFloat() / longest
            decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
        }
    }
    val width = bitmap.width
    val height = bitmap.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    bitmap.recycle()
    PairingImage.link(pixels, width, height)
} catch (_: Exception) {
    null
}

/** As wide as the iPhone's pairing page reads. */
private val PAGE = 520.dp

/** A phone's screenshot whole; a camera's photo at a size a QR still reads in. */
private const val MAX_SIDE = 2400

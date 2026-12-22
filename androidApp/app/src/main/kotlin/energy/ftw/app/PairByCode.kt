package energy.ftw.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import energy.ftw.app.now.rememberReduceMotion
import energy.ftw.app.platform.NearbyTrace
import energy.ftw.app.platform.QRScanner
import energy.ftw.app.platform.QRScannerView
import energy.ftw.charts.FtwTheme
import energy.ftw.charts.Theme
import energy.ftw.kit.identity.PairingImage
import energy.ftw.kit.state.PairModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * The other ways in, for a box that is already set up: Home Assistant,
 * Docker, an older box, or a second phone. The start screen leads here
 * through one row under Discover; the camera comes first, and what needs no
 * camera stands under it. The twin of appleApp/FTW/UI/PairByCode.swift.
 */

private val GROUP = RoundedCornerShape(18.dp)
private val FRAME = RoundedCornerShape(28.dp)

/**
 * Rows of ways in, in one group in the colours of what can be tapped. The
 * start has one, the camera two. In light the control's own grey reads as
 * switched off; white in the same edge reads as a button.
 */
@Composable
internal fun PairWays(modifier: Modifier = Modifier, rows: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(GROUP).background(if (Theme.dark) Theme.palette.control else Theme.raised)
            .border(1.dp, Theme.palette.controlEdge, GROUP),
        content = rows,
    )
}

/** One way in: what it reads, what it is, and that it leads on. */
@Composable
internal fun PairWay(symbol: ImageVector, title: String, detail: String?, tag: String, action: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = action).testTag(tag)
            .heightIn(min = if (detail == null) 52.dp else 72.dp)
            .padding(horizontal = 16.dp, vertical = if (detail == null) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
            Icon(symbol, contentDescription = null, tint = if (detail == null) Theme.ink2 else Theme.ink, modifier = Modifier.size(if (detail == null) 22.dp else 32.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (detail == null) FontWeight.Normal else FontWeight.SemiBold,
                color = Theme.ink,
            )
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyLarge, color = Theme.ink2)
        }
        Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(14.dp))
    }
}

/** The words at the top of a way in, centred as every chapter of the setup. */
@Composable
private fun PairHeadline(title: String, note: String) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
            color = Theme.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() }.testTag("pair.title"),
        )
        Text(note, style = MaterialTheme.typography.bodyLarge, color = Theme.ink2, textAlign = TextAlign.Center)
    }
}

/** What went wrong, centred under what it is about. */
@Composable
internal fun PairTrouble(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Theme.alarm, textAlign = TextAlign.Center, modifier = modifier.fillMaxWidth().testTag("pair.problem"))
}

/**
 * The camera, and where the code it looks for is. The frame is as large as
 * [wide] and [tall] leave it under its words, whatever the text size; where
 * they leave too little, the page scrolls.
 */
@Composable
internal fun PairScan(model: PairModel, wide: Dp, tall: Dp, read: (String) -> Unit) {
    val density = LocalDensity.current
    var words by remember { mutableStateOf(96.dp) }
    val side = minOf(wide, 380.dp, maxOf(180.dp, tall - words - 20.dp))
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.onSizeChanged { words = with(density) { it.height.toDp() } }) {
            PairHeadline(L("Scan the QR code"), L("It is on the box's page in your browser:\nSettings → FTW app → Show pairing code"))
        }
        CameraFrame(Modifier.size(side), read)
        model.message?.let { PairTrouble(it) }
    }
}

/** What the camera's frame shows. */
private enum class Sight {
    /** The system asks, or the picture is on its way. */
    ASKING,
    SHOWING,

    /** Refused; the system would ask again. */
    REFUSED,

    /** Refused for good: only Settings gives it. */
    SHUT,
    NONE,
}

/**
 * The camera's picture, with four corners round the place the code goes, in
 * the light of the start's ring. They settle once as the picture comes and
 * then hold still. A phone that may not use its camera, or has none, says
 * so in the same frame. The camera is asked for here, never before.
 */
@Composable
private fun CameraFrame(modifier: Modifier, read: (String) -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val still = rememberReduceMotion()
    var allowed by remember { mutableStateOf(cameraGranted(context)) }
    var sight by remember { mutableStateOf(if (QRScanner.hasCamera(context)) Sight.ASKING else Sight.NONE) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        // Android asks no more once the person said so, or refused twice.
        sight = when {
            granted -> Sight.ASKING
            activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false -> Sight.SHUT
            else -> Sight.REFUSED
        }
    }
    LaunchedEffect(Unit) { if (!allowed && sight == Sight.ASKING) ask.launch(Manifest.permission.CAMERA) }
    // Back from Settings with the camera allowed: the picture comes.
    LifecycleResumeEffect(Unit) {
        if (!allowed && cameraGranted(context)) {
            allowed = true
            sight = Sight.ASKING
        }
        onPauseOrDispose { }
    }
    LaunchedEffect(sight) { NearbyTrace.say { "pair: camera ${sight.name.lowercase()}" } }
    val inset by animateFloatAsState(
        if (sight == Sight.SHOWING) 0.17f else 0.09f,
        if (still) tween(0) else spring(dampingRatio = 0.8f, stiffness = 80f), label = "corners",
    )
    val lit by animateFloatAsState(if (sight == Sight.SHOWING) 1f else 0f, tween(if (still) 0 else 350), label = "picture")
    val edge = Theme.hairline
    // The frame is dark in both looks, as a camera is.
    FtwTheme(dark = true) {
        Box(
            modifier.clip(FRAME).background(Color.Black).border(1.dp, edge, FRAME).testTag("pair.camera")
                .semantics {
                    contentDescription = L("Camera")
                    stateDescription = sight.name.lowercase()
                },
            contentAlignment = Alignment.Center,
        ) {
            when (sight) {
                Sight.ASKING, Sight.SHOWING -> {
                    if (allowed) {
                        QRScannerView(
                            onCode = {
                                NearbyTrace.say { "pair: a code was read" }
                                read(it)
                            },
                            onPicture = { sight = Sight.SHOWING },
                            onUnavailable = { sight = Sight.NONE },
                            modifier = Modifier.matchParentSize(),
                        )
                        // The picture comes out from under the dark: a
                        // preview that is itself see-through is never drawn,
                        // and never says that it runs.
                        Box(Modifier.matchParentSize().alpha(1 - lit).background(Color.Black))
                    }
                    Corners(inset, Modifier.matchParentSize().alpha(0.35f + 0.65f * lit))
                }
                Sight.REFUSED -> NoPicture(L("FTW may not use the camera."), L("Allow it, or use one of the ways below."), L("Allow the camera")) {
                    sight = Sight.ASKING
                    ask.launch(Manifest.permission.CAMERA)
                }
                Sight.SHUT -> NoPicture(L("FTW may not use the camera."), L("Allow it in Settings, or use one of the ways below."), L("Open Settings")) {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    }
                }
                Sight.NONE -> NoPicture(L("No camera here."), L("Use one of the ways below."), null) { }
            }
        }
    }
}

/** Why there is no picture, in the room it would have had. */
@Composable
private fun NoPicture(title: String, help: String, way: String?, action: () -> Unit) {
    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Symbol.CAMERA_OFF.vector, contentDescription = null, tint = Theme.ink2, modifier = Modifier.padding(bottom = 4.dp).size(26.dp))
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = Theme.ink, textAlign = TextAlign.Center)
        Text(help, style = MaterialTheme.typography.bodyMedium, color = Theme.ink2, textAlign = TextAlign.Center)
        if (way != null) PairSoft(way, "pair.cameraSettings", action)
    }
}

/** Four corners round the middle of a square. [inset] is how far in they stand, as a part of its side. */
@Composable
private fun Corners(inset: Float, modifier: Modifier) {
    val light = Theme.solar
    Canvas(modifier) {
        val side = size.minDimension
        val round = side * 0.06f
        val arm = side * 0.11f
        val near = side * inset
        val origin = Offset((size.width - side) / 2, (size.height - side) / 2)
        val path = Path()
        for ((right, low) in listOf(false to false, true to false, true to true, false to true)) {
            val x = origin.x + if (right) side - near else near
            val y = origin.y + if (low) side - near else near
            val across = if (right) -1 else 1
            val down = if (low) -1 else 1
            path.moveTo(x, y + down * (round + arm))
            path.lineTo(x, y + down * round)
            path.quadraticTo(x, y, x + across * round, y)
            path.lineTo(x + across * (round + arm), y)
        }
        drawPath(path, light, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** What needs no camera: the code typed, a link pasted, or a picture. */
@Composable
internal fun PairScanWays(model: PairModel, read: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val link = withContext(Dispatchers.Default) { readPicture(context, uri) }
            if (link != null) read(link) else model.noCodeFound()
        }
    }
    PairWays {
        PairWay(Symbol.KEYBOARD.vector, L("Enter a code or paste a link"), null, "pair.enterCode", model::enterCode)
        HorizontalDivider(Modifier.padding(start = 66.dp), color = Theme.palette.controlEdge)
        PairWay(Symbol.PICTURE.vector, L("Choose a picture of the QR code"), null, "pair.picture") {
            picture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
}

/** The short code with the box's address, or a whole link. */
@Composable
internal fun PairCode(model: PairModel, connect: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val password = remember { FocusRequester() }
    LaunchedEffect(model.needsPassword) { if (model.needsPassword) runCatching { password.requestFocus() } }
    val go = KeyboardActions(onGo = { connect() })
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        PairHeadline(
            L("Enter the code"),
            L("Choose Use a pairing code on the box's page, under Settings → FTW app. Or paste the whole link."),
        )
        Column(Modifier.fillMaxWidth().clip(GROUP).background(Theme.raised).border(1.dp, Theme.hairline, GROUP)) {
            Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Field(
                    L("Code or link"), model.code, { model.code = it }, "pair.code", go,
                    KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go),
                    Modifier.weight(1f), mono = true, example = "7K2P-9JGQ",
                )
                PairSoft(L("Paste"), "pair.paste") {
                    scope.launch {
                        val clip = clipboard.getClipEntry()?.clipData ?: return@launch
                        if (clip.itemCount > 0) model.code = clip.getItemAt(0).coerceToText(context).toString().trim()
                    }
                }
            }
            if (!model.codeHasAddress) {
                HorizontalDivider(color = Theme.hairline)
                Field(
                    L("Box address"), model.boxAddress, { model.boxAddress = it }, "pair.address", go,
                    KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                )
            }
            if (model.needsPassword) {
                HorizontalDivider(color = Theme.hairline)
                Field(
                    L("House password"), model.password, { model.password = it }, "pair.password", go,
                    KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    Modifier.focusRequester(password), secret = true,
                )
            }
        }
        val message = model.message
        if (message != null) {
            PairTrouble(message)
        } else {
            Text(
                if (model.codeHasAddress) L("The link says which box it is.") else L("Stay on your home Wi-Fi. Home Assistant shows the QR code and the link, not the short code."),
                style = MaterialTheme.typography.bodySmall,
                color = Theme.ink2,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** A field keeps its name over it, also once something is typed. */
@Composable
private fun Field(
    name: String,
    value: String,
    change: (String) -> Unit,
    tag: String,
    actions: KeyboardActions,
    keyboard: KeyboardOptions,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    secret: Boolean = false,
    example: String? = null,
) {
    val words = if (mono) Theme.mono(16.sp) else MaterialTheme.typography.bodyLarge
    BasicTextField(
        value = value,
        onValueChange = change,
        singleLine = true,
        textStyle = words.copy(color = Theme.ink),
        cursorBrush = SolidColor(Theme.ink),
        keyboardOptions = keyboard,
        keyboardActions = actions,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = name }.testTag(tag),
        decorationBox = { input ->
            Column(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(name, style = MaterialTheme.typography.bodySmall, color = Theme.ink2)
                Box {
                    if (value.isEmpty() && example != null) Text(example, style = words, color = Theme.ink3)
                    input()
                }
            }
        },
    )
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

/** A phone's screenshot whole; a camera's photo at a size a QR still reads in. */
private const val MAX_SIDE = 2400

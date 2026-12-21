package energy.ftw.app

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.EaseIn
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.now.NodeLook
import energy.ftw.app.now.NodeSymbols
import energy.ftw.app.now.TextCap
import energy.ftw.app.now.rememberReduceMotion
import energy.ftw.charts.Theme
import energy.ftw.kit.identity.AboutWords
import energy.ftw.kit.identity.Origin
import energy.ftw.kit.state.DeviceSetupBox
import energy.ftw.kit.state.DeviceSetupModel
import energy.ftw.kit.state.DeviceSetupModel.DriverChoice
import energy.ftw.kit.state.DeviceSetupModel.Offer
import energy.ftw.kit.state.DeviceSetupModel.Outcome
import energy.ftw.kit.state.DeviceSetupModel.Phase
import energy.ftw.kit.state.NodeWords
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.support.get
import energy.ftw.wire.support.string
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Locale

/**
 * A home's devices, opened from the home once it is paired: the box looks
 * for devices on the home's network and the owner adds them one at a time,
 * Add, Add, Done; or the owner names one by hand.
 * One device at a time, one prominent action at the foot, the same quiet
 * look as pairing.
 *
 * The twin of appleApp/FTW/UI/DeviceSetupView.swift. The look starts with
 * the screen and ends with it; an add runs to its end in the model's
 * owner's scope. The model lives beside its screen, as the iPhone's view
 * holds it in `@State`. Android's own: the search leaves at once rather
 * than fade, since the page under it moves from the middle to the top as
 * it goes; the next device slides in on a tween, since Compose's spring
 * takes no delay; and the whole "Measures the whole home" row is the
 * switch, as Android's rows are.
 */
@Composable
internal fun DeviceSetupView(model: DeviceSetupModel, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    // By hand, the owner names the device: the catalog opens with no look
    // before it.
    LaunchedEffect(model) { if (model.phase == Phase.STARTING) model.start() }
    // A rotation can cancel the catalog load. The list is still open, so ask again.
    LaunchedEffect(model.phase, model.catalog.isEmpty(), model.catalogLoading, model.message, model.chosen) {
        if (model.phase == Phase.CHOOSING && model.catalog.isEmpty() && !model.catalogLoading && model.message == null && model.chosen == null && !model.catalogSettled) {
            model.beginManual()
        }
    }
    if (model.phase == Phase.DONE && model.plan.offered && !model.nothingKnown) {
        PlanSetupView(model.plan, onDone)
        return
    }
    // The box is looking for devices: nothing to read yet.
    val searching = model.phase == Phase.STARTING || model.phase == Phase.LOOKING
    val part = partOf(model)
    SetupPage(
        title = L("Your devices"),
        // The search stands in the middle of the page; what it finds is
        // read from the top.
        middle = searching,
        foot = { Foot(model, onDone) { work -> scope.launch { work() } } },
    ) {
        // One part at a time: the last goes before the next comes in, so
        // the two never show over each other.
        AnimatedContent(
            targetState = part,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = { handOver() },
            contentKey = { (it as? Part.Offering)?.offer?.id ?: it },
            label = "devices",
        ) { shown ->
            when (shown) {
                Part.Looking -> Looking()
                is Part.Offering -> OfferCard(model, shown.offer, shown.place)
                Part.Summary -> Summary(model)
                Part.Choosing -> Choosing(model)
                Part.Nothing -> Unit
            }
        }
        // The form by hand is taller than the screen: what is wrong with it
        // stands at the foot, over Add.
        if (model.phase != Phase.CHOOSING || model.chosen == null) {
            model.message?.let { Problem(it, Modifier.padding(top = if (part == Part.Nothing) 0.dp else 20.dp)) }
        }
    }
}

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

// The page

/** What the page shows under its headline: one part at a time. */
private sealed interface Part {
    data object Looking : Part

    /** A device on offer, and its place among the offers from 0. */
    data class Offering(val offer: Offer, val place: Int) : Part

    data object Summary : Part

    /** The owner is adding a device the scan did not know. */
    data object Choosing : Part

    /** The box could not look: the sentence alone. */
    data object Nothing : Part
}

private fun partOf(model: DeviceSetupModel): Part = when (model.phase) {
    Phase.STARTING, Phase.LOOKING -> Part.Looking
    Phase.OFFERING, Phase.TRYING, Phase.ADDING, Phase.SKIPPING -> model.current?.let { Part.Offering(it, model.index) } ?: Part.Nothing
    Phase.DONE -> Part.Summary
    Phase.CHOOSING -> Part.Choosing
    Phase.FAILED -> Part.Nothing
}

/**
 * The last part fades out quickly before the next comes in; a device comes
 * in from the trailing edge.
 */
private fun AnimatedContentTransitionScope<Part>.handOver(): ContentTransform {
    val enter = if (targetState is Part.Offering) {
        slideIntoContainer(SlideDirection.Start, tween(SLIDE_MS, delayMillis = IN_AFTER_MS, easing = EaseOut)) +
            fadeIn(tween(SLIDE_MS, delayMillis = IN_AFTER_MS, easing = EaseOut))
    } else {
        fadeIn(tween(IN_MS, delayMillis = IN_AFTER_MS, easing = EaseOut))
    }
    val exit = if (initialState is Part.Looking) fadeOut(snap()) else fadeOut(tween(OUT_MS, easing = EaseIn))
    // The page takes its new height at once, and a device that slides in
    // is not cut at the column's edge.
    return (enter togetherWith exit).using(SizeTransform(clip = false) { _, _ -> snap() })
}

/** The box is looking for devices: nothing to read yet. */
@Composable
private fun Looking() {
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("devices.looking"),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SearchRing(Modifier.size(120.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(L("Looking for devices on your network…"), style = Type.title3.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink, textAlign = TextAlign.Center)
            Text(L("This can take up to a minute."), style = CALLOUT, color = Theme.ink2, textAlign = TextAlign.Center)
        }
    }
}

/**
 * What a card shows of the model: the model's own while its device is the
 * one on offer, then as it last was. The card that leaves fades for a
 * moment after the model has gone on to the next device.
 */
private class Shown {
    var reading: String? = null
    var measuresHome = false
    var offering = false
}

@Composable
private fun OfferCard(model: DeviceSetupModel, offer: Offer, place: Int) {
    val onOffer = model.current?.id == offer.id
    val shown = remember { Shown() }
    if (onOffer) {
        shown.reading = model.reading
        shown.measuresHome = model.measuresHome
        shown.offering = model.phase == Phase.OFFERING
    }
    val shape = RoundedCornerShape(Theme.radius)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            NodeWords.format("%@ of %@", "${place + 1}", "${model.offers.size}").uppercase(),
            style = Theme.mono(12.sp).copy(letterSpacing = 1.2.sp),
            color = Theme.ink3,
            modifier = Modifier.testTag("devices.count"),
        )
        Column(
            Modifier.fillMaxWidth().background(Theme.raised, shape).border(1.dp, Theme.hairline, shape).padding(18.dp).testTag("devices.offer"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).background(Theme.solar.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(symbol(offer.reads), contentDescription = null, tint = Theme.solar, modifier = Modifier.size(24.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(offer.name, style = Type.title3.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
                    val detail = listOfNotNull(offer.maker, offer.model).joinToString(" · ")
                    if (detail.isNotEmpty()) Text(detail, style = CALLOUT, color = Theme.ink2)
                }
            }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // With large text the words wrap; the address never does.
                    // An address the owner typed was not found by anyone yet.
                    Text(if (offer.byHand) L("Address on the home network") else L("Found on your network"), style = Type.footnote, color = Theme.ink2, modifier = Modifier.weight(1f))
                    Text(offer.address, style = Theme.mono(13.sp), color = Theme.ink3, softWrap = false, maxLines = 1)
                }
                // What a tried device read comes in softly, and its room with it.
                AnimatedVisibility(
                    visible = shown.reading != null,
                    enter = fadeIn(tween(READING_MS, easing = EaseOut)) + expandVertically(tween(READING_MS, easing = EaseOut)),
                    exit = ExitTransition.None,
                ) {
                    Row(
                        Modifier.padding(top = 16.dp).testTag("devices.reading"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Symbol.CHECK_CIRCLE_FILL.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(18.dp))
                        Text(shown.reading ?: "", style = CALLOUT.copy(fontWeight = FontWeight.Medium), color = Theme.ink)
                    }
                }
            }
            if (offer.canMeasureHome) {
                HorizontalDivider(thickness = 0.5.dp, color = Theme.hairline)
                val enabled = shown.offering
                Row(
                    Modifier.fillMaxWidth()
                        .toggleable(value = shown.measuresHome, enabled = enabled, role = Role.Switch) { if (onOffer) model.measuresHome = it }
                        .testTag("devices.measuresHome"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(L("Measures the whole home"), style = Type.body, color = Theme.ink)
                        Text(L("The meter where the home meets the grid."), style = Type.footnote, color = Theme.ink2)
                    }
                    // On shows the live green, as on iPhone (`OnSwitch`).
                    Switch(
                        checked = shown.measuresHome,
                        onCheckedChange = null,
                        enabled = enabled,
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = Theme.live, checkedThumbColor = Color.White, checkedBorderColor = Theme.live,
                            uncheckedTrackColor = Theme.hairline, uncheckedThumbColor = Theme.ink2, uncheckedBorderColor = Theme.ink3,
                            // While the device is tried the switch holds still, and what
                            // is on still reads as on.
                            disabledCheckedTrackColor = Theme.live.copy(alpha = 0.5f), disabledCheckedThumbColor = Color.White.copy(alpha = 0.6f),
                            disabledCheckedBorderColor = Color.Transparent,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun Summary(model: DeviceSetupModel) {
    val shape = RoundedCornerShape(Theme.radius)
    Column(Modifier.fillMaxWidth().testTag("devices.summary"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (model.leftAllOut) {
            // Found, and every one left out: not "none found".
            Text(L("No devices added"), style = Type.title3.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
            Text(L("You left them out for now. Add them any time under Settings, Add a device."), style = Type.body, color = Theme.ink2)
        } else if (model.nothingKnown) {
            Text(L("No devices found"), style = Type.title3.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
            Text(L("The box looked on your home network and did not recognise an inverter, a meter or a charger."), style = Type.body, color = Theme.ink2)
        } else {
            Text(L("Your home is set up."), style = Type.title3.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
        }
        Column(
            Modifier.fillMaxWidth().alpha(if (model.offers.isEmpty() && model.alreadySetUp.isEmpty()) 0f else 1f)
                .background(Theme.raised, shape).border(1.dp, Theme.hairline, shape),
        ) {
            for (offer in model.offers) DeviceRow(offer, model.outcomes[offer.id])
            for (offer in model.alreadySetUp) DeviceRow(offer, outcome = null, already = true)
        }
        model.plan.onlyMeasures?.let { why ->
            Text(why, color = Theme.ink, modifier = Modifier.testTag("devices.onlyMeasures"))
        }
        if (model.unrecognised > 0) {
            Text(NodeWords.format("%@ more answered that FTW does not know yet.", "${model.unrecognised}"), style = Type.footnote, color = Theme.ink2)
            Text(
                model.unknown.joinToString("\n") { if (it.port == 502) it.ip else "${it.ip}:${it.port}" },
                style = Theme.mono(13.sp),
                color = Theme.ink,
            )
        }
    }
}

/** The owner picks a device the scan did not know, then says where it is. */
@Composable
private fun Choosing(model: DeviceSetupModel) {
    var query by remember { mutableStateOf("") }
    val choice = model.chosen
    Column(Modifier.fillMaxWidth().testTag("devices.manual"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        when {
            choice != null -> HandForm(model, choice)
            model.catalogLoading -> Text(
                L("One moment…"),
                style = CALLOUT,
                color = Theme.ink2,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            model.catalog.isEmpty() -> {
                if (model.message == null) {
                    Text(L("Your box has no list of devices to add by hand."), style = Type.body, color = Theme.ink2)
                }
                AssistantLink()
            }
            else -> DriverList(model, query) { query = it }
        }
    }
}

@Composable
private fun DriverList(model: DeviceSetupModel, query: String, onQuery: (String) -> Unit) {
    val rows = model.matching(query)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(L("Which device is it?"), style = Type.title3.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
        HandField(L("Search"), query, onQuery, "devices.search", KeyboardType.Text)
        if (model.unknown.isNotEmpty()) Scanned(model)
        val shape = RoundedCornerShape(Theme.radius)
        Column(Modifier.fillMaxWidth().background(Theme.raised, shape).border(1.dp, Theme.hairline, shape)) {
            rows.forEachIndexed { index, choice ->
                Row(
                    Modifier.fillMaxWidth().clickable { model.pick(choice) }.padding(14.dp).testTag("devices.driver.${choice.catalogID}"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                        Icon(symbol(choice.reads), contentDescription = null, tint = Theme.solar, modifier = Modifier.size(20.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(choice.name, style = Type.body, color = Theme.ink)
                        val detail = if (choice.hybrid) L("Inverter and battery") else choice.maker.orEmpty()
                        if (detail.isNotEmpty()) Text(detail, style = Type.footnote, color = Theme.ink2)
                    }
                }
                if (index != rows.lastIndex) HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
            }
        }
    }
}

@Composable
private fun HandForm(model: DeviceSetupModel, choice: DriverChoice) {
    val note = model.note(choice)
    val shape = RoundedCornerShape(Theme.radius)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(choice.name, style = Type.title3.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink)
        choice.maker?.let { Text(it, style = CALLOUT, color = Theme.ink2) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (line in note.lines) Text(line, style = CALLOUT, color = Theme.ink2)
            if (choice.readsOnly) Text(L("FTW reads this device. It does not steer it yet."), style = CALLOUT, color = Theme.ink2)
            choice.setupHint?.takeIf { it.isNotEmpty() }?.let { Text(it, style = Type.footnote, color = Theme.ink2) }
        }
        if (model.unknown.isNotEmpty()) Scanned(model)
        Column(Modifier.fillMaxWidth().background(Theme.raised, shape).border(1.dp, Theme.hairline, shape).padding(vertical = 6.dp)) {
            HandField(L("Address on the home network"), model.address, model::editAddress, "devices.address", KeyboardType.Uri, "192.168.1.50")
            HorizontalDivider(thickness = 0.5.dp, color = Theme.hairline)
            HandField(L("Port"), model.portText, { model.portText = it }, "devices.port", KeyboardType.Number, "502")
            Text(
                if (choice.catalogID == "huawei") L("Usually 502. If it does not answer, try 6607.") else L("Usually 502."),
                style = Type.footnote,
                color = Theme.ink2,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            note.otherPort?.let { other ->
                val shown = if (model.portText == "$other") 502 else other
                SetupQuiet(NodeWords.format("Use port %@", "$shown"), "devices.otherPort") { model.usePort(shown) }
            }
            HorizontalDivider(thickness = 0.5.dp, color = Theme.hairline)
            HandField(L("Unit ID"), model.unitText, { model.unitText = it }, "devices.unit", KeyboardType.Number, "1")
            Text(L("Usually 1."), style = Type.footnote, color = Theme.ink2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
    }
}

/** Addresses the scan saw and did not recognise, so the owner does not have to hunt for one. */
@Composable
private fun Scanned(model: DeviceSetupModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(L("Not recognised yet"), style = Type.footnote, color = Theme.ink3)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (device in model.unknown) {
                val label = if (device.port == 502) device.ip else "${device.ip}:${device.port}"
                val on = model.address == device.ip
                GlassButton(
                    onClick = { model.use(device) },
                    modifier = Modifier.testTag("devices.unknown.${device.ip}"),
                    prominent = on,
                ) {
                    Text(label, style = Theme.mono(13.sp))
                }
            }
        }
    }
}

@Composable
private fun HandField(label: String, value: String, change: (String) -> Unit, tag: String, keyboard: KeyboardType, placeholder: String = "") {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        label = { Text(label) },
        placeholder = if (placeholder.isEmpty()) null else ({ Text(placeholder) }),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Theme.ink, unfocusedTextColor = Theme.ink,
            focusedBorderColor = Theme.ink, unfocusedBorderColor = Theme.ink3,
            focusedLabelColor = Theme.ink2, unfocusedLabelColor = Theme.ink2,
            cursorColor = Theme.ink,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag(tag),
    )
}

/** How to let an assistant in, for someone who would rather not fill the form. */
@Composable
private fun AssistantLink() {
    val uri = LocalUriHandler.current
    SetupQuiet(AboutWords.text("Ask your AI assistant"), "devices.assistant") {
        runCatching { uri.openUri(Origin.assistantURL()) }
    }
}

@Composable
private fun DeviceRow(offer: Offer, outcome: Outcome?, already: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
            Icon(symbol(offer.reads), contentDescription = null, tint = Theme.solar, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(offer.name, style = Type.body, color = Theme.ink)
            Text(offer.address, style = Theme.mono(12.sp), color = Theme.ink3)
        }
        when (outcome) {
            is Outcome.Added -> Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Symbol.CHECK.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(16.dp))
                    Text(L("Added"), style = CALLOUT.copy(fontWeight = FontWeight.Medium), color = Theme.ink)
                }
                outcome.reading?.let { Text(it, style = Type.caption, color = Theme.ink2) }
            }
            Outcome.Skipped -> Text(L("Skipped"), style = CALLOUT, color = Theme.ink3)
            null -> Text(if (already) L("Already set up") else "", style = CALLOUT, color = Theme.ink3)
        }
    }
}

/** Something that did not work, in the alarm's colour. */
@Composable
internal fun Problem(text: String, modifier: Modifier = Modifier) {
    Text(text, style = CALLOUT, color = Theme.alarm, modifier = modifier.testTag("devices.problem"))
}

// The foot

/** The one prominent action for this step, and its quiet way out. [run] starts a model's suspending step. */
@Composable
private fun Foot(model: DeviceSetupModel, onDone: () -> Unit, run: (suspend () -> Unit) -> Unit) {
    when (model.phase) {
        // By hand, the catalog is on its way and Back stands under it.
        Phase.STARTING, Phase.LOOKING -> {
            // By hand is there at once: nobody waits for a look to name a
            // device they know.
            SetupQuiet(L("Add a device by hand"), "devices.addByHand") { run { model.beginManual() } }
            SetupQuiet(L("Set up later"), "devices.later", action = onDone)
        }
        Phase.OFFERING, Phase.TRYING, Phase.ADDING, Phase.SKIPPING -> {
            val label = when (model.phase) {
                Phase.TRYING -> L("Trying…")
                Phase.ADDING -> L("Adding…")
                else -> L("Add")
            }
            SetupProminent(label, "devices.add", enabled = model.phase == Phase.OFFERING) { run { model.add() } }
            if (model.current?.byHand == true) {
                SetupQuiet(L("Back"), "devices.back", enabled = model.phase == Phase.OFFERING) { model.back() }
            } else {
                SetupQuiet(L("Skip"), "devices.skip", enabled = model.phase == Phase.OFFERING) { run { model.skip() } }
            }
        }
        Phase.DONE -> if (model.nothingKnown) {
            SetupProminent(L("Add a device"), "devices.addByHand") { run { model.beginManual() } }
            AssistantLink()
            SetupQuiet(L("Look again"), "devices.lookAgain") { run { model.start() } }
            SetupQuiet(L("Go to my home"), "devices.done", action = onDone)
        } else {
            SetupProminent(L("Go to my home"), "devices.done", action = onDone)
            // This page is the one way to add a device, so by hand is
            // always inside it: a device the look cannot see is named here.
            SetupQuiet(L("Add a device"), "devices.addByHand") { run { model.beginManual() } }
        }
        Phase.CHOOSING -> {
            if (model.chosen != null) {
                model.message?.let { Problem(it, Modifier.fillMaxWidth()) }
                SetupProminent(L("Add"), "devices.add", enabled = model.address.isNotBlank()) {
                    if (model.confirmManual()) run { model.add() }
                }
            }
            // An owner who began by hand, and picked nothing, leaves.
            // From a list opened beside a look, Back returns to the look.
            SetupQuiet(L("Back"), "devices.back") { if (model.backLooksAgain) run { model.start() } else model.back() }
        }
        Phase.FAILED -> {
            SetupProminent(L("Try again"), "devices.again") { run { model.start() } }
            SetupQuiet(L("Add a device by hand"), "devices.addByHand") { run { model.beginManual() } }
            AssistantLink()
            SetupQuiet(L("Set up later"), "devices.later", action = onDone)
        }
    }
}

@Composable
internal fun SetupProminent(words: String, tag: String, enabled: Boolean = true, action: () -> Unit) {
    GlassButton(onClick = action, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag), prominent = true, enabled = enabled) {
        // The words change in place: Add, Trying…, Adding….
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

/** The picture for what a device reads, by what matters most. */
private fun symbol(reads: List<String>): ImageVector = when {
    "pv" in reads -> NodeSymbols.of(NodeLook.Symbol.SUN)
    "battery" in reads -> NodeSymbols.of(NodeLook.Symbol.BATTERY_75)
    "ev" in reads -> DeviceSymbols.charger
    "meter" in reads -> DeviceSymbols.gauge
    else -> DeviceSymbols.chip
}

/**
 * The pictures Now's nodes have no twin for, drawn for FTW on a 24 unit
 * grid as `Symbol` draws its own: the iPhone's "ev.charger.fill",
 * "gauge.with.dots.needle.67percent" and "cpu". SF Symbols do not ship on
 * Android. Each takes the tint beside it and is built once.
 */
private object DeviceSymbols {
    val charger: ImageVector by lazy {
        vector(
            fill = listOf("M6.2,3h6.6a1.7,1.7 0 0 1 1.7,1.7V20H4.5V4.7A1.7,1.7 0 0 1 6.2,3Z M10.4,6.6L7.4,11.9h2.2l-0.8,3.9l3.2,-5.4h-2.2Z"),
            stroke = listOf("M3,20.6h13", "M14.5,11.5h1.3a1.7,1.7 0 0 1 1.7,1.7v3.6a1.5,1.5 0 0 0 3,0V8.9l-2.2,-2.4"),
        )
    }
    val gauge: ImageVector by lazy {
        vector(
            fill = listOf(dot(6.6, 12.0, 0.9), dot(8.2, 8.2, 0.9), dot(12.0, 6.6, 0.9), dot(17.4, 12.0, 0.9), dot(12.0, 12.0, 1.5)),
            stroke = listOf("M3,12a9,9 0 1 0 18,0a9,9 0 1 0 -18,0Z", "M12,12L15.2,8.8"),
        )
    }
    val chip: ImageVector by lazy {
        vector(
            fill = listOf("M10,10h4v4h-4Z"),
            stroke = listOf(
                "M8.5,7h7a1.5,1.5 0 0 1 1.5,1.5v7a1.5,1.5 0 0 1 -1.5,1.5h-7A1.5,1.5 0 0 1 7,15.5v-7A1.5,1.5 0 0 1 8.5,7Z",
                "M9,3.5v3.5M12,3.5v3.5M15,3.5v3.5M9,17v3.5M12,17v3.5M15,17v3.5M3.5,9h3.5M3.5,12h3.5M3.5,15h3.5M17,9h3.5M17,12h3.5M17,15h3.5",
            ),
        )
    }

    private fun vector(fill: List<String>, stroke: List<String>): ImageVector {
        val b = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        // The tint replaces the colour; black only gives the shape.
        for (d in fill) b.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd)
        for (d in stroke) {
            b.addPath(
                pathData = addPathNodes(d), stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }
        return b.build()
    }

    /** A dot as path text. */
    private fun dot(cx: Double, cy: Double, r: Double): String = "M${f(cx - r)},${f(cy)}a${f(r)},${f(r)} 0 1 0 ${f(2 * r)},0a${f(r)},${f(r)} 0 1 0 ${f(-2 * r)},0Z"

    private fun f(v: Double): String = "%.2f".format(Locale.ROOT, v)
}

/** A point of light going round a fine ring, as pairing looks for a box. Still with "Remove animations". */
@Composable
private fun SearchRing(modifier: Modifier = Modifier) {
    val still = rememberReduceMotion()
    // Read in the draw phase alone: a frame redraws the ring and recomposes nothing.
    val turn = if (still) {
        null
    } else {
        rememberInfiniteTransition(label = "search").animateFloat(0f, 1f, infiniteRepeatable(tween(TURN_MS, easing = LinearEasing)), label = "turn")
    }
    val line = Theme.hairline
    val light = Theme.solar
    Canvas(modifier) {
        val radius = (size.minDimension - 1.5.dp.toPx()) / 2
        drawCircle(line, radius, style = Stroke(1.dp.toPx()))
        rotate(-90f + 360f * (turn?.value ?: 0f)) {
            drawArc(
                brush = Brush.sweepGradient(
                    0f to light.copy(alpha = 0f), ARC to light.copy(alpha = 0.9f), 0.6f to light.copy(alpha = 0.9f),
                    0.6f to light.copy(alpha = 0f), 1f to light.copy(alpha = 0f),
                    center = center,
                ),
                startAngle = 0f,
                sweepAngle = 360f * ARC,
                useCenter = false,
                topLeft = center - Offset(radius, radius),
                size = Size(radius * 2, radius * 2),
                style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

/**
 * A pretend box for the emulator's device setup: it looks for two seconds
 * and finds a meter, a hybrid inverter, a charger and a port nobody
 * recognises. The meter and the charger answer at once; the hybrid on the
 * second try. The iPhone keeps its own to debug builds and opens it with
 * `-FTWDeviceSetup pretend`; this one points the app at no server and no
 * key, as the launch extras do, and waits for the extra that opens it.
 */
internal class PretendSetupBox : DeviceSetupBox {
    private var lookedAtMs: Long? = null
    private var tries = 0
    private val added = mutableListOf<String>()
    private var turnedOnAtMs: Long? = null

    override suspend fun call(method: ApiMethod, path: String, body: JsonElement?): JsonElement? {
        delay(300)
        return when {
            method == ApiMethod.POST && path == "/api/discovery" -> {
                lookedAtMs = SystemClock.elapsedRealtime()
                buildJsonObject { put("state", "scanning") }
            }
            method == ApiMethod.GET && path == "/api/discovery" -> {
                val looked = lookedAtMs
                if (looked == null || SystemClock.elapsedRealtime() - looked <= 2_000) return buildJsonObject { put("state", "scanning") }
                buildJsonObject {
                    put("state", "done")
                    put("site_meter", false)
                    putJsonArray("devices") {
                        add(device("192.168.1.21", "Grid meter", maker = "Eastron", model = "SDM630", reads = listOf("meter")))
                        add(device("192.168.1.20", "Hybrid inverter", maker = "Sungrow", model = "SH10RT", reads = listOf("meter", "pv", "battery")))
                        add(device("192.168.1.23", "EV charger", maker = "Garo", model = null, reads = listOf("ev")))
                        add(
                            buildJsonObject {
                                put("ip", "192.168.1.30")
                                put("port", 502)
                                put("protocol", "modbus")
                            },
                        )
                    }
                }
            }
            method == ApiMethod.POST && path == "/api/drivers/test" -> {
                delay(1_200)
                val name = body?.get("name")?.string ?: ""
                if (name == "hybrid") {
                    tries += 1
                    if (tries == 1) return buildJsonObject { put("ok", false) }
                    return tried("pv", 3_420)
                }
                if (name == "huawei" || name == "solis") return tried("pv", 2_400)
                tried(if (name == "garo") "ev" else "meter", -640)
            }
            method == ApiMethod.GET && path == "/api/drivers/catalog" -> catalog()
            method == ApiMethod.POST && path == "/api/devices/add" -> {
                added += body?.get("driver")?.get("name")?.string ?: ""
                buildJsonObject { put("status", "ok") }
            }
            path == "/api/setup/plan" -> {
                if (method == ApiMethod.POST) turnedOnAtMs = SystemClock.elapsedRealtime()
                val since = turnedOnAtMs?.let { SystemClock.elapsedRealtime() - it }
                buildJsonObject {
                    put("state", if (since == null) "off" else if (since < 4_000) "working" else "on")
                    put("site_meter", true)
                    putJsonArray("devices") {
                        // The hybrid is the one FTW can control.
                        if ("hybrid" in added) {
                            add(
                                buildJsonObject {
                                    put("driver", "hybrid")
                                    put("name", "Hybrid inverter")
                                    put("capacity_wh", 0)
                                },
                            )
                        }
                    }
                }
            }
            path == "/api/prices/zones" -> buildJsonObject {
                putJsonArray("zones") {
                    for ((code, country, place) in listOf(Triple("FI", "Finland", ""), Triple("NO1", "Norway", "Oslo"), Triple("SE3", "Sweden", "Stockholm"), Triple("SE4", "Sweden", "Malmö"))) {
                        add(
                            buildJsonObject {
                                put("code", code)
                                put("country", country)
                                put("name", if (place.isEmpty()) country else "$country — $place")
                            },
                        )
                    }
                }
            }
            else -> null
        }
    }

    /** Huawei and Solis, as `GET /api/drivers/catalog` lists them, so the manual path can be walked on this pretend box. */
    private fun catalog(): JsonElement = buildJsonObject {
        putJsonArray("entries") {
            add(catalogEntry("huawei", "Huawei SUN2000 Hybrid Inverter", "Huawei", listOf("meter", "pv", "battery"), readOnly = true, hint = "Ask your installer to set Modbus TCP on the SDongle to Enable (unrestricted) in FusionSolar."))
            add(catalogEntry("solis", "Solis hybrid inverter", "Ginlong Solis", listOf("meter", "pv", "battery"), readOnly = false, hint = "Fit an S2-WL-ST Wi-Fi/LAN logger and connect its LAN port to your router; it serves Modbus TCP on port 502."))
            add(catalogEntry("sungrow", "Sungrow hybrid inverter", "Sungrow", listOf("meter", "pv", "battery"), readOnly = false, hint = null))
        }
    }

    private fun catalogEntry(id: String, name: String, maker: String, reads: List<String>, readOnly: Boolean, hint: String?): JsonElement =
        buildJsonObject {
            put("id", id)
            put("name", name)
            put("manufacturer", maker)
            put("path", "drivers/$id.lua")
            put("filename", "$id.lua")
            putJsonArray("protocols") { add("modbus") }
            putJsonArray("capabilities") { for (read in reads) add(read) }
            put("read_only", readOnly)
            put("version", "2.2.2")
            putJsonObject("connection_defaults") {
                put("port", 502)
                put("unit_id", 1)
            }
            if (hint != null) put("setup_hint", hint)
        }

    private fun tried(type: String, watts: Int): JsonElement = buildJsonObject {
        put("ok", true)
        putJsonArray("readings") {
            add(
                buildJsonObject {
                    put("type", type)
                    put("raw_w", watts)
                },
            )
        }
    }

    private fun device(ip: String, name: String, maker: String, model: String?, reads: List<String>): JsonElement {
        val id = name.split(" ").firstOrNull { it.isNotEmpty() }?.lowercase() ?: "device"
        return buildJsonObject {
            put("ip", ip)
            put("port", 502)
            put("protocol", "modbus")
            putJsonObject("suggestion") {
                put("name", name)
                put("manufacturer", maker)
                putJsonArray("capabilities") { for (read in reads) add(read) }
                putJsonObject("driver") {
                    put(
                        "name",
                        when (id) {
                            "grid" -> "meter"
                            "ev" -> "garo"
                            else -> id
                        },
                    )
                    put("lua", "$id.lua")
                }
                if (model != null) put("model", model)
            }
        }
    }
}

/** As wide as the iPhone's page reads, its padding counted. */
private val SETUP_PAGE = 520.dp

/** iOS's callout at its default size, which [Type] has no reader for but this screen. */
internal val CALLOUT: TextStyle = Type.subheadline.copy(fontSize = 16.sp)

/** The foot's text grows to about the iPhone's accessibility 1: 1.65 times. */
private const val FOOT_MOST = 1.65f

/** A part leaves in 0.12 s; the next waits 0.14 s and comes in over 0.3 s, a device over the spring's 0.35 s. */
private const val OUT_MS = 120
private const val IN_AFTER_MS = 140
private const val IN_MS = 300
private const val SLIDE_MS = 350
private const val READING_MS = 250
private const val LABEL_MS = 200

/** The light goes round in 2.6 s, over 0.24 of the ring. */
private const val TURN_MS = 2_600
private const val ARC = 0.24f

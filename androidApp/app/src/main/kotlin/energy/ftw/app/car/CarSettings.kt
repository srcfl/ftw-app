package energy.ftw.app.car

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.FooterText
import energy.ftw.app.Group
import energy.ftw.app.GroupedList
import energy.ftw.app.L
import energy.ftw.app.ListRow
import energy.ftw.app.SwitchRow
import energy.ftw.app.Symbol
import energy.ftw.app.TextRow
import energy.ftw.app.Type
import energy.ftw.charts.Theme
import energy.ftw.kit.format.CarCharge
import energy.ftw.kit.format.CarText
import energy.ftw.kit.format.CarWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.shownName
import energy.ftw.kit.state.CarsModel
import energy.ftw.kit.state.LoadpointsModel
import energy.ftw.wire.protocol.Car
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToLong

// The owner's cars, in Settings: the twin of appleApp/FTW/Car/CarSettings.swift.

/**
 * The owner's cars, in Settings: each with its level, into its own page;
 * and a way to add one. The box keeps the list; each change is one
 * command, and the list is read again after it.
 */
@Composable
internal fun CarsSettingsView(cars: CarsModel, open: (String) -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(cars) {
        cars.activate()
        onDispose { cars.deactivate() }
    }
    GroupedList {
        item {
            Group(
                rows = cars.ordered.map { car ->
                    @Composable {
                        ListRow(car.shownName, subtitle = line(cars, car), chevron = true, modifier = Modifier.testTag("settings.car.${car.id}")) { open(car.id) }
                    }
                } + if (cars.cars.isEmpty()) listOf<@Composable () -> Unit> { TextRow(C("No car yet"), color = Theme.ink2) } else emptyList(),
                footer = {
                    FooterText(if (cars.canEdit) C("The cars FTW plans for. Each keeps its own level, goal and sources.") else C("Only the home's owner can change the cars."))
                },
            )
        }
        if (cars.canEdit) {
            item {
                val edit = cars.edit[CarsModel.NEW_CAR_KEY]
                Group(
                    rows = listOf<@Composable () -> Unit> {
                        ListRow(C("Add a car"), symbol = Symbol.PLUS, modifier = Modifier.testTag("settings.cars.add")) { adding = true }
                    },
                    footer = edit?.let { e -> { FooterText(CarsModel.editText(e), color = if (e is CarsModel.Edit.Failed) Theme.alarm else Theme.ink2) } },
                )
            }
        }
    }
    if (adding) AddCarView(cars) { adding = false }
}

/** "72 % · from the car · 1 h ago · On Easee" */
private fun line(cars: CarsModel, car: Car): String {
    val parts = mutableListOf<String>()
    val level = cars.level(car)
    parts += if (level != null) CarText.percent(level) + " · " + CarText.origin(level, cars.minuteMs, cars.zone) else C("Level unknown")
    parts += cars.charger(of = car)?.let { CarWords.format("On %@", CarText.chargerName(it)) } ?: C("Not plugged in")
    return parts.joinToString(" · ")
}

/**
 * One car: its goal, its name, its battery, the sources that report its
 * level, and removing it. The goal opens the same editor as the car view,
 * for a car that is away too. Name, battery and charging power go together
 * with Save; a source goes at once.
 */
@Composable
internal fun CarSettingsView(cars: CarsModel, id: String, back: () -> Unit) {
    val car = cars.car(id)
    if (car == null) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(C("FTW no longer has this car."), style = Type.body, color = Theme.ink2)
        }
        return
    }
    var name by rememberSaveable(id) { mutableStateOf(car.name) }
    var kWh by rememberSaveable(id) { mutableDoubleStateOf(car.capacityWh / 1000) }
    var maxW by rememberSaveable(id) { mutableIntStateOf(CarCharge(car).maxW) }
    var phases by rememberSaveable(id) { mutableIntStateOf(CarCharge(car).phases) }
    var confirmingRemove by remember { mutableStateOf(false) }
    var editingGoal by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val canEdit = cars.canEdit
    val choices = cars.sourceChoices(car)
    val trimmed = name.trim()
    // Only what changed goes to the box, so a rename never rewrites the
    // battery size.
    val newName = if (trimmed != car.name) trimmed else null
    val newWh = (kWh * 1000).roundToLong().toDouble().takeIf { it != Math.round(car.capacityWh).toDouble() }
    val newCharge = CarCharge(maxW, phases).takeIf { it != CarCharge(car) }
    val valid = trimmed.isNotEmpty() && (newWh?.let { it / 1000 in CAR_SIZE } ?: true)
    val edit = cars.edit[car.id]
    GroupedList {
        item {
            val save = cars.goalSave[car.id]
            Group(
                header = L("Goal"),
                rows = listOf<@Composable () -> Unit> {
                    ListRow(goalLine(cars, car), chevron = cars.canControl, enabled = cars.canControl, modifier = Modifier.testTag("car.settings.goal")) { editingGoal = true }
                },
                footer = if (cars.staleNote != null || (save != null && !editingGoal)) {
                    {
                        // A goal from the cache or a read that failed is the
                        // box's last word, dated, as the car view says it.
                        cars.staleNote?.let { FooterText(it, color = Theme.alarm) }
                        if (save != null && !editingGoal) FooterText(LoadpointsModel.goalText(save), color = if (save is LoadpointsModel.GoalSave.Failed) Theme.alarm else Theme.ink2)
                    }
                } else {
                    null
                },
            )
        }
        item {
            Group(header = C("Name"), rows = listOf<@Composable () -> Unit> { NameField(name, canEdit) { name = it } })
        }
        item {
            Group(header = C("Battery size"), rows = listOf<@Composable () -> Unit> { CarSize(kWh, canEdit) { kWh = it } })
        }
        item {
            Group(rows = listOf<@Composable () -> Unit> {
                ChargeRow(CarCharge(maxW, phases), canEdit, CarCharge(car)) {
                    maxW = it.maxW
                    phases = it.phases
                }
            })
        }
        if (canEdit) {
            item {
                Group(
                    rows = listOf<@Composable () -> Unit> {
                        ListRow(
                            L("Save"),
                            titleColor = Theme.ink,
                            bold = true,
                            enabled = (newName != null || newWh != null || newCharge != null) && valid && edit != CarsModel.Edit.Saving,
                            modifier = Modifier.testTag("car.settings.save"),
                        ) { scope.launch { cars.update(car, name = newName, capacityWh = newWh, charge = newCharge) } }
                    },
                    footer = edit?.let { e -> { FooterText(CarsModel.editText(e), color = if (e is CarsModel.Edit.Failed) Theme.alarm else Theme.ink2) } },
                )
            }
        }
        item {
            Group(
                header = C("Level sources"),
                rows = choices.map { source ->
                    @Composable {
                        SwitchRow(source, checked = source in car.sources, enabled = canEdit && edit != CarsModel.Edit.Saving) { on ->
                            val next = if (on) car.sources + source else car.sources.filter { it != source }
                            scope.launch { cars.update(car, sources = next) }
                        }
                    }
                } + if (choices.isEmpty()) listOf<@Composable () -> Unit> { TextRow(C("No source reports this car's level yet."), color = Theme.ink2) } else emptyList(),
                footer = if (car.sources.isEmpty() && choices.isNotEmpty()) ({ FooterText(C("No source reports this car's level yet.")) }) else null,
            )
        }
        if (canEdit) {
            item {
                Group(rows = listOf<@Composable () -> Unit> {
                    ListRow(C("Remove this car"), titleColor = Theme.alarm, modifier = Modifier.testTag("car.settings.remove")) { confirmingRemove = true }
                })
            }
        }
    }
    if (editingGoal) GoalEditor(cars, car, cars.zone) { editingGoal = false }
    if (confirmingRemove) {
        AlertDialog(
            onDismissRequest = { confirmingRemove = false },
            containerColor = Theme.raised,
            title = { Text(CarWords.format("Remove %@?", car.shownName), color = Theme.ink) },
            text = { Text(C("FTW forgets the car and its goal. A session on it becomes a visitor's."), color = Theme.ink2) },
            confirmButton = {
                TextButton({
                    confirmingRemove = false
                    scope.launch {
                        cars.remove(car)
                        if (cars.edit[car.id] == CarsModel.Edit.Removed) back()
                    }
                }) { Text(C("Remove"), color = Theme.alarm) }
            },
            dismissButton = { TextButton({ confirmingRemove = false }) { Text(C("Cancel"), color = Theme.ink) } },
        )
    }
}

/** The goal as the car view says it, or that there is none. */
private fun goalLine(cars: CarsModel, car: Car): String {
    val goal = car.goal ?: return L("No goal yet. Without one, FTW only charges from spare solar.")
    val s = CarsModel.schedule(goal, cars.minuteMs, cars.zone)
    return EVText.goal(s, instant(cars.minuteMs), cars.zone)
}

/** A new car: a name, its battery and its charging power. The phone mints its id, the same on every box its owner has. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddCarView(cars: CarsModel, dismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var kWh by rememberSaveable { mutableDoubleStateOf(60.0) }
    var maxW by rememberSaveable { mutableIntStateOf(0) }
    var phases by rememberSaveable { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet, containerColor = Theme.ground, contentColor = Theme.ink) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(dismiss) { Text(C("Cancel"), style = Type.body, color = Theme.ink) }
            Text(C("Add a car"), style = Type.headline, color = Theme.ink, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (saving) {
                CircularProgressIndicator(Modifier.padding(horizontal = 20.dp).size(22.dp), color = Theme.ink, strokeWidth = 2.dp)
            } else {
                TextButton({
                    scope.launch {
                        saving = true
                        cars.add(name = name, capacityWh = Math.round(kWh * 1000).toDouble(), charge = CarCharge(maxW, phases))
                        saving = false
                        if (cars.edit[CarsModel.NEW_CAR_KEY] == CarsModel.Edit.Saved) dismiss()
                    }
                }, enabled = name.isNotBlank() && kWh in CAR_SIZE, modifier = Modifier.testTag("car.add.save")) {
                    Text(C("Add"), style = Type.body.copy(fontWeight = FontWeight.SemiBold), color = if (name.isNotBlank() && kWh in CAR_SIZE) Theme.ink else Theme.ink3)
                }
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Group(header = C("Name"), rows = listOf<@Composable () -> Unit> { NameField(name, true, C("New car")) { name = it } })
            Group(header = C("Battery size"), rows = listOf<@Composable () -> Unit> { CarSize(kWh, true) { kWh = it } })
            Group(rows = listOf<@Composable () -> Unit> {
                ChargeRow(CarCharge(maxW, phases), enabled = true) {
                    maxW = it.maxW
                    phases = it.phases
                }
            })
            val failed = cars.edit[CarsModel.NEW_CAR_KEY] as? CarsModel.Edit.Failed
            if (failed != null && !saving) Group(rows = listOf<@Composable () -> Unit> { TextRow(failed.reason, color = Theme.alarm) })
        }
    }
}

@Composable
private fun NameField(name: String, enabled: Boolean, placeholder: String = C("Name"), set: (String) -> Unit) {
    BasicTextField(
        name,
        set,
        enabled = enabled,
        singleLine = true,
        textStyle = Type.body.copy(color = if (enabled) Theme.ink else Theme.ink2),
        cursorBrush = SolidColor(Theme.ink),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).testTag("car.settings.name"),
        decorationBox = { inner ->
            if (name.isEmpty()) Text(placeholder, style = Type.body, color = Theme.ink3)
            inner()
        },
    )
}

/**
 * The most the car's own charger takes, as a menu. [current] is what the box
 * holds, which stays a choice when it is none of the usual ones.
 */
@Composable
private fun ChargeRow(charge: CarCharge, enabled: Boolean, current: CarCharge = CarCharge.unset, set: (CarCharge) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Box {
        ListRow(
            C("Charges at most"),
            value = charge.label,
            enabled = enabled,
            trailing = { Icon(Symbol.UP_DOWN.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(16.dp)) },
            modifier = Modifier.testTag("car.settings.charge"),
        ) { picking = true }
        DropdownMenu(picking, onDismissRequest = { picking = false }, containerColor = Theme.raised) {
            for (c in CarCharge.choices(current)) {
                DropdownMenuItem(
                    text = { Text(c.label, style = Type.body, color = Theme.ink) },
                    leadingIcon = {
                        if (c == charge) Icon(Symbol.CHECK.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(18.dp)) else Spacer(Modifier.size(18.dp))
                    },
                    onClick = {
                        picking = false
                        set(c)
                    },
                )
            }
        }
    }
}

/** A battery's size in kWh with one decimal, as Core takes it: from 1 to 300 kWh. */
@Composable
private fun CarSize(kWh: Double, enabled: Boolean, set: (Double) -> Unit) {
    var text by remember { mutableStateOf(kwhText(kWh)) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Bottom) {
        BasicTextField(
            text,
            { t ->
                text = t
                t.replace(',', '.').toDoubleOrNull()?.let(set)
            },
            enabled = enabled,
            singleLine = true,
            textStyle = Theme.figure(22.sp).copy(color = if (enabled) Theme.ink else Theme.ink2),
            cursorBrush = SolidColor(Theme.ink),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            modifier = Modifier.widthIn(min = 40.dp, max = 120.dp).testTag("car.settings.kwh"),
        )
        Spacer(Modifier.size(6.dp))
        Text("kWh", style = Type.headline, color = Theme.ink2)
        Spacer(Modifier.weight(1f))
        if (kWh !in CAR_SIZE) Text("1–300", style = Type.footnote, color = Theme.alarm)
    }
}

/** "60" or "52.5": one decimal at most, as the iPhone's field shows it. */
private fun kwhText(kWh: Double): String {
    val r = Math.round(kWh * 10) / 10.0
    return if (r == Math.floor(r)) r.toLong().toString() else String.format(Locale.ROOT, "%.1f", r)
}

/** From a small plug-in hybrid to a large truck. */
private val CAR_SIZE = 1.0..300.0

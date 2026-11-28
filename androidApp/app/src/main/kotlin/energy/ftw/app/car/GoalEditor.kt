package energy.ftw.app.car

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.L
import energy.ftw.app.Symbol
import energy.ftw.app.Type
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.format.Loadpoint
import energy.ftw.kit.state.CarsModel
import energy.ftw.kit.state.LoadpointsModel
import energy.ftw.wire.protocol.Car
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

/**
 * The goal: how full, by when, on which days. One Save, one command: the
 * charger's schedule on a box without cars, the car's own goal on one with
 * them. The time is set and shown on the household clock, the one the box
 * keeps. The twin of appleApp/FTW/Car/GoalEditor.swift; the iPhone's sheet
 * is Android's bottom sheet, its wheel the system's time picker.
 */
internal enum class Repeat { WEEKDAYS, EVERY_DAY, WEEKENDS, ONCE, CUSTOM }

/** Swift's `GoalEditor.Days`: a choice, and the mask a custom one keeps. */
internal data class Days(val repeat: Repeat, val custom: Int = 0) {
    val recurring: Boolean get() = repeat != Repeat.ONCE

    val mask: Int
        get() = when (repeat) {
            Repeat.WEEKDAYS -> 0b0011111
            Repeat.EVERY_DAY, Repeat.ONCE -> 0x7f
            Repeat.WEEKENDS -> 0b1100000
            Repeat.CUSTOM -> custom
        }

    val label: String
        get() = when (repeat) {
            Repeat.WEEKDAYS -> L("Weekdays")
            Repeat.EVERY_DAY -> L("Every day")
            Repeat.WEEKENDS -> L("Weekends")
            Repeat.ONCE -> L("Once")
            Repeat.CUSTOM -> EVText.days(custom).let { it.take(1).uppercase() + it.drop(1) }
        }

    companion object {
        fun of(recurring: Boolean, mask: Int): Days {
            if (!recurring) return Days(Repeat.ONCE)
            return when (mask and 0x7f) {
                0, 0x7f -> Days(Repeat.EVERY_DAY)
                0b0011111 -> Days(Repeat.WEEKDAYS)
                0b1100000 -> Days(Repeat.WEEKENDS)
                else -> Days(Repeat.CUSTOM, mask and 0x7f)
            }
        }
    }
}

/** A charger's goal, on a box without cars or for a car it cannot name. */
@Composable
internal fun GoalEditor(model: LoadpointsModel, lp: Loadpoint, dismiss: () -> Unit) {
    GoalEditor(
        lp.schedule, model.zone, state = { model.goalSave[lp.id] },
        save = { pct, clock, recurring, days -> model.saveGoal(lp, socPct = pct, clock = clock, recurring = recurring, days = days, zone = model.zone) },
        remove = { model.removeGoal(lp) },
        dismiss = dismiss,
    )
}

/** A car's own goal, used wherever it is plugged in. */
@Composable
internal fun GoalEditor(cars: CarsModel, car: Car, zone: ZoneId, dismiss: () -> Unit) {
    GoalEditor(
        car.goal?.let { CarsModel.schedule(it, System.currentTimeMillis().toDouble(), zone) }, zone, state = { cars.goalSave[car.id] },
        save = { pct, clock, recurring, days ->
            cars.saveGoal(car, socPct = pct, clock = clock, recurring = recurring, days = days, finishAtLimit = car.goal?.finishAtLimit == true && pct >= 100)
        },
        remove = { cars.removeGoal(car) },
        dismiss = dismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GoalEditor(
    s: Loadpoint.Schedule?,
    zone: ZoneId,
    state: () -> LoadpointsModel.GoalSave?,
    save: suspend (Double, Int, Boolean, Int) -> Unit,
    remove: suspend () -> Unit,
    dismiss: () -> Unit,
) {
    val hasGoal = s != null
    val now = remember { Instant.now() }
    var socPct by remember { mutableDoubleStateOf(s?.let { if (it.finishAtVehicleLimit) 100.0 else it.socPct } ?: EVText.suggestedGoal.socPct) }
    val clock0 = remember { s?.let { EVText.goalClock(it, now, zone) } ?: EVText.suggestedGoal.clock }
    val time = rememberTimePickerState(initialHour = clock0 / 60, initialMinute = clock0 % 60, is24Hour = true)
    var days by remember { mutableStateOf(s?.let { Days.of(it.recurring, it.days) } ?: Days(Repeat.WEEKDAYS)) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clock = time.hour * 60 + time.minute
    val choices = buildList {
        if (days.repeat == Repeat.CUSTOM) add(days)
        addAll(listOf(Days(Repeat.WEEKDAYS), Days(Repeat.EVERY_DAY), Days(Repeat.WEEKENDS), Days(Repeat.ONCE)))
    }
    val failure = (state() as? LoadpointsModel.GoalSave.Failed)?.takeIf { !saving }?.help
    // The goal as it will read on the car view.
    val preview = EVText.goal(
        Loadpoint.Schedule(socPct, 0, clock, 0.0, days.recurring, if (days.repeat == Repeat.EVERY_DAY) 0 else days.mask, false),
        Instant.now(),
        zone,
    )

    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet, containerColor = Theme.ground, contentColor = Theme.ink, modifier = Modifier.testTag("goal.editor")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(dismiss) { Text(L("Cancel"), style = Type.body, color = Theme.ink) }
            Text(L("Goal"), style = Type.headline, color = Theme.ink, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (saving) {
                CircularProgressIndicator(Modifier.padding(horizontal = 20.dp).size(22.dp), color = Theme.ink, strokeWidth = 2.dp)
            } else {
                TextButton({
                    scope.launch {
                        saving = true
                        save(socPct, clock, days.recurring, days.mask)
                        saving = false
                        if (state() == LoadpointsModel.GoalSave.Saved) dismiss()
                    }
                }, modifier = Modifier.testTag("goal.save")) { Text(L("Save"), style = Type.body.copy(fontWeight = FontWeight.SemiBold), color = Theme.ink) }
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Section(L("Charge to")) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(AppWords.percent(socPct), style = Theme.figure(22.sp), color = Theme.ink, modifier = Modifier.weight(1f))
                    Stepper(socPct, { socPct = it })
                }
            }
            Section(L("Ready by")) {
                TimePicker(
                    time,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    colors = TimePickerDefaults.colors(
                        clockDialColor = Theme.ground, selectorColor = Theme.ink, containerColor = Theme.raised,
                        timeSelectorSelectedContainerColor = Theme.ink, timeSelectorSelectedContentColor = Theme.ground,
                        timeSelectorUnselectedContainerColor = Theme.ground, timeSelectorUnselectedContentColor = Theme.ink,
                        clockDialSelectedContentColor = Theme.ground, clockDialUnselectedContentColor = Theme.ink,
                    ),
                )
            }
            Section(L("Repeat")) {
                choices.forEachIndexed { i, d ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(d == days, role = Role.RadioButton) { days = d }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(d.label, style = Type.body, color = Theme.ink, modifier = Modifier.weight(1f))
                        if (d == days) Icon(Symbol.CHECK.vector, contentDescription = null, tint = Theme.ink, modifier = Modifier.size(20.dp))
                    }
                }
            }
            Section(null) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(preview, style = Type.subheadline, color = Theme.ink2)
                    if (failure != null) Text(failure, style = Type.subheadline, color = Theme.alarm)
                }
            }
            if (hasGoal) {
                Section(null) {
                    TextButton({
                        scope.launch {
                            saving = true
                            remove()
                            saving = false
                            if (state() == LoadpointsModel.GoalSave.Removed) dismiss()
                        }
                    }, enabled = !saving, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        Text(L("Remove goal"), style = Type.body, color = Theme.alarm, modifier = Modifier.weight(1f))
                    }
                }
            }
            Spacer(Modifier.size(16.dp))
        }
    }
}

/** One group of the form, its rows raised: the iPhone's `Form` section. */
@Composable
private fun Section(header: String?, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (header != null) Text(header.uppercase(), style = Type.footnote, color = Theme.ink2, modifier = Modifier.padding(start = 16.dp))
        Surface(color = Theme.raised, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) { Column { content() } }
    }
}

/** 10 to 100 % in steps of five: the iPhone's Stepper. */
@Composable
private fun Stepper(value: Double, set: (Double) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ set(max(10.0, value - 5)) }, enabled = value > 10) {
            Icon(Symbol.MINUS.vector, contentDescription = AppWords.percent(max(10.0, value - 5)), tint = if (value > 10) Theme.ink else Theme.ink3)
        }
        IconButton({ set(min(100.0, value + 5)) }, enabled = value < 100) {
            Icon(Symbol.PLUS.vector, contentDescription = AppWords.percent(min(100.0, value + 5)), tint = if (value < 100) Theme.ink else Theme.ink3)
        }
    }
}

package energy.ftw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import energy.ftw.charts.Theme
import energy.ftw.kit.state.PlanSetupModel
import kotlinx.coroutines.launch

/**
 * "Turn on the plan": three answers and one button, after the devices, in a
 * home with a battery FTW can control. The twin of
 * appleApp/FTW/UI/PlanSetupView.swift.
 */
@Composable
internal fun PlanSetupView(plan: PlanSetupModel, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(plan.isOn) { if (plan.isOn) onDone() }
    val shape = RoundedCornerShape(Theme.radius)
    SetupPage(
        title = L("Turn on the plan"),
        foot = {
            SetupProminent(if (plan.turningOn) L("Turning on…") else L("Turn on the plan"), "plan.turnOn", enabled = plan.ready && !plan.turningOn) {
                scope.launch { plan.turnOn() }
            }
            SetupQuiet(L("Later"), "plan.later", enabled = !plan.turningOn, action = onDone)
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(L("FTW charges your battery when power is cheap and uses it when power costs more."), style = Type.body, color = Theme.ink2)
            Column(Modifier.fillMaxWidth().background(Theme.raised, shape).border(1.dp, Theme.hairline, shape)) {
                Choice(L("Price area"), plan.area?.label, "plan.area", !plan.turningOn, listOf(plan.homeAreas, plan.otherAreas), { it.label }) { plan.area = it }
                Line()
                Choice(L("Main fuse"), plan.fuse?.label, "plan.fuse", !plan.turningOn, PlanSetupModel.FUSES.groupBy { it.phases }.values.toList(), { it.label }) { plan.fuse = it }
                for (battery in plan.batteries) {
                    Line()
                    // With one battery there is nothing to tell apart.
                    Size(if (plan.batteries.size == 1) L("Battery") else battery.name, battery.size, "plan.size.${battery.driver}", !plan.turningOn) { plan.size(battery.driver, it) }
                }
            }
            val note = if (plan.turningOn) {
                L("The box saves this and restarts. It takes about half a minute.")
            } else {
                L("Your network contract says which fuse you have. FTW never sells from the battery unless you allow it.")
            }
            Text(note, style = Type.footnote, color = Theme.ink2)
            plan.message?.let { Problem(it) }
        }
    }
}

@Composable
private fun Line() = HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = Theme.hairline)

/** One answer out of a menu, its groups with a line between them. */
@Composable
private fun <T> Choice(label: String, chosen: String?, tag: String, enabled: Boolean, groups: List<List<T>>, name: (T) -> String, choose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.DropdownList) { open = true }.heightIn(min = 56.dp).padding(horizontal = 16.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Type.body, color = Theme.ink, modifier = Modifier.weight(1f))
        Box {
            Text(chosen ?: L("Choose"), style = Type.body, color = if (chosen == null) Theme.ink3 else Theme.ink2)
            DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Theme.raised, modifier = Modifier.heightIn(max = 420.dp)) {
                groups.filter { it.isNotEmpty() }.forEachIndexed { i, group ->
                    if (i > 0) HorizontalDivider(thickness = 0.5.dp, color = Theme.hairline)
                    for (option in group) {
                        DropdownMenuItem(text = { Text(name(option), style = Type.body, color = Theme.ink) }, onClick = {
                            open = false
                            choose(option)
                        })
                    }
                }
            }
        }
        Icon(Symbol.CHEVRON_DOWN.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun Size(label: String, value: String, tag: String, enabled: Boolean, change: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Type.body, color = Theme.ink, modifier = Modifier.weight(1f))
        BasicTextField(
            value = value,
            onValueChange = change,
            enabled = enabled,
            singleLine = true,
            textStyle = Type.body.copy(color = Theme.ink, textAlign = TextAlign.End),
            cursorBrush = SolidColor(Theme.ink),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.widthIn(min = 64.dp, max = 110.dp).testTag(tag),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterEnd) {
                    if (value.isEmpty()) Text("0", style = Type.body, color = Theme.ink3)
                    field()
                }
            },
        )
        Text("kWh", style = Type.body, color = Theme.ink2)
    }
}

package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.opeka.core.route.ViewPreset
import app.opeka.core.route.ViewSetup
import app.opeka.core.route.ViewToggle

class ViewChoice(val setup: ViewSetup, val choose: (ViewPreset) -> Unit, val turn: (ViewToggle, on: Boolean) -> Unit)

/** How much the 3D view draws, and switches to find out what makes it slow (VIEW-14). */
@Composable
internal fun ViewSection(choice: ViewChoice) {
    SectionTitle("3D view")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((preset, title) in listOf(ViewPreset.HIGH to "High detail", ViewPreset.LOW to "Low detail")) {
            FilterChip(choice.setup.preset == preset, { choice.choose(preset) }, { Text(title) }, Modifier.heightIn(min = 48.dp))
        }
    }
    Dim("The view reduces detail automatically when the device gets slow or warm.")
    var isOpen by rememberSaveable { mutableStateOf(false) }
    OutlinedButton({ isOpen = !isOpen }) { Text(if (isOpen) "Hide debug switches" else "Debug switches") }
    if (choice.setup.off.isNotEmpty() && !isOpen) Dim("Turned off: ${choice.setup.off.size}")
    if (!isOpen) return
    Dim("Turn features off to see how they affect performance. Each ride saves its speed in a file on this device.")
    ViewToggle.entries.forEach { toggle ->
        val isOn = toggle !in choice.setup.off
        SwitchRow(toggle.title, isOn) { choice.turn(toggle, it) }
    }
}

@Composable
internal fun SwitchRow(title: String, isOn: Boolean, turn: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(isOn, role = Role.Switch, onValueChange = turn), Arrangement.SpaceBetween, Alignment.CenterVertically,
) {
    Text(title, Modifier.weight(1f))
    Switch(isOn, null)
}

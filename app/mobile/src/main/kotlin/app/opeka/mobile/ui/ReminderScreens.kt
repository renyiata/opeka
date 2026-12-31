package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class ReminderChoice(
    val isOn: Boolean = false,
    /** The user hasn't chosen yet, and Android needs their permission. */
    val asks: Boolean = false,
    /** The user wants reminders, but Android doesn't show them. */
    val isBlocked: Boolean = false,
    val choose: (Boolean) -> Unit = {},
)

private const val WHEN = "A short note at 8 am on days with a workout, and at 6 pm if one is left."

/** Offers reminders on Home until the user answers (UI-19). Android asks for its permission only after "Turn on". */
@Composable
fun ReminderCard(choose: (Boolean) -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        SectionTitle("Workout reminders")
        Text(WHEN)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ choose(true) }) { Text("Turn on") }
            OutlinedButton({ choose(false) }) { Text("No thanks") }
        }
    }
}

@Composable
fun ReminderSection(reminders: ReminderChoice) {
    SectionTitle("Workout reminders")
    SwitchRow("At 8 am and 6 pm", reminders.isOn, reminders.choose)
    Dim(WHEN)
    if (reminders.isBlocked) {
        Warning("Android blocks notifications from Opeka.")
        OutlinedButton({ reminders.choose(true) }) { Text("Open Android's settings") }
    }
}

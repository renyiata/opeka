package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.Equipment
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

private val BRAKE_TYPES = listOf("disc" to "Disc", "rim" to "Rim")

/** The parts of the bike, in the order they are shown. There is one of each. */
private val BIKE = listOf(Equipment.CHAIN to "Chain", Equipment.TIRES to "Tires", Equipment.BRAKES to "Brakes")

fun roadText(meters: Double): String = String.format(Locale.US, "%,d", Shown.units.road.fromStored(meters).roundToInt())

/** GEAR-1: a section of User stats. [open] gets an ID, or a kind for a new one. */
@Composable
fun EquipmentSection(log: LogUi, open: (String) -> Unit) {
    SectionTitle("Equipment")
    Dim("Your logs add the ${Shown.units.roadName}. The weekly review says when to check something.")
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 14.dp)) {
            log.shoes.forEach { (id, shoe) ->
                ValueRow(shoe.name, "${roadText(log.wearOf(id, shoe))} of ${roadText(shoe.lifespanM ?: 0.0)} ${Shown.units.road.label}") { open(id) }
            }
            BIKE.forEach { (kind, title) ->
                val part = log.part(kind)
                val value = part?.let { (id, it) ->
                    "${it.name}, " + if (kind == Equipment.BRAKES) BRAKE_TYPES.toMap()[it.brakeType].orEmpty().lowercase() else "${roadText(log.wearOf(id, it))} ${Shown.units.road.label}"
                }
                ValueRow(title, value) { open(part?.id ?: kind) }
            }
            if (log.part(Equipment.CHAIN)?.let { log.wear[it.id]?.needsWeight } == true) {
                Box(Modifier.padding(horizontal = 14.dp)) { Warning("Enter your weight, so that indoor rides count for the chain.") }
            }
        }
    }
    OutlinedButton({ open(Equipment.SHOE) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Add shoes") }
}

/** GEAR-1. [kind] is only needed for a new one. */
@Composable
fun EquipmentScreen(current: Saved<Equipment>?, kind: String, today: LocalDate, actions: LogActions, back: () -> Unit) {
    val shown = current?.record
    val isShoe = kind == Equipment.SHOE
    val isBrakes = kind == Equipment.BRAKES
    val title = BIKE.toMap()[kind] ?: "Shoes"
    Page(title, back) {
        val lifeBefore = shown?.lifespanM?.let(::typedRoad).orEmpty()
        val startBefore = shown?.startM?.let(::typedRoad).orEmpty()
        var name by rememberSaveable { mutableStateOf(shown?.name.orEmpty()) }
        var life by rememberSaveable { mutableStateOf(lifeBefore) }
        var start by rememberSaveable { mutableStateOf(startBefore) }
        var brakes by rememberSaveable { mutableStateOf(shown?.brakeType) }
        var deleting by rememberSaveable { mutableStateOf(false) }
        var replacing by rememberSaveable { mutableStateOf(false) }

        OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
        if (isShoe) NumberField("Estimated lifespan (${Shown.units.road.label})", life, 4) { life = it }
        if (isBrakes) {
            Choice(BRAKE_TYPES, brakes) { brakes = it ?: brakes }
            Dim("The type decides how to check the pads. They are checked together with the tires.")
        } else {
            val distance = Shown.units.roadName.replaceFirstChar { it.uppercase() }
            NumberField(if (current == null) "$distance so far" else "$distance when you added it", start, 5) { start = it }
            Dim(
                when (kind) {
                    Equipment.SHOE -> "Blank is 0. Runs you log with these shoes are added."
                    Equipment.CHAIN -> "Blank is 0. Every ride from today is added. Indoor ${Shown.units.roadName} are estimated from your power."
                    else -> "Blank is 0. Outdoor rides from today are added."
                }.takeIf { current == null } ?: "Your logs add the ${Shown.units.roadName} since then.",
            )
        }

        val lifespan = stored(life, lifeBefore, shown?.lifespanM)?.takeIf { it > 0 }
        val startM = stored(start, startBefore, shown?.startM) ?: 0.0
        val isComplete = name.isNotBlank() && (!isShoe || lifespan != null) && (!isBrakes || brakes != null)
        WideButton("Save", isComplete) {
            val part = Equipment(
                kind, name.trim(),
                lifespanM = lifespan.takeIf { isShoe },
                startM = if (isBrakes) 0.0 else startM,
                startDay = if (isShoe || isBrakes) null else shown?.startDay ?: today.toString(),
                brakeType = brakes.takeIf { isBrakes },
                // Another start makes an earlier check meaningless.
                checkedM = shown?.checkedM?.takeIf { shown.startM == startM },
            )
            if (current == null) actions.add(part) else actions.correct(current.id, part, current.record)
            back()
        }
        if (current != null) {
            if (!isShoe && !isBrakes) {
                OutlinedButton({ replacing = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("I replaced it") }
            }
            OutlinedButton({ deleting = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (isShoe) "Discard" else "Delete") }
        }
        if (replacing && current != null) {
            ReplaceDialog(current.record.name, { replacing = false }) {
                replacing = false
                actions.correct(current.id, current.record.replaced(today), current.record)
                back()
            }
        }
        if (deleting && current != null) {
            val (question, yes, no) = if (isShoe) Triple("Discard these shoes?", "Discard them", "Keep them") else Triple("Delete this entry?", "Delete it", "Keep it")
            DeleteDialog(question, GONE, { deleting = false }, yes, no) {
                deleting = false
                actions.delete(current.id)
                back()
            }
        }
    }
}

/** GEAR-6 */
val GONE get() = "Its name and ${Shown.units.roadName} are erased. Your workouts stay."

@Composable
fun ReplaceDialog(name: String, cancel: () -> Unit, replace: () -> Unit) = AlertDialog(
    onDismissRequest = cancel,
    title = { Text("Start again at 0 ${Shown.units.roadName}?") },
    text = { Text("$name counts as new from today. You can change the name in User stats.") },
    confirmButton = { Button(replace) { Text("Replaced") } },
    dismissButton = { TextButton(cancel) { Text("Cancel") } },
)

private fun typedRoad(meters: Double) = Shown.units.road.fromStored(meters).roundToInt().toString()

/** A text that still says what was shown keeps its exact value, because the display is rounded. */
private fun stored(typed: String, before: String, stored: Double?): Double? =
    if (typed == before) stored else typed.toDoubleOrNull()?.let(Shown.units.road::toStored)

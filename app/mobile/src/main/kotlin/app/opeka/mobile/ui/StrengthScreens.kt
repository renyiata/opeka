package app.opeka.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconToggleButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.opeka.core.load.EffortBlock
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.WeightUnit
import app.opeka.core.strength.WorkoutExercise
import app.opeka.core.uuidV7
import app.opeka.mobile.data.Exercise
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.StrengthWorkout
import kotlin.math.abs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The sets of a strength workout, to tick off (STR-15). An exercise can be swapped, skipped or added for today (STR-2). */
@Composable
fun StrengthFields(inputs: List<ExerciseInput>, exercises: List<Saved<Exercise>>, change: (List<ExerciseInput>) -> Unit) {
    // The ID of the exercise whose substitute is being chosen, or blank for an extra one.
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    val used = inputs.map { it.exercise.exerciseId }.toSet()
    val others = exercises.filter { it.id !in used }

    if (inputs.any { input -> input.sets.any { !it.done } }) {
        OutlinedButton({ change(inputs.map { it.allDone() }) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Tick every set") }
    }
    inputs.forEach { input ->
        fun replaceWith(new: ExerciseInput) = change(inputs.map { if (it === input) new else it })
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
                val exercise = input.exercise
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(exercise.name, style = MaterialTheme.typography.titleMedium)
                        Dim(if (exercise.skipped) "Skipped today" else exercise.targetText())
                    }
                    when {
                        exercise.skipped -> OutlinedButton({ replaceWith(input.notSkipped()) }) { Text("Do it") }
                        choosing != exercise.exerciseId -> OutlinedButton({ choosing = exercise.exerciseId }) { Text("Swap or skip") }
                    }
                }
                if (choosing == exercise.exerciseId && !exercise.skipped) {
                    Substitute(others, { choosing = null }, skip = { choosing = null; replaceWith(input.skipped()) }) { id, chosen ->
                        choosing = null
                        // After a second swap, it still replaces the one that was planned.
                        replaceWith(ExerciseInput.of(chosen.toDo(id, insteadOf = exercise.insteadOf ?: exercise.exerciseId, lower = exercise.lower)))
                    }
                } else {
                    input.sets.forEachIndexed { index, set -> SetRow(input, index, set) { replaceWith(input.with(index, it)) } }
                }
            }
        }
    }
    if (choosing == "") {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
                Text("Another exercise today", style = MaterialTheme.typography.titleMedium)
                Substitute(others, { choosing = null }, skip = null) { id, chosen ->
                    choosing = null
                    change(inputs + ExerciseInput.of(chosen.toDo(id)))
                }
            }
        }
    } else {
        OutlinedButton({ choosing = "" }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Add an exercise today") }
    }
}

@Composable
private fun SetRow(input: ExerciseInput, index: Int, set: SetInput, change: (SetInput) -> Unit) = Row(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val exercise = input.exercise
    Text("${index + 1}", Modifier.widthIn(min = 20.dp), color = Brick.dim)
    Box(Modifier.weight(1f)) {
        NumberField(if (exercise.kind == ExerciseKind.TIMED) "Seconds" else "Reps", set.count, 4) { change(set.copy(count = it)) }
    }
    if (exercise.kind == ExerciseKind.WEIGHT) {
        Box(Modifier.weight(1f)) {
            NumberField("Weight (${(exercise.weightUnit ?: WeightUnit.LB).label})", set.weight, 4, decimals = true) { change(set.copy(weight = it)) }
        }
    }
    OutlinedIconToggleButton(
        set.done,
        { change(set.copy(done = it)) },
        Modifier.semantics { contentDescription = "${exercise.name}, set ${index + 1} done" },
        colors = IconButtonDefaults.outlinedIconToggleButtonColors(checkedContainerColor = Brick.brick, checkedContentColor = Brick.onBrick),
    ) { if (set.done) BrickIcon(BrickIcons.check, null) }
}

/** A substitute for today only. A new exercise is saved with the workout. */
@Composable
private fun Substitute(
    others: List<Saved<Exercise>>,
    cancel: () -> Unit,
    skip: (() -> Unit)?,
    use: (String, Exercise) -> Unit,
) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable(stateSaver = ExerciseDraft.Saver) { mutableStateOf(ExerciseDraft()) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        others.sortedBy { it.record.name }.forEach { (id, exercise) ->
            FilterChip(chosen == id, { chosen = id }, { Text(exercise.name) }, Modifier.heightIn(min = 48.dp))
        }
        FilterChip(chosen == NEW, { chosen = NEW }, { Text("New exercise") }, Modifier.heightIn(min = 48.dp))
    }
    if (chosen == NEW) ExerciseFields(draft, Shown.units.weight) { draft = it }
    val found = if (chosen == NEW) draft.toExercise() else others.find { it.id == chosen }?.record
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ use(checkNotNull(chosen).takeIf { it != NEW } ?: uuidV7().toString(), checkNotNull(found)) }, enabled = found != null) {
            Text("Use it today")
        }
        if (skip != null) OutlinedButton(skip) { Text("Skip it today") }
        OutlinedButton(cancel) { Text("Cancel") }
    }
    Dim("To change it permanently, go to Settings > Strength exercises.")
}

private const val NEW = "new"

/** The usual step in pounds or seconds (STR-3). */
private const val USUAL_STEP = "5"

// The usual steps in kilograms (P36).
private const val USUAL_KG = 2.5
private const val USUAL_LIGHT_KG = 1.0
private const val LIGHT_BELOW_KG = 25

/** What the box says for the usual step. Blank for reps, which go by percent, and for kilograms, which go by the weight. */
private fun usualStep(kind: ExerciseKind, unit: WeightUnit?) =
    if (kind == ExerciseKind.TIMED || (kind == ExerciseKind.WEIGHT && unit != WeightUnit.KG)) USUAL_STEP else ""

/** For example "+5 lb after a successful week" (STR-10). */
fun Exercise.stepText(): String {
    val kilograms = weight.takeIf { kind == ExerciseKind.WEIGHT && weightUnit == WeightUnit.KG }?.let { if (it < LIGHT_BELOW_KG) USUAL_LIGHT_KG else USUAL_KG }
    val size = step ?: usualStep(kind, weightUnit).toDoubleOrNull() ?: kilograms
    return when {
        size == 0.0 -> "never changes"
        size == null -> if (kind == ExerciseKind.BODYWEIGHT) "+5% reps after a successful week" else "usual increase after a successful week"
        kind == ExerciseKind.WEIGHT -> "+${weightText(size, weightUnit)} after a successful week"
        else -> "+${plain(size)} ${if (kind == ExerciseKind.TIMED) "s" else if (size == 1.0) "rep" else "reps"} after a successful week"
    }
}

/** An exercise as typed. */
@Serializable
data class ExerciseDraft(
    val name: String = "",
    val kind: ExerciseKind = ExerciseKind.WEIGHT,
    val perSide: Boolean = false,
    val sets: String = "",
    /** Reps or seconds. */
    val count: String = "",
    val weight: String = "",
    /** How much to change at a time (STR-10). Blank is the usual step of its kind. */
    val step: String = usualStep(ExerciseKind.WEIGHT, Shown.units.weight),
) {
    /** Null if something is missing. [old] keeps its places and its unit. */
    fun toExercise(old: Exercise? = null): Exercise? {
        val timed = kind == ExerciseKind.TIMED
        val number = count.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val blank = old ?: Exercise("", kind, sets = 1)
        return blank.copy(
            name = name.trim().ifEmpty { return null },
            kind = kind,
            perSide = perSide,
            sets = sets.toIntOrNull()?.takeIf { it > 0 } ?: return null,
            reps = number.takeIf { !timed },
            holdS = number.takeIf { timed },
            weight = if (kind == ExerciseKind.WEIGHT) weight.toDoubleOrNull() ?: return null else null,
            weightUnit = (old?.weightUnit ?: Shown.units.weight).takeIf { kind == ExerciseKind.WEIGHT },
            step = if (step.isEmpty()) null else step.toDoubleOrNull() ?: return null,
        )
    }

    companion object {
        val Saver = Saver<ExerciseDraft, String>({ Json.encodeToString(it) }, { Json.decodeFromString(it) })

        fun of(exercise: Exercise) = ExerciseDraft(
            exercise.name, exercise.kind, exercise.perSide, "${exercise.sets}", (exercise.holdS ?: exercise.reps)?.toString().orEmpty(),
            exercise.weight?.let(::plain).orEmpty(),
            exercise.step?.let(::plain) ?: usualStep(exercise.kind, exercise.weightUnit),
        )
    }
}

@Composable
private fun ExerciseFields(draft: ExerciseDraft, unit: WeightUnit, change: (ExerciseDraft) -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            draft.name, { change(draft.copy(name = it.take(100))) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true,
        )
        Choice(
            listOf(ExerciseKind.WEIGHT.name to "With weight", ExerciseKind.BODYWEIGHT.name to "Bodyweight", ExerciseKind.TIMED.name to "For time"),
            draft.kind.name,
        ) {
            it?.let { name ->
                val kind = ExerciseKind.valueOf(name)
                change(draft.copy(kind = kind, step = usualStep(kind, unit)))
            }
        }
        Choice(listOf("side" to "Per side"), "side".takeIf { draft.perSide }) { change(draft.copy(perSide = it != null)) }
        if (draft.perSide) Dim("One set is both sides together.")
        SideBySide({ NumberField("Sets", draft.sets, 2) { change(draft.copy(sets = it)) } }) {
            NumberField(if (draft.kind == ExerciseKind.TIMED) "Seconds" else "Reps", draft.count, 3) { change(draft.copy(count = it)) }
        }
        if (draft.kind == ExerciseKind.WEIGHT) {
            NumberField("Weight (${unit.label})", draft.weight, 4, decimals = true) { change(draft.copy(weight = it)) }
        }
    }

/** The three workouts and other exercises that were done (STR-1). Saved only with the server (STR-2). */
@Composable
fun ExercisesScreen(
    log: LogUi,
    saving: ServerSaving,
    save: (List<ExerciseChange>, () -> Unit) -> Unit,
    open: (String) -> Unit,
    back: () -> Unit,
) = Page("Strength exercises", back) {
    saving.message?.let { Warning(it) }
    StrengthWorkout.entries.forEach { workout ->
        val exercises = log.exercisesOf(workout)
        Collapsible(workout.name, workout.text, summaryOf(exercises)) {
            ExerciseOrder(exercises, saving, open) { order ->
                save(order.mapIndexed { place, one -> ExerciseChange(one.id, one.record.placed(workout, place)) }) {}
            }
        }
    }
    val others = log.exercises.filter { saved -> StrengthWorkout.entries.all { saved.record.position(it) == null } }
    if (others.isNotEmpty()) {
        Collapsible("others", "In no workout", counted(others.size, "exercise")) {
            others.sortedBy { it.record.name }.forEach { ExerciseRow(it, Modifier.fillMaxWidth(), open) }
        }
    }
    WideButton("Add an exercise") { open("") }
}

private fun counted(count: Int, what: String) = "$count $what${if (count == 1) "" else "s"}"

fun summaryOf(exercises: List<Saved<Exercise>>) =
    if (exercises.isEmpty()) "No exercises yet" else "${counted(exercises.size, "exercise")}, ${counted(exercises.sumOf { it.record.sets }, "set")}"

/** Closed at first, with a summary. */
@Composable
private fun Collapsible(key: String, title: String, summary: String, content: @Composable ColumnScope.() -> Unit) {
    var isOpen by rememberSaveable(key) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        SummaryRow(title, summary, Modifier.clickable(onClickLabel = if (isOpen) "Close" else "Open") { isOpen = !isOpen }) {
            Box(Modifier.rotate(if (isOpen) 180f else 0f)) { BrickIcon(BrickIcons.open, null) }
        }
        if (isOpen) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun SummaryRow(title: String, summary: String, modifier: Modifier = Modifier, end: @Composable () -> Unit = {}) = Row(
    modifier.fillMaxWidth().heightIn(min = 56.dp).padding(14.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        SectionTitle(title)
        Dim(summary)
    }
    end()
}

/** Looks like a closed [Collapsible] with the graph of the Home cards, and a tap chooses it (CUST-2). */
@Composable
fun TemplateCard(title: String, summary: String, blocks: List<EffortBlock>, use: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.clickable(onClickLabel = "Choose", onClick = use)) {
        SummaryRow(title, summary)
        CardGraph(blocks, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp))
    }
}

/** An exercise of a custom workout while it is being typed. */
@Serializable
data class OpenExercise(val id: String, val isNew: Boolean, val draft: ExerciseDraft = ExerciseDraft(), val lower: Boolean = false) {
    /** Null if something is missing. Another name or kind makes it another exercise, so it never counts for the old one. */
    fun toDo(old: WorkoutExercise?): WorkoutExercise? {
        val made = draft.copy(step = "").toExercise(old?.asExercise()) ?: return null
        val isSame = old == null || (old.name == made.name && old.kind == made.kind)
        return made.toDo(if (isSame) id else uuidV7().toString(), lower = lower)
    }

    companion object {
        fun of(exercise: WorkoutExercise) =
            OpenExercise(exercise.exerciseId, isNew = false, ExerciseDraft.of(exercise.asExercise()), exercise.lower)
    }
}

private fun WorkoutExercise.asExercise() = Exercise(name, kind, perSide, targetSets, targetReps, targetHoldS, targetWeight, weightUnit)

/** A custom strength workout, one exercise at a time (CUST-7). It has no weekly increase, because it is done once. */
@Composable
fun ExerciseBuilder(exercises: List<WorkoutExercise>, open: OpenExercise?, change: (List<WorkoutExercise>, OpenExercise?) -> Unit) {
    @Composable
    fun Editor(now: OpenExercise, old: WorkoutExercise?) = Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
            Text(if (now.isNew) "New exercise" else "Edit exercise", style = MaterialTheme.typography.titleMedium)
            ExerciseFields(now.draft, old?.weightUnit ?: Shown.units.weight) { change(exercises, now.copy(draft = it)) }
            Row(
                Modifier.fillMaxWidth().toggleable(now.lower, role = Role.Switch) { change(exercises, now.copy(lower = it)) }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Lower body")
                    Dim("Leg work counts double in stress.")
                }
                Switch(now.lower, null)
            }
            val made = now.toDo(old)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    { made?.let { change(if (old == null) exercises + it else exercises.map { one -> if (one === old) it else one }, null) } },
                    enabled = made != null,
                ) { Text(if (now.isNew) "Add exercise" else "Save exercise") }
                OutlinedButton({ change(exercises, null) }) { Text("Cancel") }
            }
        }
    }
    exercises.forEach { exercise ->
        if (open?.id == exercise.exerciseId) {
            Editor(open, exercise)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton({ change(exercises, OpenExercise.of(exercise)) }, Modifier.weight(1f), enabled = open == null) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(exercise.name, color = Brick.text)
                        Dim(exercise.targetText() + if (exercise.lower) ", lower body" else "")
                    }
                }
                IconButton({ change(exercises - exercise, open) }) { BrickIcon(BrickIcons.close, "Remove ${exercise.name}") }
            }
        }
    }
    if (open?.isNew == true) {
        Editor(open, null)
    } else if (open == null) {
        OutlinedButton({ change(exercises, OpenExercise(uuidV7().toString(), isNew = true)) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Add an exercise")
        }
    }
}

/** The exercises of a workout in order. They are dragged by their handles. */
@Composable
private fun ExerciseOrder(exercises: List<Saved<Exercise>>, saving: ServerSaving, open: (String) -> Unit, save: (List<Saved<Exercise>>) -> Unit) {
    val saved = exercises.map { it.id }
    var order by remember(saved) { mutableStateOf(saved) }
    // It wasn't saved, so the old order returns.
    LaunchedEffect(saving) { if (!saving.busy && saving.message != null) order = saved }
    var held by remember { mutableStateOf<String?>(null) }
    var moved by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableMapOf<String, Int>() }
    val gap = with(LocalDensity.current) { 8.dp.toPx() }
    val current by rememberUpdatedState(exercises)

    fun swap(id: String, way: Int): Boolean {
        val from = order.indexOf(id)
        if (from + way !in order.indices) return false
        order = order.toMutableList().also { it.add(from + way, it.removeAt(from)) }
        return true
    }
    fun keep() {
        if (order != current.map { it.id }) save(order.mapNotNull { id -> current.find { it.id == id } })
    }
    order.mapNotNull { id -> exercises.find { it.id == id } }.forEach { exercise ->
        key(exercise.id) {
            val id = exercise.id
            val isHeld = held == id
            Row(
                Modifier.onSizeChanged { heights[id] = it.height }.zIndex(if (isHeld) 1f else 0f).graphicsLayer { translationY = if (isHeld) moved else 0f },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val canMove = !saving.busy && exercises.size > 1
                Box(
                    Modifier.size(48.dp).semantics {
                        contentDescription = "Move ${exercise.record.name}"
                        if (canMove) {
                            customActions = listOf("up" to -1, "down" to 1).map { (name, way) ->
                                CustomAccessibilityAction("Move $name") { swap(id, way).also { if (it) keep() } }
                            }
                        }
                    }.pointerInput(id, canMove, saved) {
                        if (!canMove) return@pointerInput
                        detectVerticalDragGestures(
                            onDragStart = { held = id; moved = 0f },
                            onDragEnd = { held = null; keep() },
                            onDragCancel = { held = null; order = current.map { it.id } },
                        ) { change, by ->
                            change.consume()
                            moved += by
                            // Past the middle of the next one, the two change places.
                            val way = if (moved > 0) 1 else -1
                            val next = order.getOrNull(order.indexOf(id) + way)?.let { heights[it] }
                            if (next != null && abs(moved) > (next + gap) / 2 && swap(id, way)) moved -= way * (next + gap)
                        }
                    },
                    Alignment.Center,
                ) { BrickIcon(BrickIcons.handle, null) }
                ExerciseRow(exercise, Modifier.weight(1f), open)
            }
        }
    }
}

@Composable
private fun ExerciseRow(exercise: Saved<Exercise>, modifier: Modifier, open: (String) -> Unit) = OutlinedButton({ open(exercise.id) }, modifier) {
    Column(Modifier.fillMaxWidth()) {
        Text(exercise.record.name, color = Brick.text)
        Dim("${exercise.record.toDo(exercise.id).targetText()}, ${exercise.record.stepText()}")
    }
}

/** The page of an exercise: a new one, one that replaces another, or one to change. The history stays in every case. */
@Composable
fun ExerciseScreen(
    exercise: Saved<Exercise>?,
    log: LogUi,
    saving: ServerSaving,
    save: (List<ExerciseChange>, () -> Unit) -> Unit,
    replace: () -> Unit,
    done: () -> Unit,
    back: () -> Unit,
    replaces: Saved<Exercise>? = null,
) = Page(exercise?.record?.name ?: if (replaces == null) "New exercise" else "Instead of ${replaces.record.name}", back, sports = listOf(LoggedSport.STRENGTH)) {
    var draft by rememberSaveable(stateSaver = ExerciseDraft.Saver) { mutableStateOf(exercise?.let { ExerciseDraft.of(it.record) } ?: ExerciseDraft()) }
    // Kept for a second try, so an exercise can't arrive twice.
    val id = rememberSaveable { exercise?.id ?: uuidV7().toString() }
    var places by rememberSaveable {
        mutableStateOf(StrengthWorkout.entries.filter { (exercise ?: replaces)?.record?.position(it) != null }.map { it.name })
    }
    saving.message?.let { Warning(it) }
    val unit = exercise?.record?.weightUnit ?: Shown.units.weight
    ExerciseFields(draft, unit) { draft = it }
    val stepUnit = when (draft.kind) {
        ExerciseKind.WEIGHT -> unit.label
        ExerciseKind.TIMED -> "seconds"
        ExerciseKind.BODYWEIGHT -> "reps"
    }
    NumberField("Increase after a successful week ($stepUnit)", draft.step, 3, decimals = draft.kind == ExerciseKind.WEIGHT) { draft = draft.copy(step = it) }
    Dim(
        "0 never changes it." + when {
            draft.kind == ExerciseKind.BODYWEIGHT -> " Blank adds 5%."
            draft.kind == ExerciseKind.WEIGHT && unit == WeightUnit.KG -> " Blank adds ${plain(USUAL_KG)} kg, or ${plain(USUAL_LIGHT_KG)} kg below $LIGHT_BELOW_KG kg."
            else -> ""
        },
    )
    SectionTitle("Workouts")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StrengthWorkout.entries.forEach { workout ->
            val chosen = workout.name in places
            FilterChip(
                chosen,
                { places = if (chosen) places - workout.name else places + workout.name },
                { Text(workout.text) },
                Modifier.heightIn(min = 48.dp),
            )
        }
    }
    val typed = draft.toExercise(exercise?.record)
    WideButton(if (saving.busy) "Saving" else "Save", enabled = typed != null && !saving.busy) {
        val placed = StrengthWorkout.entries.fold(checkNotNull(typed)) { result, workout ->
            // A new one goes where the old one was, or to the end.
            val last = log.exercisesOf(workout).maxOfOrNull { checkNotNull(it.record.position(workout)) }
            val place = (exercise ?: replaces)?.record?.position(workout) ?: ((last ?: -1) + 1)
            result.placed(workout, place.takeIf { workout.name in places })
        }
        save(listOfNotNull(ExerciseChange(id, placed), replaces?.let { ExerciseChange(it.id, it.record.inNoWorkout()) }), done)
    }
    if (exercise != null && places.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(replace, enabled = !saving.busy) { Text("Replace from now on") }
            OutlinedButton(
                { save(listOf(ExerciseChange(exercise.id, exercise.record.inNoWorkout())), done) },
                enabled = !saving.busy,
            ) { Text("Remove from now on") }
        }
    }
}

private fun Exercise.inNoWorkout() = StrengthWorkout.entries.fold(this) { result, workout -> result.placed(workout, null) }

package app.opeka.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import app.opeka.core.load.durationText
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.PlanChange
import app.opeka.mobile.data.RecordWork
import app.opeka.mobile.data.changeId
import app.opeka.mobile.data.difficulty
import app.opeka.mobile.data.sessions
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One year back and one ahead, and this week (UI-5). */
private const val WEEKS_EACH_WAY = 52

/** Weeks from Monday, over two years (UI-5, UI-6). */
@Composable
fun CalendarScreen(
    log: LogUi,
    actions: LogActions,
    open: (String) -> Unit,
    openRace: (String) -> Unit,
    openDay: (LocalDate) -> Unit,
    add: () -> Unit,
    addOn: (LocalDate) -> Unit = {},
    logOn: (LocalDate) -> Unit = {},
    edit: (id: String, all: Boolean) -> Unit = { _, _ -> },
) = Column(Modifier.fillMaxSize()) {
    val thisWeek = log.today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val list = rememberLazyListState(WEEKS_EACH_WAY)
    val scope = rememberCoroutineScope()
    val byDay = remember(log.workouts) { log.workouts.groupBy { it.day } }
    fun monday(index: Int) = thisWeek.plusWeeks((index - WEEKS_EACH_WAY).toLong())
    // A week belongs to the month of its Thursday.
    val month by remember(thisWeek) { derivedStateOf { monday(list.firstVisibleItemIndex).plusDays(3).format(MONTH) } }

    val board = remember { DragBoard() }
    var area by remember { mutableStateOf(Rect.Zero) }
    // The dropped workout, the day, and the card below it: null at the end, empty if the place is not decided.
    var moving by rememberSaveable { mutableStateOf<Triple<String, String, String?>?>(null) }
    var held by rememberSaveable { mutableStateOf<String?>(null) }
    var tapped by rememberSaveable { mutableStateOf<String?>(null) }
    fun move(session: String, day: LocalDate, before: String? = ""): Boolean {
        val from = log.workouts.find { it.sessionId == session }?.day
        // Never to a past day (CAL-5).
        if (from == null || day == from || day < log.today) return false
        moving = Triple(session, day.toString(), before)
        return true
    }
    var ordering by remember { mutableStateOf<Pair<List<RecordWork>, List<String>>?>(null) }
    fun reorder(drop: Drop): Boolean {
        val work = log.reordered(drop.session, drop.before) ?: return false
        val session = log.workouts.filter { it.sessionId == drop.session }
        val part = work.firstNotNullOfOrNull { (id, record) -> (record as PlanChange).part.takeIf { id == session.first().changeId } }
        val found = log.warnings(session.on(drop.day, part), session)
        if (found.isEmpty()) actions.saveAll(work) else ordering = work to found
        return true
    }
    ScrollAtEdges(board, list, WEEKS_EACH_WAY, log.today) { area }
    // A dropped workout stays at its new place until the calendar has saved it, so it never jumps back.
    var before by remember { mutableStateOf(log.workouts) }
    val isDropped = board.held != null && !board.isDown
    LaunchedEffect(isDropped, moving, ordering, log.workouts) {
        if (!isDropped || moving != null || ordering != null) return@LaunchedEffect
        if (log.workouts == before) delay(SAVING_MS)
        board.release(instant = log.workouts != before)
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        MenuButton()
        // While a card is held, the day under the finger, because the finger hides it.
        Text(board.over?.format(HELD_OVER) ?: month, Modifier.weight(1f).semantics { heading() }, maxLines = 1, style = MaterialTheme.typography.headlineSmall)
        TextButton({ scope.launch { list.animateScrollToItem(WEEKS_EACH_WAY) } }) { Text("Today", color = Brick.text) }
        IconButton(add) { BrickIcon(BrickIcons.plus, "Add") }
    }
    val tablet = LocalIsTablet.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        DayOfWeek.entries.forEach { day ->
            val name = day.name.lowercase().replaceFirstChar { it.uppercase() }
            Text(name.take(if (tablet) 3 else 1), Modifier.weight(1f), color = Brick.dim, textAlign = TextAlign.Center)
        }
    }
    HorizontalDivider()
    Box(Modifier.weight(1f).clipToBounds().onGloballyPositioned { area = it.boundsInRoot() }.dragsCards(board, log.today, { held = it }) { drop ->
        val from = log.workouts.find { it.sessionId == drop.session }?.day
        before = log.workouts
        if (!(if (from == drop.day) reorder(drop) else move(drop.session, drop.day, drop.before))) board.release(instant = false)
    }) {
    LazyColumn(Modifier.fillMaxSize(), list) {
        items(2 * WEEKS_EACH_WAY + 1) { index ->
            val days = (0L..6L).map { monday(index).plusDays(it) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).height(IntrinsicSize.Min)) {
                days.forEach { day -> Day(day, log, byDay[day].orEmpty(), board, { id, to -> move(id, to) }, { held = it }, open, openRace) { tapped = it.toString() } }
            }
            val all = days.flatMap { byDay[it].orEmpty() }
            // A coming week shows what is planned. After that, only completed workouts count.
            if (days.first() > log.today) WeekTotal("Planned", all) else WeekTotal("Week total", all.filter { it.isDone })
            HorizontalDivider()
        }
    }
    HeldCard(board, log, area.topLeft)
    }
    ordering?.let { (work, found) -> AreYouSure(found, { ordering = null; board.release(instant = false) }) { ordering = null; actions.saveAll(work) } }
    held?.let { id ->
        val session = log.workouts.filter { it.sessionId == id }
        if (session.isEmpty() || !session.canChange(log.today)) held = null else SessionDialog(session, log, actions, edit) { held = null }
    }
    tapped?.let(LocalDate::parse)?.let { day -> DayDialog(day, log, { addOn(day) }, { logOn(day) }, { openDay(day) }) { tapped = null } }
    moving?.let { (id, day, below) ->
        val session = log.workouts.filter { it.sessionId == id }
        if (session.isEmpty() || !session.canChange(log.today)) moving = null else MoveDialog(session, LocalDate.parse(day), below, log, actions) { isSaved ->
            moving = null
            if (!isSaved) board.release(instant = false)
        }
    }
}

/** The card under the finger. */
@Composable
private fun HeldCard(board: DragBoard, log: LogUi, origin: Offset) {
    val session = board.held?.takeIf { board.isDown }?.let { id -> log.workouts.filter { it.sessionId == id } }.orEmpty()
    if (session.isEmpty()) return
    val width = with(LocalDensity.current) { board.size.width.toDp() }
    Box(Modifier.offset { (board.corner - origin).round() }.width(width).shadow(8.dp, RoundedCornerShape(7.dp)).clearAndSetSemantics { }) {
        SessionEvent(session, LocalIsTablet.current, missed = false, Modifier) {}
    }
}

@Composable
private fun RowScope.Day(
    day: LocalDate,
    log: LogUi,
    workouts: List<DayWorkout>,
    board: DragBoard,
    move: (session: String, day: LocalDate) -> Unit,
    hold: (session: String) -> Unit,
    open: (String) -> Unit,
    openRace: (String) -> Unit,
    tap: (LocalDate) -> Unit,
) {
    val marks = log.marks.filter { it.covers(day) }
    val unwell = marks.any { !it.isTravel }
    val travel = marks.any { it.isTravel }
    val background = when {
        unwell && travel -> Brush.linearGradient(0.5f to Brick.unwell, 0.5f to Brick.travel)
        unwell -> SolidColor(Brick.unwell)
        travel -> SolidColor(Brick.travel)
        else -> SolidColor(Brick.background)
    }
    val tablet = LocalIsTablet.current
    var cell = Modifier.weight(1f).fillMaxHeight().heightIn(min = if (tablet) 120.dp else 92.dp).background(background).isDay(board, day)
    if (board.over == day && day >= log.today) cell = cell.border(2.dp, Brick.brick, RoundedCornerShape(7.dp))
    val names = marks.map { it.record.kind }.distinct().joinToString(", ")
    cell = cell.clickable(onClickLabel = if (day >= log.today) "Add or log" else "Log") { tap(day) }
        .semantics { contentDescription = listOf(day.asLongText(), names).filter { it.isNotEmpty() }.joinToString(": ") }
    Column(cell.padding(horizontal = 2.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val isToday = day == log.today
        Text(
            if (day.dayOfMonth == 1) day.format(FIRST_DAY) else "${day.dayOfMonth}",
            if (isToday) Modifier.background(Brick.brick, RoundedCornerShape(9.dp)).padding(horizontal = 7.dp) else Modifier,
            color = when {
                isToday -> Brick.onBrick
                marks.isNotEmpty() -> Brick.text
                else -> Brick.dim
            },
            fontWeight = FontWeight.Bold.takeIf { isToday },
            style = MaterialTheme.typography.bodyMedium,
        )
        log.races.filter { it.record.day == day.toString() }.forEach { (id, race) -> Box(Modifier.padding(top = CARD_GAP)) { RaceEvent(race.name, tablet) { openRace(id) } } }
        val sessions = workouts.sessions()
        val held = board.held?.let { id -> log.workouts.filter { it.sessionId == id } }.orEmpty()
        val last = sessions.lastOrNull { it.canChange(log.today) && it.sessionId() != board.held }?.sessionId()
        val gap = @Composable { before: String? ->
            if (day >= log.today) key("gap", before) { GapHere(board, Gap(day, before)) { if (held.isNotEmpty()) SessionEvent(held, tablet, missed = false, Modifier) {} } }
        }
        sessions.forEach { session ->
            val missed = day < log.today && session.none { it.isDone }
            val id = session.first().sessionId
            var show = Modifier.alpha(if (missed) FADED else 1f)
            val isMovable = session.canChange(log.today)
            if (isMovable) {
                show = show.isMovable(board, id).semantics {
                    // Dragging needs eyes. A screen reader offers these instead.
                    customActions = listOf(-1L, 1L).map { day.plusDays(it) }.filter { it >= log.today }
                        .map { to -> CustomAccessibilityAction("Move to ${to.asLongText()}") { move(id, to); true } } +
                        CustomAccessibilityAction("Edit or delete") { hold(id); true }
                }
            }
            if (isMovable && id != board.held) gap(id)
            key(id) { CardPlace(board, id) { SessionEvent(session, tablet, missed, show) { open(session.sessionId()) } } }
            // Below all cards that can move, also if a completed one comes after it.
            if (id == (last ?: board.held)) gap(null)
        }
        if (last == null && sessions.none { it.sessionId() == board.held }) gap(null)
    }
}

@Composable
private fun SessionEvent(session: List<DayWorkout>, tablet: Boolean, missed: Boolean, modifier: Modifier, open: () -> Unit) {
    val one = session.singleOrNull()
    if (one != null) Event(one, tablet, missed, modifier, open) else BrickEvent(session, tablet, missed, modifier, open)
}

@Composable
private fun Event(workout: DayWorkout, tablet: Boolean, missed: Boolean, modifier: Modifier, open: () -> Unit) {
    val spoken = listOfNotNull(
        workout.name, workout.difficulty?.text(), durationText(workout.seconds), "open water".takeIf { workout.isOpenWater },
        "done".takeIf { workout.isDone }, "missed".takeIf { missed },
    ).joinToString(", ")
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp)).background(Brick.of(workout.sport)).sportEdge(workout.sport, RoundedCornerShape(7.dp))
            .clickable(onClick = open).heightIn(min = 48.dp).padding(horizontal = if (tablet) 8.dp else 2.dp, vertical = 5.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
    ) {
        EventText(workout, tablet)
    }
}

@Composable
private fun EventText(workout: DayWorkout, tablet: Boolean, modifier: Modifier = Modifier) = Column(
    modifier.fillMaxWidth(),
    Arrangement.spacedBy(3.dp),
    if (tablet) Alignment.Start else Alignment.CenterHorizontally,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        BrickIcon(BrickIcons.of(workout.sport), null, 18.dp)
        PlaceIcon(workout, 18.dp)
    }
    if (tablet) Text(workout.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        workout.difficulty?.let { DifficultyBars(it) }
        if (tablet) Text(durationText(workout.seconds), style = MaterialTheme.typography.bodySmall)
        if (workout.isDone) BrickIcon(BrickIcons.check, null, 14.dp)
    }
}

/** The ride on green above the run on red, with one difficulty for both (UI-13). */
@Composable
private fun BrickEvent(parts: List<DayWorkout>, tablet: Boolean, missed: Boolean, modifier: Modifier, open: () -> Unit) {
    val name = checkNotNull(parts.first().brick).name
    val spoken = listOfNotNull(
        name, parts.difficulty?.text(), durationText(parts.sumOf { it.seconds }), "done".takeIf { parts.all { it.isDone } },
        "missed".takeIf { missed },
    ).joinToString(", ")
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp)).sportEdge(parts.last().sport, RoundedCornerShape(7.dp)).clickable(onClick = open).heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
    ) {
        // Invisible: it makes the card exactly as high as that of a single workout.
        EventText(parts.first(), tablet, Modifier.padding(vertical = 5.dp).alpha(0f).clearAndSetSemantics { })
        Column(Modifier.matchParentSize()) { parts.forEach { Box(Modifier.fillMaxWidth().weight(1f).background(Brick.of(it.sport))) } }
        Row(
            Modifier.matchParentSize().padding(horizontal = if (tablet) 8.dp else 2.dp),
            Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            Column(if (tablet) Modifier.weight(1f) else Modifier) {
                parts.forEach { part ->
                    Row(Modifier.weight(1f), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                        // There is no room for both, and the color still tells the sport.
                        BrickIcon(if (part.isDone) BrickIcons.check else BrickIcons.of(part.sport), null, 18.dp)
                        if (tablet) {
                            PlaceIcon(part, 18.dp)
                            Text(durationText(part.seconds), maxLines = 1, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            parts.difficulty?.let { DifficultyBars(it) }
        }
    }
}

@Composable
private fun RaceEvent(name: String, tablet: Boolean, open: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp)).background(Brick.brick).clickable(onClick = open).heightIn(min = 48.dp)
        .padding(horizontal = if (tablet) 8.dp else 2.dp, vertical = 5.dp)
        .semantics(mergeDescendants = true) { contentDescription = "Race: $name" },
    if (tablet) Arrangement.spacedBy(6.dp) else Arrangement.Center,
    Alignment.CenterVertically,
) {
    CompositionLocalProvider(LocalContentColor provides Brick.onBrick) {
        BrickIcon(BrickIcons.race, null, 18.dp)
        if (tablet) Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}

/** The totals of a week (UI-6). */
@Composable
private fun WeekTotal(name: String, workouts: List<DayWorkout>) {
    if (workouts.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide each sport" else "Show each sport") { open = !open }) {
        Total(name, workouts, Modifier.heightIn(min = 48.dp))
        if (open) {
            SportKind.entries.forEach { kind ->
                val some = workouts.filter { it.sport.kind == kind }
                if (some.isNotEmpty()) Total(kind.text, some, Modifier.padding(bottom = 6.dp))
            }
        }
    }
}

@Composable
private fun Total(name: String, workouts: List<DayWorkout>, modifier: Modifier) {
    val stress = workouts.mapNotNull { it.stress }
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        val style = MaterialTheme.typography.bodyMedium
        Text(name, Modifier.weight(1f), color = Brick.dim, style = style)
        Text(durationText(workouts.sumOf { it.seconds }), style = style)
        // Missing data is never 0.
        Text("Stress ${if (stress.isEmpty()) "--" else stress.sum().roundToInt().toString()}", style = style)
    }
}

/** How long to wait for a saved change, at most. */
private const val SAVING_MS = 1_000L
/** The opacity of a missed workout. */
private const val FADED = 0.45f
/** Short, so that the title stays on one line and the days stay where they are. */
private val HELD_OVER = DateTimeFormatter.ofPattern("EEE, MMM d")
private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy")
private val FIRST_DAY = DateTimeFormatter.ofPattern("MMM d")

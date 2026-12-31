package app.opeka.mobile.ui

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import java.time.LocalDate
import kotlin.math.roundToInt

/** How long to hold a card to pick it up (CAL-4). */
const val HOLD_MS = 200L

/** How long the other cards take to make room. */
private const val PUSH_MS = 160

/** Above the first card, and between two. */
val CARD_GAP = 4.dp

/** A place between the cards of a day: above the card [before], or below the last one that can move. */
data class Gap(val day: LocalDate, val before: String?)

/** The place where a card was dropped. */
data class Drop(
    val session: String,
    val day: LocalDate,
    /** The card of that day that is now below it. Null at the end. */
    val before: String?,
)

/** Where the days and the cards of the calendar are, and which card is held. All places are in the whole window. */
class DragBoard {
    /** The visible part of each day, and all of it. */
    private val days = mutableMapOf<LocalDate, Pair<Rect, Rect>>()
    private val cards = mutableMapOf<String, Rect>()

    /**
     * The open gaps, and the rest of the place that the held card left. Without them, a gap would push away the card
     * that decides where it is.
     */
    private val fillers = mutableMapOf<Any, Rect>()
    private var grabbedAt = Offset.Zero
    private var pickedUpAt = Offset.Zero
    private var home: Gap? = null

    /** Whether the card was moved. If not, it was only held. */
    var isMoved = false
        private set

    /** Still set after the card was dropped, until the calendar shows it at its new place. */
    var held by mutableStateOf<String?>(null)
        private set
    var isDown by mutableStateOf(false)
        private set
    var size by mutableStateOf(Rect.Zero)
        private set
    var pointer by mutableStateOf(Offset.Zero)
        private set
    var over by mutableStateOf<LocalDate?>(null)
        private set

    /** Where the card would land. The other cards make room there. */
    var gap by mutableStateOf<Gap?>(null)
        private set

    /** Once the calendar has the new order, the gap becomes the card without moving anything. */
    private var isInstant by mutableStateOf(false)
    val motion: AnimationSpec<Float> get() = if (isInstant) snap() else tween(PUSH_MS)

    /** The top left corner of the held card. */
    val corner get() = pointer - grabbedAt

    fun place(day: LocalDate, seen: Rect?, whole: Rect = Rect.Zero) = days.put(day, seen?.let { it to whole })
    fun place(session: String, at: Rect?) = cards.put(session, at)
    fun placeFiller(key: Any, at: Rect?) = fillers.put(key, at)

    private fun <K, V> MutableMap<K, V>.put(key: K, at: V?) {
        if (at == null) remove(key) else this[key] = at
    }

    fun cardAt(point: Offset): String? = cards.entries.find { point in it.value }?.key

    /** [first]: no card can go to a day before it. */
    fun pickUp(session: String, at: Offset, first: LocalDate) {
        size = cards[session] ?: return
        grabbedAt = at - size.topLeft
        pickedUpAt = at
        isMoved = false
        isInstant = false
        pointer = at
        held = session
        isDown = true
        home = days.entries.find { (_, it) -> size.center in it.second }?.key?.let(::gapOn)
        findDay(first)
    }

    fun moveTo(at: Offset, first: LocalDate, slop: Float = 0f) {
        pointer = at
        if ((at - pickedUpAt).getDistance() > slop) isMoved = true
        findDay(first)
    }

    /** Also called when the weeks scroll under a finger that stands still. */
    fun findDay(first: LocalDate) {
        if (!isDown) return
        val day = days.entries.find { pointer in it.value.first }?.key
        over = day
        // Dropped anywhere else, the card goes back.
        gap = if (day != null && day >= first) gapOn(day) else home
    }

    /** A card moves aside once the held one covers half of it. */
    private fun gapOn(day: LocalDate): Gap {
        val area = days.getValue(day).second
        val middle = corner.y + size.height / 2
        val filled = fillers.values.filter { it.center in area }
        val below = cards.filter { (id, at) -> id != held && at.center in area }.filterValues { at ->
            at.center.y - filled.filter { it.top <= at.top }.sumOf { it.height.toDouble() } + size.height / 2 > middle
        }
        return Gap(day, below.minByOrNull { it.value.center.y }?.key)
    }

    /** The gap stays open until [release]. */
    fun letGo(): Drop? {
        val result = held?.let { session -> over?.let { Drop(session, it, gap?.takeIf { gap -> gap.day == it }?.before) } }
        isDown = false
        over = null
        return result
    }

    /** Closes the gap. [instant]: the calendar already shows the card there. */
    fun release(instant: Boolean) {
        isInstant = instant
        isDown = false
        held = null
        gap = null
        over = null
    }
}

private fun LayoutCoordinates.whole() = Rect(positionInRoot(), size.toSize())

/** Tells the [board] where a day is while it is on the screen. */
@Composable
fun Modifier.isDay(board: DragBoard, day: LocalDate): Modifier {
    DisposableEffect(day) { onDispose { board.place(day, null) } }
    return onGloballyPositioned { board.place(day, it.boundsInRoot(), it.whole()) }
}

/** Tells the [board] where a movable card is. */
@Composable
fun Modifier.isMovable(board: DragBoard, session: String): Modifier {
    DisposableEffect(session) { onDispose { board.place(session, null) } }
    return onGloballyPositioned { board.place(session, it.whole()) }
}

@Composable
private fun Modifier.isFiller(board: DragBoard, key: Any): Modifier {
    DisposableEffect(key) { onDispose { board.placeFiller(key, null) } }
    return onGloballyPositioned { board.placeFiller(key, it.whole()) }
}

/**
 * Opens a gap where the held card would land, and pushes the cards below it down (CAL-4). [content] is the card, once
 * it is dropped.
 */
@Composable
fun GapHere(board: DragBoard, gap: Gap, content: @Composable () -> Unit) {
    val share by animateFloatAsState(if (board.gap == gap) 1f else 0f, board.motion, label = "gap")
    if (share == 0f) return
    val height = with(LocalDensity.current) { (board.size.height * share).toDp() } + CARD_GAP * share
    Box(Modifier.isFiller(board, gap).fillMaxWidth().height(height).clipToBounds().clearAndSetSemantics { }) {
        if (board.held != null && !board.isDown) {
            Box(Modifier.padding(top = CARD_GAP).wrapContentHeight(Alignment.Top, unbounded = true)) { content() }
        } else {
            val shape = RoundedCornerShape(7.dp)
            Box(Modifier.fillMaxSize().padding(top = CARD_GAP * share).background(Brick.brick.copy(alpha = 0.18f), shape).border(1.5.dp, Brick.brick, shape))
        }
    }
}

/** The place of a card, which closes while the card is held. */
@Composable
fun CardPlace(board: DragBoard, session: String, content: @Composable () -> Unit) {
    val isHeld = board.held == session
    val share by animateFloatAsState(if (isHeld) 0f else 1f, board.motion, label = "card")
    var place = Modifier.fillMaxWidth()
    if (isHeld || share < 1f) {
        place = place.isFiller(board, session).clipToBounds().alpha(if (isHeld) 0f else 1f).layout { measurable, constraints ->
            val card = measurable.measure(constraints)
            layout(card.width, (card.height * share).roundToInt()) { card.place(0, 0) }
        }
    }
    Box(place.padding(top = CARD_GAP)) { content() }
}

/**
 * Picks up a card after [HOLD_MS]. A card that is released where it was counts as held. This is on the whole calendar
 * and not on the card, because the card leaves the screen when it is dragged to another week. A tap still opens a card,
 * and a swipe still scrolls.
 */
fun Modifier.dragsCards(board: DragBoard, first: LocalDate, hold: (session: String) -> Unit = {}, drop: (Drop) -> Unit): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val dropped by rememberUpdatedState(drop)
    val onlyHeld by rememberUpdatedState(hold)
    val firstDay by rememberUpdatedState(first)
    var origin by remember { mutableStateOf(Offset.Zero) }
    onGloballyPositioned { origin = it.boundsInRoot().topLeft }.pointerInput(board) {
        awaitEachGesture {
            // Before the list and the cards see it.
            val down = awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
            val session = board.cardAt(origin + down.position) ?: return@awaitEachGesture
            val gaveUp = withTimeoutOrNull(HOLD_MS) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val finger = event.changes.find { it.id == down.id }
                    val moved = finger != null && (finger.position - down.position).getDistance() > viewConfiguration.touchSlop
                    if (finger == null || !finger.pressed || moved || event.changes.size > 1) break
                }
            }
            if (gaveUp != null) return@awaitEachGesture
            board.pickUp(session, origin + down.position, firstDay)
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            var result: Drop? = null
            try {
                while (true) {
                    val finger = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id } ?: break
                    finger.consume()
                    board.moveTo(origin + finger.position, firstDay, viewConfiguration.touchSlop)
                    if (!finger.pressed) {
                        result = board.letGo()
                        break
                    }
                }
            } finally {
                // Also if something else interrupted the touch: then the card stays where it was.
                if (result == null) board.release(instant = false)
            }
            result?.let {
                if (board.isMoved) {
                    dropped(it)
                } else {
                    board.release(instant = true)
                    onlyHeld(it.session)
                }
            }
        }
    }
}

/** Scrolls while a card is held near the top or bottom of the weeks, but not above [first]: earlier days are over. */
@Composable
fun ScrollAtEdges(board: DragBoard, list: LazyListState, first: Int, today: LocalDate, bounds: () -> Rect) {
    val (edge, speed) = with(LocalDensity.current) { 72.dp.toPx() to 480.dp.toPx() }
    val way by remember(board, list, first, edge) {
        derivedStateOf {
            val area = bounds()
            val canGoUp = list.firstVisibleItemIndex > first || (list.firstVisibleItemIndex == first && list.firstVisibleItemScrollOffset > 0)
            when {
                !board.isDown -> 0
                board.pointer.y < area.top + edge && canGoUp -> -1
                board.pointer.y > area.bottom - edge -> 1
                else -> 0
            }
        }
    }
    LaunchedEffect(way) {
        if (way == 0) return@LaunchedEffect
        var before = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            list.scrollBy(way * speed * (now - before) / 1e9f)
            before = now
            board.findDay(today)
        }
    }
}

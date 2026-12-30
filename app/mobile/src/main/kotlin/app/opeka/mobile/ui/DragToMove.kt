package app.opeka.mobile.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import java.time.LocalDate

/** How long I hold a card to pick it up (CAL-4). */
const val HOLD_MS = 300L

/** Where I let go of a card. */
data class Drop(
    val session: String,
    val day: LocalDate,
    /** The card of that day that is now below it. Null at the end. */
    val before: String?,
)

/** Where the days and the cards of the calendar are, and which card I hold. All places are in the whole window. */
class DragBoard {
    private val days = mutableMapOf<LocalDate, Rect>()
    private val cards = mutableMapOf<String, Rect>()
    private var grabbedAt = Offset.Zero
    private var pickedUpAt = Offset.Zero

    /** Whether I took it anywhere. If not, I only held it. */
    var isMoved = false
        private set

    var held by mutableStateOf<String?>(null)
        private set
    var size by mutableStateOf(Rect.Zero)
        private set
    var pointer by mutableStateOf(Offset.Zero)
        private set
    var over by mutableStateOf<LocalDate?>(null)
        private set

    /** The top left corner of the card I hold. */
    val corner get() = pointer - grabbedAt

    fun place(day: LocalDate, at: Rect?) = days.put(day, at)
    fun place(session: String, at: Rect?) = cards.put(session, at)

    private fun <K> MutableMap<K, Rect>.put(key: K, at: Rect?) {
        if (at == null) remove(key) else this[key] = at
    }

    fun cardAt(point: Offset): String? = cards.entries.find { point in it.value }?.key

    fun pickUp(session: String, at: Offset) {
        size = cards[session] ?: return
        grabbedAt = at - size.topLeft
        pickedUpAt = at
        isMoved = false
        held = session
        moveTo(at)
    }

    fun moveTo(at: Offset, slop: Float = 0f) {
        pointer = at
        if ((at - pickedUpAt).getDistance() > slop) isMoved = true
        findDay()
    }

    /** Also after the weeks scrolled under a finger that stands still. */
    fun findDay() {
        over = days.entries.find { pointer in it.value }?.key
    }

    fun letGo(): Drop? {
        val result = held?.let { session ->
            val day = over ?: return@let null
            val area = days.getValue(day)
            val middle = corner.y + size.height / 2
            val below = cards.filter { (id, at) -> id != session && at.center in area && at.center.y > middle }.minByOrNull { it.value.center.y }
            Drop(session, day, below?.key)
        }
        held = null
        over = null
        return result
    }
}

/** Tells the [board] where a day is while it is on the screen. */
@Composable
fun Modifier.isDay(board: DragBoard, day: LocalDate): Modifier {
    DisposableEffect(day) { onDispose { board.place(day, null) } }
    return onGloballyPositioned { board.place(day, it.boundsInRoot()) }
}

/** Tells the [board] where a card is that I can pick up. */
@Composable
fun Modifier.isMovable(board: DragBoard, session: String): Modifier {
    DisposableEffect(session) { onDispose { board.place(session, null) } }
    return onGloballyPositioned { board.place(session, it.boundsInRoot()) }
}

/**
 * Picks up a card after [HOLD_MS]. If I let it go where it was, I only held it. This is on the whole calendar and not on the card, because the card leaves the screen
 * when I drag it to another week. A tap still opens a card, and a swipe still scrolls.
 */
fun Modifier.dragsCards(board: DragBoard, hold: (session: String) -> Unit = {}, drop: (Drop) -> Unit): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val dropped by rememberUpdatedState(drop)
    val onlyHeld by rememberUpdatedState(hold)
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
            board.pickUp(session, origin + down.position)
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            var result: Drop? = null
            try {
                while (true) {
                    val finger = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id } ?: break
                    finger.consume()
                    board.moveTo(origin + finger.position, viewConfiguration.touchSlop)
                    if (!finger.pressed) {
                        result = board.letGo()
                        break
                    }
                }
            } finally {
                // Also if something else took the finger away: then the card stays where it was.
                board.letGo()
            }
            result?.let { if (board.isMoved) dropped(it) else onlyHeld(it.session) }
        }
    }
}

/** Scrolls while I hold a card near the top or bottom of the weeks, but not above [first]: those days are over. */
@Composable
fun ScrollAtEdges(board: DragBoard, list: LazyListState, first: Int, bounds: () -> Rect) {
    val (edge, speed) = with(LocalDensity.current) { 72.dp.toPx() to 480.dp.toPx() }
    val way by remember(board, list, first, edge) {
        derivedStateOf {
            val area = bounds()
            val canGoUp = list.firstVisibleItemIndex > first || (list.firstVisibleItemIndex == first && list.firstVisibleItemScrollOffset > 0)
            when {
                board.held == null -> 0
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
            board.findDay()
        }
    }
}

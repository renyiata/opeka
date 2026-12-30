package app.opeka.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** A button that the tour can point at. */
enum class TourSpot { MENU, HOME, CALENDAR, ANALYTICS, REPORTS, SETTINGS }

/** What the tour says on a page, and the button that leads on. The last stop has none. */
enum class TourStop(val icon: ImageVector, val title: String, val text: String, val next: TourSpot?, val tap: String) {
    HOME(BrickIcons.home, "This is Home", "Each day starts here, with today's workouts.", TourSpot.CALENDAR, "Tap the calendar."),

    /** Only on the tablet, where the menu is hidden. */
    MENU(BrickIcons.menu, "The menu", "It takes you to every part of the app.", TourSpot.CALENDAR, "Tap Calendar."),
    CALENDAR(BrickIcons.calendar, "Your calendar", "Your whole plan, and everything you did. If a day doesn't suit you, move the workout.", TourSpot.ANALYTICS, "Now tap Analytics."),
    ANALYTICS(BrickIcons.analytics, "Your progress", "Charts of your training, fitness and paces. They fill up as you train.", TourSpot.REPORTS, "Now tap Reports."),
    REPORTS(BrickIcons.report, "Your reviews", "Every Monday, the app looks at your last week and may suggest a change. You decide.", TourSpot.SETTINGS, "Now tap Settings."),
    SETTINGS(BrickIcons.settings, "Your settings", "The things you may need here:", TourSpot.HOME, "Now tap Home."),

    /** Home again, where the first workout waits. */
    LAST(BrickIcons.home, "You're all set", "Your next workout waits here on Home. In the morning, Home can also ask for a few numbers:", null, ""),
}

/** UI-18: where the tour is. Null while there is none. */
class Tour(stop: TourStop? = null) {
    var stop by mutableStateOf(stop)
        private set
    val spots = mutableStateMapOf<TourSpot, Rect>()

    /** I ended it, but the settings may still say that it is wanted, because saving takes a moment. */
    private var isOver = false

    /** [wanted]: as the settings say. It starts once for each time it was asked for. */
    fun follow(wanted: Boolean, isHome: Boolean) {
        if (!wanted) isOver = false else if (isHome && !isOver && stop == null) stop = TourStop.HOME
    }

    fun end() {
        isOver = true
        stop = null
    }

    fun target(isTablet: Boolean) = if (isTablet && stop == TourStop.HOME) TourSpot.MENU else stop?.next

    /** I tapped the button that it pointed at. */
    fun tapped(spot: TourSpot, isTablet: Boolean) {
        if (spot != target(isTablet)) return
        stop = when (spot) {
            TourSpot.MENU -> TourStop.MENU
            TourSpot.HOME -> TourStop.LAST
            else -> TourStop.valueOf(spot.name)
        }
    }

    companion object {
        val SAVER = Saver<Tour, String>({ it.stop?.name.orEmpty() }, { saved -> Tour(TourStop.entries.find { it.name == saved }) })
    }
}

val LocalTour = staticCompositionLocalOf<Tour?> { null }

/** Lets the tour point here. */
@Composable
fun Modifier.tourSpot(spot: TourSpot): Modifier {
    val tour = LocalTour.current ?: return this
    if (tour.stop == null) return this
    return onGloballyPositioned { tour.spots[spot] = it.boundsInRoot() }
}

/**
 * Dims the app apart from one button, and says what the page is for. The button stays the real one: touches reach it
 * through the gap, and nothing else.
 */
@Composable
fun TourOverlay(tour: Tour, end: () -> Unit) {
    val stop = tour.stop ?: return
    val isTablet = LocalIsTablet.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    val target = tour.target(isTablet)
    val hole = target?.let { tour.spots[it] }?.translate(-origin)?.takeIf { it.width > 0 && it.left >= 0 }
    BackHandler(onBack = end)
    val pulse by rememberInfiniteTransition("tour").animateFloat(0f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), "ring")
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        val dim = if (Brick.isLight) Color(0x73000000) else Color(0x99000000)
        Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
            drawRect(dim)
            if (hole == null) return@Canvas
            val round = CornerRadius(20.dp.toPx())
            val around = hole.inflate(4.dp.toPx())
            drawRoundRect(Color.Black, around.topLeft, around.size, round, blendMode = BlendMode.Clear)
            // Whole, also around a button at the edge of the screen.
            val ring = hole.inflate((6 + 5 * pulse).dp.toPx()).intersect(Rect(Offset.Zero, size).deflate(2.dp.toPx()))
            drawRoundRect(Brick.brick, ring.topLeft, ring.size, round, Stroke(4.dp.toPx()))
        }
        Blockers(hole)
        Bubble(hole) { TourText(tour, stop, isTablet, end) }
    }
}

/** Four boxes around the gap take every touch. */
@Composable
private fun Blockers(hole: Rect?) = Layout({ repeat(4) { Box(Modifier.blocked()) } }, Modifier.fillMaxSize()) { parts, limits ->
    val width = limits.maxWidth
    val height = limits.maxHeight
    val gap = hole ?: Rect(0f, 0f, 0f, 0f)
    val left = gap.left.roundToInt().coerceIn(0, width)
    val right = gap.right.roundToInt().coerceIn(left, width)
    val top = gap.top.roundToInt().coerceIn(0, height)
    val bottom = gap.bottom.roundToInt().coerceIn(top, height)
    val sizes = listOf(width to top, width to height - bottom, left to bottom - top, width - right to bottom - top)
    val at = listOf(0 to 0, 0 to bottom, 0 to top, right to top)
    val placed = parts.mapIndexed { index, part -> part.measure(Constraints.fixed(sizes[index].first, sizes[index].second)) }
    layout(width, height) { placed.forEachIndexed { index, part -> part.place(at[index].first, at[index].second) } }
}

private fun Modifier.blocked() = pointerInput(Unit) {
    awaitEachGesture { awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
}

/** Beside the button if there is room, or else above or below it. In the middle without one. */
@Composable
private fun Bubble(hole: Rect?, content: @Composable () -> Unit) = Layout(content, Modifier.fillMaxSize().padding(16.dp)) { parts, limits ->
    val edge = 16.dp.roundToPx()
    val space = 24.dp.roundToPx()
    val width = minOf(limits.maxWidth, 560.dp.roundToPx())
    // Above or below the button, it may only be as high as the room there.
    val room = if (hole == null || hole.right.roundToInt() - edge + space + width <= limits.maxWidth) {
        limits.maxHeight
    } else {
        maxOf(hole.top.roundToInt() - edge - space, limits.maxHeight - (hole.bottom.roundToInt() - edge + space)).coerceIn(0, limits.maxHeight)
    }
    val card = parts.single().measure(Constraints(maxWidth = width, maxHeight = room))
    val mostX = limits.maxWidth - card.width
    val mostY = limits.maxHeight - card.height
    layout(limits.maxWidth, limits.maxHeight) {
        if (hole == null) {
            card.place(mostX / 2, mostY / 2)
            return@layout
        }
        // From here on inside the padding.
        val beside = hole.right.roundToInt() - edge + space
        val above = hole.top.roundToInt() - edge - space - card.height
        when {
            beside <= mostX -> card.place(beside, (hole.center.y.roundToInt() - edge - card.height / 4).coerceIn(0, mostY))
            above >= 0 -> card.place((hole.center.x.roundToInt() - edge - card.width / 2).coerceIn(0, mostX), above)
            else -> card.place((hole.center.x.roundToInt() - edge - card.width / 2).coerceIn(0, mostX), (hole.bottom.roundToInt() - edge + space).coerceIn(0, mostY))
        }
    }
}

@Composable
private fun TourText(tour: Tour, stop: TourStop, isTablet: Boolean, end: () -> Unit) =
    Surface(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, RoundedCornerShape(28.dp), Brick.panel, Brick.text, shadowElevation = 8.dp) {
        Column(Modifier.widthIn(max = 560.dp).padding(24.dp), Arrangement.spacedBy(14.dp)) {
            // What leads on stays in view, also on a small phone.
            key(stop) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        BrickIcon(stop.icon, null, 32.dp)
                        Text(stop.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    Text(stop.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Normal)
                    TourExample(stop)
                }
            }
            if (stop.next == null) {
                Button(end, Modifier.fillMaxWidth().heightIn(min = 64.dp), shape = RoundedCornerShape(22.dp)) { Text("Done", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val tap = if (tour.target(isTablet) == TourSpot.MENU) "Tap the menu." else stop.tap
                    Text(tap, Modifier.weight(1f), Brick.brick, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TextButton(end, Modifier.heightIn(min = 48.dp)) { Text("Skip the tour", color = Brick.dim) }
                }
            }
        }
    }

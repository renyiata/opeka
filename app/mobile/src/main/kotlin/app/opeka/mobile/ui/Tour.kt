package app.opeka.mobile.ui

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.opeka.mobile.data.LoggedSport
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** A button that the tour can point at. */
enum class TourSpot { MENU, HOME, CALENDAR, ANALYTICS, REPORTS, SETTINGS }

/** What the tour says about a page (UI-18). [text] is read aloud. */
enum class TourStop(
    val icon: ImageVector,
    val title: String,
    val text: String,
    /** The page that is open. */
    val page: TourSpot,
    /** The button that the tour presses to get here. Null if this is on the page before. */
    val tap: TourSpot? = null,
) {
    HOME(BrickIcons.home, "This is Home", "Each day starts here, with today's workouts. The bars show how hard each part should feel: taller bars and warmer colors mean harder.", TourSpot.HOME),
    WORKOUT(BrickIcons.of(LoggedSport.INDOOR_BIKE), "A workout", "Tap a workout to see what to do, step by step. The pencil changes it, and the trash can removes it.", TourSpot.HOME),
    LOG(BrickIcons.check, "Its log", "Afterwards, open the Log tab. The planned time is filled in. Correct it if you like, and rate how hard the session was.", TourSpot.HOME),

    /** Only on the tablet, where the menu is hidden. */
    MENU(BrickIcons.menu, "The menu", "The menu takes you to every page.", TourSpot.HOME, TourSpot.MENU),
    CALENDAR(BrickIcons.calendar, "Your calendar", "Your whole plan for a year ahead, and everything you did.", TourSpot.CALENDAR, TourSpot.CALENDAR),
    CHANGE(BrickIcons.swap, "Change your plan", "Hold a workout and drag it to another day. Hold it without moving to edit or delete it. Tap a free spot to add one, once or every week.", TourSpot.CALENDAR),
    ANALYTICS(BrickIcons.analytics, "Your progress", "Charts of your training, fitness and paces. They fill up as you train.", TourSpot.ANALYTICS, TourSpot.ANALYTICS),
    REPORTS(BrickIcons.report, "Your reviews", "Every Monday, Opeka looks at your last week and may suggest a change. You decide.", TourSpot.REPORTS, TourSpot.REPORTS),
    SETTINGS(BrickIcons.settings, "Your settings", "Here you change your time to train and your races, connect a bike trainer, and save a backup.", TourSpot.SETTINGS, TourSpot.SETTINGS),

    /** Back on Home, where the first workout is. */
    LAST(BrickIcons.home, "You're all set", "Your next workout waits here on Home. In the morning, Opeka can also ask for a few numbers. None of them is required.", TourSpot.HOME, TourSpot.HOME),
    ;

    companion object {
        fun all(isTablet: Boolean) = if (isTablet) entries else entries - MENU
    }
}

/** The state of the tour (UI-18). It moves on automatically. */
class Tour(stop: TourStop? = null, paused: Boolean = false, muted: Boolean = false) {
    var stop by mutableStateOf(stop)
        private set
    var isPaused by mutableStateOf(paused)
    var isMuted by mutableStateOf(muted)

    /** The page is explained. Now the ring closes in on the next button. */
    var isTapping by mutableStateOf(false)
    val spots = mutableStateMapOf<TourSpot, Rect>()

    /** The user ended it, but the settings may still say that it is wanted, because saving takes a moment. */
    private var isOver = false

    /** [wanted]: as the settings say. It starts once for each time it was asked for. */
    fun follow(wanted: Boolean, isHome: Boolean) {
        if (!wanted) {
            isOver = false
        } else if (isHome && !isOver && stop == null) {
            isPaused = false
            stop = TourStop.HOME
        }
    }

    fun end() {
        isOver = true
        isTapping = false
        stop = null
    }

    fun after(isTablet: Boolean): TourStop? = TourStop.all(isTablet).let { all -> all.getOrNull(all.indexOf(stop) + 1) }

    /** Null at the first one. */
    fun before(isTablet: Boolean): TourStop? = TourStop.all(isTablet).let { all -> all.getOrNull(all.indexOf(stop) - 1) }

    fun goTo(next: TourStop?) {
        isTapping = false
        if (next != null) stop = next
    }

    companion object {
        val SAVER = Saver<Tour, List<Any>>({ listOf(it.stop?.name.orEmpty(), it.isPaused, it.isMuted) }, { (stop, paused, muted) ->
            Tour(TourStop.entries.find { it.name == stop }, paused as Boolean, muted as Boolean)
        })
    }
}

val LocalTour = staticCompositionLocalOf<Tour?> { null }

/** Tells the tour where a button is. */
@Composable
fun Modifier.tourSpot(spot: TourSpot): Modifier {
    val tour = LocalTour.current ?: return this
    if (tour.stop == null) return this
    return onGloballyPositioned { tour.spots[spot] = it.boundsInRoot() }
}

/**
 * Explains the open page, then shows the next button and presses it. Touches don't reach the app meanwhile. With a
 * screen reader, which reads the texts itself, every step waits for the user.
 */
@Composable
fun TourOverlay(tour: Tour, end: () -> Unit) {
    val stop = tour.stop ?: return
    val isTablet = LocalIsTablet.current
    val context = LocalContext.current
    val make = LocalTourVoice.current
    val voice = remember { make(context) }
    DisposableEffect(Unit) { onDispose { voice.close() } }
    val waits = remember { context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled }
    val next = tour.after(isTablet)
    val ring = remember(stop) { Animatable(1f) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { tour.isPaused = true }
    LaunchedEffect(stop, tour.isPaused, tour.isMuted) {
        if (waits || tour.isPaused) return@LaunchedEffect
        try {
            val spoken = "${stop.title}. ${stop.text}"
            tour.isTapping = false
            val began = withFrameMillis { it }
            val isSaid = !tour.isMuted && voice.say(spoken)
            // Without a voice, as long as it takes to read.
            if (!isSaid) delay(readingMs(spoken))
            // The example needs its time too.
            delay((LEAST_MS - (withFrameMillis { it } - began)).coerceAtLeast(PAUSE_MS))
            if (next?.tap != null) {
                tour.isTapping = true
                ring.snapTo(1f)
                ring.animateTo(0f, tween(RING_MS, easing = FastOutSlowInEasing))
                delay(TAP_MS)
            }
            // At the end it waits for the user.
            tour.goTo(next)
        } finally {
            voice.hush()
        }
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val target = next?.tap?.takeIf { tour.isTapping }?.let { tour.spots[it] }?.translate(-origin)?.takeIf { it.width > 0 && it.left >= 0 }
    BackHandler(onBack = end)
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.blocked()) {
        // Light while the page is explained, and darker around the button.
        val shade = Color.Black.copy(alpha = if (target == null) 0.3f else if (Brick.isLight) 0.45f else 0.6f)
        Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
            drawRect(shade)
            if (target == null) return@Canvas
            val round = CornerRadius(20.dp.toPx())
            val around = target.inflate(4.dp.toPx())
            drawRoundRect(Color.Black, around.topLeft, around.size, round, blendMode = BlendMode.Clear)
            // The ring closes in, and stays whole around a button at the edge of the screen.
            val now = target.inflate((6 + 150 * ring.value).dp.toPx()).intersect(Rect(Offset.Zero, size).deflate(2.dp.toPx()))
            drawRoundRect(Brick.brick, now.topLeft, now.size, round, Stroke(4.dp.toPx()))
            // Shows the tap.
            if (ring.value == 0f) drawRoundRect(Brick.brick, around.topLeft, around.size, round, alpha = 0.35f)
        }
        val isWide = maxWidth > maxHeight
        Box(
            // Above the bar of the phone, and beside the menu of the tablet.
            Modifier.align(if (isWide) Alignment.BottomEnd else Alignment.BottomCenter).padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = if (isTablet) 16.dp else 76.dp)
                .widthIn(max = if (isWide) minOf(560.dp, maxWidth * 0.55f) else 560.dp).heightIn(max = maxHeight * if (isWide) 0.92f else 0.62f),
        ) { TourText(tour, stop, isTablet, waits, end) }
    }
}

/** About 170 words a minute, and a moment to begin. */
private fun readingMs(text: String) = 1_200L + text.split(" ").size * 350L

private const val LEAST_MS = 6_000L
private const val PAUSE_MS = 700L
private const val SCROLL_AFTER_MS = 2_500L
private const val SCROLL_MS = 1_200
private const val RING_MS = 1_300
private const val TAP_MS = 350L

private fun Modifier.blocked() = pointerInput(Unit) {
    // Only what the buttons of the tour didn't take.
    awaitEachGesture { awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() } }
}

@Composable
private fun TourText(tour: Tour, stop: TourStop, isTablet: Boolean, waits: Boolean, end: () -> Unit) =
    Surface(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, RoundedCornerShape(28.dp), Brick.panel, Brick.text, shadowElevation = 8.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(12.dp)) {
            // The buttons stay in view, also on a small phone.
            key(stop) {
                val scroll = rememberScrollState()
                // Where there is little height, the page scrolls to the example.
                LaunchedEffect(waits, scroll.maxValue) {
                    if (waits || scroll.maxValue == 0 || scroll.maxValue == Int.MAX_VALUE) return@LaunchedEffect
                    delay(SCROLL_AFTER_MS)
                    scroll.animateScrollTo(scroll.maxValue, tween(SCROLL_MS))
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(scroll), Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        BrickIcon(stop.icon, null, 30.dp)
                        Text(stop.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    Text(stop.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Normal)
                    TourExample(stop)
                }
            }
            val next = tour.after(isTablet)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val before = tour.before(isTablet)
                IconButton({ tour.goTo(before) }, enabled = before != null) { BrickIcon(BrickIcons.back, "Previous step") }
                if (!waits && next != null) {
                    IconButton({ tour.isPaused = !tour.isPaused }) { if (tour.isPaused) BrickIcon(BrickIcons.play, "Go on") else BrickIcon(BrickIcons.pause, "Pause") }
                }
                if (next != null) IconButton({ tour.goTo(next) }) { BrickIcon(BrickIcons.forward, "Next step") }
                if (!waits) IconButton({ tour.isMuted = !tour.isMuted }) { if (tour.isMuted) BrickIcon(BrickIcons.mute, "Sound on") else BrickIcon(BrickIcons.sound, "Sound off") }
                Box(Modifier.weight(1f))
                if (next == null) Button(end, Modifier.heightIn(min = 48.dp)) { Text("Done") } else TextButton(end, Modifier.heightIn(min = 48.dp)) { Text("Skip the tour", color = Brick.dim) }
            }
        }
    }

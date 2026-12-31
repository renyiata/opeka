package app.opeka.mobile.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Cards in rows of [columns], each row as high as its highest card. A card that gets a new place slides there. */
@Composable
fun CardGrid(columns: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) = Layout(content, modifier.animateContentSize()) { cards, limits ->
    val gap = 16.dp.roundToPx()
    val width = (limits.maxWidth - gap * (columns - 1)) / columns
    val rows = cards.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }.chunked(columns)
    val heights = rows.map { row -> row.maxOf { it.height } }
    layout(limits.maxWidth, heights.sum() + gap * (rows.size - 1).coerceAtLeast(0)) {
        var y = 0
        rows.forEachIndexed { index, row ->
            row.forEachIndexed { column, card -> card.place(column * (width + gap), y) }
            y += heights[index] + gap
        }
    }
}

/** From where it was to where it is now. */
fun Modifier.slides(): Modifier = composed {
    val last = remember { arrayOfNulls<Offset>(1) }
    var from by remember { mutableStateOf(Offset.Zero) }
    var left by remember { mutableFloatStateOf(0f) }
    var moves by remember { mutableIntStateOf(0) }
    LaunchedEffect(moves) {
        if (moves > 0) Animatable(1f).animateTo(0f, tween(SLIDE_MS, easing = FastOutSlowInEasing)) { left = value }
    }
    onPlaced {
        val now = it.positionInParent()
        val before = last[0]
        last[0] = now
        if (before != null && before != now) {
            from = from * left + before - now
            left = 1f
            moves++
        }
    }.graphicsLayer {
        translationX = from.x * left
        translationY = from.y * left
    }
}

/**
 * A logged card gets a check mark and fades, and then [gone] is called (UI-2). Immediately if Android's animations are
 * off.
 */
@Composable
fun Leaving(gone: () -> Unit, card: @Composable () -> Unit) {
    val mark = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    val done by rememberUpdatedState(gone)
    LaunchedEffect(Unit) {
        mark.animateTo(1f, tween(300))
        fade.animateTo(0f, tween(350, delayMillis = 450))
        done()
    }
    Box(Modifier.graphicsLayer { alpha = fade.value; scaleX = 0.9f + 0.1f * fade.value; scaleY = scaleX }) {
        card()
        Box(Modifier.matchParentSize().background(Brick.background.copy(alpha = 0.55f * mark.value), RoundedCornerShape(12.dp)), Alignment.Center) {
            Box(Modifier.graphicsLayer { scaleX = mark.value; scaleY = mark.value }.size(64.dp).background(Brick.ok, CircleShape), Alignment.Center) {
                CompositionLocalProvider(LocalContentColor provides Brick.background) { BrickIcon(BrickIcons.check, "Done", 40.dp) }
            }
        }
    }
}

/** After the last workout of the day (UI-2). Touches go through it. */
@Composable
fun Confetti(end: () -> Unit) {
    val time = remember { Animatable(0f) }
    val done by rememberUpdatedState(end)
    LaunchedEffect(Unit) {
        time.animateTo(1f, tween(CONFETTI_MS, easing = LinearEasing))
        done()
    }
    val colors = listOf(Brick.brick, Brick.ok, effortColor(4.0), effortColor(8.0), effortColor(6.0))
    val pieces = remember { Random(CONFETTI_SEED).let { random -> List(90) { Piece(random.nextFloat(), random.nextFloat(), random.nextFloat(), random.nextInt(colors.size)) } } }
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            pieces.forEach { piece ->
                // Each starts a little later than the one before.
                val own = ((time.value - piece.late * 0.3f) / 0.7f).coerceIn(0f, 1f)
                if (own <= 0f || own >= 1f) return@forEach
                val x = piece.x * size.width + sin((own * 2 + piece.spin) * 2 * PI).toFloat() * 24.dp.toPx()
                val y = (own * 1.1f - 0.05f) * size.height
                val wide = (6 + 6 * piece.spin).dp.toPx()
                rotate(own * 720 * (piece.spin - 0.5f) + piece.x * 360, Offset(x, y)) {
                    drawRect(colors[piece.color], Offset(x - wide / 2, y - wide / 4), Size(wide, wide / 2), alpha = 1 - own * own)
                }
            }
        }
        Surface(
            Modifier.align(Alignment.BottomCenter).padding(24.dp).semantics { liveRegion = LiveRegionMode.Polite }, RoundedCornerShape(24.dp), Brick.panel, Brick.text,
            shadowElevation = 8.dp,
        ) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                CompositionLocalProvider(LocalContentColor provides Brick.ok) { BrickIcon(BrickIcons.check, null) }
                Text("That was the last one for today. Well done!", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

private class Piece(val x: Float, val late: Float, val spin: Float, val color: Int)

private const val SLIDE_MS = 350
private const val CONFETTI_MS = 2800
private const val CONFETTI_SEED = 7

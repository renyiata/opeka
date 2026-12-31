package app.opeka.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * A whole number on a line. It starts without a value and can be cleared again (UI-11), which a Material slider
 * can't show: it always has a thumb, and a tap on the lowest value would change nothing.
 */
@Composable
fun RatingSlider(
    title: String,
    value: Int?,
    range: IntRange,
    onChange: (Int?) -> Unit,
    /** What a screen reader says without a value. */
    unset: String = "Not rated",
    /** The color of each value, such as [effortColor] for an effort (UI-11). Without it, the line is plain. */
    color: ((Double) -> Color)? = null,
) = Column {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { SectionTitle(title) }
        if (value != null) TextButton({ onChange(null) }) { Text("Clear", color = Brick.dim) }
    }
    val change by rememberUpdatedState(onChange)
    val steps = range.last - range.first
    Canvas(
        Modifier.fillMaxWidth().height(48.dp)
            .semantics {
                contentDescription = title
                stateDescription = value?.toString() ?: unset
                progressBarRangeInfo =
                    ProgressBarRangeInfo((value ?: range.first).toFloat(), range.first.toFloat()..range.last.toFloat(), steps - 1)
                setProgress { target ->
                    change(target.roundToInt().coerceIn(range))
                    true
                }
            }
            .pointerInput(range) {
                fun at(x: Float): Int {
                    val inset = INSET.toPx()
                    return (range.first + (x - inset) / (size.width - 2 * inset) * steps).roundToInt().coerceIn(range)
                }
                detectTapGestures { change(at(it.x)) }
            }
            .pointerInput(range) {
                fun at(x: Float): Int {
                    val inset = INSET.toPx()
                    return (range.first + (x - inset) / (size.width - 2 * inset) * steps).roundToInt().coerceIn(range)
                }
                // Only sideways, so the page still scrolls.
                detectHorizontalDragGestures(onDragStart = { change(at(it.x)) }) { touch, _ -> change(at(touch.position.x)) }
            },
    ) {
        val inset = INSET.toPx()
        val track = 10.dp.toPx()
        val top = (size.height - track) / 2
        val round = CornerRadius(track / 2)
        fun x(at: Int) = inset + (size.width - 2 * inset) * (at - range.first) / steps
        val end = value?.let(::x) ?: 0f
        if (color == null) {
            drawRoundRect(Brick.line, Offset(0f, top), Size(size.width, track), round)
            if (value != null) drawRoundRect(Brick.brick, Offset(0f, top), Size(end, track), round)
        } else {
            // Each number has its part of the line, up to halfway to the next one. The parts above the value are pale.
            fun parts(alpha: Float) = range.forEach { at ->
                val from = if (at == range.first) 0f else (x(at - 1) + x(at)) / 2
                val to = if (at == range.last) size.width else (x(at) + x(at + 1)) / 2
                drawRect(color(at.toDouble()), Offset(from, top), Size(to - from, track), alpha)
            }
            val line = Path().apply { addRoundRect(RoundRect(Rect(0f, top, size.width, top + track), round)) }
            clipPath(line) {
                parts(PALE)
                clipRect(right = end) { parts(1f) }
            }
        }
        // Unreached parts are pale, so the light look needs the outline (UI-16).
        if (Brick.isLight) drawRoundRect(Brick.easy, Offset(0f, top), Size(size.width, track), round, Stroke(1.dp.toPx()))
        if (value != null) {
            drawCircle(Brick.text, inset, Offset(end, size.height / 2))
            color?.let { drawCircle(it(value.toDouble()), inset - 3.dp.toPx(), Offset(end, size.height / 2)) }
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        range.forEach { at ->
            // A screen reader already has the line above.
            Box(Modifier.width(INSET * 2).height(48.dp).pointerInput(at) { detectTapGestures { change(at) } }.clearAndSetSemantics { }, Alignment.TopCenter) {
                Text("$at", color = if (at == value) Brick.text else Brick.dim, fontWeight = FontWeight.Bold.takeIf { at == value })
            }
        }
    }
}

/** Half the width of a number below the line, and the radius of the thumb. */
private val INSET = 14.dp

private const val PALE = 0.35f

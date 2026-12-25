package app.opeka.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * A whole number on a line. It starts without a value and can be cleared again (UI-11), which a Material slider
 * can't show: it always has a thumb, and a tap on the lowest value would change nothing.
 */
@Composable
fun RatingSlider(title: String, value: Int?, range: IntRange, onChange: (Int?) -> Unit, unset: String = "Not rated") = Column {
    SectionTitle(title)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(value?.toString() ?: unset, style = MaterialTheme.typography.headlineSmall)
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
        drawRoundRect(Brick.line, Offset(0f, top), Size(size.width, track), round)
        if (value != null) {
            val x = inset + (size.width - 2 * inset) * (value - range.first) / steps
            drawRoundRect(Brick.brick, Offset(0f, top), Size(x, track), round)
            drawCircle(Brick.text, inset, Offset(x, size.height / 2))
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        range.forEach { Text("$it", Modifier.width(INSET * 2), color = Brick.dim, textAlign = TextAlign.Center) }
    }
}

/** Half the width of a number below the line, and the radius of the thumb. */
private val INSET = 14.dp

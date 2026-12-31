package app.opeka.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.opeka.core.load.Difficulty
import app.opeka.core.load.EffortBlock
import app.opeka.core.load.durationText

/** The colors of RPE (UI-4): grey 0-2, light blue 3-4, green 5-6, orange 7-8, red 9-10. */
fun effortColor(effort: Double) = when {
    effort < 2.5 -> tone(0xFF8D8782, 0xFF7D7772)
    effort < 4.5 -> tone(0xFF7CC4EE, 0xFF2885B9)
    effort < 6.5 -> tone(0xFF4FAE6A, 0xFF2F8A4B)
    effort < 8.5 -> tone(0xFFEF8A34, 0xFFC4620B)
    else -> tone(0xFFDC3F3A, 0xFFC22F2A)
}

/** The light look needs deeper colors, or the light blue would hardly be visible (UI-16). */
private fun tone(dark: Long, light: Long) = Color(if (Brick.isLight) light else dark)

/** A workout on the fixed scale of RPE 0-10, so an easy one stays low (UI-4). [axes] adds the scale and the time. */
@Composable
fun EffortGraph(blocks: List<EffortBlock>, modifier: Modifier = Modifier, axes: Boolean = false) {
    val total = blocks.sumOf { it.seconds.toLong() }
    if (total == 0L) return
    val measurer = rememberTextMeasurer()
    val style: TextStyle = MaterialTheme.typography.bodySmall.copy(color = Brick.dim)
    Canvas(modifier.fillMaxWidth().semantics { contentDescription = "Expected effort over ${durationText(total)}" }) {
        val left = if (axes) 28.dp.toPx() else 0f
        val height = size.height - if (axes) 22.dp.toPx() else 0f
        val width = size.width - left
        fun y(effort: Double) = height * (1 - effort / HIGHEST).toFloat()
        if (axes) {
            for (effort in listOf(0, 5, 10)) {
                drawLine(Brick.line, Offset(left, y(effort.toDouble())), Offset(size.width, y(effort.toDouble())))
                val text = measurer.measure("$effort", style)
                val top = (y(effort.toDouble()) - text.size.height / 2f).coerceIn(0f, height - text.size.height)
                drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), top))
            }
            for (part in listOf(0f, 0.5f, 1f)) {
                val text = measurer.measure(durationText((total * part).toLong()), style)
                drawText(text, topLeft = Offset(left + (width - text.size.width) * part, height + 4.dp.toPx()))
            }
        }
        var before = 0L
        blocks.forEach { block ->
            // Whole pixels, so blocks touch without a hairline between them.
            val start = kotlin.math.round(left + width * before / total)
            before += block.seconds
            val end = kotlin.math.round(left + width * before / total)
            if (block.at(0.0) == 0.0 && block.at(1.0) == 0.0) return@forEach
            val points = if (block.isFlat) 1 else RAMP_POINTS
            val outline = Path().apply {
                moveTo(start, height)
                (0..points).forEach { lineTo(start + (end - start) * it / points, y(block.at(it / points.toDouble()))) }
                lineTo(end, height)
                close()
            }
            val colors = (0..points).map { it / points.toFloat() to effortColor(block.at(it / points.toDouble())) }
            if (colors.distinctBy { it.second }.size == 1) {
                drawPath(outline, colors.first().second)
            } else {
                drawPath(outline, Brush.horizontalGradient(*colors.toTypedArray(), startX = start, endX = end))
            }
        }
    }
}

private const val HIGHEST = 10
private const val RAMP_POINTS = 20

fun Difficulty.text() = when (this) {
    Difficulty.EASY -> "Easy"
    Difficulty.MEDIUM -> "Medium"
    Difficulty.HARD -> "Hard"
}

/** One, two or three bars (UI-13). */
@Composable
fun DifficultyBars(difficulty: Difficulty, modifier: Modifier = Modifier) =
    Canvas(modifier.size(19.dp, 16.dp).semantics { contentDescription = difficulty.text() }) {
        val step = size.width / 17
        for (bar in 0..2) {
            val height = size.height * (bar + 1) / 3
            drawRoundRect(
                Brick.text,
                topLeft = Offset(bar * 6 * step, size.height - height),
                size = Size(4.6f * step, height),
                cornerRadius = CornerRadius(step),
                alpha = if (bar <= difficulty.ordinal) 1f else 0.28f,
            )
        }
    }

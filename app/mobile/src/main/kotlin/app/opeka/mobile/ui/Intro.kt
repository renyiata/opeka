package app.opeka.mobile.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.LoggedSport
import kotlinx.coroutines.delay

/** How far along the first start is: this page of all its pages. */
data class Progress(val at: Int, val of: Int)

/** A page of the first start (UI-14): one idea, in the middle of the screen, with a picture and few words. */
@Composable
fun IntroPage(
    title: String,
    text: String? = null,
    back: (() -> Unit)? = null,
    progress: Progress? = null,
    picture: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = Column(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(56.dp)) { if (back != null) IconButton(back, Modifier.size(56.dp)) { BrickIcon(BrickIcons.back, "Back", 32.dp) } }
        Box(Modifier.weight(1f), Alignment.Center) { progress?.let { Dots(it) } }
        // As wide as the back button, so the dots stay in the middle.
        Box(Modifier.size(56.dp))
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = this@BoxWithConstraints.maxHeight).padding(horizontal = 24.dp, vertical = 16.dp),
                Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
                Alignment.CenterHorizontally,
            ) {
                picture?.invoke()
                Text(
                    title, Modifier.semantics { heading() }, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold,
                    style = if (LocalIsTablet.current) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium,
                )
                text?.let { IntroText(it) }
                content()
            }
        }
    }
}

@Composable
fun IntroText(text: String, color: Color = Color.Unspecified) =
    Text(text, Modifier.widthIn(max = 620.dp), color, textAlign = TextAlign.Center, fontWeight = FontWeight.Normal,
        style = if (LocalIsTablet.current) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)

/** Good to know, below the buttons. */
@Composable
fun IntroNote(text: String) = Text(text, Modifier.widthIn(max = 620.dp), Brick.dim, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)

/** Two short answers beside each other. */
@Composable
fun ShortAnswers(options: List<Pair<String, String>>, chosen: String?, choose: (String) -> Unit) =
    Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) {
        options.forEach { (value, text) ->
            val isChosen = value == chosen
            val shape = RoundedCornerShape(22.dp)
            Surface(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = 64.dp).clip(shape).selectable(isChosen, role = Role.RadioButton) { choose(value) }, shape,
                if (isChosen) Brick.brick else Brick.panel, if (isChosen) Brick.onBrick else Brick.text, border = BorderStroke(1.dp, if (isChosen) Brick.brick else Brick.easy),
            ) {
                Box(Modifier.padding(12.dp), Alignment.Center) { Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium) }
            }
        }
    }

@Composable
private fun Dots(progress: Progress) =
    Row(Modifier.semantics { contentDescription = "Step ${progress.at + 1} of ${progress.of}" }, Arrangement.spacedBy(8.dp)) {
        repeat(progress.of) { at ->
            Box(Modifier.height(10.dp).width(if (at == progress.at) 30.dp else 10.dp).background(if (at <= progress.at) Brick.brick else Brick.line, CircleShape))
        }
    }

/** The one thing to do next. Tall, and never from edge to edge on a tablet. */
@Composable
fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.widthIn(max = 440.dp).fillMaxWidth().heightIn(min = 76.dp), enabled, RoundedCornerShape(26.dp)) {
        Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }

/** The other answer, as easy to press as [BigButton]. */
@Composable
fun BigOutlinedButton(text: String, onClick: () -> Unit) =
    OutlinedButton(
        onClick, Modifier.widthIn(max = 440.dp).fillMaxWidth().heightIn(min = 76.dp), shape = RoundedCornerShape(26.dp),
        border = BorderStroke(2.dp, Brick.easy), colors = ButtonDefaults.outlinedButtonColors(contentColor = Brick.text),
    ) { Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium) }

/** Something few people need. */
@Composable
fun QuietButton(text: String, onClick: () -> Unit) =
    TextButton(onClick, Modifier.heightIn(min = 56.dp)) { Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium) }

/** Cards beside each other on the tablet, all as tall as the tallest, and below each other on the phone. */
@Composable
fun <T> PictureCards(options: List<T>, card: @Composable (T, Modifier) -> Unit) =
    if (LocalIsTablet.current) {
        Row(Modifier.widthIn(max = if (options.size == 2) 760.dp else (options.size * 280).dp).height(IntrinsicSize.Max), Arrangement.spacedBy(16.dp)) {
            options.forEach { card(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { options.forEach { card(it, Modifier.fillMaxWidth()) } }
    }

/** An answer to choose. The chosen one has a thick border and a check mark, so it isn't told by color alone. */
@Composable
fun PictureCard(title: String, text: String, isChosen: Boolean, modifier: Modifier, choose: () -> Unit, picture: @Composable () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Surface(modifier.clip(shape).selectable(isChosen, role = Role.RadioButton, onClick = choose), shape, Brick.panel, Brick.text, border = BorderStroke(if (isChosen) 4.dp else 1.dp, if (isChosen) Brick.brick else Brick.line)) {
        Box {
            if (LocalIsTablet.current) {
                Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                    Box(Modifier.heightIn(min = 72.dp), Alignment.Center) { picture() }
                    CardText(title, text, TextAlign.Center)
                }
            } else {
                Row(Modifier.padding(20.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                    Box(Modifier.width(72.dp), Alignment.Center) { picture() }
                    Column(Modifier.weight(1f).padding(end = 24.dp), Arrangement.spacedBy(4.dp)) { CardText(title, text, TextAlign.Start) }
                }
            }
            if (isChosen) {
                Box(Modifier.align(Alignment.TopEnd).padding(12.dp).size(32.dp).background(Brick.brick, CircleShape), Alignment.Center) {
                    CompositionLocalProvider(LocalContentColor provides Brick.onBrick) { BrickIcon(BrickIcons.check, null, 22.dp) }
                }
            }
        }
    }
}

@Composable
private fun CardText(title: String, text: String, align: TextAlign) {
    Text(title, textAlign = align, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    if (text.isNotEmpty()) Text(text, color = Brick.dim, textAlign = align, style = MaterialTheme.typography.bodyLarge)
}

/** An icon in a circle. It pops up after [delayMs]. */
@Composable
fun Medal(icon: ImageVector, color: Color, size: Dp = 88.dp, delayMs: Long = 0) =
    Box(Modifier.popUp(delayMs).size(size).background(color, CircleShape), Alignment.Center) {
        CompositionLocalProvider(LocalContentColor provides Color.White) { BrickIcon(icon, null, size * 0.58f) }
    }

/** The four sports in their colors, one after the other. */
@Composable
fun SportMedals(size: Dp = 88.dp, sports: List<LoggedSport> = SPORTS, pops: Boolean = true) =
    Row(horizontalArrangement = Arrangement.spacedBy(size / 5)) {
        sports.forEachIndexed { at, sport -> Medal(BrickIcons.of(sport), Brick.medalOf(sport), size, if (pops) 150L + 90 * at else 0) }
    }

private val SPORTS = listOf(LoggedSport.SWIM, LoggedSport.INDOOR_BIKE, LoggedSport.RUN, LoggedSport.STRENGTH)

@Composable
private fun Modifier.popUp(delayMs: Long): Modifier {
    if (delayMs == 0L) return this
    val size = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(delayMs)
        size.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow))
    }
    return scale(size.value)
}

/** Bars like the difficulty of a workout. */
@Composable
fun LevelBars(filled: Int, of: Int = 3) = Row(Modifier.height(64.dp), Arrangement.spacedBy((24 / of).dp), Alignment.Bottom) {
    repeat(of) { at -> Box(Modifier.width((48 / of).dp).fillMaxHeight((at + 1f) / of).background(if (at < filled) Brick.brick else Brick.line, RoundedCornerShape(6.dp))) }
}

/** The logo: docs/icon/opeka.svg, drawn at any size. */
@Composable
fun OpekaLogo(size: Dp) = Canvas(Modifier.size(size).clip(RoundedCornerShape(size * 0.24f)).semantics { contentDescription = "Opeka" }) { drawLogo() }

private fun DrawScope.drawLogo() {
    val unit = size.width / 180
    drawRect(Brush.verticalGradient(listOf(Color(0xFFFFF9EF), Color(0xFFF1D5AE))))
    withTransform({
        scale(unit, unit, Offset.Zero)
        translate(13.5f, 7.5f)
        scale(0.85f, 0.85f, Offset.Zero)
    }) {
        withTransform({ scale(1f, 14f / 76, Offset(90f, 160f)) }) {
            drawCircle(Brush.radialGradient(listOf(Color(0x802A0B04), Color(0x002A0B04)), Offset(90f, 160f), 76f), 76f, Offset(90f, 160f))
        }
        ribbon(listOf(-0.5f to -65f, 40.4f to -65f, 106f to 88f, 72f to 88f), 0xFF3F8FE0, 0xFF0F4C8E)
        ribbon(listOf(180.5f to -65f, 139.6f to -65f, 74f to 88f, 108f to 88f), 0xFF4CC77C, 0xFF1F7A42)
        block(66f, 74f, 48f, 26f, 9f, 0xFFFFFFFF, 0xFFAEB7C6)
        block(28f, 90f, 124f, 68f, 16f, 0xFF651A09, 0xFF651A09)
        block(28f, 90f, 124f, 58f, 16f, 0xFFDB5A34, 0xFF9C2D13)
        drawLine(Color(0xBFFFC3A8), Offset(44f, 94f), Offset(136f, 94f), 3f, StrokeCap.Round)
        block(50f, 106f, 80f, 26f, 10f, 0xFF6A1C0B, 0xFF9A3015)
    }
}

private fun DrawScope.ribbon(corners: List<Pair<Float, Float>>, top: Long, bottom: Long) {
    val path = Path().apply {
        corners.forEachIndexed { at, (x, y) -> if (at == 0) moveTo(x, y) else lineTo(x, y) }
        close()
    }
    drawPath(path, Brush.verticalGradient(listOf(Color(top), Color(bottom)), -65f, 88f))
}

private fun DrawScope.block(x: Float, y: Float, width: Float, height: Float, round: Float, top: Long, bottom: Long) =
    drawRoundRect(Brush.verticalGradient(listOf(Color(top), Color(bottom)), y, y + height), Offset(x, y), Size(width, height), CornerRadius(round))

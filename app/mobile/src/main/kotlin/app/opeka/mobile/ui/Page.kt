package app.opeka.mobile.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.LoggedSport

/** Whether there is room for two columns and the menu slides in from the left (UI-1). */
val LocalIsTablet = staticCompositionLocalOf { false }

/** Opens the menu. Null where there is none: on the phone, and wherever something has to be answered first. */
val LocalOpenMenu = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Whether something behind the tablet's menu needs the user. */
val LocalMenuBadge = staticCompositionLocalOf { false }

/** Shows a (!) on its corner if something there needs the user. */
@Composable
fun Badged(isShown: Boolean, icon: @Composable () -> Unit) =
    BadgedBox({ if (isShown) Badge { Text("!") } }) { icon() }

/** A scrolling page with a title, as wide as the screen. */
@Composable
fun Page(
    title: String,
    back: (() -> Unit)? = null,
    /** At the top right. */
    corner: @Composable () -> Unit = {},
    /** The sports of a workout page, for its frame (UI-17). A brick has two, from top to bottom. */
    sports: List<LoggedSport> = emptyList(),
    content: @Composable ColumnScope.() -> Unit,
) =
    Column(
        Modifier.fillMaxSize().framed(sports).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            MenuButton()
            if (back != null) IconButton(back) { BrickIcon(BrickIcons.back, "Back") }
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            corner()
        }
        content()
    }

/** A frame like the border of a trading card. It stays in place while the page scrolls. */
private fun Modifier.framed(sports: List<LoggedSport>): Modifier {
    if (sports.isEmpty()) return this
    val colors = sports.map(Brick::frameOf)
    val brush = if (colors.size == 1) SolidColor(colors.single()) else Brush.verticalGradient(colors)
    val shape = RoundedCornerShape(28.dp)
    return padding(4.dp).border(7.dp, brush, shape).clip(shape).padding(7.dp)
}

@Composable
fun MenuButton() {
    val open = LocalOpenMenu.current ?: return
    IconButton(open, Modifier.tourSpot(TourSpot.MENU)) { Badged(LocalMenuBadge.current) { BrickIcon(BrickIcons.menu, "Menu") } }
}

/** Side by side on the tablet, one below the other on the phone. */
@Composable
fun TwoColumns(first: @Composable ColumnScope.() -> Unit, second: @Composable ColumnScope.() -> Unit) {
    val space = Arrangement.spacedBy(16.dp)
    if (LocalIsTablet.current) {
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(1f), space, content = first)
            Column(Modifier.weight(1f), space, content = second)
        }
    } else {
        Column(verticalArrangement = space) {
            first()
            second()
        }
    }
}

@Composable
fun SectionTitle(text: String) =
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)

@Composable
fun Dim(text: String) = Text(text, color = Brick.dim)

/** Something the rider should notice. Never told by color alone. */
@Composable
fun Warning(text: String) = Text("⚠ $text", color = Brick.warn)

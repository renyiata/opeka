package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Whether there is room for two columns and the menu slides in from the left (UI-1). */
val LocalIsTablet = staticCompositionLocalOf { false }

/** Opens the menu. Null where there is none: on the phone, and wherever something has to be answered first. */
val LocalOpenMenu = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Whether something behind the tablet's menu needs me. */
val LocalMenuBadge = staticCompositionLocalOf { false }

/** With a (!) on its corner if something there needs me. */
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
    content: @Composable ColumnScope.() -> Unit,
) =
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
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

@Composable
fun MenuButton() {
    val open = LocalOpenMenu.current ?: return
    IconButton(open) { Badged(LocalMenuBadge.current) { BrickIcon(BrickIcons.menu, "Menu") } }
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

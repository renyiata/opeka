package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** The instructions of a workout, and its log (UI-7). Each keeps what was typed while the other is shown. */
@Composable
fun ColumnScope.WorkoutTabs(key: String, startsOnLog: Boolean, workout: @Composable ColumnScope.() -> Unit, log: @Composable ColumnScope.() -> Unit) {
    var onLog by rememberSaveable(key) { mutableStateOf(startsOnLog) }
    val tabs = rememberSaveableStateHolder()
    PrimaryTabRow(if (onLog) 1 else 0, containerColor = Color.Transparent, contentColor = Brick.text) {
        listOf("Workout" to false, "Log" to true).forEach { (name, isLog) ->
            Tab(
                onLog == isLog, { onLog = isLog }, Modifier.heightIn(min = 48.dp), selectedContentColor = Brick.brick, unselectedContentColor = Brick.dim,
                text = { Text(name, style = MaterialTheme.typography.titleMedium) },
            )
        }
    }
    tabs.SaveableStateProvider(onLog) { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { if (onLog) log() else workout() } }
}

/** A button at the top right of a workout, for example to change or remove it. */
@Composable
fun CornerButton(icon: ImageVector, description: String, onClick: () -> Unit) =
    IconButton(onClick, colors = IconButtonDefaults.iconButtonColors(containerColor = Brick.button, contentColor = Brick.brick)) { BrickIcon(icon, description) }

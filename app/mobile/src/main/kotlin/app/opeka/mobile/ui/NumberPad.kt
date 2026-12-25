package app.opeka.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.unit.dp

/** Only accessibility services that declare themselves as tools for disabled people may read it (SYS-21). */
fun Modifier.sensitive() = semantics { isSensitiveData = true }

/**
 * Digits without the keyboard of the device, which is an app of its own and could keep what is typed (SYS-21).
 * [change] gets the digits as they are after a tap.
 */
@Composable
fun NumberPad(value: String, digits: Int, change: (String) -> Unit) = Column(
    Modifier.widthIn(max = 360.dp).fillMaxWidth().sensitive(),
    Arrangement.spacedBy(8.dp),
) {
    listOf("123", "456", "789").forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { digit -> Key(digit.toString(), Modifier.weight(1f)) { change((value + digit).take(digits)) } }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Key("Clear", Modifier.weight(1f)) { change("") }
        Key("0", Modifier.weight(1f)) { change((value + "0").take(digits)) }
        Key("Delete", Modifier.weight(1f)) { change(value.dropLast(1)) }
    }
}

@Composable
private fun Key(text: String, modifier: Modifier, tap: () -> Unit) =
    OutlinedButton(tap, modifier.heightIn(min = 56.dp)) { Text(text, maxLines = 1) }

/** Shows what the [NumberPad] entered. Tapping it makes the pad type here. */
@Composable
fun PadField(label: String, value: String, selected: Boolean, select: () -> Unit) = Surface(
    onClick = select,
    modifier = Modifier.fillMaxWidth().sensitive(),
    shape = MaterialTheme.shapes.small,
    border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) Brick.brick else Brick.dim),
) {
    Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.SpaceBetween) {
        Text(label)
        Text(value.ifEmpty { "--" }, style = MaterialTheme.typography.titleLarge)
    }
}

package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.LoggedSport
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** Monday to Sunday beside each other. */
@Composable
fun WeekColumns(modifier: Modifier = Modifier, dayModifier: @Composable (DayOfWeek) -> Modifier = { Modifier }, content: @Composable ColumnScope.(DayOfWeek) -> Unit) =
    Row(modifier.fillMaxWidth()) {
        DayOfWeek.entries.forEach { day ->
            Column(Modifier.weight(1f).then(dayModifier(day)), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                Text(day.getDisplayName(TextStyle.SHORT, Locale.US), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                content(day)
            }
        }
    }

/** A sport and its name. */
@Composable
fun NamedMedal(sport: LoggedSport, size: Dp, modifier: Modifier = Modifier) = Column(modifier, Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
    Medal(BrickIcons.of(sport), Brick.medalOf(sport), size)
    Text(sport.kind.text, softWrap = false, overflow = TextOverflow.Visible, style = MaterialTheme.typography.labelMedium)
}

@Composable
fun RestDay(size: Dp) = Text("Rest", Modifier.padding(top = size / 4), Brick.dim, style = MaterialTheme.typography.labelMedium)

/** Which sport is on which day, so that the pictures need no explanation (UI-14). */
@Composable
fun WeekPicture(title: String, week: Map<DayOfWeek, List<LoggedSport>>, after: String) = Card(Modifier.widthIn(max = 860.dp).fillMaxWidth()) {
    val size = if (LocalIsTablet.current) 48.dp else 34.dp
    val spoken = DayOfWeek.entries.joinToString(". ") { day ->
        "${day.getDisplayName(TextStyle.FULL, Locale.US)}: ${week[day]?.joinToString(" and ") { it.kind.text.lowercase() } ?: "rest"}"
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        WeekColumns(Modifier.clearAndSetSemantics { contentDescription = spoken }) { day ->
            val sports = week[day]
            when {
                sports == null -> RestDay(size)
                // Two sports on one day, beside each other where there is room.
                LocalIsTablet.current -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { sports.forEach { NamedMedal(it, size) } }
                else -> sports.forEach { NamedMedal(it, size) }
            }
        }
        Text(after, color = Brick.dim, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
    }
}

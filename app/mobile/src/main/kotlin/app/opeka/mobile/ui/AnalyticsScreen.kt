package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private const val BODY = "BODY"

/** Charts from everything logged (UI-10). [open] shows the entries of a reading. */
@Composable
fun AnalyticsScreen(log: LogUi, open: (Reading) -> Unit) = Page("Analytics") {
    var period by rememberSaveable { mutableStateOf(Period.MONTH) }
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var volume by rememberSaveable { mutableStateOf(Volume.TIME) }
    var lift by rememberSaveable { mutableStateOf<String?>(null) }
    if (!log.loaded) return@Page
    val data = remember(log, period) { AnalyticsData(log, period) }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val toggle = { name: String -> chosen = if (name in chosen) chosen - name else chosen + name }
        SportKind.entries.forEach { kind ->
            FilterButton(kind.name in chosen, Brick.of(kind.sport), { toggle(kind.name) }, Modifier.weight(1f)) {
                BrickIcon(BrickIcons.of(kind.sport), kind.text)
            }
        }
        FilterButton(BODY in chosen, Brick.brick, { toggle(BODY) }, Modifier.weight(1f)) { BrickIcon(BrickIcons.body, "Body") }
    }
    Menu(period.text, Period.entries.map { it to it.text }) { period = it }

    val all = chosen.isEmpty()
    val sports = SportKind.entries.filter { all || it.name in chosen }
    val body = all || BODY in chosen
    val line = { chart: LineChart -> @Composable { LineChartCard(chart, data.first, data.today) } }
    val cards = buildList<@Composable () -> Unit> {
        if (sports.isNotEmpty()) add { VolumeCard(data.bars(sports), data.barUnit, volume) { volume = it } }
        if (sports.any { it != SportKind.STRENGTH }) add(line(data.longest(sports)))
        log.estimate?.takeIf { all }?.let { add { EstimateCard(it, log) } }
        if (all) {
            add(line(data.fitness()))
            add(line(data.ratio()))
        }
        if (sports.isNotEmpty()) add { DifficultyCard(data.difficulty(sports)) }
        if (SportKind.SWIM in sports) add(line(data.swimPace()))
        if (SportKind.BIKE in sports) {
            add(line(data.ftp()))
            add(line(data.bestPower()))
            add(line(data.powerPerHeartbeat()))
        }
        if (SportKind.BIKE in sports || body) add(line(data.wattsPerKilogram()))
        if (SportKind.RUN in sports) {
            add(line(data.runPace()))
            add(line(data.hrByPace()))
        }
        if (SportKind.STRENGTH in sports) {
            add(line(data.strengthScore()))
            val shown = data.exercises.find { it.first == lift } ?: data.exercises.firstOrNull()
            if (shown != null) {
                add {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Menu(shown.second, data.exercises) { lift = it }
                        key(shown.first) { LineChartCard(data.exercise(shown.first), data.first, data.today) }
                    }
                }
            }
        }
        if (body) {
            add { LineChartCard(data.weight(), data.first, data.today) { open(Reading.WEIGHT) } }
            add { LineChartCard(data.sleep(), data.first, data.today) { open(Reading.SLEEP) } }
            add { LineChartCard(data.readiness(), data.first, data.today) { open(Reading.READINESS) } }
        }
    }
    if (LocalIsTablet.current) {
        cards.chunked(2).forEach { pair -> SideBySide({ pair[0]() }) { pair.getOrNull(1)?.invoke() } }
    } else {
        cards.forEach { it() }
    }
}

@Composable
private fun FilterButton(
    isChosen: Boolean,
    color: Color,
    toggle: () -> Unit,
    modifier: Modifier,
    icon: @Composable () -> Unit,
) = OutlinedButton(
    toggle,
    modifier.heightIn(min = 48.dp).semantics { selected = isChosen },
    colors = ButtonDefaults.outlinedButtonColors(containerColor = if (isChosen) color else Brick.panel, contentColor = Brick.text),
    contentPadding = PaddingValues(4.dp),
) { icon() }

/** A drop-down menu that shows what is chosen. */
@Composable
private fun <T> Menu(shown: String, options: List<Pair<T, String>>, choose: (T) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    OutlinedButton({ open = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("$shown  ▾", color = Brick.text) }
    DropdownMenu(open, { open = false }) {
        options.forEach { (value, text) ->
            DropdownMenuItem({ Text(text) }, {
                open = false
                choose(value)
            })
        }
    }
}

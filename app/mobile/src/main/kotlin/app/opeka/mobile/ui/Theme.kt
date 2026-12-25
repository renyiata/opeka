package app.opeka.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import app.opeka.mobile.data.LoggedSport

/** The colors in docs/screens/ride.html. Always dark, so the ride screen reads the same in any light. */
object Brick {
    val background = Color(0xFF14110F)
    val panel = Color(0xFF1F1A17)
    val line = Color(0xFF3A322D)
    val text = Color(0xFFF6F1EC)
    val dim = Color(0xFFB5A9A0)
    val brick = Color(0xFFE2673F)
    val onBrick = Color(0xFF1B0D07)
    val easy = Color(0xFF7A6A60)
    val ok = Color(0xFF7CC58F)
    val warn = Color(0xFFF2B84B)
    val onWarn = Color(0xFF241A05)

    /** A decrease in the weekly review. */
    val less = Color(0xFFFF6B5E)

    /** Measured power in graphs. Told apart from [brick], the target, with any color vision. */
    val power = Color(0xFF3F8FE0)

    /** Measured cadence in graphs, lighter than every other line. */
    val cadence = Color(0xFFF3E3A6)

    /** The colors in docs/screens/app.html: a background for each sport (UI-3), and for days in the calendar (UI-5). */
    val run = Color(0xFF7D2A25)
    val swim = Color(0xFF1F4B82)
    val bike = Color(0xFF1F5C3B)
    val strength = Color(0xFF735A0C)
    val unwell = Color(0xFF4A1616)
    val travel = Color(0xFF122C4A)

    fun of(sport: LoggedSport) = when (sport) {
        LoggedSport.SWIM -> swim
        LoggedSport.RUN -> run
        LoggedSport.OUTDOOR_BIKE, LoggedSport.INDOOR_BIKE -> bike
        LoggedSport.STRENGTH -> strength
    }
}

@Composable
fun OpekaTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Brick.brick,
        onPrimary = Brick.onBrick,
        secondaryContainer = Brick.brick,
        onSecondaryContainer = Brick.onBrick,
        background = Brick.background,
        onBackground = Brick.text,
        surface = Brick.background,
        onSurface = Brick.text,
        onSurfaceVariant = Brick.dim,
        surfaceContainerLow = Brick.panel,
        surfaceContainerHighest = Brick.panel,
        outline = Brick.easy,
        outlineVariant = Brick.line,
        error = Brick.warn,
        onError = Brick.onWarn,
    ),
    content = content,
)

package app.opeka.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import app.opeka.mobile.data.LoggedSport

/**
 * The colors in docs/screens/ride.html, and a light set beside them (UI-16). Reading one in a page or a drawing follows
 * the setting, so never keep one in a constant.
 */
object Brick {
    /** Only [OpekaTheme] sets it. */
    var isLight by mutableStateOf(false)
        internal set

    private fun pick(dark: Long, light: Long) = Color(if (isLight) light else dark)

    val background get() = pick(0xFF14110F, 0xFFFAF6F0)
    val panel get() = pick(0xFF1F1A17, 0xFFE9DDCF)

    /** In a button that isn't the main one: darker than a card in the light look, so it can be told from it. */
    val button get() = if (isLight) Color(0xFFDCCBB8) else Color.Transparent
    val line get() = pick(0xFF3A322D, 0xFFAE9E8F)
    val text get() = pick(0xFFF6F1EC, 0xFF241C17)
    val dim get() = pick(0xFFB5A9A0, 0xFF594D43)
    val brick get() = pick(0xFFE2673F, 0xFF9A3413)
    val onBrick get() = pick(0xFF1B0D07, 0xFFFFFFFF)
    val easy get() = pick(0xFF7A6A60, 0xFF75665B)

    /** Around cards and buttons. */
    val edge get() = pick(0xFF3A322D, 0xFF75665B)
    val ok get() = pick(0xFF7CC58F, 0xFF1F6335)
    val warn get() = pick(0xFFF2B84B, 0xFF744B00)
    val onWarn get() = pick(0xFF241A05, 0xFFFFFFFF)

    /** A decrease in the weekly review. */
    val less get() = pick(0xFFFF6B5E, 0xFFA6261C)

    /** Measured power in graphs. Told apart from [brick], the target, with any color vision. */
    val power get() = pick(0xFF3F8FE0, 0xFF1F69BC)

    /** Measured cadence in graphs, lighter than every other line. */
    val cadence get() = pick(0xFFF3E3A6, 0xFF786308)

    /** The colors in docs/screens/app.html: a background for each sport (UI-3), and for days in the calendar (UI-5). */
    val run get() = pick(0xFF7D2A25, 0xFFEFB4AD)
    val swim get() = pick(0xFF1F4B82, 0xFFB3CDEB)
    val bike get() = pick(0xFF1F5C3B, 0xFFACD5BA)
    val strength get() = pick(0xFF735A0C, 0xFFE9CF80)
    val unwell get() = pick(0xFF4A1616, 0xFFE9A59E)
    val travel get() = pick(0xFF122C4A, 0xFF9FBFE3)

    /** The frame of a workout page (UI-17): the color of the sport, a little stronger, because a thin line looks weaker than a card. */
    fun frameOf(sport: LoggedSport) = when (sport) {
        LoggedSport.SWIM -> pick(0xFF2F69B0, 0xFF2F69B0)
        LoggedSport.RUN -> pick(0xFFA83A33, 0xFFA83A33)
        LoggedSport.OUTDOOR_BIKE, LoggedSport.INDOOR_BIKE -> pick(0xFF2E8154, 0xFF2A7148)
        LoggedSport.STRENGTH -> pick(0xFF997914, 0xFF7A5D05)
    }

    /** Behind a white icon, the same in both looks. The colors of the logo, with red for the run and yellow for strength. */
    fun medalOf(sport: LoggedSport) = when (sport) {
        LoggedSport.SWIM -> Color(0xFF2B73C4)
        LoggedSport.RUN -> Color(0xFFC4423A)
        LoggedSport.OUTDOOR_BIKE, LoggedSport.INDOOR_BIKE -> Color(0xFF2B8A52)
        LoggedSport.STRENGTH -> Color(0xFFA67C00)
    }

    fun of(sport: LoggedSport) = when (sport) {
        LoggedSport.SWIM -> swim
        LoggedSport.RUN -> run
        LoggedSport.OUTDOOR_BIKE, LoggedSport.INDOOR_BIKE -> bike
        LoggedSport.STRENGTH -> strength
    }
}

/** [light] is my choice in Settings. A ride is always dark, so its screen and the panels over the 3D view read the same in any light (VIEW-8). */
@Composable
fun OpekaTheme(light: Boolean = false, content: @Composable () -> Unit) {
    // Before anything below reads a color.
    if (Brick.isLight != light) Brick.isLight = light
    // Dialogs and menus, which would have a purple tint.
    val usual = if (light) lightColorScheme(surfaceContainer = Brick.panel, surfaceContainerHigh = Brick.panel) else darkColorScheme()
    MaterialTheme(
        colorScheme = usual.copy(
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
            outlineVariant = Brick.edge,
            error = Brick.warn,
            onError = Brick.onWarn,
        ),
        content = content,
    )
}

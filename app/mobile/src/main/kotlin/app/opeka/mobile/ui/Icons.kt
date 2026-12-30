package app.opeka.mobile.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.LoggedSport

/** The line icons in docs/screens/app.html, on a grid of 24. */
object BrickIcons {
    val home = icon("M3 11 12 4l9 7M6 9v11h12V9M10 20v-6h4v6")
    val calendar = icon("M6 5h12a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2zM4 10h16M8 3v4M16 3v4")
    val analytics = icon("M4 20h16M7 20v-6M12 20V6M17 20v-9")
    val report = icon("M6 3h9l4 4v14H6zM9 11h7M9 15h7M9 7h3")
    val body = icon(circle(12f, 5f, 2.5f) + "M5 10h14M12 10v5M12 15l-3 6M12 15l3 6")
    val up = icon("M6 14l6-6 6 6")
    val settings = icon("M4 7h9M17 7h3M4 17h3M11 17h9" + circle(15f, 7f, 2f) + circle(9f, 17f, 2f))
    val menu = icon("M4 7h16M4 12h16M4 17h16")
    val back = icon("M15 5l-7 7 7 7")
    val plus = icon("M12 5v14M5 12h14")
    val trash = icon("M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v5M14 11v5")
    val pencil = icon("M4 20l1-4.500L16 4.500a2 2 0 0 1 3 0l.5.5a2 2 0 0 1 0 3L8.500 19zM14 6.500l3.500 3.500")
    val pause = icon("M8 5v14M16 5v14")
    val play = icon("M7 5l12 7-12 7z")
    val forward = icon("M9 5l7 7-7 7")
    val sound = icon("M4 9.500v5h3.500L12 18.500v-13L7.500 9.500zM15.500 9a4 4 0 0 1 0 6M18 6.500a8 8 0 0 1 0 11")
    val mute = icon("M4 9.500v5h3.500L12 18.500v-13L7.500 9.500zM16 10l4.500 4.500M20.500 10L16 14.500")
    val handle = icon("M5 9h14M5 15h14")
    val open = icon("M6 10l6 6 6-6")
    val close = icon("M6 6l12 12M18 6L6 18")
    val check = icon("M5 13l5 5L19 7")
    val swap = icon("M5 10a7.5 7.5 0 0 1 13-3l2 2M20 4v5h-5M19 14a7.5 7.5 0 0 1-13 3l-2-2M4 20v-5h5")
    val rest = icon("M12 3l2.5 5.5 6 .6-4.500 4 1.300 5.900L12 16l-5.300 3 1.300-5.900-4.500-4 6-.6z")
    val sun = icon(circle(12f, 12f, 4.5f) + "M12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M19 5l-2 2M7 17l-2 2")
    val race = icon("M6 21V4M6 5h12l-3 4 3 4H6")

    /** A buoy on the waves. */
    val openWater = icon(
        circle(12f, 4f, 1.5f) + "M12 5.500v2M9 13l1.500-5.500h3L15 13M2 17c2-1.500 4-1.500 6 0s4 1.500 6 0 4-1.500 6 0M5 21c2-1.500 4-1.500 6 0s4 1.500 6 0",
    )
    val shield = icon("M12 3l8 3v6c0 5-3.500 8-8 9-4.500-1-8-4-8-9V6zM8.500 12l2.500 2.500 4.500-5")
    val heart = icon("M12 20C5 15 3 12 3 8.500A4.500 4.500 0 0 1 12 7a4.500 4.500 0 0 1 9 1.500C21 12 19 15 12 20zM6 12h3l1.500-3 3 5 1.500-2h3")
    val device = icon("M7 3h10a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM11 18h2")
    val server = icon("M5 4h14v6H5zM5 14h14v6H5zM8 7h1M8 17h1M12 10v4")
    val clock = icon(circle(12f, 12f, 9f) + "M12 7v5l3.500 2")
    val target = icon(circle(12f, 12f, 9f) + circle(12f, 12f, 4.5f) + "M12 12h.01")

    private val bike = icon(circle(6f, 16f, 4f) + circle(18f, 16f, 4f) + "M6 16l4-7h6l2 7M10 9l3 7h-7M15 6h2l-1 3M8.5 7h3")
    private val swim = icon(
        "M3 15c2-1.500 4-1.500 6 0s4 1.500 6 0 4-1.500 6 0M3 20c2-1.500 4-1.500 6 0s4 1.500 6 0 4-1.500 6 0M7 11l5-4 4 4" +
            circle(18f, 7f, 2f),
    )
    private val run = icon(circle(15f, 4.5f, 2f) + "M8 9l4-2 3 2-3 5 4 2v5M12 14l-2 3H5M15 9l1.500 3H20")
    private val strength = icon("M8 12h8M5 8v8M8 6v12M16 6v12M19 8v8")

    fun of(sport: LoggedSport) = when (sport) {
        LoggedSport.SWIM -> swim
        LoggedSport.RUN -> run
        LoggedSport.OUTDOOR_BIKE, LoggedSport.INDOOR_BIKE -> bike
        LoggedSport.STRENGTH -> strength
    }

    private fun circle(x: Float, y: Float, r: Float) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"

    private fun icon(path: String): ImageVector = ImageVector.Builder(
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).addPath(
        pathData = addPathNodes(path),
        stroke = SolidColor(Color.White),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()
}

/** [description] is null if the text beside it says the same. */
@Composable
fun BrickIcon(icon: ImageVector, description: String?, size: Dp = 26.dp) = Icon(icon, description, Modifier.size(size))

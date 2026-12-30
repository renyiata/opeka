package app.opeka.mobile.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.opeka.core.load.Zone
import app.opeka.core.load.effortOf
import app.opeka.mobile.data.LoggedSport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LookTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @After
    fun dark() {
        Brick.isLight = false
    }

    // UI-4
    @Test
    fun `every RPE has the color of its band`() {
        val names = mapOf(effortColor(0.0) to "grey", effortColor(3.0) to "blue", effortColor(5.0) to "green", effortColor(7.0) to "orange", effortColor(9.0) to "red")
        val expected = listOf("grey", "grey", "grey", "blue", "blue", "green", "green", "orange", "orange", "red", "red")
        assertEquals(expected, (0..10).map { names[effortColor(it.toDouble())] })
    }

    // UI-4: the graph of a ride has the color of its zone's normal RPE, except where VO2 max goes from 8 to 9
    @Test
    fun `a target in percent of FTP has the color of its zone`() {
        val bands = listOf(30..55 to 1.5, 56..75 to 3.5, 76..90 to 5.5, 91..105 to 7.5, 120..150 to 9.5)
        for ((percents, rpe) in bands) for (percent in percents) assertEquals("$percent%", effortColor(rpe), effortColor(effortOf(percent.toDouble())))
        assertEquals(listOf(1.5, 3.5, 5.5, 7.5, 8.5, 9.5), Zone.entries.map { it.baseRpe })
    }

    // UI-11
    @Test
    fun `the effort slider goes from grey to red`() {
        var rpe by mutableStateOf<Int?>(null)
        compose.setContent { OpekaTheme { Page("Test") { RatingSlider("Effort", rpe, 1..10, { rpe = it }, color = ::effortColor) } } }
        rpe = 10
        val seen = slider()
        // Not at the thumb, which covers the end.
        for (value in listOf(1, 3, 5, 7, 9)) {
            assertEquals("$value", effortColor(value.toDouble()).toArgb(), seen.getPixel(xOf(value, seen.width), seen.height / 2))
        }
        rpe = 2
        assertTrue(slider().let { it.getPixel(xOf(9, it.width), it.height / 2) } != effortColor(9.0).toArgb())
    }

    // UI-16
    @Test
    fun `the light look changes the colors at once`() {
        var light by mutableStateOf(false)
        compose.setContent { OpekaTheme(light) { Page("Test") { LookSection(LookChoice(light) { light = it }) } } }
        assertEquals(Color(0xFF14110F), Brick.background)
        compose.onNodeWithText("Light").performClick()
        compose.runOnIdle { assertTrue(light && Brick.background.luminance() > 0.8f) }
        compose.onNodeWithText("Dark").performClick()
        compose.runOnIdle { assertEquals(Color(0xFF14110F), Brick.background) }
    }

    // UI-16: WCAG AA for text
    @Test
    fun `text is readable in both looks`() {
        for (light in listOf(false, true)) {
            Brick.isLight = light
            val behind = listOf(Brick.background, Brick.panel) + LoggedSport.entries.map(Brick::of) + Brick.unwell + Brick.travel
            behind.forEach { assertTrue("text, light $light, $it", contrast(Brick.text, it) >= 4.5) }
            for (color in listOf(Brick.dim, Brick.ok, Brick.warn, Brick.less)) assertTrue("light $light, $color", contrast(color, Brick.background) >= 4.5)
            assertTrue("button, light $light", contrast(Brick.onBrick, Brick.brick) >= 4.5)
        }
    }

    // UI-16: WCAG AA for what is not text: edges of cards, boxes to type in, icons, lines and graphs
    @Test
    fun `everything stands out in the light look`() {
        Brick.isLight = true
        val pages = listOf(Brick.background, Brick.panel)
        fun check(name: String, color: Color, behind: List<Color>) = behind.forEach { assertTrue("$name on $it: ${contrast(color, it)}", contrast(color, it) >= 3) }
        // Cards and buttons have tones of their own, a step darker each, so not everything is white.
        assertTrue(Brick.background.luminance() > Brick.panel.luminance() * 1.2 && Brick.panel.luminance() > Brick.button.luminance() * 1.15)
        check("edge", Brick.edge, pages + Brick.button)
        check("box", Brick.easy, pages)
        check("brick", Brick.brick, pages)
        check("power", Brick.power, pages)
        check("cadence", Brick.cadence, pages)
        LoggedSport.entries.forEach { check("frame of $it", Brick.frameOf(it), pages + Brick.of(it)) }
        (0..10).forEach { check("RPE $it", effortColor(it.toDouble()), pages) }
        // Charts are always on a card.
        (ChartColors.LINES + ChartColors.SPORTS.map { it.second }).forEach { check("chart", it, listOf(Brick.panel)) }
        for (color in listOf(Brick.dim, Brick.brick, Brick.ok, Brick.warn, Brick.less)) assertTrue("$color", contrast(color, Brick.panel) >= 4.5)
        for (color in listOf(Brick.text, Brick.brick)) assertTrue("$color on a button", contrast(color, Brick.button) >= 4.5)
    }

    // UI-17
    @Test
    fun `a workout page has a frame in the color of its sport`() {
        var sports by mutableStateOf(listOf(LoggedSport.RUN))
        compose.setContent { OpekaTheme { Page("Test", sports = sports) {} } }
        fun edges() = compose.onRoot().captureToImage().asAndroidBitmap().let { page ->
            val inside = (5 * page.width / compose.activity.resources.configuration.screenWidthDp.toFloat()).toInt()
            listOf(40, page.height - 40).map { page.getPixel(inside, it) }
        }
        assertEquals(List(2) { Brick.frameOf(LoggedSport.RUN).toArgb() }, edges())
        sports = emptyList()
        compose.waitForIdle()
        assertTrue(Brick.frameOf(LoggedSport.RUN).toArgb() !in edges())
    }

    private fun slider(): Bitmap = compose.onNodeWithContentDescription("Effort").captureToImage().asAndroidBitmap()

    private fun xOf(value: Int, width: Int): Int {
        val inset = 14 * compose.density.density
        return (inset + (width - 2 * inset) * (value - 1) / 9).toInt()
    }

    private fun contrast(one: Color, other: Color): Double {
        val (dark, light) = listOf(one.luminance(), other.luminance()).sorted()
        return (light + 0.05) / (dark + 0.05)
    }
}

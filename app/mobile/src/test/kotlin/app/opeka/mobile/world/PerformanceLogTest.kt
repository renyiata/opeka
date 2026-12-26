package app.opeka.mobile.world

import app.opeka.core.route.FromView
import app.opeka.core.route.TimeOfDay
import app.opeka.core.route.ViewPreset
import app.opeka.core.route.ViewSetup
import app.opeka.core.route.ViewToggle
import app.opeka.core.route.Weather
import app.opeka.core.route.WorldLook
import app.opeka.core.route.WorldTheme
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** VIEW-14 */
@RunWith(AndroidJUnit4::class)
class PerformanceLogTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val look = WorldLook(WorldTheme.CITY, TimeOfDay.NIGHT, Weather.RAIN, 1, ViewSetup(ViewPreset.HIGH, setOf(ViewToggle.CUE, ViewToggle.HAZE)))
    private val names get() = folder.root.list().orEmpty().sorted()

    @Test
    fun `a line has every number under its name, and missing ones stay empty`() {
        val seen = FromView.Performance(60, 17, 3.4, 8, 9.1, 1, 2200, 1376, 120, 149, 174_000)
        val line = PerformanceLog.lineOf(35, seen, look, 1, 0.5f, 120f)
        assertEquals("35,60,17,3.4,8,9.1,high,1,2200,1376,120,120,1,0.50,149,174000,city,night,rain,haze cue", line)
        val names = PerformanceLog.HEADER.split(",")
        assertEquals(names.size, line.split(",").size)
        val little = PerformanceLog.lineOf(5, FromView.Performance(30, 60), look, 0, null, 60f).split(",")
        assertEquals("", little[names.indexOf("gpu_ms")])
        assertEquals("", little[names.indexOf("thermal_headroom")])
        assertEquals(names.size, little.size)
    }

    @Test
    fun `each ride has its own file, and only the last 20 are kept`() {
        repeat(23) { ride ->
            val log = PerformanceLog({ folder.root }, 0)
            log.write(listOf("ride $ride"))
            log.write(listOf("more"))
        }
        assertEquals(20, names.size)
        assertEquals(listOf("ride-0004.csv", "ride-0023.csv"), listOf(names.first(), names.last()))
        val lines = File(folder.root, "ride-0023.csv").readLines()
        assertTrue(lines[0].startsWith("# Opeka"))
        assertEquals(listOf(PerformanceLog.HEADER, "ride 22", "more"), lines.drop(1))
    }

    @Test
    fun `other files stay, and a missing folder changes nothing`() {
        val other = folder.newFile("notes.txt")
        repeat(25) { PerformanceLog({ folder.root }, 0).write(listOf("x")) }
        assertTrue(other.exists())
        PerformanceLog({ null }, 0).write(listOf("x"))
        PerformanceLog({ File(other, "inside") }, 0).write(listOf("x"))
    }
}

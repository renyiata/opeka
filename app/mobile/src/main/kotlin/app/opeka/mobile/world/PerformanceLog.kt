package app.opeka.mobile.world

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.webkit.WebView
import app.opeka.core.route.FromView
import app.opeka.core.route.WorldLook
import app.opeka.mobile.BuildConfig
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * How fast the 3D view was during one ride, in a file on the device, to find out what is slow (VIEW-14). It holds only
 * facts about the picture and the device: no watts, heart rate, workout or name, and no date (VIEW-3, SYS-15). Losing it doesn't matter.
 */
internal class PerformanceLog(private val folder: () -> File?, private val startedMs: Long) {
    /** Null until the first line is written. */
    private var file: File? = null
    private var hasFailed = false

    /** One line every few seconds. */
    fun add(context: Context, seen: FromView.Performance, look: WorldLook, thermalStatus: Int) {
        val power = context.getSystemService(PowerManager::class.java)
        // The thermal headroom: 1.0 is where the device begins to slow down. Not a number if the device doesn't report
        // it.
        val headroom = power.getThermalHeadroom(0).takeUnless { it.isNaN() }
        val hz = context.display.refreshRate
        val seconds = (SystemClock.elapsedRealtime() - startedMs) / 1000
        writing.launch { write(listOf(lineOf(seconds, seen, look, thermalStatus, headroom, hz))) }
    }

    /** Only from one thread at a time. */
    internal fun write(lines: List<String>) {
        if (hasFailed) return
        try {
            val into = file ?: (newFile() ?: return).also { file = it }
            into.appendText(lines.joinToString("") { "$it\n" })
        } catch (_: IOException) {
            // A full disk must not disturb the ride.
            hasFailed = true
        }
    }

    private fun newFile(): File? {
        val home = folder() ?: return null
        home.mkdirs()
        val old = home.listFiles().orEmpty().mapNotNull { one -> NAME.matchEntire(one.name)?.let { it.groupValues[1].toInt() to one } }.sortedBy { it.first }
        old.dropLast(MOST - 1).forEach { it.second.delete() }
        val next = (old.lastOrNull()?.first ?: 0) + 1
        return File(home, "ride-%04d.csv".format(Locale.ROOT, next)).apply { writeText("$ABOUT\n$HEADER\n") }
    }

    companion object {
        private const val MOST = 20
        private val NAME = Regex("""ride-(\d+)\.csv""")
        private val writing = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        private var last: Pair<String, PerformanceLog>? = null

        const val HEADER = "seconds,fps,slowest_ms,cpu_ms,slowest_cpu_ms,gpu_ms,preset,level,width,height,display_hz,view_hz,thermal_status,thermal_headroom,calls,triangles,theme,time,weather,off"
        private val ABOUT get() = "# Opeka ${BuildConfig.VERSION_NAME}, ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, web view ${WebView.getCurrentWebViewPackage()?.versionName}"

        /** The same file for the whole ride, also after a switch to the standard screen and back. Outside the private storage, so that `adb pull` can read it from the released app. */
        fun of(context: Context, rideId: String): PerformanceLog {
            last?.let { (id, log) -> if (id == rideId) return log }
            val app = context.applicationContext
            return PerformanceLog({ app.getExternalFilesDir("performance") }, SystemClock.elapsedRealtime()).also { last = rideId to it }
        }

        /** Missing values stay empty. */
        fun lineOf(seconds: Long, seen: FromView.Performance, look: WorldLook, thermalStatus: Int, headroom: Float?, hz: Float): String = listOf(
            seconds, seen.fps, seen.slowestMs, seen.cpuMs, seen.slowestCpuMs, seen.gpuMs, look.setup.preset.wire, seen.level, seen.width, seen.height,
            "%.0f".format(Locale.ROOT, hz), seen.refreshHz, thermalStatus, headroom?.let { "%.2f".format(Locale.ROOT, it) }, seen.calls, seen.triangles,
            look.theme.wire, look.time.wire, look.weather.wire, look.setup.off.sorted().joinToString(" ") { it.wire },
        ).joinToString(",") { it?.toString().orEmpty() }
    }
}

package app.opeka.core.planning

import java.util.Locale
import kotlin.math.floor
import kotlin.math.max

private const val POOL_M = 25
private val YARDS = Regex("""(\d[\d,]*)(?:(-| and )(\d[\d,]*))? yd""")

/** How the texts of the coach show distances and paces (UI-15), as in the server's units.py. */
internal class TextUnits(
    /** Kilometers instead of miles. */
    metric: Boolean,
    /** Meters instead of yards, for swims. A pool has its own unit. */
    metricPool: Boolean,
) {
    val perLong = if (metric) " per km" else " per mile"
    val perShort = if (metricPool) " per 100 m" else " per 100 yd"
    val longName = if (metric) "km" else "miles"

    /** The length of a kilometer or a mile. */
    val meters = if (metric) 1000.0 else METERS_PER_MILE
    val runPace: (Double) -> Double = { if (metric) it / METERS_PER_MILE * 1000 else it }
    val swimPace: (Double) -> Double = { if (metricPool) it / METERS_PER_YARD else it }

    companion object {
        /** The user's newest choice. Without one, miles and yards. */
        fun of(records: Records): TextUnits {
            fun chosen(name: String) = records.stats.filter { it.name == name }.maxWithOrNull(compareBy({ it.localDate }, { it.id }))?.text
            return TextUnits(chosen("units") == "metric", (chosen("pool") ?: YARD_POOL) != YARD_POOL)
        }

        const val YARD_POOL = "25yd"
    }
}

/** As long as these yards, in whole there-and-back lengths (P58). A shorter distance is in single lengths. */
internal fun poolMeters(yards: Double, whole: Int): Double {
    val to = if (yards >= 100) whole else POOL_M
    return max(1.0, floor(yards * METERS_PER_YARD / to + 0.5)) * to
}

/** A text of the library with its yards as meters. A test has the same numbers. */
internal fun String.inMeters(whole: Int, isTest: Boolean = false): String {
    fun meters(number: String): String {
        if (isTest) return number
        val yards = number.replace(",", "").toInt()
        // A race distance doesn't have to be a whole number of lengths.
        val meters = if (yards % POOL_M == 0) poolMeters(yards.toDouble(), whole) else (yards * METERS_PER_YARD).rounded()
        return String.format(Locale.ROOT, "%,d", meters.toLong())
    }
    return YARDS.replace(this) { found ->
        val (first, between, last) = found.destructured
        meters(first) + (if (last.isEmpty()) "" else between + meters(last)) + " m"
    }
}

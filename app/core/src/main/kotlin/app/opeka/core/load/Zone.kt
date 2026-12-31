package app.opeka.core.load

/** The table "Zones and base RPE" in requirements section 7. */
enum class Zone(val highestPct: Double, val baseRpe: Double, val isHarderWhenLong: Boolean, val isEasierWhenShort: Boolean) {
    RECOVERY(55.0, 1.5, true, true),
    ENDURANCE(75.0, 3.5, true, true),
    TEMPO(90.0, 5.5, true, false),
    THRESHOLD(105.0, 7.5, false, false),
    VO2_MAX(120.0, 8.5, false, false),
    ANAEROBIC(Double.POSITIVE_INFINITY, 9.5, false, false),
    ;

    companion object {
        fun of(percentOfFtp: Double): Zone = entries.first { percentOfFtp <= it.highestPct }
    }
}

/** The three groups of zones in the charts (UI-13). */
enum class Difficulty {
    EASY,
    MEDIUM,
    HARD,
    ;

    companion object {
        fun of(expectedRpe: Double): Difficulty = when {
            expectedRpe < 5 -> EASY
            expectedRpe < 8 -> MEDIUM
            else -> HARD
        }
    }
}

/**
 * The height of a planned % of FTP in an effort graph, from 0 to 10 (UI-4). The ends of each zone have the ends of its
 * normal RPE, with even steps between them.
 */
fun effortOf(percentOfFtp: Double): Double {
    if (percentOfFtp <= 0) return 0.0
    val next = EFFORT_POINTS.indexOfFirst { it.first >= percentOfFtp }
    if (next < 0) return EFFORT_POINTS.last().second
    val (lowPct, lowRpe) = EFFORT_POINTS[next - 1]
    val (highPct, highRpe) = EFFORT_POINTS[next]
    return lowRpe + (highRpe - lowRpe) * (percentOfFtp - lowPct) / (highPct - lowPct)
}

/** The last zone has no upper end in the requirements. For drawing only, 150% is the top. */
private val EFFORT_POINTS = listOf(
    0.0 to 1.0, 55.0 to 2.0,
    56.0 to 3.0, 75.0 to 4.0,
    76.0 to 5.0, 90.0 to 6.0,
    91.0 to 7.0, 105.0 to 8.0,
    120.0 to 9.0, 150.0 to 10.0,
)

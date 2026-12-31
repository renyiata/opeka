package app.opeka.mobile.data

import app.opeka.core.DisplayUnit
import app.opeka.core.load.bestAverage
import app.opeka.core.workout.FirstTest
import app.opeka.core.workout.Role
import kotlin.math.roundToInt

/** The result of a test. It applies only after the user accepted it. */
data class TestValue(val stat: Stat, val value: Double)

private fun PlannedWorkout.testValue(name: String) = testValues[name]

/** The FTP from a ramp test (TEST-1). Null if this wasn't one, or less than a minute of the ramp was ridden. */
fun RideDetail.testedFtp(): TestValue? {
    val percent = summary.planJson?.let(::contentOf)?.testValue("ftp_percent")
        ?: FirstTest.FTP_PERCENT_OF_BEST_MINUTE.takeIf { summary.firstTest != null } ?: return null
    val from = events.find { it.type == "test_start" }?.tMs ?: return null
    val until = events.find { it.type == "test_end" }?.tMs ?: Long.MAX_VALUE
    val best = bestAverage(unbrokenPower(from..until), MINUTE_S) ?: return null
    return TestValue(Stat.FTP, (best * percent / 100).roundToInt().toDouble()).takeIf { it.value > 0 }
}

/** A first test ended at its highest target, so the FTP may be higher (TEST-8). */
val RideDetail.reachedLimit get() = summary.firstTest != null && events.any { it.type == "test_end" && it.data["by"] == "limit" }

/**
 * Threshold pace and threshold heart rate (TEST-2): the average pace of the test, and the average HR of its last part.
 */
fun PlannedWorkout.runResult(meters: Double?, hr: Int?): List<TestValue> {
    val minutes = testValue("minutes") ?: return emptyList()
    return listOfNotNull(
        meters?.takeIf { it > 0 }?.let { TestValue(Stat.RUN_THRESHOLD, minutes * MINUTE_S / DisplayUnit.MILES.fromStored(it)) },
        hr?.takeIf { it > 0 }?.let { TestValue(Stat.RUN_HR, it.toDouble()) },
    )
}

/** The distances of a swim test: 400 and 200 in the unit of the pool it was planned for (TEST-3, UI-15). */
private val PlannedWorkout.testUnit get() = if ("first_meters" in testValues) DisplayUnit.METERS else DisplayUnit.YARDS

/** The two distances of a swim test, for example "400 yd". */
val PlannedWorkout.testDistances: List<String> get() {
    val name = if (testUnit == DisplayUnit.METERS) "meters" else "yards"
    return listOfNotNull(testValue("first_$name"), testValue("second_$name")).map { "${it.roundToInt()} ${testUnit.label}" }
}

/**
 * The threshold pace between the two distances, per 100 yards (TEST-3), and the easy pace that follows from it (P30).
 */
fun PlannedWorkout.swimResult(first: Double?, second: Double?): List<TestValue> {
    val name = if (testUnit == DisplayUnit.METERS) "meters" else "yards"
    val distance = (testValue("first_$name") ?: return emptyList()) - (testValue("second_$name") ?: return emptyList())
    val yards = DisplayUnit.YARDS.fromStored(testUnit.toStored(distance))
    val seconds = (first ?: return emptyList()) - (second ?: return emptyList())
    if (second <= 0 || seconds <= 0) return emptyList()
    val threshold = seconds / yards * 100
    // A plan from before the rule existed doesn't have it.
    return listOfNotNull(TestValue(Stat.SWIM_THRESHOLD, threshold), testValue("pool_pace_over")?.let { TestValue(Stat.POOL_PACE, threshold + it) })
}

val DayWorkout.isRampTest get() = workout?.expand().orEmpty().any { it.role == Role.TEST }

private const val MINUTE_S = 60

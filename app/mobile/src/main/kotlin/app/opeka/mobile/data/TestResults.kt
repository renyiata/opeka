package app.opeka.mobile.data

import app.opeka.core.load.bestAverage
import app.opeka.core.workout.FirstTest
import app.opeka.core.workout.Role
import kotlin.math.roundToInt

/** What a test gives. It applies only after I agreed to it. */
data class TestValue(val stat: Stat, val value: Double)

private fun PlannedWorkout.testValue(name: String) = testValues[name]

/** TEST-1. Null if this wasn't a ramp test, or I rode less than a minute of the ramp. */
fun RideDetail.testedFtp(): TestValue? {
    val percent = summary.planJson?.let(::contentOf)?.testValue("ftp_percent")
        ?: FirstTest.FTP_PERCENT_OF_BEST_MINUTE.takeIf { summary.firstTest != null } ?: return null
    val from = events.find { it.type == "test_start" }?.tMs ?: return null
    val until = events.find { it.type == "test_end" }?.tMs ?: Long.MAX_VALUE
    val best = bestAverage(unbrokenPower(from..until), MINUTE_S) ?: return null
    return TestValue(Stat.FTP, (best * percent / 100).roundToInt().toDouble()).takeIf { it.value > 0 }
}

/** TEST-8: a first test ended at its highest target, so the FTP may be higher. */
val RideDetail.reachedLimit get() = summary.firstTest != null && events.any { it.type == "test_end" && it.data["by"] == "limit" }

/** TEST-2: the average pace of the test, and the average HR of its last part. */
fun PlannedWorkout.runResult(miles: Double?, hr: Int?): List<TestValue> {
    val minutes = testValue("minutes") ?: return emptyList()
    return listOfNotNull(
        miles?.takeIf { it > 0 }?.let { TestValue(Stat.RUN_THRESHOLD, minutes * MINUTE_S / it) },
        hr?.takeIf { it > 0 }?.let { TestValue(Stat.RUN_HR, it.toDouble()) },
    )
}

/** TEST-3: the pace between the two distances, per 100 yards, and the easy pace that follows from it (P30). */
fun PlannedWorkout.swimResult(first: Double?, second: Double?): List<TestValue> {
    val yards = (testValue("first_yards") ?: return emptyList()) - (testValue("second_yards") ?: return emptyList())
    val seconds = (first ?: return emptyList()) - (second ?: return emptyList())
    if (second <= 0 || seconds <= 0) return emptyList()
    val threshold = seconds / yards * 100
    // A plan from before the rule existed doesn't have it.
    return listOfNotNull(TestValue(Stat.SWIM_THRESHOLD, threshold), testValue("pool_pace_over")?.let { TestValue(Stat.POOL_PACE, threshold + it) })
}

val DayWorkout.isRampTest get() = workout?.expand().orEmpty().any { it.role == Role.TEST }

private const val MINUTE_S = 60

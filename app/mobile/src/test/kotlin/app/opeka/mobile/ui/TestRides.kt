package app.opeka.mobile.ui

import app.opeka.core.ftms.Readings
import app.opeka.core.ride.RideState
import app.opeka.core.ride.RideStatus
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.WeightUnit
import app.opeka.core.workout.SampleWorkouts
import app.opeka.mobile.ble.SavedTrainer
import app.opeka.mobile.data.Exercise
import app.opeka.mobile.data.RideDetail
import app.opeka.mobile.data.RideSummary
import app.opeka.mobile.data.SampleRow
import java.time.Instant

/** Rides for the screen tests. The ride in progress is the one in docs/screens/ride.html. */
object TestRides {
    val threshold = SampleWorkouts.load().first { it.id == "sample-threshold-3x10" }

    val rides = SampleWorkouts.load()

    /** Exercises for the screen tests. */
    val lift = Exercise("Bench press", ExerciseKind.WEIGHT, sets = 2, reps = 8, weight = 100.0, weightUnit = WeightUnit.LB, upperA = 0)
    val hold = Exercise("Plank", ExerciseKind.TIMED, perSide = true, sets = 1, holdS = 30, upperA = 1)

    val home = RideUi(
        ftpWatts = 140,
        savedTrainer = SavedTrainer("00:00:5E:00:53:01", 0, "Test trainer"),
        settingsRead = true,
        ridesRead = true,
    )

    val riding = threshold.expand().let { steps ->
        RideState(
            threshold.name,
            RideStatus.RIDING,
            started = true,
            readings = Readings(null, 86.0, 134, trainerSendsCadence = true),
            ftpWatts = 140,
            steps = steps,
            stepsMs = steps.map { it.seconds * 1000L },
            stepIndex = 3,
            stepFraction = 0.43,
            step = steps[3],
            nextStep = steps[4],
            stepLeftMs = 342_000,
            workoutMs = 1_758_000,
            workoutLeftMs = 2_142_000,
            plannedWatts = 133.0,
            sentWatts = 133,
        )
    }

    val summary = RideSummary(
        "ride-1", "Threshold 3 x 10", Instant.parse("2027-01-02T12:04:05Z"), completed = false, 1_200_000, 140,
    )

    val detail = RideDetail(
        summary,
        (0L until 1_200L).filter { it !in 500..560 }.map {
            val target = if (it < 600) 70 + (it * 35 / 600).toInt() else 133
            val power = (target + it * 7 % 13 - 6).toInt().takeIf { _ -> it !in 800..830 }
            SampleRow("ride-1", it, it * 1_000, it * 1_000, target, power, 86.0, 7.0, "riding")
        },
        listOf(
            RideDetail.Event(500_000, "app_restart", mapOf("gap_ms" to "61000")),
            RideDetail.Event(700_000, "intensity", mapOf("from_pct" to "100", "to_pct" to "95")),
        ),
    )
}

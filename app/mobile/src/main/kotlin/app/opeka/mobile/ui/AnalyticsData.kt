package app.opeka.mobile.ui

import androidx.compose.ui.graphics.Color
import app.opeka.core.load.Difficulty
import app.opeka.core.load.fitnessDays
import app.opeka.core.load.sevenDayAverage
import app.opeka.core.load.timeByDifficulty
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.StrengthScore
import app.opeka.core.strength.WeightUnit
import app.opeka.core.strength.WorkoutExercise
import app.opeka.core.strength.monday
import app.opeka.mobile.data.BodyWeight
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.RideMetricRow
import app.opeka.mobile.data.SleepScore
import app.opeka.mobile.data.TrainingReadiness
import app.opeka.mobile.data.Stat
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.math.roundToInt

/** The periods that the charts can show (UI-10). */
enum class Period(val text: String, val days: Long) {
    WEEK("Week", 7),
    MONTH("Month", 30),
    QUARTER("3 months", 91),
    YEAR("Year", 365),
}

/** One line. A null breaks it, because nothing is known there. */
data class Series(
    val name: String,
    val color: Color,
    val points: List<Pair<LocalDate, Double?>>,
    /** Only the points, without a line. */
    val dots: Boolean = false,
    /** A value applies until the next one. */
    val steps: Boolean = false,
    /** A value for every day, so its line needs no points. */
    val daily: Boolean = false,
)

data class LineChart(
    val title: String,
    val about: String,
    val series: List<Series>,
    val text: (Double) -> String,
    /** The scale never covers less than this, so that noise doesn't look like a trend. */
    val leastRange: Double,
    /** A lower value is drawn higher, for paces. */
    val inverted: Boolean = false,
    /** The whole scale, where the values have fixed ends. Otherwise the scale follows the values. */
    val scale: ClosedFloatingPointRange<Double>? = null,
    /** More about one day, for example the sets that were done. */
    val detail: (LocalDate) -> String? = { null },
) {
    /** From the bottom to the top of the chart. Null if there is nothing to draw. */
    fun range(): ClosedFloatingPointRange<Double>? {
        val values = series.flatMap { it.points }.mapNotNull { it.second }.ifEmpty { return null }
        scale?.let { return it }
        val middle = (values.min() + values.max()) / 2
        val half = maxOf((values.max() - values.min()) * 1.2, leastRange) / 2
        return middle - half..middle + half
    }
}

/** What each sport adds up to over some days. */
data class VolumeBar(
    val first: LocalDate,
    val seconds: Map<SportKind, Long>,
    val stress: Map<SportKind, Double>,
    /** Meters by sport. Indoor rides and strength have none. */
    val meters: Map<SportKind, Double> = emptyMap(),
)

/** The rating, or the designed effort if it was skipped (LOAD-3). */
fun DayWorkout.ratedOrExpected() = (log?.rpe ?: ride?.rpe)?.toDouble() ?: expectedRpe

/** Calculates what the charts show from everything logged. Missing data stays missing, never 0. */
class AnalyticsData(private val log: LogUi, val period: Period) {
    val today = log.today
    val first: LocalDate = today.minusDays(period.days - 1)
    private val done = log.workouts.filter { it.isDone && it.day <= today }
    private val days = (0 until period.days).map { first.plusDays(it) }

    private fun <T> List<Pair<LocalDate, T>>.shown() = filter { it.first in first..today }

    // Training

    fun bars(sports: List<SportKind>): List<VolumeBar> {
        val starts = when (period) {
            Period.WEEK -> days
            Period.MONTH -> (4L downTo 0).map { today.monday().minusWeeks(it) }
            Period.QUARTER -> (12L downTo 0).map { today.monday().minusWeeks(it) }
            Period.YEAR -> (11L downTo 0).map { today.withDayOfMonth(1).minusMonths(it) }
        }
        return starts.mapIndexed { index, start ->
            val end = starts.getOrNull(index + 1) ?: LocalDate.MAX
            val some = done.filter { it.day >= start && it.day < end && it.sport.kind in sports }.groupBy { it.sport.kind }
            VolumeBar(
                start,
                some.mapValues { (_, same) -> same.sumOf { it.seconds } },
                some.mapValues { (_, same) -> same.mapNotNull { it.stress } }.filterValues { it.isNotEmpty() }.mapValues { it.value.sum() },
                some.mapValues { (_, same) -> same.mapNotNull { it.log?.distanceM } }.filterValues { it.isNotEmpty() }.mapValues { it.value.sum() },
            )
        }
    }

    /** The longest session of each week (LOAD-7). A week without a session of a sport has no point. */
    fun longest(sports: List<SportKind>): LineChart {
        val weeks = generateSequence(first.monday()) { it.plusWeeks(1) }.takeWhile { it <= today }.filter { it >= first }.toList()
        val shown = ChartColors.SPORTS.filter { (sport) -> sport in sports && sport != SportKind.STRENGTH }
        return LineChart(
            "Longest session of each week (min)", "Shown on its Monday",
            shown.map { (sport, color) ->
                Series(
                    sport.text, color,
                    weeks.map { week ->
                        val same = done.filter { it.sport.kind == sport && it.day >= week && it.day < week.plusWeeks(1) }
                        week to same.maxOfOrNull { it.seconds / 60.0 }
                    },
                )
            }.filter { line -> line.points.any { it.second != null } },
            ::whole, 30.0,
        )
    }

    val barUnit = when (period) {
        Period.WEEK -> "day"
        Period.MONTH, Period.QUARTER -> "week"
        Period.YEAR -> "month"
    }

    private val fitness by lazy {
        val stress = done.groupBy { it.day }.mapValues { (_, same) -> same.sumOf { it.stress ?: 0.0 } }
        fitnessDays(stress, today).filter { it.day >= first }
    }

    /** Fitness, fatigue and form (LOAD-1). */
    fun fitness() = LineChart(
        "Fitness, fatigue and form", "42-day stress, 7-day stress, and yesterday's difference",
        listOf(
            Series("Fitness", ChartColors.BLUE, fitness.map { it.day to it.fitness }, daily = true),
            Series("Fatigue", ChartColors.ORANGE, fitness.map { it.day to it.fatigue }, daily = true),
            Series("Form", ChartColors.AQUA, fitness.map { it.day to it.form }, daily = true),
        ),
        ::whole, 4.0,
    )

    /** The training ratio (LOAD-2). */
    fun ratio() = LineChart(
        "Load ratio", "Fatigue divided by fitness. Shown after the first 42 days",
        listOf(Series("Load ratio", Brick.brick, fitness.filter { it.ratio != null }.map { it.day to it.ratio }, daily = true)), ::twoDecimals, 0.2,
    )

    /** The time at each difficulty (LOAD-3), by the rating, or by the designed effort if it was skipped. */
    fun difficulty(sports: List<SportKind>): Map<Difficulty, Double> = timeByDifficulty(
        done.filter { it.day >= first && it.sport.kind in sports }.mapNotNull { workout ->
            workout.ratedOrExpected()?.let { workout.seconds to Difficulty.of(it) }
        },
    )

    // Swim, bike and run

    fun swimPace() = LineChart(
        "Swim pace (min/100 ${Shown.units.swim.label})", "Higher is faster",
        listOf(Series("Pace", Brick.brick, paces(LoggedSport.SWIM, Shown.units.swim.toStored(100.0)).map { it.first.day to it.second })),
        ::paceText, 20.0, inverted = true,
    )

    fun runPace() = LineChart(
        "Easy run pace (min/${Shown.units.road.label})", "Runs planned as easy. Higher is faster",
        listOf(
            Series(
                "Pace", Brick.brick,
                paces(LoggedSport.RUN, Shown.units.road.toStored(1.0)).filter { (run) -> run.difficulty == Difficulty.EASY }.map { it.first.day to it.second },
            ),
        ),
        ::paceText, 60.0, inverted = true,
    )

    /**
     * Heart rate of easy runs, with one line for each minute of pace, so that a run is compared only with runs at a
     * similar pace (PROG-1).
     */
    fun hrByPace(): LineChart {
        val bands = paces(LoggedSport.RUN, Shown.units.road.toStored(1.0))
            .mapNotNull { (run, pace) -> run.log?.avgHr?.let { Triple((pace / 60).toInt(), run.day, it.toDouble()) } }
            .groupBy({ it.first }, { it.second to it.third })
        val most = bands.entries.sortedWith(compareBy({ -it.value.size }, { it.key })).take(MOST_LINES).sortedBy { it.key }
        return LineChart(
            "Average HR by run pace (bpm)",
            "Each line is one minute of pace per ${Shown.units.roadName.dropLast(1)}. Lower is fitter" +
                if (bands.size > most.size) ". The $MOST_LINES paces with the most runs" else "",
            most.map { (band, runs) -> Series("$band:00-$band:59", ChartColors.LINES[band % ChartColors.LINES.size], runs) },
            ::whole, 20.0,
        )
    }

    /** Seconds for each [distance] in meters. */
    private fun paces(sport: LoggedSport, distance: Double): List<Pair<DayWorkout, Double>> =
        done.filter { it.day >= first && it.sport == sport }.mapNotNull { workout ->
            workout.log?.takeIf { it.durationEstimated != true }?.distanceM?.takeIf { it > 0 }?.let { workout to workout.seconds / (it / distance) }
        }

    private val rides = done.filter { it.ride != null }

    /** The FTP from User stats, and before their first entry the one that each ride used. */
    private val ftp: List<Pair<LocalDate, Double>> = run {
        val saved = log.history(Stat.FTP).mapNotNull { (_, it) -> it.value?.let { watts -> LocalDate.parse(it.day) to watts } }
        val start = saved.firstOrNull()?.first ?: LocalDate.MAX
        rides.mapNotNull { ride -> ride.ride?.ftp?.let { ride.day to it.toDouble() } }.filter { it.first < start } + saved
    }

    private fun ftpOn(day: LocalDate) = ftp.lastOrNull { it.first <= day }?.second

    /** The FTP over time (UI-9). */
    fun ftp(): LineChart {
        val points = listOfNotNull(ftpOn(first)?.let { first to it }) + ftp.shown() + listOfNotNull(ftpOn(today)?.let { today to it })
        return LineChart("FTP (W)", "From User stats, and before that from each indoor ride", listOf(Series("FTP", Brick.brick, points, steps = true)), ::whole, 10.0)
    }

    private fun metric(value: (RideMetricRow) -> Double?) =
        rides.mapNotNull { ride -> log.metrics[ride.id]?.let(value)?.let { ride.day to it } }.shown()

    /** The best average power over 1, 5 and 20 minutes (LOAD-5). */
    fun bestPower() = LineChart(
        "Best power (W)", "The best average in each indoor ride",
        listOf(
            Series("1 min", ChartColors.ORANGE, metric { it.best1W }),
            Series("5 min", ChartColors.AQUA, metric { it.best5W }),
            Series("20 min", ChartColors.BLUE, metric { it.best20W }),
        ),
        ::whole, 20.0,
    )

    /** Power per heartbeat of rides (LOAD-4). */
    fun powerPerHeartbeat(): LineChart {
        val points = rides.mapNotNull { ride ->
            val hr = ride.ride?.avgHr ?: return@mapNotNull null
            log.metrics[ride.id]?.normalizedW?.let { ride.day to it / hr }
        }
        return LineChart(
            "Power per heartbeat", "Indoor rides with an average HR. Higher is fitter",
            listOf(Series("W per bpm", Brick.brick, points.shown())), ::twoDecimals, 0.1,
        )
    }

    // Strength

    private val lifted = done.mapNotNull { workout -> workout.log?.exercises()?.takeIf { it.isNotEmpty() }?.let { workout.day to it } }

    private val recoveryWeeks = log.plan?.weeks.orEmpty().filter { it.noTest == "recovery" }.map { LocalDate.parse(it.monday) }.toSet()

    /** The strength score (STR-18). */
    fun strengthScore() = LineChart(
        "Strength score", "100 is where you started. Each finished week, each exercise compared with itself",
        listOf(
            Series("Score", Brick.brick, StrengthScore.weekly(lifted, today) { it in recoveryWeeks }.map { (monday, score) -> monday.plusDays(6) to score }.shown()),
        ),
        ::whole, 4.0,
    )

    /** Exercises with at least one set done, by ID, with their newest name. */
    val exercises: List<Pair<String, String>> = lifted.flatMap { it.second }.filter { one -> one.sets.any { it.done } }
        .associate { it.exerciseId to it.name }
        .map { (id, name) -> id to (log.exercises.find { it.id == id }?.record?.name ?: name) }
        .sortedBy { it.second }

    /**
     * One exercise over time: the heaviest set, or the most reps or seconds without a weight (STR-13). The sets are
     * shown for each day.
     */
    fun exercise(id: String): LineChart {
        val byDay = lifted.mapNotNull { (day, all) -> all.find { it.exerciseId == id }?.takeIf { one -> one.sets.any { it.done } }?.let { day to it } }
        val name = exercises.find { it.first == id }?.second.orEmpty()
        val (unit, about) = when (byDay.lastOrNull()?.second?.kind) {
            ExerciseKind.TIMED -> "s" to "Longest completed set"
            ExerciseKind.BODYWEIGHT -> "reps" to "Most reps in a completed set"
            else -> Shown.units.weight.label to "Heaviest completed set"
        }
        return LineChart(
            "$name ($unit)", about,
            listOf(Series(name, Brick.brick, byDay.mapNotNull { (day, one) -> one.best()?.let { day to it } }.shown())),
            { plain(BigDecimal(it).setScale(1, RoundingMode.HALF_UP).toDouble()) }, 10.0,
            detail = { day -> byDay.lastOrNull { it.first == day }?.second?.doneText() },
        )
    }

    private fun WorkoutExercise.best(): Double? = sets.filter { it.done }.mapNotNull { set ->
        when (kind) {
            ExerciseKind.TIMED -> set.holdS?.toDouble()
            ExerciseKind.BODYWEIGHT -> set.reps?.toDouble()
            ExerciseKind.WEIGHT -> set.weight?.let { shown(it, weightUnit ?: WeightUnit.LB) }
        }
    }.maxOrNull()

    // Body

    // The last weight of a day counts.
    private val weights = log.weights.associate { LocalDate.parse(it.record.day) to it.record }
    private val sleep = log.sleep.associate { LocalDate.parse(it.record.day) to it.record.score.toDouble() }

    private val readiness = log.readiness.associate { LocalDate.parse(it.record.day) to it.record.score.toDouble() }

    private fun withAverage(readings: Map<LocalDate, Double>) = listOf(
        Series("Entry", Brick.dim, readings.toList().shown(), dots = true),
        Series("7-day average", Brick.brick, days.map { it to sevenDayAverage(readings, it) }, daily = true),
    )

    /** Body weight with its 7-day average (WT-2). */
    fun weight() = LineChart(
        "Weight (${Shown.units.weight.label})", "The line is the 7-day average, from 4 entries on. Tap for the entries",
        withAverage(weights.mapValues { (_, it) -> it.shown() }), ::oneDecimal, 4.0,
    )

    /** Sleep score (SLEEP-2). */
    fun sleep() = LineChart(
        "Sleep score", "The line is the 7-day average, from 4 entries on. Tap for the entries", withAverage(sleep), ::whole, 10.0,
        scale = SleepScore.RANGE.first.toDouble()..SleepScore.RANGE.last.toDouble(),
    )

    /** Training Readiness (SLEEP-3). */
    fun readiness() = LineChart(
        "Training Readiness", "The line is the 7-day average, from 4 entries on. Tap for the entries", withAverage(readiness), ::whole, 10.0,
        scale = TrainingReadiness.RANGE.first.toDouble()..TrainingReadiness.RANGE.last.toDouble(),
    )

    /** FTP per kilogram of body weight (WT-7). */
    fun wattsPerKilogram(): LineChart {
        val kilograms = weights.mapValues { it.value.kilograms }
        val points = days.map { day ->
            day to sevenDayAverage(kilograms, day)?.let { average -> ftpOn(day)?.let { it / average } }
        }
        return LineChart("Power to weight (W/kg)", "FTP and the 7-day average weight", listOf(Series("W/kg", Brick.brick, points, daily = true)), ::twoDecimals, 0.2)
    }

    private fun BodyWeight.shown() = shown(weight, unit)

    private fun shown(value: Double, unit: WeightUnit) =
        if (unit == Shown.units.weight) value else Shown.units.weight.fromKilograms(unit.toKilograms(value))

    private companion object {
        const val MOST_LINES = 6
    }
}

/** Colors that can be told apart with any color vision on [Brick.panel]. Checked in this order, each with the next. */
object ChartColors {
    /** The light look needs deeper ones on its cards (UI-16). */
    private fun tone(dark: Long, light: Long) = Color(if (Brick.isLight) light else dark)

    val BLUE get() = tone(0xFF3987E5, 0xFF357ED7)
    val ORANGE get() = tone(0xFFD95926, 0xFFD35625)
    val AQUA get() = tone(0xFF199E70, 0xFF168E65)
    private val YELLOW get() = tone(0xFFC98500, 0xFFAB7100)
    private val RED get() = tone(0xFFE66767, 0xFFCA5A5A)
    val LINES get() = listOf(BLUE, ORANGE, AQUA, YELLOW, tone(0xFFD55181, 0xFFD14F7F), Color(0xFF008300), tone(0xFF9085E9, 0xFF7B72C8), RED)

    /** From bottom to top of a bar. In this order, neighbors can be told apart. */
    val SPORTS get() = listOf(SportKind.RUN to RED, SportKind.SWIM to BLUE, SportKind.STRENGTH to YELLOW, SportKind.BIKE to AQUA)
    val DIFFICULTY get() = mapOf(Difficulty.EASY to BLUE, Difficulty.MEDIUM to AQUA, Difficulty.HARD to ORANGE)
}

internal fun whole(value: Double) = "${value.roundToInt()}"

internal fun oneDecimal(value: Double) = "%.1f".format(value)

internal fun twoDecimals(value: Double) = "%.2f".format(value)

/** For example "9:30". */
internal fun paceText(seconds: Double) = seconds.roundToInt().let { "${it / 60}:${"%02d".format(it % 60)}" }

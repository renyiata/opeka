package app.opeka.core.planning

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlinx.serialization.Serializable

/**
 * How long the A race would take with today's fitness (TIME-1, TIME-2, GOAL-4, RACE-3), as in the server's estimate.py.
 * Only shown: nothing here changes a workout or the plan.
 */
@Serializable
data class Estimate(
    val race: String? = null,
    val localDate: String? = null,
    val missing: List<String> = emptyList(),
    val parts: Map<String, Part> = emptyMap(),
    val transitionsS: Long? = null,
    /** Null unless every part is known. */
    val total: Total? = null,
    /** The sport that saves the most comes first. */
    val ranking: List<Rank> = emptyList(),
    /** Results so far from the estimate that they may be typing mistakes. */
    val check: List<Doubtful> = emptyList(),
) {
    /** [poorS]: the time with heat, poor fueling and less training. [races]: how many past races correct it. */
    @Serializable
    data class Part(val expectedS: Long, val poorS: Long, val races: Int)

    @Serializable
    data class Total(val expectedS: Long, val poorS: Long)

    /** [savedS]: by a 1% better threshold. [weeklyS]: what the plan has, on average, in the next 4 weeks. */
    @Serializable
    data class Rank(val sport: String, val savedS: Double, val weeklyS: Long)

    @Serializable
    data class Doubtful(val race: String, val localDate: String, val sport: String)
}

/** The values on one day. Null is unknown. Paces are per mile and per 100 yd. */
private data class Fitness(val ftp: Double?, val runPaceS: Double?, val swimPaceS: Double?, val weightKg: Double?) {
    fun changed(ftp: Double, runPace: Double, swimPace: Double) =
        copy(ftp = this.ftp?.times(ftp), runPaceS = runPaceS?.times(runPace), swimPaceS = swimPaceS?.times(swimPace))
}

internal class Estimator(private val rules: Rules, private val records: Records) {
    private val rule = rules.raceTime.values

    /** [weekly]: the seconds of each sport that the plan has in a week. [slower]: by sport, how many percent of fitness a break cost. */
    fun estimate(today: LocalDate, weekly: Map<String, Long>, slower: Map<String, Double> = emptyMap()): Estimate {
        val now = today.toString()
        val races = records.races.sortedWith(compareBy<RaceEntry>({ it.localDate }, { it.id }).reversed())
        val race = races.lastOrNull { it.priority == "a" && it.localDate >= now } ?: return Estimate(missing = listOf("your A race"))
        val stats = records.stats.filter { it.localDate <= now }.sortedWith(compareBy({ it.localDate }, { it.id }))
        val weights = records.weights.sortedWith(compareBy({ it.localDate }, { it.id }))
        val fitness = fitness(stats, weights, now).let {
            fun left(sport: String) = 1 - (slower[sport] ?: 0.0) / 100
            it.copy(ftp = it.ftp?.times(left("bike")), runPaceS = it.runPaceS?.div(left("run")), swimPaceS = it.swimPaceS?.div(left("swim")))
        }
        val oldest = monthsBefore(today, rules.raceCorrection.values.months)
        val over = races.filter { it.localDate in oldest..now && it.id != race.id }
        val corrections = correct(over.map { it to fitness(stats, weights, it.localDate) })

        val parts = LinkedHashMap<String, Estimate.Part>()
        val ranking = mutableListOf<Estimate.Rank>()
        for (sport in ENDURANCE) {
            val factor = corrections.factor.getValue(sport)
            val expected = time(sport, race, fitness) ?: continue
            var poor = time(sport, race, poorer(fitness)) ?: continue
            val faster = time(sport, race, better(fitness)) ?: continue
            if (sport == "run") poor *= 1 + rules.poorConditions.values.runPercentSlower / 100
            parts[sport] = Estimate.Part((expected * factor).whole(), (poor * factor).whole(), corrections.races.getValue(sport))
            val week = weekly[sport] ?: 0
            if (week > 0) ranking += Estimate.Rank(sport, ((expected - faster) * factor).rounded(1), week)
        }
        val transitions = transitions(over.filter { it.t1S != null }.take(rules.raceCorrection.values.newestRaces), stats)
        return Estimate(
            race = race.name,
            localDate = race.localDate,
            missing = missing(race, fitness) + listOfNotNull("the target for your transitions".takeIf { transitions == null }),
            parts = parts,
            transitionsS = transitions,
            total = if (parts.size == ENDURANCE.size && transitions != null) {
                Estimate.Total(parts.values.sumOf { it.expectedS } + transitions, parts.values.sumOf { it.poorS } + transitions)
            } else {
                null
            },
            ranking = ranking.sortedByDescending { it.savedS / it.weeklyS },
            check = corrections.check,
        )
    }

    /**
     * The speed in meters per second, outdoors on a flat road with this power. Also turns indoor rides into miles
     * (GEAR-4).
     */
    fun flatSpeed(weightKg: Double, watts: Double) = speed(weightKg, watts, 0.0)

    // --- The formulas (P17) ---

    private fun time(sport: String, race: RaceEntry, fitness: Fitness): Double? = when (sport) {
        "swim" -> swim(race, fitness)
        "bike" -> bike(race, fitness)
        else -> run(race, fitness)
    }

    private fun swim(race: RaceEntry, fitness: Fitness): Double? {
        val known = rule.swimThresholdDistanceYards
        return (fitness.swimPaceS ?: return null) * known / 100 * ((race.swimM ?: return null) / METERS_PER_YARD / known).pow(rule.enduranceExponent)
    }

    private fun run(race: RaceEntry, fitness: Fitness): Double? {
        val known = rule.runThresholdMinutes * 60
        val miles = (race.runM ?: return null) / METERS_PER_MILE
        return known * (miles / (known / (fitness.runPaceS ?: return null))).pow(rule.enduranceExponent) * (1 + rule.runAfterBikePercentSlower / 100)
    }

    /** The bike time at the effort of P17, unless another one is given. */
    private fun bike(race: RaceEntry, fitness: Fitness, percentOfFtp: Double? = null): Double? {
        val length = race.bikeM ?: return null
        val watts = (fitness.ftp ?: return null) * (percentOfFtp ?: rule.bikePercentOfFtp) / 100
        return length / speed(fitness.weightKg ?: return null, watts, (race.climbM ?: return null) / length)
    }

    private fun speed(weightKg: Double, watts: Double, slope: Double): Double {
        val power = watts * (1 - rule.drivetrainLossPercent / 100)
        val rolling = (weightKg + rule.bikeAndGearKg) * GRAVITY * (rule.rollingResistance + slope)
        var slow = 0.0
        var fast = 50.0
        // The power needed only rises with speed, so halving the range finds the one that fits.
        repeat(60) {
            val speed = (slow + fast) / 2
            if (0.5 * rule.airDensity * rule.cdaM2 * speed.pow(3) + rolling * speed < power) slow = speed else fast = speed
        }
        return fast
    }

    /** Poor conditions (P18), except for the slower run. */
    private fun poorer(fitness: Fitness): Fitness {
        val poor = rules.poorConditions.values
        val left = 1 - poor.fitnessPercentLower / 100
        return fitness.copy(
            ftp = fitness.ftp?.let { it * left * (1 - poor.bikePowerPercentLower / 100) },
            runPaceS = fitness.runPaceS?.div(left),
            swimPaceS = fitness.swimPaceS?.div(left),
        )
    }

    /** The time with a 1% better threshold (P19). */
    private fun better(fitness: Fitness) = fitness.changed(ftp = 1.01, runPace = 0.99, swimPace = 0.99)

    // --- Past races ---

    private class Corrections(val factor: Map<String, Double>, val races: Map<String, Int>, val check: List<Estimate.Doubtful>)

    /** How past races went, compared with what the formulas give for the fitness on that day (RACE-3). Newest first. */
    private fun correct(results: List<Pair<RaceEntry, Fitness>>): Corrections {
        val values = rules.raceCorrection.values
        val most = values.largestPercent / 100
        val names = ENDURANCE + SHORT_BIKE
        val ratios = names.associateWith { mutableListOf<Double>() }.toMutableMap()
        val checks = names.associateWith { mutableListOf<Estimate.Doubtful>() }.toMutableMap()
        for ((race, fitness) in results) {
            for (sport in ENDURANCE) {
                var name = sport
                var percent: Double? = null
                if (sport == "bike" && !isSameDistance(race)) {
                    name = SHORT_BIKE
                    percent = shorterEffort(race) ?: continue
                }
                val real = race.timeOf(sport) ?: continue
                val expected = (if (percent == null) time(sport, race, fitness) else bike(race, fitness, percent)) ?: continue
                val found = ratios.getValue(name)
                if (found.size == values.newestRaces) continue
                val ratio = real / expected
                if (abs(ratio - 1) > most) checks.getValue(name) += Estimate.Doubtful(race.name, race.localDate, sport)
                found += min(max(ratio, 1 - most), 1 + most)
            }
        }
        val factor = ratios.mapValues { (_, found) -> found.averageOrNull() ?: 1.0 }.toMutableMap()
        if (ratios.getValue("bike").isEmpty()) {
            // A short ride doesn't show how well the rider holds the power for hours, so it corrects less.
            factor["bike"] = 1 + (factor.getValue(SHORT_BIKE) - 1) * values.shorterBike.sharePercent / 100
            ratios["bike"] = ratios.getValue(SHORT_BIKE)
            checks["bike"] = checks.getValue(SHORT_BIKE)
        }
        return Corrections(factor, ratios.mapValues { it.value.size }, ENDURANCE.flatMap { checks.getValue(it) })
    }

    /** P17 gives the effort for one distance only. */
    private fun isSameDistance(race: RaceEntry): Boolean {
        val planned = rule.distances.bikeMiles * METERS_PER_MILE
        return abs((race.bikeM ?: 0.0) / planned - 1) <= rules.raceCorrection.values.bikeDistancePercentApart / 100
    }

    /** The effort in % of FTP. Null if no approved effort fits this distance. */
    private fun shorterEffort(race: RaceEntry): Double? {
        val miles = (race.bikeM ?: 0.0) / METERS_PER_MILE
        return rules.raceCorrection.values.shorterBike.efforts.firstOrNull { it.miles[0] < miles && miles <= it.miles[1] }?.percentOfFtp
    }

    /** The values known on that day. Without a weight on the day itself, the newest one before it counts. */
    private fun fitness(stats: List<StatEntry>, weights: List<WeightEntry>, day: String): Fitness {
        val known = stats.filter { it.localDate <= day }.associate { it.name to it.value }
        fun of(name: String) = known[name]?.takeIf { it != 0.0 }
        return Fitness(
            ftp = known[FTP],
            // Tested paces are better than those derived from the entered ones (P28).
            runPaceS = of(RUN_THRESHOLD) ?: known[EASY_PACE]?.let { it / (rules.paceBeforeTest.values.easyRunPercentOfThreshold / 100) },
            swimPaceS = of(SWIM_THRESHOLD) ?: known[POOL_PACE],
            weightKg = weights.lastOrNull { it.localDate <= day }?.kilograms,
        )
    }

    private fun missing(race: RaceEntry, fitness: Fitness) = listOf(
        "the swim distance" to race.swimM,
        "the bike distance" to race.bikeM,
        "the bike climb (0 if it is flat)" to race.climbM,
        "the run distance" to race.runM,
        "your FTP" to fitness.ftp,
        "your weight" to fitness.weightKg,
        "your easy run pace" to fitness.runPaceS,
        "your pool pace" to fitness.swimPaceS,
    ).filter { it.second == null }.map { it.first }

    /** Both transitions together: the average of the races that count, or the entered target. */
    private fun transitions(races: List<RaceEntry>, stats: List<StatEntry>): Long? {
        val found = races.mapNotNull { race -> race.t1S?.let { first -> race.t2S?.let { (first + it).toDouble() } } }
        return (found.averageOrNull() ?: stats.lastOrNull { it.name == "target_transitions_s" && it.value != null }?.value)?.whole()
    }

    private fun monthsBefore(day: LocalDate, months: Int): String {
        // Comparing text is enough, also for a day that the month doesn't have.
        val first = day.withDayOfMonth(1).minusMonths(months.toLong())
        return "%04d-%02d-%02d".format(java.util.Locale.ROOT, first.year, first.monthValue, day.dayOfMonth)
    }

    private companion object {
        const val GRAVITY = 9.81
        const val SHORT_BIKE = "short_bike"
    }
}

internal const val FTP = "ftp"
internal const val EASY_PACE = "easy_run_pace_s_per_mi"
internal const val POOL_PACE = "pool_pace_s_per_100yd"
internal const val RUN_THRESHOLD = "threshold_run_pace_s_per_mi"
internal const val SWIM_THRESHOLD = "threshold_swim_pace_s_per_100yd"

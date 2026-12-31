package app.opeka.mobile.data

import app.opeka.core.ride.EndReason
import app.opeka.core.ride.NewRide
import app.opeka.core.ride.ResumePoint
import app.opeka.core.ride.RideEnd
import app.opeka.core.ride.RideLog
import app.opeka.core.ride.RideSnapshot
import app.opeka.core.ride.RideUpdate
import app.opeka.core.workout.InvalidWorkoutException
import app.opeka.core.workout.Workout
import app.opeka.core.workout.WorkoutJson
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** A ride without an end, found in the database. */
data class UnfinishedRide(val id: String, val workoutName: String?, val startedAt: Instant)

/** Records rides in the database and finds the ones the app did not finish (RIDE-7). */
class RideStore(private val rides: RideDao, private val zone: () -> ZoneId = ZoneId::systemDefault) : RideLog {
    /** Includes the ride in progress, if there is one. */
    val unfinished: Flow<UnfinishedRide?> = rides.activeRide()
        .distinctUntilChangedBy { it?.id }
        .map { ride -> ride?.let { UnfinishedRide(it.id, workoutOf(it)?.name, Instant.parse(it.startedAt)) } }

    /** Where to record a ride for a planned or custom workout, so the ride points to it and keeps a copy (SYS-5). */
    fun logFor(planId: String, planJson: String): RideLog = object : RideLog by this {
        override suspend fun start(ride: NewRide) = start(ride, planId, planJson)
    }

    override suspend fun start(ride: NewRide) = start(ride, planId = null, planJson = null)

    private suspend fun start(ride: NewRide, planId: String?, planJson: String?) = rides.start(
        WorkoutRow(ride.workout.id, ride.workout.version, WorkoutJson.write(ride.workout), SOURCE_BUNDLED),
        RideRow(
            id = ride.id,
            workoutId = ride.workout.id,
            workoutVersion = ride.workout.version,
            ftpUsed = ride.ftpWatts,
            startedAt = ride.startedAtUnixMs.toIso(),
            status = RideRow.ACTIVE,
            localDate = Instant.ofEpochMilli(ride.startedAtUnixMs).atZone(zone()).toLocalDate().toString(),
            engineState = Json.encodeToString(ride.snapshot),
            planId = planId,
            planJson = planJson,
        ),
    )

    override suspend fun save(rideId: String, update: RideUpdate) = rides.save(
        rideId = rideId,
        engineState = Json.encodeToString(update.snapshot),
        sample = update.sample?.let {
            SampleRow(
                rideId = rideId,
                seq = it.seq,
                tMs = it.tMs,
                workoutMs = it.workoutMs,
                targetW = it.targetWatts,
                powerW = it.powerWatts,
                cadenceRpm = it.cadenceRpm,
                speedMps = it.speedMps,
                state = it.state.name.lowercase(),
            )
        },
        events = update.events.map {
            EventRow(it.id, rideId, it.tMs, it.type.name.lowercase(), Json.encodeToString(it.data))
        },
    )

    override suspend fun finish(rideId: String, end: RideEnd) {
        rides.finishAndQueue(
            rideId = rideId,
            status = if (end.completed) RideRow.COMPLETED else RideRow.PARTIAL,
            endedAt = end.endedAtUnixMs.toIso(),
            reason = end.reason?.name?.lowercase(),
        )
    }

    /** Null if the ride has ended or its saved state can't be read. It can then still be finished and saved. */
    suspend fun resumePoint(rideId: String): ResumePoint? {
        val ride = rides.ride(rideId)?.takeIf { it.status == RideRow.ACTIVE } ?: return null
        val workout = workoutOf(ride) ?: return null
        val snapshot = snapshotOf(ride) ?: return null
        val last = rides.lastSample(rideId)
        return ResumePoint(
            rideId = rideId,
            workout = workout,
            ftpWatts = ride.ftpUsed,
            startedAtUnixMs = Instant.parse(ride.startedAt).toEpochMilli(),
            snapshot = snapshot,
            lastSeq = last?.seq,
            lastTMs = last?.tMs ?: 0,
        )
    }

    /** "Finish and save" for a ride the app did not finish. It ends at its last sample. */
    suspend fun finishInterrupted(rideId: String) {
        val ride = rides.ride(rideId) ?: return
        val steps = workoutOf(ride)?.expand()?.size
        val reachedEnd = steps != null && snapshotOf(ride)?.position?.stepIndex == steps
        val endedAt = Instant.parse(ride.startedAt).toEpochMilli() + (rides.lastSample(rideId)?.tMs ?: 0)
        finish(rideId, RideEnd(completed = reachedEnd, endedAtUnixMs = endedAt, reason = null))
    }

    /** Finished rides, newest first. */
    val history: Flow<List<RideSummary>> = rides.finishedRides().map { found -> found.map { summaryOf(it) } }

    /** The metrics by ride. Rides whose samples were not read yet are missing. */
    val metrics: Flow<Map<String, RideMetricRow>> = rides.metrics().map { found -> found.associateBy { it.rideId } }

    /** Calculates and stores missing metrics. A finished ride's samples never change, so once is enough. */
    suspend fun calculateMetrics(history: List<RideSummary>) {
        val known = metrics.first().keys
        history.filter { it.id !in known }.forEach { ride ->
            RideDetail(ride, rides.samples(ride.id), emptyList()).metric()?.let { rides.setMetric(it) }
        }
    }

    /** Null if there is no such finished ride. Follows answers as they are filled in. */
    fun detail(rideId: String): Flow<RideDetail?> = flow {
        // A finished ride's samples and events never change, so they are read once.
        val samples = rides.samples(rideId).ifEmpty { null }
        val events = rides.events(rideId).map { RideDetail.Event(it.tMs, it.type, dataOf(it)) }
        emitAll(
            rides.rideWithWorkout(rideId).map { found ->
                found?.takeIf { it.ride.status != RideRow.ACTIVE && !it.ride.deleted }?.let { RideDetail(summaryOf(it), samples ?: rides.samples(rideId), events) }
            },
        )
    }

    /**
     * Saves the answers that differ from the ones that were [shown]. The others may have changed meanwhile, by a sync,
     * and stay. Every earlier version is kept (LOG-3).
     */
    suspend fun answer(rideId: String, answers: RideAnswers, shown: RideAnswers = RideAnswers()) =
        rides.correctAndQueue(rideId, Instant.now().toString()) { ride ->
            fun <T> newest(mine: T, value: (RideAnswers) -> T) = value(answers).let { if (it == value(shown)) mine else it }
            fun text(mine: String?, value: (RideAnswers) -> String?) = newest(mine, value)?.trim()?.ifEmpty { null }
            ride.copy(
                rpe = newest(ride.rpe) { it.rpe },
                avgHr = newest(ride.avgHr) { it.avgHr },
                maxHr = newest(ride.maxHr) { it.maxHr },
                notes = text(ride.notes) { it.notes },
                // Only a ride that was cut short takes a reason (LOG-6).
                endReason = if (ride.status == RideRow.PARTIAL) newest(ride.endReason) { it.reason?.name?.lowercase() } else ride.endReason,
                rpeReason = newest(ride.rpeReason) { it.rpeReason },
                rpeConfirmed = newest(ride.rpeConfirmed) { it.rpeConfirmed },
                carbsG = newest(ride.carbsG) { it.carbsG },
                fluidsMl = newest(ride.fluidsMl) { it.fluidsMl },
                sodiumMg = newest(ride.sodiumMg) { it.sodiumMg },
                fuelNotes = text(ride.fuelNotes) { it.fuelNotes },
                // The user has seen the question, and every answer is optional.
                reasonNeeded = ride.reasonNeeded?.let { false },
            )
        }

    /** Call this only after the user confirmed it (LOG-9). Samples and events stay, here and on the server. */
    suspend fun delete(rideId: String) =
        rides.correctAndQueue(rideId, Instant.now().toString()) { it.copy(deleted = true) }

    fun summaryOf(found: RideWithWorkout, workout: Workout? = parse(found.workoutJson)) = RideSummary(
        id = found.ride.id,
        workoutName = workout?.name ?: found.ride.workoutId,
        startedAt = Instant.parse(found.ride.startedAt),
        completed = found.ride.status == RideRow.COMPLETED,
        workoutMs = found.workoutMs ?: 0,
        ftpUsed = found.ride.ftpUsed,
        rpe = found.ride.rpe,
        avgHr = found.ride.avgHr,
        maxHr = found.ride.maxHr,
        notes = found.ride.notes,
        endReason = EndReason.entries.find { it.name.lowercase() == found.ride.endReason },
        samplesFollow = (found.ride.sampleCount ?: 0) > 0,
        onlyHere = found.ride.upload == RideRow.NEVER,
        rpeReason = found.ride.rpeReason,
        rpeConfirmed = found.ride.rpeConfirmed,
        carbsG = found.ride.carbsG,
        fluidsMl = found.ride.fluidsMl,
        sodiumMg = found.ride.sodiumMg,
        fuelNotes = found.ride.fuelNotes,
        localDate = found.ride.localDate?.let(LocalDate::parse),
        planId = found.ride.planId,
        planJson = found.ride.planJson,
        workout = workout,
        reasonNeeded = found.ride.reasonNeeded == true,
    )

    private suspend fun workoutOf(ride: RideRow) =
        rides.workout(ride.workoutId, ride.workoutVersion)?.let { parse(it.json) }

    private fun parse(workoutJson: String) = try {
        WorkoutJson.parse(workoutJson)
    } catch (_: InvalidWorkoutException) {
        null
    }

    private fun dataOf(event: EventRow): Map<String, String> = try {
        Json.decodeFromString(event.dataJson)
    } catch (_: SerializationException) {
        emptyMap()
    }

    private fun snapshotOf(ride: RideRow) = try {
        Json.decodeFromString<RideSnapshot>(ride.engineState)
    } catch (_: SerializationException) {
        null
    }

    private fun Long.toIso() = Instant.ofEpochMilli(this).toString()

    private companion object {
        const val SOURCE_BUNDLED = "bundled"
    }
}

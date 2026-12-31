package app.opeka.mobile.sync

import app.opeka.mobile.data.ConflictRow
import app.opeka.mobile.data.EventRow
import app.opeka.mobile.data.LogRow
import app.opeka.mobile.data.LogStore
import app.opeka.mobile.data.PulledPage
import app.opeka.mobile.data.PulledRide
import app.opeka.mobile.data.RecordType
import app.opeka.mobile.data.MonthReview
import app.opeka.mobile.data.Review
import app.opeka.mobile.data.ReviewAnswer
import app.opeka.mobile.data.RideRow
import app.opeka.mobile.data.SamplesCsv
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.Wear
import app.opeka.mobile.data.SyncDao
import app.opeka.mobile.data.SyncStateRow
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive

/**
 * Push, pull, then samples, as in docs/architecture.md section 5. It can stop at any point and start again:
 * everything stays queued until the server confirms it.
 */
class SyncEngine(
    private val dao: SyncDao,
    private val server: ServerSettings,
    private val api: ServerApi,
    /** Syncing waits while a ride is open, so nothing competes with recording it. */
    private val rideIsOpen: () -> Boolean,
    private val now: () -> Instant = Instant::now,
    /** GrapheneOS can take network access away. It then looks as if there were no network. */
    private val mayUseNetwork: () -> Boolean = { true },
    /** The name of the device's time zone (CAL-22). Null to send none. */
    private val timeZone: () -> String? = { null },
) {
    enum class Outcome { DONE, NOT_CONNECTED, POSTPONED, TRY_LATER, NEEDS_ME }

    /**
     * Another server than before (SYS-22). It has a login, but nothing was sent there and nothing is saved here until
     * the user decided.
     */
    class OtherServer(
        val server: Server,
        val serverId: String,
        /** How many entries it has. */
        val records: Int,
        /** How many of them are also on this device. */
        val shared: Int,
    ) {
        val maybeSomeoneElses get() = records > 0 && shared == 0
    }

    /**
     * Null if this device now uses the server. Otherwise [move] or [ServerChange] continues. Throws a [SyncException] if
     * it doesn't work. Then nothing has changed.
     */
    suspend fun login(address: String, password: String, deviceName: String, certificate: String? = null): OtherServer? {
        val answer = try {
            api.login(address, password, deviceName, certificate)
        } catch (e: SyncException) {
            throw explained(e)
        }
        val new = Server(address, answer.token, certificate)
        val before = dao.syncState()?.serverId ?: server.lastId()
        if (before == null || before == answer.serverId) {
            server.save(new)
            dao.connect(SyncStateRow(serverId = answer.serverId))
            return null
        }
        val mine = (dao.allRideIds() + dao.allLogRecords().map { it.id }).toSet()
        if (mine.isEmpty()) {
            move(OtherServer(new, answer.serverId, records = 0, shared = 0))
            return null
        }
        val theirs = try {
            api.everything(new).keys
        } catch (e: SyncException) {
            api.logOut(new)
            throw explained(e)
        }
        return OtherServer(new, answer.serverId, theirs.size, theirs.count { it in mine })
    }

    /** The user wants this device's training on [other]. Everything is queued for it, and what it has comes here. */
    suspend fun move(other: OtherServer) {
        val earlier = server.current()
        ONE_AT_A_TIME.withLock {
            // In this order: after a stop in between, the next sync notices the other server and queues everything.
            server.save(other.server)
            dao.moveTo(other.serverId)
        }
        // If the earlier server is gone, there is no login left to end.
        earlier?.let { api.logOut(it) }
    }

    suspend fun sync(): Outcome = ONE_AT_A_TIME.withLock {
        if (dao.syncState() == null) return Outcome.NOT_CONNECTED
        try {
            val current = server.current() ?: throw SyncException(SyncProblem.LOGIN)
            // There is a second round only if the server turns out to have been restored.
            repeat(ROUNDS) {
                when (val result = round(current)) {
                    Round.POSTPONED -> return Outcome.POSTPONED
                    Round.START_OVER -> return@repeat
                    Round.DONE, Round.REFUSED -> {
                        if (result == Round.DONE && addTimeZone(current)) round(current)
                        fetchPlan(current)
                        fetchEstimate(current)
                        fetchReviews(current)
                        val problem = if (result == Round.REFUSED || dao.rejectedCount() > 0) SyncProblem.REJECTED else null
                        dao.synced(now().toString(), problem?.name)
                        return if (problem == null) Outcome.DONE else Outcome.NEEDS_ME
                    }
                }
            }
            throw SyncException(SyncProblem.SERVER)
        } catch (e: SyncException) {
            dao.failed(explained(e).problem.name)
            if (e.problem == SyncProblem.LOGIN) Outcome.NEEDS_ME else Outcome.TRY_LATER
        }
    }

    /** False if the ride changed since it was shown. The newest state has then been pulled. */
    suspend fun settle(conflictId: String, keepOther: Boolean, revisionId: String): Boolean {
        val current = server.current() ?: throw SyncException(SyncProblem.LOGIN)
        val settled = api.settle(current, conflictId, keepOther, revisionId)
        sync()
        return settled
    }

    /**
     * For changes that need the server (STR-2). Throws a [SyncException] if they were not saved there. If only the
     * answer is lost, they were saved, and arrive with a later sync.
     *
     * [entries] is called after a sync, so the changes are based on the newest version.
     */
    suspend fun saveOnServer(entries: suspend () -> List<String>) {
        when (sync()) {
            Outcome.TRY_LATER -> {
                val problem = SyncProblem.entries.find { it.name == dao.syncState()?.problem }
                throw SyncException(problem ?: SyncProblem.SERVER)
            }
            Outcome.NOT_CONNECTED -> throw SyncException(SyncProblem.LOGIN)
            Outcome.POSTPONED -> throw SyncException(SyncProblem.RIDING)
            // An old rejected change must not stand in the way.
            Outcome.DONE, Outcome.NEEDS_ME -> Unit
        }
        val current = server.current() ?: throw SyncException(SyncProblem.LOGIN)
        val changes = entries()
        if (changes.isEmpty()) return
        try {
            ONE_AT_A_TIME.withLock {
                val answer = api.push(current, changes.map { Json.parseToJsonElement(it) })
                if (answer.results.size != changes.size || answer.results.any { it.status != "applied" }) {
                    throw SyncException(SyncProblem.NOT_ACCEPTED)
                }
            }
        } catch (e: SyncException) {
            throw explained(e)
        }
        sync()
    }

    /** Needs the server (ADJ-6). Throws a [SyncException] if nothing was saved there. */
    suspend fun answerReview(reviewId: String, answers: List<ReviewAnswer>) = answering { api.answer(it, reviewId, answers) }

    /** What may explain a stall (PROG-6). */
    suspend fun explainStall(reviewId: String, causes: List<String>?) = answering { api.explainStall(it, reviewId, causes) }

    /** Answers an equipment check with `good`, `replaced` or `discarded` (GEAR-6). */
    suspend fun answerCheck(reviewId: String, equipmentId: String, answer: String) = answering { api.answerCheck(it, reviewId, equipmentId, answer) }

    private suspend fun answering(send: suspend (Server) -> String) {
        val current = server.current() ?: throw SyncException(SyncProblem.LOGIN)
        try {
            ONE_AT_A_TIME.withLock { dao.saveReviews(send(current)) }
        } catch (e: SyncException) {
            // The page then shows why: a late log changed the review, or Monday is over.
            if (e.problem == SyncProblem.REVIEW_CHANGED) fetchReviews(current)
            throw explained(e)
        }
        // The plan and the exercises change with the answer.
        sync()
    }

    private fun explained(e: SyncException) =
        if (e.problem == SyncProblem.OFFLINE && !mayUseNetwork()) SyncException(SyncProblem.NO_PERMISSION, e) else e

    /**
     * Queues the time zone, only when it changed, and only for a server that knows it (CAL-22). True if there is
     * something to send.
     */
    private suspend fun addTimeZone(current: Server): Boolean {
        val zone = timeZone() ?: return false
        val log = LogStore(dao)
        val last = log.entries.first().mapNotNull { it.record as? UserStat }.lastOrNull { it.name == Stat.TIME_ZONE }
        if (last?.text == zone) return false
        val version = try {
            api.health(current).version
        } catch (_: SyncException) {
            return false
        }
        val (major, minor) = (version.split(".").map { it.toIntOrNull() ?: 0 } + listOf(0, 0)).take(2)
        if (major == 0 && minor < TIME_ZONE_SINCE) return false
        log.add(UserStat(Stat.TIME_ZONE, LocalDate.now().toString(), text = zone))
        return true
    }

    /** The server makes a new plan while it takes in the changes, so this comes after them. A failure keeps the last plan. */
    private suspend fun fetchPlan(current: Server) = try {
        api.plan(current, dao.plan()?.tag)?.takeIf { SeasonPlan.read(it.json) != null }?.let { dao.savePlan(it) }
    } catch (_: SyncException) {
        null
    }

    /** Everything else is saved by now, so a failure here only leaves the earlier estimate in place. */
    private suspend fun fetchEstimate(current: Server) = try {
        api.estimate(current)?.let { dao.saveEstimate(it) }
    } catch (_: SyncException) {
        null
    }

    private suspend fun fetchReviews(current: Server) = try {
        api.reviews(current)?.takeIf { Review.read(it) != null }?.let { dao.saveReviews(it) }
        api.months(current)?.takeIf { MonthReview.read(it) != null }?.let { dao.saveMonths(it) }
        api.wear(current)?.takeIf { Wear.read(it) != null }?.let { dao.saveWear(it) }
    } catch (_: SyncException) {
        null
    }

    private enum class Round { DONE, REFUSED, POSTPONED, START_OVER }

    private suspend fun round(current: Server): Round {
        if (!push(current)) return Round.START_OVER
        if (rideIsOpen()) return Round.POSTPONED
        if (!pull(current)) return Round.START_OVER
        // One ride that is refused must not hold up the others.
        var refused = 0
        for (rideId in dao.samplesToSend()) {
            if (rideIsOpen()) return Round.POSTPONED
            if (api.sendSamples(current, rideId, SamplesCsv.write(dao.samples(rideId)))) dao.samplesSent(rideId) else refused++
        }
        for (ride in dao.samplesToFetch()) {
            if (rideIsOpen()) return Round.POSTPONED
            val csv = api.fetchSamples(current, ride.id, checkNotNull(ride.samplesSha256)) ?: continue
            val samples = try {
                SamplesCsv.read(csv, ride.id)
            } catch (_: IllegalArgumentException) {
                continue
            }
            dao.saveFetchedSamples(ride.id, samples)
        }
        return if (refused == 0) Round.DONE else Round.REFUSED
    }

    /** False if the server is not the one that has the earlier changes. */
    private suspend fun push(current: Server): Boolean {
        var last = 0L
        while (!rideIsOpen()) {
            val entries = dao.outbox(after = last, limit = PUSH_LIMIT)
            if (entries.isEmpty()) break
            val answer = api.push(current, entries.map { Json.parseToJsonElement(it.bodyJson) })
            if (!isKnown(answer.serverId)) return false
            if (answer.results.size != entries.size) throw SyncException(SyncProblem.SERVER)
            entries.zip(answer.results).forEach { (entry, result) ->
                if (result.status == "applied") dao.confirmed(entry.seq) else dao.rejected(entry.seq, result.reason ?: "unknown")
            }
            last = entries.last().seq
        }
        return true
    }

    private suspend fun pull(current: Server): Boolean {
        do {
            val answer = api.pull(current, checkNotNull(dao.syncState()).cursor)
            if (!isKnown(answer.serverId)) return false
            val page = try {
                read(answer)
            } catch (e: SerializationException) {
                throw SyncException(SyncProblem.SERVER, e)
            }
            dao.savePage(page)
        } while (answer.more)
        return true
    }

    /** After a restore the server has a new ID. Then everything is queued again, before anything is taken over. */
    private suspend fun isKnown(serverId: String): Boolean {
        if (dao.syncState()?.serverId == serverId) return true
        dao.startOver(serverId)
        return false
    }

    /** Leaves out what this version can't show. A version that can has to pull from the start once. */
    private fun read(answer: PullAnswer): PulledPage {
        val rides = answer.changes.filter { it.type == "completed_workout" && it.data.text("source") == "recorded" }
        val logs = answer.changes.mapNotNull { change ->
            val type = RecordType.of(change.type) ?: return@mapNotNull null
            if (type == RecordType.WORKOUT && change.data.text("source") != "manual") return@mapNotNull null
            LogRow.of(change.id, change.type, change.data, change.data.text("revision_id"))
        }
        val conflicts = answer.changes.filter { it.type == "conflict" }
        val (settled, open) = conflicts.partition { it.data.text("settled_at") != null }
        return PulledPage(
            rides = rides.map { JSON.decodeFromJsonElement<RideData>(it.data).toRide(it.id) },
            logs = logs,
            openConflicts = open.map {
                val conflict = JSON.decodeFromJsonElement<ConflictData>(it.data)
                ConflictRow(it.id, conflict.recordId, conflict.field, conflict.other.toString())
            },
            settledConflicts = settled.map { it.id },
            cursor = answer.cursor,
        )
    }

    private fun JsonObject.text(name: String) = get(name)?.jsonPrimitive?.contentOrNull

    @Serializable
    private data class ConflictData(@SerialName("record_id") val recordId: String, val field: String, val other: JsonElement)

    @Serializable
    private data class RideData(
        @SerialName("revision_id") val revisionId: String,
        @SerialName("started_at") val startedAt: String,
        @SerialName("ended_at") val endedAt: String,
        val status: String,
        @SerialName("end_reason") val endReason: String?,
        val rpe: Int?,
        @SerialName("avg_hr") val avgHr: Int?,
        val notes: String?,
        @SerialName("workout_id") val workoutId: String,
        @SerialName("workout_version") val workoutVersion: Int,
        @SerialName("workout_json") val workoutJson: String,
        @SerialName("ftp_used") val ftpUsed: Int,
        @SerialName("workout_ms") val workoutMs: Long?,
        @SerialName("sample_count") val sampleCount: Int,
        @SerialName("samples_sha256") val samplesSha256: String?,
        val events: List<EventData>,
        @SerialName("local_date") val localDate: String? = null,
        @SerialName("rpe_reason") val rpeReason: String? = null,
        @SerialName("rpe_confirmed") val rpeConfirmed: Boolean? = null,
        @SerialName("carbs_g") val carbsG: Int? = null,
        @SerialName("fluids_ml") val fluidsMl: Int? = null,
        @SerialName("sodium_mg") val sodiumMg: Int? = null,
        @SerialName("fuel_notes") val fuelNotes: String? = null,
        val deleted: Boolean = false,
        @SerialName("plan_id") val planId: String? = null,
        @SerialName("plan_json") val planJson: String? = null,
        @SerialName("max_hr") val maxHr: Int? = null,
        @SerialName("reason_needed") val reasonNeeded: Boolean? = null,
    ) {
        fun toRide(id: String) = PulledRide(
            RideRow(
                id = id,
                workoutId = workoutId,
                workoutVersion = workoutVersion,
                ftpUsed = ftpUsed,
                startedAt = startedAt,
                endedAt = endedAt,
                status = status,
                endReason = endReason,
                rpe = rpe,
                avgHr = avgHr,
                maxHr = maxHr,
                notes = notes,
                engineState = "",
                upload = RideRow.YES,
                revisionId = revisionId,
                samplesSha256 = samplesSha256,
                workoutJson = workoutJson,
                workoutMs = workoutMs,
                sampleCount = sampleCount,
                localDate = localDate,
                rpeReason = rpeReason,
                rpeConfirmed = rpeConfirmed,
                carbsG = carbsG,
                fluidsMl = fluidsMl,
                sodiumMg = sodiumMg,
                fuelNotes = fuelNotes,
                deleted = deleted,
                planId = planId,
                planJson = planJson,
                reasonNeeded = reasonNeeded,
            ),
            events.map { EventRow(it.id, id, it.tMs, it.type, it.dataJson) },
        )
    }

    @Serializable
    private data class EventData(
        val id: String,
        @SerialName("t_ms") val tMs: Long,
        val type: String,
        @SerialName("data_json") val dataJson: String,
    )

    internal companion object {
        /** Small enough to stay far below the server's limit of 8 MB. */
        private const val PUSH_LIMIT = 20
        private const val ROUNDS = 3

        /** Server 0.28 was the first to know it. */
        private const val TIME_ZONE_SINCE = 28
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Shared, because the screen and the background worker each have their own engine. */
        val ONE_AT_A_TIME = Mutex()
    }
}

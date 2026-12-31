package app.opeka.mobile.data

import app.opeka.core.planning.ActiveLibrary
import app.opeka.core.planning.Answer
import app.opeka.core.planning.Coach
import app.opeka.core.planning.PartKey
import app.opeka.core.planning.Records
import app.opeka.core.planning.Refusal
import app.opeka.core.planning.RidePower
import app.opeka.core.planning.SavedState
import app.opeka.core.planning.Shown
import app.opeka.core.uuidV7
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Plans and reviews on this device, as long as it never connected to a server (SYS-24). It calculates outside of any
 * transaction, so logging and recording never wait for it.
 */
class OwnPlanner(
    private val dao: OwnPlanDao,
    /** Planning waits, so that nothing competes with recording a ride. */
    private val rideIsOpen: () -> Boolean,
    private val today: () -> LocalDate = LocalDate::now,
    private val zone: () -> String = { ZoneId.systemDefault().id },
    private val library: () -> ActiveLibrary = { BUNDLED },
) {
    private val powers = ConcurrentHashMap<String, RidePower>()

    suspend fun isInCharge() = dao.syncState() == null

    /**
     * Call this after a change, and when a new day begins. False if it failed. The logs are already saved then, and the
     * earlier plan stays. There is no detailed message, because the app never writes to Android's log.
     */
    suspend fun update(): Boolean {
        try {
            run { it.update(today()) }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
    }

    /** Saves the answers to a weekly review (ADJ-6). This and the others throw a [Refusal] if nothing was saved. */
    suspend fun answerReview(reviewId: String, answers: List<ReviewAnswer>) =
        act { it.answer(reviewId, answers.map { one -> Answer(one.itemId, one.answer, one.value) }, today()) }

    /** What may explain a stall (PROG-6). */
    suspend fun explainStall(reviewId: String, causes: List<String>?) = act { it.explainStall(reviewId, causes) }

    /** The answer to an equipment check (GEAR-6). */
    suspend fun answerCheck(reviewId: String, equipmentId: String, answer: String) = act { it.answerCheck(reviewId, equipmentId, answer, today()) }

    /** Applies new rules (LIB-7). [id] is the change that was on the screen. */
    suspend fun useNewRules(id: String) = act { it.approveProposal(id, today()) }

    private suspend fun act(change: (Coach) -> Unit) {
        val isDone = try {
            run(change)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Refusal) {
            throw e
        } catch (_: Exception) {
            throw Refusal("The plan could not be calculated. Nothing changed.")
        }
        if (!isDone) throw Refusal(if (rideIsOpen()) "Finish your ride first, then try again." else "Something else changed. Try again.")
    }

    /** False if planning has to wait or isn't needed. */
    private suspend fun run(change: (Coach) -> Unit): Boolean = ONE_AT_A_TIME.withLock {
        withContext(Dispatchers.Default) {
            repeat(TRIES) {
                if (rideIsOpen()) return@withContext false
                val before = dao.ownRecords() ?: return@withContext false
                val records = recordsOf(before)
                val state = SavedState.read(before.parts.associate { PartKey(it.kind, it.id) to it.json })
                val coach = Coach(records, state, library()) { uuidV7().toString() }
                change(coach)
                if (dao.saveOwn(before, SavedState.changes(state, coach.state), records.changes, Shown.of(coach, today()))) return@withContext true
            }
            // The user keeps changing things. Each change starts this again.
            false
        }
    }

    private fun recordsOf(all: OwnRecords): Records {
        // Reads only the few rides that a review looks at, and never on the main thread.
        val records = Records { ride -> powers.getOrPut(ride) { RidePower.of(runBlocking { dao.powerOf(ride) }.map { it.power to it.state }) } }
        // The time zone of the device (CAL-22). A server gets it as a record of its own. Here it is not saved, so a new
        // device still counts as empty (SYS-23).
        val zone = mapOf("name" to JsonPrimitive(Stat.TIME_ZONE), "local_date" to JsonPrimitive(LocalDate.EPOCH.toString()), "text" to JsonPrimitive(zone()))
        records.put(Records.STAT, "zone", JsonObject(zone))
        all.logs.forEach { records.put(it.type, it.id, Json.parseToJsonElement(it.fieldsJson).jsonObject) }
        val last = all.intensities.groupBy { it.rideId }.mapValues { (_, events) -> events.last().toPercent() }
        all.rides.forEach { records.put(Records.WORKOUT, it.ride.id, Outbox.whole(it, null), last[it.ride.id]) }
        return records
    }

    /** The engine writes every value of an event as text. */
    private fun EventRow.toPercent(): Double? = try {
        Json.parseToJsonElement(dataJson).jsonObject["to_pct"]?.jsonPrimitive?.content?.toDoubleOrNull()
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val TRIES = 5
        val ONE_AT_A_TIME = Mutex()
        val BUNDLED by lazy { ActiveLibrary.bundled() }
    }
}

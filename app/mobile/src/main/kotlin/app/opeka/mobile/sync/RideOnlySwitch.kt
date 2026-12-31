package app.opeka.mobile.sync

import android.content.Context
import app.opeka.mobile.data.LogRow
import app.opeka.mobile.data.Outbox
import app.opeka.mobile.data.RecordType
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.RideRow
import app.opeka.mobile.data.SamplesCsv
import app.opeka.mobile.data.Settings
import app.opeka.mobile.data.SyncDao
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Turns this device into a ride-only one (SYS-18 to SYS-20). Its data is removed only after each piece was compared
 * with the server, a verified backup was made, and the user agreed.
 */
class RideOnlySwitch(
    private val context: Context,
    private val dao: SyncDao,
    private val server: ServerSettings,
    private val api: ServerApi,
    private val engine: SyncEngine,
    private val rideIsOpen: () -> Boolean,
) {
    sealed interface Check {
        /** Nothing may be removed yet. */
        data class Blocked(val obstacle: Obstacle, val count: Int = 0) : Check

        /** Everything is on the server and in a new backup. */
        data class Safe(val rides: Int, val records: Int) : Check
    }

    enum class Obstacle {
        /** Being ridden, or interrupted and neither resumed nor saved. */
        UNFINISHED_RIDE,

        /** Rides from before the first login, or a device that never logged in. */
        NOT_CONNECTED,

        /** Rides that the user chose not to upload. */
        DECLINED,

        /** Not accepted, or not sent yet. */
        UNSENT,

        /** On the server, but not the same. */
        DIFFERENT,
    }

    /** Throws a [SyncException] if the server can't be asked, or could not make a backup. */
    suspend fun check(): Check {
        obstacle()?.let { return it }
        val ids = dao.allRideIds()
        val records = dao.allLogRecords()
        // A new device has nothing to lose.
        if (ids.isEmpty() && records.isEmpty()) return Check.Safe(0, 0)

        when (engine.sync()) {
            SyncEngine.Outcome.DONE, SyncEngine.Outcome.NEEDS_ME -> Unit
            SyncEngine.Outcome.NOT_CONNECTED -> return Check.Blocked(Obstacle.NOT_CONNECTED)
            SyncEngine.Outcome.POSTPONED -> return Check.Blocked(Obstacle.UNFINISHED_RIDE)
            SyncEngine.Outcome.TRY_LATER -> throw SyncException(problem())
        }
        obstacle()?.let { return it }
        val current = server.current() ?: throw SyncException(SyncProblem.LOGIN)
        return SyncEngine.ONE_AT_A_TIME.withLock {
            val stored = everything(current)
            val rides = dao.allRideIds()
            val logs = dao.allLogRecords()
            val different = rides.count { !isSame(it, stored[it]) } + logs.count { !isSame(it, stored[it.id]) }
            if (different > 0) return@withLock Check.Blocked(Obstacle.DIFFERENT, different)
            api.backUp(current)
            Check.Safe(rides.size, logs.size)
        }
    }

    /** The user wants to upload the declined rides after all. */
    suspend fun uploadDeclined() = dao.uploadDeclined()

    /**
     * Call this only after [check] was safe and the user agreed. The old data is deleted when the app starts again,
     * which has to be right after this. Returns the obstacle if something was added meanwhile.
     */
    suspend fun enroll(chosen: ChosenServer, code: String, deviceName: String): Check.Blocked? = SyncEngine.ONE_AT_A_TIME.withLock {
        obstacle()?.let { return it }
        dao.unsynced().first().takeIf { it > 0 }?.let { return Check.Blocked(Obstacle.UNSENT, it) }
        val answer = api.enroll(chosen, code, deviceName, server.current())
        // In this order: after a stop in between, the device is ride-only and asks for a new code.
        RideDatabase.becomeRideOnly(context, answer.serverId)
        Settings(context).forgetOldFtp()
        server.save(Server(chosen.address, answer.token, chosen.certificate))
        null
    }

    private suspend fun problem() =
        SyncProblem.entries.find { it.name == dao.syncState()?.problem } ?: SyncProblem.SERVER

    private suspend fun obstacle(): Check.Blocked? {
        if (rideIsOpen() || dao.activeRide().first() != null) return Check.Blocked(Obstacle.UNFINISHED_RIDE)
        val hasData = dao.allRideIds().isNotEmpty() || dao.allLogRecords().isNotEmpty()
        if (dao.syncState() == null) return if (hasData) Check.Blocked(Obstacle.NOT_CONNECTED) else null
        dao.undecidedRides().first().takeIf { it > 0 }?.let { return Check.Blocked(Obstacle.DECLINED, it) }
        dao.declinedRides().takeIf { it > 0 }?.let { return Check.Blocked(Obstacle.DECLINED, it) }
        // Before the final sync there may be some. After it, none may be left.
        if (dao.rejectedCount() > 0) return Check.Blocked(Obstacle.UNSENT, dao.rejectedCount())
        return null
    }

    /** Every record on the server, requested again instead of trusting what this device believes. */
    private suspend fun everything(current: Server): Map<String, JsonObject> {
        val found = mutableMapOf<String, JsonObject>()
        var cursor = 0L
        do {
            val page = api.pull(current, cursor)
            page.changes.filter { it.type != "conflict" }.forEach { found[it.id] = it.data }
            cursor = page.cursor
        } while (page.more)
        return found
    }

    private suspend fun isSame(rideId: String, stored: JsonObject?): Boolean {
        val mine = dao.rideNow(rideId) ?: return false
        if (stored == null || mine.ride.upload != RideRow.YES || dao.outboxOf(rideId).isNotEmpty()) return false
        val samples = dao.samples(rideId)
        val count = mine.ride.sampleCount ?: samples.size
        val sent = Json.parseToJsonElement(Outbox.put(mine, dao.events(rideId), count)).jsonObject
        val fieldsAreSame = sent.getValue("fields").jsonObject.all { (name, value) -> (stored[name] ?: JsonNull) == value }
        val events = (sent.getValue("events") as JsonArray).toSet()
        if (!fieldsAreSame || events != (stored["events"] as? JsonArray)?.toSet()) return false
        // A ride from the other device may be here without its samples. Then nothing can be lost.
        return samples.isEmpty() || stored["samples_sha256"]?.jsonPrimitive?.contentOrNull == SamplesCsv.sha256(SamplesCsv.write(samples))
    }

    private suspend fun isSame(record: LogRow, stored: JsonObject?): Boolean {
        if (stored == null || dao.outboxOf(record.id).isNotEmpty()) return false
        val type = RecordType.of(record.type) ?: return false
        return LogRow.of(record.id, type.wire, stored, null).fieldsJson == record.fieldsJson
    }
}

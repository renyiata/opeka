package app.opeka.mobile.sync

import app.opeka.core.load.RpeCheck
import app.opeka.mobile.data.Outbox
import app.opeka.mobile.data.RideOnlyDao
import app.opeka.mobile.data.RideStore
import app.opeka.mobile.data.RideWithWorkout
import app.opeka.mobile.data.SamplesCsv
import app.opeka.mobile.data.SyncStateRow
import app.opeka.mobile.sync.SyncEngine.Outcome
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock

/**
 * How a ride-only device syncs (SYS-18, SYS-20): it sends each ride until the server has all of it in a backup, then
 * removes its own copy, and gets the upcoming rides. It never asks for anything else.
 */
class RideOnlySync(
    private val dao: RideOnlyDao,
    private val server: ServerSettings,
    private val api: ServerApi,
    /** Syncing waits while a ride is open, so nothing competes with recording it. */
    private val rideIsOpen: () -> Boolean,
    private val now: () -> Instant = Instant::now,
    private val today: () -> LocalDate = LocalDate::now,
) {
    private val store = RideStore(dao)

    /** Another server than before, while [rides] were not sent to that one yet (SYS-20). Nothing is saved here. */
    class OtherServer(val server: Server, val serverId: String, val rides: Int)

    /**
     * Enrolls again after the token stopped working (SYS-19). The rides that are still here stay. Null if the device now
     * uses the server. Otherwise the user has to decide, and [use] continues.
     */
    suspend fun enroll(chosen: ChosenServer, code: String, deviceName: String): OtherServer? {
        val answer = api.enroll(chosen, code, deviceName, server.current())
        val new = Server(chosen.address, answer.token, chosen.certificate)
        val before = dao.syncState()?.serverId
        val other = OtherServer(new, answer.serverId, dao.allRideIds().size)
        if (before != null && before != answer.serverId && other.rides > 0) return other
        use(other)
        return null
    }

    /** From now on, rides go to [other], also those that are still here. */
    suspend fun use(other: OtherServer) = SyncEngine.ONE_AT_A_TIME.withLock {
        server.save(other.server)
        dao.connect(SyncStateRow(serverId = other.serverId))
        dao.setServer(other.serverId)
    }

    /** The user stays with the server so far, so the login at the other one ends. */
    suspend fun cancel(other: OtherServer) {
        api.logOut(other.server)
    }

    /** Whether the server has every ride of this device in a backup. Throws a [SyncException] if it can't be asked. */
    suspend fun check(): RideOnlySwitch.Check {
        if (rideIsOpen() || dao.activeRide().first() != null) return RideOnlySwitch.Check.Blocked(RideOnlySwitch.Obstacle.UNFINISHED_RIDE)
        if (dao.allRideIds().isEmpty()) return RideOnlySwitch.Check.Safe(0, 0)
        if (sync() == Outcome.TRY_LATER) throw SyncException(SyncProblem.entries.find { it.name == dao.syncState()?.problem } ?: SyncProblem.SERVER)
        val left = dao.allRideIds().size
        return if (left == 0) RideOnlySwitch.Check.Safe(0, 0) else RideOnlySwitch.Check.Blocked(RideOnlySwitch.Obstacle.UNSENT, left)
    }

    suspend fun sync(): Outcome = SyncEngine.ONE_AT_A_TIME.withLock {
        try {
            val current = server.current() ?: throw SyncException(SyncProblem.LOGIN)
            // One ride that is refused must not hold up the others.
            var refused = 0
            for (id in dao.finishedRideIds()) {
                if (rideIsOpen()) return Outcome.POSTPONED
                if (!send(current, id)) refused++
            }
            if (rideIsOpen()) return Outcome.POSTPONED
            dao.saveUpcoming(api.upcoming(current), today())
            val problem = if (refused == 0) null else SyncProblem.REJECTED
            dao.synced(now().toString(), problem?.name)
            if (problem == null) Outcome.DONE else Outcome.NEEDS_ME
        } catch (e: SyncException) {
            dao.failed(e.problem.name)
            if (e.problem == SyncProblem.LOGIN) Outcome.NEEDS_ME else Outcome.TRY_LATER
        }
    }

    /** False if the server refused it or holds something else. The ride then stays here. */
    private suspend fun send(current: Server, id: String): Boolean {
        val found = dao.rideNow(id) ?: return true
        val samples = dao.samples(id)
        val body = Outbox.rideOnly(found, dao.events(id), samples.size, isUnusual(found))
        var receipt = api.sendRide(current, id, body) ?: return false
        val csv = SamplesCsv.write(samples)
        val mine = if (samples.isEmpty()) null else SamplesCsv.sha256(csv)
        if (mine != null && receipt.samplesSha256 == null) {
            api.sendRideSamples(current, id, csv)
            // Ask again, because only this answer says what is stored.
            receipt = api.sendRide(current, id, body) ?: return false
        }
        if (receipt.samplesSha256 != mine) return false
        val ended = found.ride.endedAt?.let(Instant::parse) ?: now()
        val isSettled = ended < now() - STAYS
        if (receipt.backedUp && isSettled) dao.removeConfirmed(found.ride) else dao.confirmSent(found.ride)
        // Its workout can be ridden again. The data stays until it is in a backup, like that of every ride (LOG-9).
        if (receipt.deleted) dao.hideDeleted(id)
        return true
    }

    /** Whether the RPE is unusual (RPE-5). The server passes it on, and the phone asks why (LOG-7, LOG-8). */
    private fun isUnusual(found: RideWithWorkout): Boolean {
        val rpe = found.ride.rpe ?: return false
        return (store.summaryOf(found).expected?.check(rpe) ?: RpeCheck.USUAL) != RpeCheck.USUAL
    }

    private companion object {
        /** The finish screen may still be open, so a new ride is not removed yet, not even right after a backup. */
        val STAYS: Duration = Duration.ofHours(1)
    }
}

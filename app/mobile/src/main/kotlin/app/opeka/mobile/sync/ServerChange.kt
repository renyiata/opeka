package app.opeka.mobile.sync

import app.opeka.mobile.data.ServerChangeDao
import app.opeka.mobile.sync.RideOnlySwitch.Check
import app.opeka.mobile.sync.RideOnlySwitch.Obstacle
import kotlinx.coroutines.sync.withLock

/** Leaves a server: for what is on another one, for planning on this device, or to erase the device (SYS-22, SYS-24). */
class ServerChange(
    private val dao: ServerChangeDao,
    private val server: ServerSettings,
    private val api: ServerApi,
    private val engine: SyncEngine,
    private val rideIsOpen: () -> Boolean,
    /** The safety check of this kind of device. Throws a [SyncException] if the server can't be asked. */
    private val check: suspend () -> Check,
    /** Removes all data of the app, and ends it. */
    private val eraseAll: () -> Unit,
) {
    /**
     * Replaces everything on this device with what [other] has, once the server so far has all of it in a backup.
     * Returns the obstacle if something would be lost. Then nothing changed.
     */
    suspend fun replaceWith(other: SyncEngine.OtherServer): Check.Blocked? {
        (check() as? Check.Blocked)?.let { return it }
        val earlier = server.current()
        SyncEngine.ONE_AT_A_TIME.withLock {
            // In this order: after a stop in between, the device gets everything back from the server so far.
            if (!dao.replaceWith(other.serverId)) return Check.Blocked(Obstacle.UNSENT, dao.unconfirmed())
            server.save(other.server)
        }
        earlier?.let { api.logOut(it) }
        return null
    }

    /** The user stays with the server so far, so the login at the other one ends. */
    suspend fun cancel(other: SyncEngine.OtherServer) {
        api.logOut(other.server)
    }

    /**
     * Everything stays on this device, which plans on its own again (SYS-24). False during a ride. If it stops halfway,
     * the server is still in Settings, and the user can disconnect again.
     */
    suspend fun disconnect(): Boolean {
        if (rideIsOpen()) return false
        // Gets what is still missing here, if the server can be reached.
        engine.sync()
        SyncEngine.ONE_AT_A_TIME.withLock {
            if (rideIsOpen()) return false
            val current = server.current()
            dao.syncState()?.let { server.setLastId(it.serverId) }
            current?.let { api.logOut(it) }
            dao.forgetServer()
            server.forget()
        }
        return true
    }

    /**
     * Erases the app's data from this device. With [isChecked] only if nothing was added since the safe check. Returns
     * the obstacle if it erased nothing.
     */
    suspend fun erase(isChecked: Boolean): Check.Blocked? = SyncEngine.ONE_AT_A_TIME.withLock {
        if (rideIsOpen()) return Check.Blocked(Obstacle.UNFINISHED_RIDE)
        if (isChecked) dao.unconfirmed().takeIf { it > 0 }?.let { return Check.Blocked(Obstacle.UNSENT, it) }
        server.current()?.let { api.logOut(it) }
        eraseAll()
        null
    }
}

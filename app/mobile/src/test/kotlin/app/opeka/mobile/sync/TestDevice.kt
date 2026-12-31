package app.opeka.mobile.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.opeka.core.ride.NewRide
import app.opeka.core.ride.RideEnd
import app.opeka.core.ride.RideEvent
import app.opeka.core.ride.RideSample
import app.opeka.core.ride.RideSnapshot
import app.opeka.core.ride.RideStatus
import app.opeka.core.ride.RideUpdate
import app.opeka.core.ride.WorkoutPosition
import app.opeka.core.uuidV7
import app.opeka.core.workout.SampleWorkouts
import app.opeka.mobile.data.LogStore
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.RideStore
import app.opeka.mobile.data.Settings
import java.time.Instant
import java.time.LocalDate

/** The Android Keystore doesn't exist in tests on a computer. */
object FakeCipher : TokenCipher {
    override fun encrypt(token: String) = token.reversed()

    override fun decrypt(encrypted: String) = encrypted.reversed().takeIf { it != "unreadable" }
}

/** One device with its own database. All devices in a test share one settings file, so log in to the same server. */
class TestDevice(name: String, private val api: ServerApi) {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = RideDatabase.open(context, "$name.db")
    private val startedAt = Instant.parse("2027-01-02T03:04:05.678Z")
    val dao = database.sync()
    val own = database.own()
    val store = RideStore(dao)
    val log = LogStore(dao) { LocalDate.parse("2027-01-05") }
    val server = ServerSettings(Settings(context), FakeCipher)
    var rideIsOpen = false
    var now: Instant = Instant.parse("2027-01-05T00:00:00Z")
    var mayUseNetwork = true
    var timeZone: String? = null
    val engine = SyncEngine(dao, server, api, { rideIsOpen }, { Instant.parse("2027-01-05T00:00:00Z") }, { mayUseNetwork }, { timeZone })

    val rideOnly = RideOnlySync(
        database.rideOnly(), server, api, { rideIsOpen }, { now }, { LocalDate.parse("2027-01-05") },
    )
    val switch = RideOnlySwitch(context, dao, server, api, engine) { rideIsOpen }

    var isErased = false
    val changes = database.serverChange()

    /** With another safety check. */
    fun changeWith(check: suspend () -> RideOnlySwitch.Check) = ServerChange(changes, server, api, engine, { rideIsOpen }, check) { isErased = true }

    val change = changeWith(switch::check)

    fun close() = database.close()

    /** Records a test ride and returns its ID. */
    suspend fun ride(finish: Boolean = true): String {
        val id = uuidV7().toString()
        val snapshot = RideSnapshot(WorkoutPosition(0, 0, 600_000, 0, 50.0, 0), 100, RideSnapshot.Pause.NONE)
        store.start(NewRide(id, SampleWorkouts.load().first(), 140, startedAt.toEpochMilli(), snapshot))
        repeat(5) { second ->
            val time = second * 1_000L
            val event = RideEvent(uuidV7().toString(), time, RideEvent.Type.INTENSITY, mapOf("to_pct" to "95"))
            val sample = RideSample(second.toLong(), time, time, 70, 71.takeIf { second != 2 }, 84.5, 7.25, RideStatus.RIDING)
            store.save(id, RideUpdate(sample, listOf(event), snapshot))
        }
        if (finish) finish(id)
        return id
    }

    suspend fun finish(id: String) = store.finish(id, RideEnd(false, startedAt.toEpochMilli() + 5_000, null))
}

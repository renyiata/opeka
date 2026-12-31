package app.opeka.mobile.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.ride.EndReason
import app.opeka.core.ride.NewRide
import app.opeka.core.ride.RideEnd
import app.opeka.core.ride.RideEvent
import app.opeka.core.ride.RideSample
import app.opeka.core.ride.RideSnapshot
import app.opeka.core.ride.RideStatus
import app.opeka.core.ride.RideUpdate
import app.opeka.core.ride.WorkoutPosition
import app.opeka.core.workout.SampleWorkouts
import app.opeka.mobile.ui.TestRides
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RideStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var database = RideDatabase.open(context, "test.db")
    private val dao get() = database.rides()
    private val store get() = RideStore(dao)

    private val workout = SampleWorkouts.load().first { it.id == "sample-threshold-3x10" }
    private val startedAt = Instant.parse("2027-01-02T03:04:05.678Z")
    private val id = "ride-1"

    @After
    fun close() = database.close()

    private fun snapshot(workoutMs: Long, step: Int = 0) = RideSnapshot(
        WorkoutPosition(step, workoutMs, 600_000, 0, 50.0, workoutMs),
        intensityPercent = 95,
        pause = RideSnapshot.Pause.NONE,
    )

    private fun update(seq: Long, events: List<RideEvent> = emptyList()) = RideUpdate(
        RideSample(seq, seq * 1_000, seq * 1_000, 70, null, 84.5, null, RideStatus.RIDING),
        events,
        snapshot(seq * 1_000),
    )

    private suspend fun startRide() =
        store.start(NewRide(id, workout, 140, startedAt.toEpochMilli(), snapshot(0)))

    // RIDE-7
    @Test
    fun `a ride survives closing the app and can be resumed from its last second`() = runBlocking {
        startRide()
        (0L..5L).forEach { store.save(id, update(it)) }
        database.close()
        database = RideDatabase.open(context, "test.db")

        assertEquals(UnfinishedRide(id, "Threshold 3 x 10", startedAt), store.unfinished.first())
        val point = store.resumePoint(id)!!
        assertEquals(workout, point.workout)
        assertEquals(140, point.ftpWatts)
        assertEquals(startedAt.toEpochMilli(), point.startedAtUnixMs)
        assertEquals(snapshot(5_000), point.snapshot)
        assertEquals(5L, point.lastSeq)
        assertEquals(5_000L, point.lastTMs)
        assertEquals(6, dao.samples(id).size)
    }

    // RIDE-7
    @Test
    fun `missing readings are stored as null, and events keep their details`() = runBlocking {
        startRide()
        val event = RideEvent("event-1", 900, RideEvent.Type.INTENSITY, mapOf("to_pct" to "95"))
        store.save(id, update(0, listOf(event)))
        assertEquals(SampleRow(id, 0, 0, 0, 70, null, 84.5, null, "riding"), dao.samples(id).single())
        assertEquals(EventRow("event-1", id, 900, "intensity", """{"to_pct":"95"}"""), dao.events(id).single())
    }

    // RIDE-7
    @Test
    fun `saving the same thing twice changes nothing`() = runBlocking {
        val event = RideEvent("event-1", 0, RideEvent.Type.PAUSE)
        repeat(2) { startRide() }
        repeat(2) { store.save(id, update(0, listOf(event))) }
        assertEquals(1, dao.samples(id).size)
        assertEquals(1, dao.events(id).size)
    }

    // RIDE-7: sample, events and state are one transaction
    @Test
    fun `a save that fails part way leaves nothing behind`() = runBlocking {
        startRide()
        store.save(id, update(0))
        val orphan = EventRow("event-1", "no such ride", 0, "pause", "{}")
        assertThrows(Exception::class.java) {
            runBlocking { dao.save(id, "changed", SampleRow(id, 1, 1, 1, null, null, null, null, "riding"), listOf(orphan)) }
        }
        assertEquals(1, dao.samples(id).size)
        assertEquals(snapshot(0), store.resumePoint(id)!!.snapshot)
    }

    // LOG-6
    @Test
    fun `a finished ride cannot be changed`() = runBlocking {
        startRide()
        store.save(id, update(0))
        store.finish(id, RideEnd(false, startedAt.toEpochMilli() + 500, EndReason.TOO_HARD))
        val saved = dao.ride(id)!!
        assertEquals("2027-01-02T03:04:06.178Z", saved.endedAt)
        assertEquals("partial", saved.status)
        assertEquals("too_hard", saved.endReason)

        store.finish(id, RideEnd(true, 0, null))
        assertThrows(IllegalStateException::class.java) { runBlocking { store.save(id, update(1)) } }
        assertEquals(saved, dao.ride(id))
        assertEquals(1, dao.samples(id).size)
        assertNull(store.unfinished.first())
        assertNull(store.resumePoint(id))
    }

    // RIDE-7
    @Test
    fun `finishing an interrupted ride ends it at its last sample`() = runBlocking {
        startRide()
        (0L..5L).forEach { store.save(id, update(it)) }
        store.finishInterrupted(id)
        assertEquals("2027-01-02T03:04:10.678Z", dao.ride(id)!!.endedAt)
        assertEquals("partial", dao.ride(id)!!.status)
    }

    // RIDE-7
    @Test
    fun `an interrupted ride that had reached its end counts as completed`() = runBlocking {
        startRide()
        store.save(id, update(0).copy(snapshot = snapshot(0, step = workout.expand().size)))
        store.finishInterrupted(id)
        assertEquals("completed", dao.ride(id)!!.status)
    }

    // RIDE-7
    @Test
    fun `a ride whose state cannot be read can still be finished and saved`() = runBlocking {
        startRide()
        store.save(id, update(0))
        dao.setEngineState(id, "not json")
        assertNull(store.resumePoint(id))
        store.finishInterrupted(id)
        assertEquals("partial", dao.ride(id)!!.status)
        assertEquals(1, dao.samples(id).size)
    }

    private suspend fun finishRide(completed: Boolean = false) {
        startRide()
        (0L..2L).forEach { store.save(id, update(it)) }
        store.finish(id, RideEnd(completed, startedAt.toEpochMilli() + 2_500, null))
    }

    // LOG-3
    @Test
    fun `answers can be corrected, and earlier ones are kept`() = runBlocking {
        finishRide()
        store.answer(id, RideAnswers(rpe = 7, notes = " Windows open ", reason = EndReason.PAIN))
        val shown = store.history.first().single().answers
        assertEquals(RideAnswers(rpe = 7, notes = "Windows open", reason = EndReason.PAIN), shown)
        store.answer(id, RideAnswers(avgHr = 111, maxHr = 180))
        store.answer(id, shown.copy(rpe = null, notes = "  ", carbsG = 40), shown)
        assertEquals("only what I changed", RideAnswers(avgHr = 111, reason = EndReason.PAIN, carbsG = 40, maxHr = 180), store.history.first().single().answers)
        assertEquals(3, dao.earlierVersions(id).size)
        assertEquals(3, dao.samples(id).size)
    }

    // LOG-9
    @Test
    fun `a deleted ride leaves the history but keeps its data`() = runBlocking {
        finishRide()
        store.delete(id)
        assertEquals(emptyList<RideSummary>(), store.history.first())
        assertNull(store.detail(id).first())
        assertEquals(3, dao.samples(id).size)
    }

    // CUST-4, SYS-5
    @Test
    fun `a ride for a custom workout points to it and keeps a copy`() = runBlocking {
        val custom = CustomWorkout(LoggedSport.INDOOR_BIKE, "Test ride", "2027-01-05", 60, workoutJson = "{}")
        store.logFor("custom-1", RecordType.write(custom).toString()).start(NewRide(id, workout, 140, startedAt.toEpochMilli(), snapshot(0)))
        val ride = dao.ride(id)!!
        assertEquals("custom-1", ride.planId)
        assertEquals(custom, RecordType.CUSTOM.read(Json.parseToJsonElement(ride.planJson!!)))
    }

    // LOG-6
    @Test
    fun `a completed ride takes no reason`() = runBlocking {
        finishRide(completed = true)
        store.answer(id, RideAnswers(reason = EndReason.PAIN))
        assertNull(dao.ride(id)!!.endReason)
    }

    // RIDE-7
    @Test
    fun `an unfinished ride is not in the history and takes no answers`() = runBlocking {
        startRide()
        store.save(id, update(0))
        store.answer(id, RideAnswers(rpe = 5))
        assertNull(dao.ride(id)!!.rpe)
        assertEquals(emptyList<RideSummary>(), store.history.first())
        assertNull(store.detail(id).first())
    }

    @Test
    fun `history shows the ride as it was ridden`() = runBlocking {
        finishRide()
        val ride = store.history.first().single()
        assertEquals(
            RideSummary(id, "Threshold 3 x 10", startedAt, false, 2_000, 140, localDate = ride.localDate, workout = workout),
            ride,
        )
        val detail = store.detail(id).first()!!
        assertEquals(ride, detail.summary)
        assertEquals(3, detail.samples.size)
        assertNull("no power readings, so no average", detail.averagePower)
        assertEquals(84.5, detail.averageCadence!!, 0.001)
    }

    @Test
    fun `averages leave out pauses and missing readings`() {
        fun sample(seq: Long, power: Int?, state: String) = SampleRow(id, seq, seq, seq, 70, power, null, null, state)
        val detail = RideDetail(
            RideSummary(id, "Test", startedAt, true, 0, 140),
            listOf(
                sample(0, 100, "riding"),
                sample(1, null, "signal_lost"),
                sample(2, 0, "paused"),
                sample(3, 50, "released"),
            ),
            emptyList(),
        )
        assertEquals(75.0, detail.averagePower!!, 0.001)
    }

    // LOAD-4, LOAD-5
    @Test
    fun `best power is not bridged over a pause, and a ride without samples waits`() {
        fun ride(vararg parts: IntRange) = RideDetail(
            TestRides.summary,
            parts.flatMap { it }.mapIndexed { seq, second ->
                SampleRow("ride-1", seq.toLong(), second * 1000L, seq * 1000L, 100, 100, 80.0, 7.0, "riding")
            },
            emptyList(),
        ).metric()
        assertEquals(100.0, ride(0 until 300)!!.best5W!!, 1e-9)
        assertEquals(null, ride(0 until 200, 400 until 600)!!.best5W)
        assertEquals(100.0, ride(0 until 200, 400 until 600)!!.normalizedW!!, 1e-9)
        assertEquals(null, ride())
    }
}

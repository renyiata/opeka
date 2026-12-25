package app.opeka.mobile.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.WeightUnit
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** Every value is invented. */
@RunWith(AndroidJUnit4::class)
class LogStoreTest {
    private val database = RideDatabase.open(ApplicationProvider.getApplicationContext<Context>(), "log.db")
    private val dao = database.sync()
    private var today = LocalDate.parse("2027-01-05")
    private val store = LogStore(dao) { today }
    private val swim = LoggedWorkout(LoggedSport.SWIM, "2027-01-04", 1800, rpe = 4, distanceM = 1371.6, water = "pool")

    @After
    fun tearDown() = database.close()

    private suspend fun sent() = dao.outbox(0, 100).map { Json.parseToJsonElement(it.bodyJson).jsonObject }

    private suspend fun entries() = store.entries.first()

    // LOG-1, SYS-4: works offline and before the first login
    @Test
    fun `a logged workout is saved and queued whole`() = runBlocking {
        val id = store.add(swim)
        assertEquals(listOf(LogEntry(id, swim)), entries())
        val put = sent().single()
        assertEquals(listOf("put", "completed_workout", id), listOf("action", "type", "record_id").map { (put[it] as JsonPrimitive).content })
        val fields = put.getValue("fields").jsonObject
        assertEquals(JsonPrimitive("manual"), fields["source"])
        assertEquals("a blank answer is null, never 0", JsonNull, fields["avg_hr"])
        assertEquals(1, dao.unsynced().first())
    }

    // LOG-3
    @Test
    fun `a correction keeps the version before and sends only what changed`() = runBlocking {
        val id = store.add(swim)
        store.correct(id, swim.copy(rpe = 6), swim)
        store.correct(id, swim.copy(rpe = 6), swim)
        // The form was opened before the RPE changed.
        store.correct(id, swim.copy(notes = "invented"), swim)
        assertEquals(swim.copy(rpe = 6, notes = "invented"), entries().single().record)
        val earlier = dao.earlierVersions(id).map { RecordType.WORKOUT.read(Json.parseToJsonElement(it.fieldsJson)) }
        assertEquals(listOf(swim, swim.copy(rpe = 6)), earlier)
        val edits = sent().drop(1).map { it.getValue("fields") }
        assertEquals(listOf(JsonObject(mapOf("rpe" to JsonPrimitive(6))), JsonObject(mapOf("notes" to JsonPrimitive("invented")))), edits)
    }

    // UI-9
    @Test
    fun `a note goes only once its entry is saved`() = runBlocking {
        val note = store.add(UserStat(Stat.OPEN_WATER.wire, "2027-01-01", text = "Invented lake"))
        assertTrue(runCatching { store.replace(note, swim.copy(day = "2027-01-06")) }.isFailure)
        assertEquals("a future swim is refused", listOf(note), entries().map { it.id })
        store.replace(note, swim)
        assertEquals(listOf<LogRecord>(swim), entries().map { it.record })
    }

    // LOG-9
    @Test
    fun `a deleted record is gone from the app but its data stays`() = runBlocking {
        val id = store.add(swim)
        store.delete(id)
        assertEquals(emptyList<LogEntry>(), entries())
        assertEquals(swim.copy(deleted = true), RecordType.WORKOUT.read(Json.parseToJsonElement(dao.logRecord(id)!!.fieldsJson)))
        assertEquals(JsonObject(mapOf("deleted" to JsonPrimitive(true))), sent().last().getValue("fields"))
    }

    // LOG-3, CUST-5
    @Test
    fun `nothing is logged in the future, and a custom workout is never for a past day`() {
        val run = CustomWorkout(LoggedSport.RUN, "CUSTOM - Run", "2027-01-05", 1800, targetRpe = 4.0)
        fun refused(record: LogRecord) = assertThrows(IllegalArgumentException::class.java) { runBlocking { store.add(record) } }
        refused(swim.copy(day = "2027-01-06"))
        refused(run.copy(day = "2027-01-04"))
        runBlocking {
            store.add(run)
            store.add(run.copy(day = "2027-01-06"))
            val id = store.add(swim)
            assertThrows(IllegalArgumentException::class.java) { runBlocking { store.correct(id, swim.copy(day = "2027-01-06"), swim) } }
            // Travel can be planned.
            store.add(InjuryIllness("travel", "2027-02-01", endDay = "2027-02-05"))
            assertEquals(listOf("2027-01-04", "2027-01-05", "2027-01-06", "2027-02-01"), entries().map { it.record.day })
        }
    }

    @Test
    fun `fields from a newer server are ignored`() {
        val fields = JsonObject(RecordType.write(swim) + ("invented_later" to JsonPrimitive(1)))
        assertEquals(swim, RecordType.WORKOUT.read(fields))
    }

    // STR-6
    @Test
    fun `an exercise typed in for one workout gets its own record once`() = runBlocking {
        val lift = Exercise("Invented", ExerciseKind.WEIGHT, sets = 1, reps = 8, weight = 100.0, weightUnit = WeightUnit.LB)
        val id = "019b0000-0000-7000-8000-000000000001"
        val workout = LoggedWorkout(LoggedSport.STRENGTH, "2027-01-05", 1800, setsJson = Json.encodeToString(listOf(lift.toDo(id))))
        store.add(workout)
        store.add(workout)
        assertEquals(listOf(LogEntry(id, lift)), entries().filter { it.record is Exercise })
        assertEquals(listOf("exercise", "completed_workout", "completed_workout"), sent().map { (it["type"] as JsonPrimitive).content })
    }

    // WT-1, SLEEP-1
    @Test
    fun `weight and sleep are saved separately and never for a future day`() = runBlocking {
        val weight = BodyWeight("2027-01-05", 100.1, WeightUnit.LB)
        val id = store.add(weight)
        store.add(SleepScore("2027-01-05", 0))
        store.correct(id, weight.copy(weight = 100.2), weight)
        assertEquals(listOf(weight.copy(weight = 100.2), SleepScore("2027-01-05", 0)), entries().map { it.record })
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.add(weight.copy(day = "2027-01-06")) } }
        Unit
    }

    // WT-6, CAL-12
    @Test
    fun `a cut needs to know the A race`() = runBlocking {
        val cut = WeightPhase("cut", "2027-05-02", "2027-06-01")
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.add(cut) } }
        store.add(Race("Invented", "2027-05-01", Race.A))
        store.add(cut)
        assertEquals(2, entries().size)
    }

    // CAL-12: older versions saved training weeks, which are gone
    @Test
    fun `a record of a type that is gone is ignored`() = runBlocking {
        store.add(swim)
        dao.setLogRecord(LogRow("old", "training_week", "2027-01-04", false, "{}"))
        assertEquals(1, entries().size)
    }

    // CAL-4, SYS-6: one record for each planned workout, so two devices change the same one
    @Test
    fun `moving a workout twice changes the same record`() = runBlocking {
        val id = "6f1f0c0a-52a3-5d0e-9b57-0d3c5c1b7a10"
        store.changePlan(id, PlanChange("Run", newDay = "2027-01-07"))
        store.changePlan(id, PlanChange("Run", newDay = "2027-01-08", removed = true))
        assertEquals(listOf(LogEntry(id, PlanChange("Run", newDay = "2027-01-08", removed = true))), entries())
    }
}

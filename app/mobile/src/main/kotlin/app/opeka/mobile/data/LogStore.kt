package app.opeka.mobile.data

import app.opeka.core.uuidV7
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

data class LogEntry(val id: String, val record: LogRecord)

/** Everything that is logged by hand. It works offline: every change is saved with its outbox entry (SYS-4). */
class LogStore(private val dao: SyncDao, private val today: () -> LocalDate = LocalDate::now) {
    /** Everything that isn't deleted, oldest day first, and in the order it was logged within a day. */
    val entries: Flow<List<LogEntry>> = dao.logRecords().map { rows ->
        // Older versions saved a type that no longer exists (training_week).
        rows.filter { RecordType.of(it.type) != null }.map { LogEntry(it.id, it.record()) }
    }

    /** Null if there is none with this ID, or it was deleted. */
    suspend fun custom(id: String): CustomWorkout? =
        (dao.logRecord(id)?.record() as? CustomWorkout)?.takeIf { !it.deleted }

    /** Returns the ID of the new record. */
    suspend fun add(record: LogRecord): String {
        checkDay(record)
        if (record is LoggedWorkout) addNewExercises(record)
        val id = uuidV7().toString()
        dao.addAndQueue(LogRow.of(id, record))
        return id
    }

    /** Each planned workout has one record of its changes, with its own ID (CAL-4). */
    suspend fun changePlan(id: String, change: PlanChange) {
        val shown = dao.logRecord(id)?.record()
        if (shown == null) dao.addAndQueue(LogRow.of(id, change)) else correct(id, change, shown)
    }

    /** Saves all of them or none, so a stop in between never leaves a part of a series (CAL-31). */
    suspend fun saveAll(work: List<RecordWork>) {
        if (work.isNotEmpty()) dao.saveAll(work)
    }

    /** Deleted IDs, which a series must not create again. */
    suspend fun deletedIds(): Set<String> = dao.deletedLogIds().toSet()

    /** A permanent change to an exercise, or a new one, on a device without a server (STR-2, SYS-24). */
    suspend fun saveExercise(id: String, exercise: Exercise) =
        if (dao.logRecord(id) == null) dao.addAndQueue(LogRow.of(id, exercise)) else dao.correctAndQueue(id, RecordType.write(exercise))

    /**
     * A new exercise that was typed in for one workout gets a record of its own, so it can be tracked and used again
     * (STR-6).
     */
    private suspend fun addNewExercises(workout: LoggedWorkout) = workout.exercises().forEach {
        if (dao.logRecord(it.exerciseId) != null) return@forEach
        val exercise = Exercise(it.name, it.kind, it.perSide, it.targetSets, it.targetReps, it.targetHoldS, it.targetWeight, it.weightUnit)
        dao.addAndQueue(LogRow.of(it.exerciseId, exercise))
    }

    /**
     * Saves the fields that differ from the record that was [shown]. The others may have changed meanwhile, by a sync,
     * and stay. The earlier version stays in the history (LOG-3).
     */
    suspend fun correct(id: String, record: LogRecord, shown: LogRecord) {
        if (record !is CustomWorkout) checkDay(record)
        if (record is LoggedWorkout) addNewExercises(record)
        val before = RecordType.write(shown)
        val changed = RecordType.write(record).filter { (name, value) -> before[name] != value }
        val current = dao.logRecord(id) ?: return
        dao.correctAndQueue(id, JsonObject(Json.parseToJsonElement(current.fieldsJson).jsonObject + changed))
    }

    /**
     * A note from before there were logs becomes a real entry (UI-9). The note is removed only once the entry is saved.
     */
    suspend fun replace(id: String, record: LogRecord) {
        add(record)
        delete(id)
    }

    /** Call this only after the user confirmed it (LOG-9). */
    suspend fun delete(id: String) {
        val record = dao.logRecord(id)?.record() ?: return
        if (record is Equipment) return dao.discard(id, record)
        dao.correctAndQueue(
            id,
            RecordType.write(
                when (record) {
                    is LoggedWorkout -> record.copy(deleted = true)
                    is CustomWorkout -> record.copy(deleted = true)
                    is InjuryIllness -> record.copy(deleted = true)
                    is InjuryCheck -> record.copy(deleted = true)
                    is Exercise -> record.copy(deleted = true)
                    is BodyWeight -> record.copy(deleted = true)
                    is SleepScore -> record.copy(deleted = true)
                    is TrainingReadiness -> record.copy(deleted = true)
                    is UserStat -> record.copy(deleted = true)
                    is WeightPhase -> record.copy(deleted = true)
                    is Race -> record.copy(deleted = true)
                    is PlanChange -> record.copy(deleted = true)
                    is WeeklySeries -> record.copy(deleted = true)
                    is Equipment -> record.discarded()
                },
            ),
        )
    }

    private fun day(record: LogRecord) = LocalDate.parse(record.day)

    private suspend fun aRaceDays() = Race.aRaceDays(entries.first().mapNotNull { it.record as? Race })

    private suspend fun checkDay(record: LogRecord) = when (record) {
        is LoggedWorkout -> require(day(record) <= today()) { FUTURE } // A workout can't be logged for a future day (LOG-3).
        is CustomWorkout -> require(day(record) >= today()) { "A custom workout can't be for a past day" } // A custom workout can't be added to a past day (CUST-5).
        is BodyWeight, is SleepScore, is TrainingReadiness, is InjuryCheck -> require(day(record) <= today()) { "A future day has no reading" }
        is UserStat -> require(day(record) <= today()) { "A value can't start in the future" }
        is WeightPhase -> require(record.problem(emptyList(), aRaceDays()) == null) { "This phase is not possible" } // Phases can't overlap, and there is no cut close to the A race (WT-6).
        is InjuryIllness, is Exercise, is Race, is PlanChange, is WeeklySeries, is Equipment -> Unit
    }

    private fun LogRow.record() = checkNotNull(RecordType.of(type)).read(Json.parseToJsonElement(fieldsJson))

    private companion object {
        const val FUTURE = "A future workout can't be logged"
    }
}

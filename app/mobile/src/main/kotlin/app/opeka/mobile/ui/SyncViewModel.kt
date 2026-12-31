package app.opeka.mobile.ui

import android.app.Application
import android.os.Build
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.AndroidViewModel
import app.opeka.core.workout.InvalidWorkoutException
import app.opeka.core.workout.WorkoutJson
import app.opeka.mobile.data.BodyWeight
import app.opeka.mobile.data.CUSTOM_PREFIX
import app.opeka.mobile.data.ConflictWithRecord
import app.opeka.mobile.data.ConflictWithRide
import app.opeka.mobile.data.CustomWorkout
import app.opeka.mobile.data.Equipment
import app.opeka.mobile.data.Exercise
import app.opeka.mobile.data.InjuryCheck
import app.opeka.mobile.data.InjuryIllness
import app.opeka.mobile.data.LogRecord
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.Outbox
import app.opeka.mobile.data.PlanChange
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.RecordType
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.Settings
import app.opeka.mobile.data.SleepScore
import app.opeka.mobile.data.TrainingReadiness
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.WeeklySeries
import app.opeka.mobile.data.WeightPhase
import app.opeka.mobile.data.text
import app.opeka.mobile.sync.ChosenServer
import app.opeka.mobile.sync.RootCertificate
import app.opeka.mobile.sync.ServerApi
import app.opeka.mobile.sync.SyncEngine
import app.opeka.mobile.sync.SyncException
import app.opeka.mobile.sync.SyncProblem
import app.opeka.mobile.sync.SyncWorker
import app.opeka.mobile.sync.serverAddress
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class SyncUi(
    /** Null until the first login. */
    val address: String? = null,
    val lastSyncAt: Instant? = null,
    val problem: SyncProblem? = null,
    val unsynced: Int = 0,
    /** Rides from before the first connection that still need the user's decision. */
    val earlierRides: Int = 0,
    val conflicts: List<ConflictUi> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
    /** The root certificate of the server in use, if the user confirmed one. */
    val certificate: String? = null,
    /** A server that was entered, until the login there works. */
    val chosen: ChosenServer? = null,
    val question: CertificateQuestion? = null,
    /** Another server than before, until the user decided (SYS-22). */
    val other: OtherServerQuestion? = null,
    /** False if a login or a disconnect stopped halfway. Logging in or disconnecting again completes it. */
    val isComplete: Boolean = true,
) {
    val needsLogin get() = address != null && (problem == SyncProblem.LOGIN || !isComplete)

    /** Where the next login goes. Null if a server has to be entered first. */
    val loginAt get() = chosen ?: address?.let { ChosenServer(it, certificate) }
}

/** Asks whether this is the certificate of the user's server (SYS-22). */
class CertificateQuestion(val server: ChosenServer, val fingerprint: String)

/** Asks what to do with the training on this device. Nothing was sent to the other server yet. */
data class OtherServerQuestion(
    val address: String,
    /** How many entries it has, and how many of them are also on this device. */
    val records: Int,
    val shared: Int,
    val maybeSomeoneElses: Boolean,
    /** False after a disconnect: no server can prove that it has everything on this device. */
    val canReplace: Boolean,
)

/** Two answers to the same question. */
data class ConflictUi(
    val id: String,
    val name: String,
    /** When it was. */
    val time: String,
    val field: String,
    val current: String,
    val other: String,
    /** The version of the record these answers belong to. */
    val revisionId: String,
)

class SyncActions(
    /** Looks for a server at the typed address. Changes nothing yet. */
    val connect: (address: String) -> Unit = {},
    /** The answer to [SyncUi.question]. */
    val trust: (Boolean) -> Unit = {},
    /** Goes back to the server in use, and ends the login at another one. */
    val keepServer: () -> Unit = {},
    val login: (password: String) -> Unit = {},
    val syncNow: () -> Unit = {},
    val uploadEarlier: (Boolean) -> Unit = {},
    val settle: (ConflictUi, keepOther: Boolean) -> Unit = { _, _ -> },
    /** The answers to [SyncUi.other]. */
    val moveTraining: () -> Unit = {},
    val useOther: () -> Unit = {},
    val disconnect: () -> Unit = {},
)

class SyncViewModel(app: Application) : AndroidViewModel(app) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dao = RideDatabase.get(app).sync()
    private val engine by lazy { SyncWorker.newEngine(app) }
    private val change by lazy { SyncWorker.defaultServerChange(app) }

    /** Only in memory: if the app stops before the user decided, the device stays with its server. */
    private var other: SyncEngine.OtherServer? = null

    private val mutableUi = MutableStateFlow(SyncUi())
    val ui: StateFlow<SyncUi> = mutableUi

    init {
        scope.launch { Settings(app).server.collect { saved -> mutableUi.update { ui ->
                    // After the login there, the server is no longer only chosen.
                    val same = ui.chosen != null && ui.chosen == saved?.let { ChosenServer(it.address, it.certificate) }
                    ui.copy(address = saved?.address, certificate = saved?.certificate, chosen = ui.chosen.takeUnless { same })
                } } }
        scope.launch {
            // Before the first login there is nothing to decide, count or report.
            combine(dao.watchState(), dao.undecidedRides(), dao.unsynced()) { state, earlier, unsynced ->
                { ui: SyncUi ->
                    ui.copy(
                        lastSyncAt = state?.lastSyncAt?.let(Instant::parse),
                        problem = SyncProblem.entries.find { it.name == state?.problem },
                        unsynced = unsynced,
                        earlierRides = if (state == null) 0 else earlier,
                        isComplete = state != null,
                    )
                }
            }.collectLatest { change -> mutableUi.update(change) }
        }
        scope.launch {
            combine(dao.conflicts(), dao.logConflicts()) { rides, logs -> rides.mapNotNull(::shown) + logs.mapNotNull(::shown) }
                .collect { found -> mutableUi.update { it.copy(conflicts = found) } }
        }
    }

    fun connect(typed: String) {
        val address = serverAddress(typed)
        if (address == null) {
            mutableUi.update { it.copy(message = "Enter only the server's name, for example opeka.example.com. It must use HTTPS.") }
            return
        }
        busy {
            val root = findRoot(address)
            mutableUi.update {
                if (root == null) {
                    it.copy(chosen = ChosenServer(address), question = null)
                } else {
                    it.copy(chosen = null, question = CertificateQuestion(ChosenServer(address, root.encoded), root.fingerprint))
                }
            }
            null
        }
    }

    fun trust(isMine: Boolean) = mutableUi.update { it.copy(chosen = it.question?.server.takeIf { isMine }, question = null, message = null) }

    fun keepServer() {
        val refused = other
        other = null
        mutableUi.update { it.copy(chosen = null, question = null, other = null, message = null) }
        if (refused != null) scope.launch(Dispatchers.IO) { change.cancel(refused) }
    }

    fun login(password: String) = busy {
        val server = ui.value.loginAt ?: return@busy null
        val found = engine.login(server.address, password, Build.MODEL, server.certificate)
        if (found == null) return@busy connected(server)
        other = found
        val question = OtherServerQuestion(server.address, found.records, found.shared, found.maybeSomeoneElses, canReplace = ui.value.address != null)
        mutableUi.update { it.copy(other = question) }
        null
    }

    fun moveTraining() = busy {
        val found = other ?: return@busy null
        engine.move(found)
        other = null
        connected(found.chosen())
    }

    fun useOther() = busy {
        val found = other ?: return@busy null
        val blocked = try {
            change.replaceWith(found)
        } catch (e: SyncException) {
            return@busy "Opeka can't check that your server so far has everything, so nothing was changed. ${e.problem.text()}"
        }
        if (blocked != null) return@busy "Nothing was changed. ${blocked.text()}"
        other = null
        connected(found.chosen())
    }

    fun disconnect() = busy {
        if (!change.disconnect()) return@busy "Finish your ride first, then try again."
        SyncWorker.stop(getApplication())
        mutableUi.update { it.copy(address = null, certificate = null, chosen = null) }
        null
    }

    private fun SyncEngine.OtherServer.chosen() = ChosenServer(server.address, server.certificate)

    private suspend fun connected(server: ChosenServer): String? {
        mutableUi.update { it.copy(address = server.address, certificate = server.certificate, chosen = null, other = null) }
        SyncWorker.regularly(getApplication())
        engine.sync()
        return null
    }

    fun syncNow() = busy {
        when (SyncWorker.syncNow(getApplication())) {
            SyncEngine.Outcome.POSTPONED -> "Syncing continues after the ride."
            else -> null
        }
    }

    fun uploadEarlier(upload: Boolean) {
        scope.launch {
            dao.decideEarlierRides(upload)
            if (upload) SyncWorker.soon(getApplication())
        }
    }

    fun settle(conflict: ConflictUi, keepOther: Boolean) = busy {
        if (engine.settle(conflict.id, keepOther, conflict.revisionId)) null else "It changed since. Look at it again."
    }

    override fun onCleared() = scope.cancel()

    /** Tests replace this to run without a server. */
    @VisibleForTesting
    internal var findRoot: suspend (address: String) -> RootCertificate? = { ServerApi().unknownRoot(it) }

    /** [action] returns a message for the user, or null if none is needed. */
    private fun busy(action: suspend () -> String?) {
        if (mutableUi.value.busy) return
        mutableUi.update { it.copy(busy = true, message = null) }
        scope.launch {
            val message = try {
                withContext(Dispatchers.IO) { action() }
            } catch (e: SyncException) {
                e.problem.text()
            }
            mutableUi.update { it.copy(busy = false, message = message) }
        }
    }

    /** Null for a field that this version doesn't know. */
    private fun shown(found: ConflictWithRide): ConflictUi? {
        val field = CONFLICT_FIELDS[found.field] ?: return null
        return ConflictUi(
            id = found.id,
            name = try {
                WorkoutJson.parse(found.workoutJson).name
            } catch (_: InvalidWorkoutException) {
                found.ride.workoutId
            },
            time = Instant.parse(found.ride.startedAt).asLocalText(),
            field = field,
            current = answerText(found.field, Outbox.answers(found.ride).getValue(found.field)),
            other = answerText(found.field, Json.parseToJsonElement(found.otherJson)),
            revisionId = found.ride.revisionId ?: return null,
        )
    }

    private fun shown(found: ConflictWithRecord): ConflictUi? {
        val field = CONFLICT_FIELDS[found.field] ?: return null
        val fields = Json.parseToJsonElement(found.record.fieldsJson).jsonObject
        val record = (RecordType.of(found.record.type) ?: return null).read(fields)
        return ConflictUi(
            id = found.id,
            name = when (record) {
                is LoggedWorkout -> record.sport.text()
                is CustomWorkout -> CUSTOM_PREFIX + record.name
                is InjuryIllness -> record.kind.replaceFirstChar { it.uppercase() }
                is InjuryCheck -> "Injury check-in"
                is Exercise -> record.name
                is BodyWeight -> "Weight"
                is SleepScore -> "Sleep score"
                is TrainingReadiness -> "Training Readiness"
                is UserStat -> record.stat?.let { "${it.group.title}: ${it.title}" } ?: record.name
                is WeightPhase -> "Weight phase"
                is Race -> record.name
                is PlanChange -> record.name
                is WeeklySeries -> record.custom()?.name ?: record.sport.replaceFirstChar { it.uppercase() }
                is Equipment -> record.name
            },
            time = when (record) {
                is Exercise -> "Strength exercise"
                is Equipment -> "Equipment"
                is PlanChange -> "Your change to the plan"
                is WeeklySeries -> "Every week"
                else -> LocalDate.parse(record.day).asLongText()
            },
            field = field,
            current = text(record, found.field, fields[found.field] ?: JsonNull),
            other = text(record, found.field, Json.parseToJsonElement(found.otherJson)),
            revisionId = found.record.revisionId ?: return null,
        )
    }

    /** The meaning of a user stat's number depends on which one it is. */
    private fun text(record: LogRecord, field: String, value: JsonElement): String = when {
        record is UserStat && field == "value" -> record.copy(value = value.jsonPrimitive.doubleOrNull).shownText()
        record is UserStat && field == "text" -> record.copy(text = value.jsonPrimitive.contentOrNull).shownText()
        else -> answerText(field, value, (record as? LoggedWorkout)?.sport)
    }
}

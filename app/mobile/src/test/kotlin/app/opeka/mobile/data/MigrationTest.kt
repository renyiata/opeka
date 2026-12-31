package app.opeka.mobile.data

import android.content.Context
import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.opeka.core.workout.SampleWorkouts
import app.opeka.core.workout.WorkoutJson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Add a test here for every released database version. Versions 0.1.0 and 0.1.1 of the app have version 1. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "migration.db"

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation = InstrumentationRegistry.getInstrumentation(),
        file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() },
        driver = AndroidSQLiteDriver(),
        databaseClass = RideDatabase::class,
    )

    private fun SQLiteConnection.addRides() {
        val workout = WorkoutJson.write(SampleWorkouts.load().first { it.id == "endurance-45" }).replace("'", "''")
        execSQL("INSERT INTO workout_def VALUES ('endurance-45', 1, '$workout', 'bundled')")
        execSQL(
            "INSERT INTO ride VALUES ('done', 'endurance-45', 1, 140, '2027-01-02T03:04:05Z', " +
                "'2027-01-02T03:04:07Z', 'partial', 'time', 5, 111, 'test', '{}')",
        )
        execSQL(
            "INSERT INTO ride VALUES ('open', 'endurance-45', 1, 140, '2027-01-03T03:04:05Z', " +
                "NULL, 'active', NULL, NULL, NULL, NULL, '{}')",
        )
        for (ride in listOf("done", "open")) {
            repeat(3) { execSQL("INSERT INTO ride_sample VALUES ('$ride', $it, ${it}000, ${it}000, 70, NULL, 84.5, 7.25, 'riding')") }
            execSQL("INSERT INTO ride_event VALUES ('event-$ride', '$ride', 1500, 'pause', '{}')")
        }
    }

    // SYS-9: an update never loses a ride
    @Test
    fun `version 1 is upgraded without losing anything`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        helper.runMigrationsAndValidate(2).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(
            RideRow(
                "done", "endurance-45", 1, 140, "2027-01-02T03:04:05Z", "2027-01-02T03:04:07Z", "partial", "time", 5, 111,
                "test", "{}", upload = RideRow.ASK,
            ),
            dao.ride("done"),
        )
        assertEquals("active", dao.ride("open")!!.status)
        for (ride in listOf("done", "open")) {
            assertEquals(3, dao.samples(ride).size)
            assertEquals(SampleRow(ride, 2, 2000, 2000, 70, null, 84.5, 7.25, "riding"), dao.lastSample(ride))
            assertEquals(1, dao.events(ride).size)
        }
        assertEquals(2, dao.undecidedRides().first())
        assertEquals(emptyList<OutboxRow>(), dao.outbox(0, 10))
        assertNull(dao.syncState())
        database.close()
    }

    // SYS-9: database version 2, from before Opeka 0.1.0
    @Test
    fun `version 2 keeps every ride and waiting change, and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        helper.runMigrationsAndValidate(2).use {
            it.execSQL("UPDATE ride SET upload = 'yes', revision_id = 'revision' WHERE id = 'done'")
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor) VALUES (1, 'server-1', 42)")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'done', '{}')")
            it.execSQL("INSERT INTO conflict (id, ride_id, field, other_json) VALUES ('conflict', 'done', 'rpe', '7')")
        }
        helper.runMigrationsAndValidate(3).close()
        helper.runMigrationsAndValidate(4).close()
        helper.runMigrationsAndValidate(5).close()
        for (version in 6..7) helper.runMigrationsAndValidate(version).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(
            RideRow(
                "done", "endurance-45", 1, 140, "2027-01-02T03:04:05Z", "2027-01-02T03:04:07Z", "partial", "time", 5, 111,
                "test", "{}", upload = RideRow.YES, revisionId = "revision",
            ),
            dao.ride("done"),
        )
        assertEquals("active", dao.ride("open")!!.status)
        for (ride in listOf("done", "open")) {
            assertEquals(3, dao.samples(ride).size)
            assertEquals(1, dao.events(ride).size)
        }
        assertEquals(listOf(OutboxRow(7, "done", "{}")), dao.outbox(0, 10))
        assertEquals("7", dao.conflicts().first().single().otherJson)
        assertEquals("server-1", dao.syncState()!!.serverId)
        assertEquals(0, dao.syncState()!!.cursor)
        database.close()
    }

    // SYS-9: database version 3, from before Opeka 0.1.0
    @Test
    fun `version 3 keeps rides, logs and waiting changes, and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        helper.runMigrationsAndValidate(2).close()
        val swim = LogRow.of("swim", LoggedWorkout(LoggedSport.SWIM, "2027-01-04", 1800, rpe = 4), "revision")
        helper.runMigrationsAndValidate(3).use {
            // Without the field that is new in version 4.
            val fields = swim.fieldsJson.replace(",\"sets_json\":null", "")
            it.execSQL("INSERT INTO log_record VALUES ('swim', 'completed_workout', '2027-01-04', 0, '$fields', 'revision')")
            it.execSQL("INSERT INTO earlier_version (seq, record_id, fields_json, replaced_at) VALUES (3, 'swim', '{}', 'a time')")
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor) VALUES (1, 'server-1', 42)")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'swim', '{}')")
        }
        helper.runMigrationsAndValidate(4).close()
        helper.runMigrationsAndValidate(5).close()
        for (version in 6..7) helper.runMigrationsAndValidate(version).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(LoggedWorkout(LoggedSport.SWIM, "2027-01-04", 1800, rpe = 4), LogStore(dao).entries.first().single().record)
        assertEquals("revision", dao.logRecord("swim")!!.revisionId)
        assertEquals(listOf(OutboxRow(7, "swim", "{}")), dao.outbox(0, 10))
        assertEquals("server-1", dao.syncState()!!.serverId)
        assertEquals(0, dao.syncState()!!.cursor)
        assertEquals(emptyList<RideMetricRow>(), dao.metrics().first())
        database.close()
    }

    // SYS-9: database version 4, from before Opeka 0.1.0
    @Test
    fun `version 4 keeps everything and waits for a whole sync before it settles the FTP`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..3) helper.runMigrationsAndValidate(version).close()
        val sleep = LogRow.of("sleep", SleepScore("2027-01-04", 50), "revision")
        helper.runMigrationsAndValidate(4).use {
            it.execSQL("INSERT INTO log_record VALUES ('sleep', 'sleep_score', '2027-01-04', 0, '${sleep.fieldsJson}', 'revision')")
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, last_sync_at) VALUES (1, 'server-1', 42, '2027-01-05T00:00:00Z')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'sleep', '{}')")
            it.execSQL("INSERT INTO ride_metric (ride_id, formula, stress) VALUES ('done', 1, 42.5)")
        }
        helper.runMigrationsAndValidate(5).close()
        for (version in 6..7) helper.runMigrationsAndValidate(version).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(sleep, dao.logRecord("sleep"))
        assertEquals(listOf(OutboxRow(7, "sleep", "{}")), dao.outbox(0, 10))
        assertEquals(42.5, dao.metrics().first().single().stress!!, 0.0)
        assertEquals(SyncStateRow(serverId = "server-1"), dao.syncState())
        database.close()
    }

    // SYS-9: database version 5, from before Opeka 0.1.0
    @Test
    fun `version 5 keeps everything and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..4) helper.runMigrationsAndValidate(version).close()
        val ftp = LogRow.of("ftp", UserStat("ftp", "2027-01-04", 100.0), "revision")
        helper.runMigrationsAndValidate(5).use {
            it.execSQL("INSERT INTO log_record VALUES ('ftp', 'user_stat', '2027-01-04', 0, '${ftp.fieldsJson}', 'revision')")
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, last_sync_at) VALUES (1, 'server-1', 42, '2027-01-05T00:00:00Z')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'ftp', '{}')")
        }
        for (version in 6..7) helper.runMigrationsAndValidate(version).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(ftp, dao.logRecord("ftp"))
        assertEquals(listOf(OutboxRow(7, "ftp", "{}")), dao.outbox(0, 10))
        // The FTP is already settled, so the last sync stays.
        assertEquals(SyncStateRow(serverId = "server-1", lastSyncAt = "2027-01-05T00:00:00Z"), dao.syncState())
        database.close()
    }

    // SYS-9: database version 6, from before Opeka 0.1.0
    @Test
    fun `version 6 keeps everything and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..5) helper.runMigrationsAndValidate(version).close()
        val ftp = LogRow.of("ftp", UserStat("ftp", "2027-01-04", 100.0), "revision")
        helper.runMigrationsAndValidate(6).use {
            it.execSQL("INSERT INTO log_record VALUES ('ftp', 'user_stat', '2027-01-04', 0, '${ftp.fieldsJson}', 'revision')")
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, last_sync_at) VALUES (1, 'server-1', 42, '2027-01-05T00:00:00Z')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'ftp', '{}')")
        }
        helper.runMigrationsAndValidate(7).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(ftp, dao.logRecord("ftp"))
        assertEquals(listOf(OutboxRow(7, "ftp", "{}")), dao.outbox(0, 10))
        // The FTP is already settled, so the last sync stays.
        assertEquals(SyncStateRow(serverId = "server-1", lastSyncAt = "2027-01-05T00:00:00Z"), dao.syncState())
        database.close()
    }

    // SYS-9: version 8 is app versions 0.7.0 and 0.7.1
    @Test
    fun `version 8 keeps everything and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..7) helper.runMigrationsAndValidate(version).close()
        val ftp = LogRow.of("ftp", UserStat("ftp", "2027-01-04", 100.0), "revision")
        helper.runMigrationsAndValidate(8).use {
            it.execSQL("INSERT INTO log_record VALUES ('ftp', 'user_stat', '2027-01-04', 0, '${ftp.fieldsJson}', 'revision')")
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, last_sync_at) VALUES (1, 'server-1', 42, '2027-01-05T00:00:00Z')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'ftp', '{}')")
        }
        helper.runMigrationsAndValidate(9).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(ftp, dao.logRecord("ftp"))
        assertEquals(listOf(OutboxRow(7, "ftp", "{}")), dao.outbox(0, 10))
        assertEquals(SyncStateRow(serverId = "server-1", lastSyncAt = "2027-01-05T00:00:00Z"), dao.syncState())
        database.close()
    }

    // SYS-9: database version 9, from before Opeka 0.1.0
    @Test
    fun `version 9 keeps everything and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..8) helper.runMigrationsAndValidate(version).close()
        val ftp = LogRow.of("ftp", UserStat("ftp", "2027-01-04", 100.0), "revision")
        helper.runMigrationsAndValidate(9).use {
            it.execSQL("INSERT INTO log_record VALUES ('ftp', 'user_stat', '2027-01-04', 0, '${ftp.fieldsJson}', 'revision')")
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, last_sync_at) VALUES (1, 'server-1', 42, '2027-01-05T00:00:00Z')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'ftp', '{}')")
        }
        helper.runMigrationsAndValidate(10).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(ftp, dao.logRecord("ftp"))
        assertEquals(listOf(OutboxRow(7, "ftp", "{}")), dao.outbox(0, 10))
        assertEquals(SyncStateRow(serverId = "server-1", lastSyncAt = "2027-01-05T00:00:00Z"), dao.syncState())
        assertNull(dao.plan())
        database.close()
    }

    // SYS-9: database version 10, from before Opeka 0.1.0
    @Test
    fun `version 10 keeps everything and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..9) helper.runMigrationsAndValidate(version).close()
        val ftp = LogRow.of("ftp", UserStat("ftp", "2027-01-04", 100.0), "revision")
        helper.runMigrationsAndValidate(10).use {
            it.execSQL("INSERT INTO log_record VALUES ('ftp', 'user_stat', '2027-01-04', 0, '${ftp.fieldsJson}', 'revision')")
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, last_sync_at) VALUES (1, 'server-1', 42, '2027-01-05T00:00:00Z')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'ftp', '{}')")
        }
        helper.runMigrationsAndValidate(11).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(ftp, dao.logRecord("ftp"))
        assertEquals(listOf(OutboxRow(7, "ftp", "{}")), dao.outbox(0, 10))
        assertEquals(SyncStateRow(serverId = "server-1", lastSyncAt = "2027-01-05T00:00:00Z"), dao.syncState())
        assertNull(dao.plan())
        database.close()
    }

    // SYS-9: database version 11, from before Opeka 0.1.0
    @Test
    fun `version 11 keeps everything and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..10) helper.runMigrationsAndValidate(version).close()
        val ftp = LogRow.of("ftp", UserStat("ftp", "2027-01-04", 100.0), "revision")
        helper.runMigrationsAndValidate(11).use {
            it.execSQL("INSERT INTO log_record VALUES ('ftp', 'user_stat', '2027-01-04', 0, '${ftp.fieldsJson}', 'revision')")
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, last_sync_at) VALUES (1, 'server-1', 42, '2027-01-05T00:00:00Z')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'ftp', '{}')")
        }
        helper.runMigrationsAndValidate(12).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(ftp, dao.logRecord("ftp"))
        assertEquals(listOf(OutboxRow(7, "ftp", "{}")), dao.outbox(0, 10))
        assertEquals(SyncStateRow(serverId = "server-1", lastSyncAt = "2027-01-05T00:00:00Z"), dao.syncState())
        assertNull(dao.ride("done")!!.maxHr)
        assertNull(dao.plan())
        database.close()
    }

    // SYS-9: version 12 is app versions 0.13.0 and 0.14.0
    @Test
    fun `version 12 keeps everything and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..11) helper.runMigrationsAndValidate(version).close()
        helper.runMigrationsAndValidate(12).use {
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, last_sync_at) VALUES (1, 'server-1', 42, '2027-01-05T00:00:00Z')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'done', '{}')")
        }
        helper.runMigrationsAndValidate(13).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertNull(dao.ride("done")!!.reasonNeeded)
        assertEquals(listOf(OutboxRow(7, "done", "{}")), dao.outbox(0, 10))
        assertEquals(SyncStateRow(serverId = "server-1", lastSyncAt = "2027-01-05T00:00:00Z"), dao.syncState())
        database.close()
    }

    // SYS-9: version 13 is app versions 0.15.0 and 0.16.0
    @Test
    fun `version 13 keeps everything and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..12) helper.runMigrationsAndValidate(version).close()
        helper.runMigrationsAndValidate(13).use {
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, estimate_json) VALUES (1, 'server-1', 42, '{}')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'done', '{}')")
        }
        helper.runMigrationsAndValidate(14).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(listOf(OutboxRow(7, "done", "{}")), dao.outbox(0, 10))
        assertEquals(SyncStateRow(serverId = "server-1", cursor = 0, estimateJson = "{}"), dao.syncState())
        database.close()
    }

    // SYS-9: version 14 is app versions 0.17.0 to 0.19.0
    @Test
    fun `version 14 keeps everything and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..13) helper.runMigrationsAndValidate(version).close()
        helper.runMigrationsAndValidate(14).use {
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, estimate_json) VALUES (1, 'server-1', 42, '{}')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'done', '{}')")
        }
        helper.runMigrationsAndValidate(15).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(listOf(OutboxRow(7, "done", "{}")), dao.outbox(0, 10))
        assertEquals(SyncStateRow(serverId = "server-1", cursor = 0, estimateJson = "{}"), dao.syncState())
        database.close()
    }

    // SYS-9, VIEW-13: database version 15, from before Opeka 0.1.0
    @Test
    fun `version 15 keeps everything, pulls it once more and can save a world`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..14) helper.runMigrationsAndValidate(version).close()
        helper.runMigrationsAndValidate(15).use {
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, estimate_json) VALUES (1, 'server-1', 42, '{}')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'done', '{}')")
        }
        helper.runMigrationsAndValidate(16).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(listOf(OutboxRow(7, "done", "{}")), dao.outbox(0, 10))
        assertEquals(SyncStateRow(serverId = "server-1", cursor = 0, estimateJson = "{}"), dao.syncState())
        assertEquals(null, dao.world("open"))
        val world = RideWorldRow("open", "simple", "dawn", "clear", seed = -7, generatorVersion = 1)
        dao.saveWorld(world)
        assertEquals(world, dao.world("open"))
        database.close()
    }

    // SYS-9, GEAR-1: database version 16, from before Opeka 0.1.0, which skipped the equipment
    @Test
    fun `version 16 keeps everything and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..15) helper.runMigrationsAndValidate(version).close()
        helper.runMigrationsAndValidate(16).use {
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, estimate_json) VALUES (1, 'server-1', 42, '{}')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'done', '{}')")
            it.execSQL("INSERT INTO ride_world (ride_id, theme, time, weather, seed, generator_version) VALUES ('open', 'simple', 'dawn', 'clear', -7, 1)")
        }
        helper.runMigrationsAndValidate(17).close()

        val database = RideDatabase.open(context, name)
        val dao = database.sync()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(listOf(OutboxRow(7, "done", "{}")), dao.outbox(0, 10))
        assertEquals(SyncStateRow(serverId = "server-1", cursor = 0, estimateJson = "{}"), dao.syncState())
        assertEquals(RideWorldRow("open", "simple", "dawn", "clear", seed = -7, generatorVersion = 1), dao.world("open"))
        database.close()
    }

    // SYS-9, CAL-4, CAL-31: version 18 is app versions 0.5.0 to 1.0.0, which skipped the changes for every week
    @Test
    fun `version 18 keeps everything and pulls everything once more`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..17) helper.runMigrationsAndValidate(version).close()
        helper.runMigrationsAndValidate(18).use {
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, estimate_json) VALUES (1, 'server-1', 42, '{}')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'done', '{}')")
            it.execSQL("INSERT INTO season_plan (id, tag, json) VALUES (1, 'tag', '{}')")
        }
        helper.runMigrationsAndValidate(19).close()

        val database = RideDatabase.open(context, name)
        val dao = database.own()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(listOf(OutboxRow(7, "done", "{}")), dao.outbox(0, 10))
        assertEquals(SyncStateRow(serverId = "server-1", cursor = 0, estimateJson = "{}"), dao.syncState())
        assertEquals("tag", dao.plan()!!.tag)
        database.close()
    }

    // SYS-9, SYS-24: version 17 is app versions 0.1.0 to 0.4.0
    @Test
    fun `version 17 keeps everything and can save its own plan`() = runBlocking {
        helper.createDatabase(1).use { it.addRides() }
        for (version in 2..16) helper.runMigrationsAndValidate(version).close()
        helper.runMigrationsAndValidate(17).use {
            it.execSQL("INSERT INTO sync_state (id, server_id, cursor, estimate_json) VALUES (1, 'server-1', 42, '{}')")
            it.execSQL("INSERT INTO outbox (seq, ride_id, body_json) VALUES (7, 'done', '{}')")
            it.execSQL("INSERT INTO season_plan (id, tag, json) VALUES (1, 'tag', '{}')")
        }
        helper.runMigrationsAndValidate(18).close()

        val database = RideDatabase.open(context, name)
        val dao = database.own()
        assertEquals(3, dao.samples("done").size)
        assertEquals("active", dao.ride("open")!!.status)
        assertEquals(listOf(OutboxRow(7, "done", "{}")), dao.outbox(0, 10))
        assertEquals("version 19 pulls again", SyncStateRow(serverId = "server-1", cursor = 0, estimateJson = "{}"), dao.syncState())
        assertEquals(PlanRow(tag = "tag", json = "{}"), dao.plan())
        assertEquals("it has a server", null, dao.ownRecords())
        assertEquals(emptyList<OwnPartRow>(), dao.ownParts())
        database.close()
    }
}

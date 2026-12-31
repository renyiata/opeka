package app.opeka.mobile.data

import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import androidx.annotation.VisibleForTesting
import androidx.room3.AutoMigration
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import java.io.File
import java.io.IOException

/**
 * Rides in the app's private storage (SYS-15).
 *
 * Every change to a table needs a new version and a tested migration. Never allow a destructive migration:
 * it would delete rides.
 */
@Database(
    entities = [
        WorkoutRow::class, RideRow::class, SampleRow::class, EventRow::class,
        OutboxRow::class, SyncStateRow::class, ConflictRow::class,
        LogRow::class, EarlierVersionRow::class, RideMetricRow::class, PlanRow::class, RideWorldRow::class,
        OwnPartRow::class, OwnShownRow::class,
    ],
    version = RideDatabase.VERSION,
    // These migrations only add columns and tables.
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3, spec = PullAgain::class),
        AutoMigration(from = 3, to = 4, spec = PullAgain::class),
        AutoMigration(from = 4, to = 5, spec = PullAllFirst::class),
        AutoMigration(from = 5, to = 6, spec = PullAgain::class),
        AutoMigration(from = 6, to = 7, spec = PullAgain::class),
        AutoMigration(from = 7, to = 8, spec = PullAgain::class),
        AutoMigration(from = 8, to = 9, spec = PullAgain::class),
        AutoMigration(from = 9, to = 10, spec = PullAgain::class),
        AutoMigration(from = 10, to = 11, spec = PullAgain::class),
        AutoMigration(from = 11, to = 12, spec = PullAgain::class),
        AutoMigration(from = 12, to = 13, spec = PullAgain::class),
        AutoMigration(from = 13, to = 14),
        AutoMigration(from = 14, to = 15),
        AutoMigration(from = 15, to = 16),
        // Earlier versions skipped the equipment.
        AutoMigration(from = 16, to = 17, spec = PullAgain::class),
        AutoMigration(from = 17, to = 18),
        // Version 18 skipped the changes for every week (CAL-31), and the user's order in a day (CAL-4).
        AutoMigration(from = 18, to = 19, spec = PullAgain::class),
    ],
)
abstract class RideDatabase : RoomDatabase() {
    abstract fun rides(): RideDao

    abstract fun sync(): SyncDao

    /** Used only while there is no server (SYS-24). */
    abstract fun own(): OwnPlanDao

    /** Removes rides that are safe on the server. For a ride-only device (SYS-20). */
    abstract fun rideOnly(): RideOnlyDao

    /** Can remove everything at once, when the user changes to another server (SYS-22). */
    abstract fun serverChange(): ServerChangeDao

    companion object {
        const val VERSION = 19

        const val FILE_NAME = "opeka.db"

        /** A checked backup, used from the next start of the app (SYS-23). */
        private const val RESTORED_NAME = "restored.db"

        /** A ride-only device has this file instead. That it exists is what makes the device ride-only (SYS-18). */
        const val RIDE_ONLY_FILE_NAME = "ride-only.db"

        @Volatile
        private var shared: RideDatabase? = null

        fun get(context: Context): RideDatabase = shared ?: synchronized(this) {
            shared ?: openMine(context.applicationContext).also { shared = it }
        }

        fun isRideOnly(context: Context): Boolean = context.getDatabasePath(RIDE_ONLY_FILE_NAME).exists()

        private fun openMine(context: Context): RideDatabase {
            if (!isRideOnly(context)) {
                takeRestored(context)
                return open(context)
            }
            // Everything in it was compared with the server and backed up, and the user agreed, before the other file
            // was made (SYS-20). See RideOnlySwitch.
            context.deleteDatabase(FILE_NAME)
            return open(context, RIDE_ONLY_FILE_NAME)
        }

        /** [checked] is a whole database of this version. */
        internal fun useAtNextStart(context: Context, checked: File) {
            context.deleteDatabase(RESTORED_NAME)
            if (!checked.renameTo(context.getDatabasePath(RESTORED_NAME))) throw IOException("Can't keep the restored database")
        }

        /**
         * Runs before anything has opened the database. If the app stops halfway, the next start continues from there.
         */
        private fun takeRestored(context: Context) {
            val restored = context.getDatabasePath(RESTORED_NAME)
            if (!restored.exists()) return
            // The user may have logged something in between. The backup file still exists, but that log would be lost.
            if (!isEmpty(context)) {
                context.deleteDatabase(RESTORED_NAME)
                return
            }
            context.deleteDatabase(FILE_NAME)
            restored.renameTo(context.getDatabasePath(FILE_NAME))
        }

        /** True if there is no ride, log or other record. */
        fun isEmpty(context: Context): Boolean {
            val file = context.getDatabasePath(FILE_NAME)
            if (!file.exists()) return true
            return SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { database ->
                database.version == 0 || TABLES_OF_MINE.all { table ->
                    // Tables came later than the first version.
                    val exists = DatabaseUtils.longForQuery(database, "SELECT count(*) FROM sqlite_master WHERE name = ?", arrayOf(table)) > 0
                    !exists || DatabaseUtils.queryNumEntries(database, table) == 0L
                }
            }
        }

        private val TABLES_OF_MINE = listOf("ride", "log_record", "outbox", "season_plan", "conflict")

        /** Makes this device ride-only from the next start of the app. Only [app.opeka.mobile.sync.RideOnlySwitch] may call it. */
        suspend fun becomeRideOnly(context: Context, serverId: String) {
            val database = open(context.applicationContext, RIDE_ONLY_FILE_NAME)
            try {
                database.sync().connect(SyncStateRow(serverId = serverId))
            } finally {
                database.close()
            }
        }

        /** Each test starts with an empty device, so it can't use the previous test's database. */
        @VisibleForTesting
        internal fun closeShared() = synchronized(this) {
            shared?.close()
            shared = null
        }

        fun open(context: Context, name: String = FILE_NAME): RideDatabase =
            Room.databaseBuilder<RideDatabase>(context, name)
                .setDriver(AndroidSQLiteDriver())
                .build()
    }
}

/** Versions 2, 3, 5 and 6 skipped records they couldn't show, so everything has to be pulled once more. */
class PullAgain : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) =
        connection.execSQL("UPDATE sync_state SET cursor = 0")
}

/**
 * Version 4 skipped user stats. Without a last sync, the app knows that the other device's FTP may still be missing:
 * see [FtpStore].
 */
class PullAllFirst : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) =
        connection.execSQL("UPDATE sync_state SET cursor = 0, last_sync_at = NULL")
}

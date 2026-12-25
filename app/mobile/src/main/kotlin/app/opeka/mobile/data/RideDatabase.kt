package app.opeka.mobile.data

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.room3.AutoMigration
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL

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
    ],
    version = 17,
    // They only add columns and tables.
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
    ],
)
abstract class RideDatabase : RoomDatabase() {
    abstract fun rides(): RideDao

    abstract fun sync(): SyncDao

    /** The only one that can remove a ride. For a ride-only device (SYS-20). */
    abstract fun rideOnly(): RideOnlyDao

    companion object {
        const val FILE_NAME = "opeka.db"

        /** A ride-only device has this file instead. That it exists is what makes the device ride-only (SYS-18). */
        const val RIDE_ONLY_FILE_NAME = "ride-only.db"

        @Volatile
        private var shared: RideDatabase? = null

        fun get(context: Context): RideDatabase = shared ?: synchronized(this) {
            shared ?: openMine(context.applicationContext).also { shared = it }
        }

        fun isRideOnly(context: Context): Boolean = context.getDatabasePath(RIDE_ONLY_FILE_NAME).exists()

        private fun openMine(context: Context): RideDatabase {
            if (!isRideOnly(context)) return open(context)
            // SYS-20: everything in it was compared with the server and backed up, and I agreed, before the other
            // file was made. See RideOnlySwitch.
            context.deleteDatabase(FILE_NAME)
            return open(context, RIDE_ONLY_FILE_NAME)
        }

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

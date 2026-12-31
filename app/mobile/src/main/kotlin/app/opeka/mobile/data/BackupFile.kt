package app.opeka.mobile.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.DocumentsContract
import app.opeka.core.backup.BackupCrypt
import app.opeka.core.backup.BackupException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDate
import kotlinx.coroutines.flow.first

/**
 * Everything in the database as one encrypted file, for a device without a server (SYS-23). The temporary copies stay
 * in the app's private storage and are removed as soon as possible.
 */
class BackupFile(private val context: Context, private val settings: Settings = Settings(context)) {
    enum class Problem { HAS_SERVER, NOT_EMPTY, NO_ACCESS, NOT_A_BACKUP, TOO_NEW, WRONG_PASSWORD, DAMAGED }

    class Failed(val problem: Problem) : Exception(problem.name)

    /** Writes the file, then reads it back and compares it, because a backup that can't be opened is useless. */
    suspend fun save(file: Uri, password: CharArray, today: LocalDate = LocalDate.now()) {
        if (settings.server.first() != null) throw Failed(Problem.HAS_SERVER)
        // Opens the database if it isn't yet, so that it exists.
        RideDatabase.get(context).sync().watchState().first()
        val copy = File(context.noBackupFilesDir, "backup.tmp")
        copy.delete()
        var isWritten = false
        try {
            SQLiteDatabase.openDatabase(context.getDatabasePath(RideDatabase.FILE_NAME).path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
                .use { it.execSQL("VACUUM INTO ?", arrayOf(copy.path)) }
            val resolver = context.contentResolver
            access { resolver.openOutputStream(file, "wt") }.use { out -> copy.inputStream().use { BackupCrypt.write(it, out, password) } }
            val same = SameAs(copy)
            access { resolver.openInputStream(file) }.use { BackupCrypt.read(it, same, password) }
            if (!same.isComplete()) throw Failed(Problem.DAMAGED)
            isWritten = true
            settings.setLastBackup(today.toString())
        } catch (_: BackupException) {
            throw Failed(Problem.DAMAGED)
        } catch (_: IOException) {
            throw Failed(Problem.NO_ACCESS)
        } finally {
            copy.delete()
            // Half a file must not look like a backup.
            if (!isWritten) deleteDocument(file)
        }
    }

    private fun deleteDocument(file: Uri) {
        try {
            DocumentsContract.deleteDocument(context.contentResolver, file)
        } catch (_: Exception) {
            // Not every place allows it. The message says that the backup failed.
        }
    }

    /**
     * Restores a backup, only on a device that has nothing yet. The data is used from the next start of the app, see
     * [RideDatabase].
     */
    suspend fun restore(file: Uri, password: CharArray) {
        if (settings.server.first() != null) throw Failed(Problem.HAS_SERVER)
        if (!RideDatabase.isEmpty(context)) throw Failed(Problem.NOT_EMPTY)
        context.deleteDatabase(CHECKED_NAME)
        val target = context.getDatabasePath(CHECKED_NAME)
        try {
            access { context.contentResolver.openInputStream(file) }.use { input ->
                target.outputStream().use { BackupCrypt.read(input, it, password); it.fd.sync() }
            }
            check(target)
            settings.setIntroduced(withTour = false)
            RideDatabase.useAtNextStart(context, target)
        } catch (e: BackupException) {
            throw Failed(Problem.valueOf(e.problem.name))
        } catch (_: IOException) {
            throw Failed(Problem.NO_ACCESS)
        } finally {
            context.deleteDatabase(CHECKED_NAME)
        }
    }

    /** Opens the file as the app will, which also updates an older one. */
    private suspend fun check(target: File) {
        try {
            SQLiteDatabase.openDatabase(target.path, null, SQLiteDatabase.OPEN_READWRITE).use { database ->
                if (database.version > RideDatabase.VERSION) throw Failed(Problem.TOO_NEW)
                val isWhole = database.version > 0 && database.isDatabaseIntegrityOk
                if (!isWhole) throw Failed(Problem.DAMAGED)
            }
            val opened = RideDatabase.open(context, CHECKED_NAME)
            try {
                opened.sync().watchState().first()
            } finally {
                opened.close()
            }
        } catch (_: SQLiteException) {
            throw Failed(Problem.DAMAGED)
        } catch (_: IllegalStateException) {
            // Room throws this when these are not the app's tables.
            throw Failed(Problem.DAMAGED)
        }
    }

    private fun <T : Any> access(open: () -> T?): T = try {
        open() ?: throw Failed(Problem.NO_ACCESS)
    } catch (_: SecurityException) {
        throw Failed(Problem.NO_ACCESS)
    }

    /** Compares what is written to it with a file, without a second copy on the disk. */
    private class SameAs(file: File) : OutputStream() {
        private val expected = file.inputStream().buffered()
        private var isSame = true

        override fun write(b: Int) {
            if (expected.read() != b and 0xFF) isSame = false
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (!expected.readNBytes(len).contentEquals(b.copyOfRange(off, off + len))) isSame = false
        }

        fun isComplete() = expected.use { it.read() < 0 } && isSame
    }

    private companion object {
        const val CHECKED_NAME = "restoring.db"
    }
}

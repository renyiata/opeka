package app.opeka.mobile.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.strength.WeightUnit
import app.opeka.mobile.data.BackupFile.Problem
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

// SYS-23
@RunWith(AndroidJUnit4::class)
class BackupFileTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val settings = Settings(context)
    private val backup = BackupFile(context)
    private val file = File(context.cacheDir, "invented.backup")
    private val password = "invented words here"
    private val weight = BodyWeight("2026-01-05", 150.0, WeightUnit.LB)

    private fun log() = LogStore(RideDatabase.get(context).sync())

    private fun entries() = runBlocking { log().entries.first() }

    private fun save() = runBlocking { backup.save(Uri.fromFile(file), password.toCharArray(), LocalDate.parse("2026-01-05")) }

    private fun restore(with: String = password) = runBlocking { backup.restore(Uri.fromFile(file), with.toCharArray()) }

    private fun problem(action: () -> Unit): Problem {
        try {
            action()
        } catch (e: BackupFile.Failed) {
            return e.problem
        }
        fail("It worked")
        error("")
    }

    /** As after installing the app, or with [keep] as after closing it. */
    private fun startAgain(keep: Boolean = false) {
        RideDatabase.closeShared()
        if (!keep) context.deleteDatabase(RideDatabase.FILE_NAME)
    }

    @After
    fun tearDown() {
        startAgain()
        context.getDatabasePath("x").parentFile?.listFiles()?.forEach { it.delete() }
        file.delete()
        runBlocking { settings.clear() }
    }

    @Test
    fun `everything comes back on an empty device`() {
        runBlocking { log().add(weight); log().add(UserStat("ftp", "2026-01-05", 140.0)) }
        val before = entries()
        save()
        assertEquals("2026-01-05", runBlocking { settings.lastBackup.first() })
        assertFalse("no readable copy stays behind", File(context.noBackupFilesDir, "backup.tmp").exists())

        startAgain()
        assertTrue(entries().isEmpty())
        restore()
        startAgain(keep = true)
        assertEquals(before, entries())
        assertTrue(runBlocking { settings.introduced.first() })
        assertTrue("no tour for someone who knows the app (UI-18)", runBlocking { !settings.wantsTour.first() })
        startAgain(keep = true)
        assertEquals("and again after the next start", before, entries())
    }

    @Test
    fun `nothing is ever overwritten`() {
        runBlocking { log().add(weight) }
        save()
        assertEquals(Problem.NOT_EMPTY, problem(::restore))

        // Logged between the restore and the next start.
        startAgain()
        entries()
        restore()
        val other = weight.copy(weight = 151.0)
        runBlocking { log().add(other) }
        startAgain(keep = true)
        assertEquals(listOf(other), entries().map { it.record })
    }

    @Test
    fun `a wrong password or a damaged file changes nothing`() {
        runBlocking { log().add(weight) }
        save()
        startAgain()
        assertEquals(Problem.WRONG_PASSWORD, problem { restore("other invented words") })
        file.writeText("not a backup, just invented text that is long enough")
        assertEquals(Problem.NOT_A_BACKUP, problem(::restore))
        file.delete()
        assertEquals(Problem.NO_ACCESS, problem(::restore))
        startAgain(keep = true)
        assertTrue(entries().isEmpty())
    }

    @Test
    fun `a backup from a newer version is refused`() {
        runBlocking { log().add(weight) }
        android.database.sqlite.SQLiteDatabase.openDatabase(context.getDatabasePath(RideDatabase.FILE_NAME).path, null, 0).use { it.version = RideDatabase.VERSION + 1 }
        save()
        startAgain()
        assertEquals(Problem.TOO_NEW, problem(::restore))
    }

    @Test
    fun `with a server there is neither a backup file nor a restore`() {
        runBlocking { log().add(weight) }
        save()
        runBlocking { settings.setServer("https://opeka.home.arpa", "invented") }
        assertEquals(Problem.HAS_SERVER, problem(::save))
        assertEquals(Problem.HAS_SERVER, problem(::restore))
        assertTrue("the earlier file is untouched", file.length() > 0)
    }
}

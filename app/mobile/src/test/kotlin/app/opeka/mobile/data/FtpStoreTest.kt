package app.opeka.mobile.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Every value is invented. */
@RunWith(AndroidJUnit4::class)
class FtpStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = RideDatabase.open(context, "ftp.db")
    private val dao = database.sync()
    private val settings = Settings(context)
    private val ftp = FtpStore(settings, dao) { LocalDate.parse("2027-01-05") }
    private val log = LogStore(dao) { LocalDate.parse("2027-01-05") }

    @After
    fun tearDown() = runBlocking {
        database.close()
        settings.clear()
    }

    private suspend fun fromTheOther(watts: Double, day: String = "2027-01-04") = log.add(UserStat("ftp", day, watts))

    // UI-9
    @Test
    fun `the newest day applies, also if an older one is entered later`() = runBlocking {
        assertEquals(FtpState(null), ftp.state.first())
        ftp.save(120)
        fromTheOther(100.0)
        assertEquals(FtpState(120), ftp.state.first())
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ftp.save(0) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { fromTheOther(130.0, "2027-01-06") } }
        Unit
    }

    @Test
    fun `without a server the old FTP moves to User stats at once`() = runBlocking {
        settings.setOldFtp(120)
        val state = ftp.state.first()
        assertEquals(FtpState(120, next = FtpState.Next.ADD), state)
        assertTrue(ftp.settle(state))
        assertEquals(FtpState(120), ftp.state.first())
        assertEquals(UserStat("ftp", "2027-01-05", 120.0), log.entries.first().single().record)
    }

    @Test
    fun `with a server the old FTP stays in use until everything was pulled`() = runBlocking {
        settings.setOldFtp(120)
        dao.connect(SyncStateRow(serverId = "server-1"))
        assertEquals(FtpState(120), ftp.state.first())
        dao.synced("2027-01-05T00:00:00Z", null)
        assertEquals(FtpState.Next.ADD, ftp.state.first().next)
    }

    @Test
    fun `the same FTP on both devices needs no question`() = runBlocking {
        settings.setOldFtp(120)
        fromTheOther(120.0)
        ftp.settle(ftp.state.first())
        assertEquals(FtpState(120), ftp.state.first())
        assertEquals(1, log.entries.first().size)
    }

    @Test
    fun `a different one is asked about, and either can be chosen`() = runBlocking {
        fromTheOther(100.0)
        settings.setOldFtp(120)
        val state = ftp.state.first()
        assertEquals(FtpState(120, other = 100), state)
        ftp.settle(state)
        assertEquals("nothing is decided for me", state, ftp.state.first())
        ftp.useOther()
        assertEquals(FtpState(100), ftp.state.first())
        settings.setOldFtp(120)
        ftp.save(120)
        assertEquals(FtpState(120), ftp.state.first())
    }
}

package app.opeka.mobile.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.mobile.ble.SavedTrainer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsTest {
    @After
    fun clear() = runBlocking { Settings(ApplicationProvider.getApplicationContext()).clear() }

    // SYS-17. One test, because all Settings share one file.
    @Test
    fun `values start empty and are kept`() = runBlocking {
        val settings = Settings(ApplicationProvider.getApplicationContext())
        assertNull(settings.oldFtpWatts.first())
        assertNull(settings.trainer.first())

        val trainer = SavedTrainer("00:00:5E:00:53:01", 1, null)
        settings.setOldFtp(140)
        settings.setTrainer(trainer)
        assertEquals(140, settings.oldFtpWatts.first())
        settings.forgetOldFtp()
        assertNull(settings.oldFtpWatts.first())
        assertEquals(trainer, settings.trainer.first())

        assertEquals(emptySet<String>(), settings.dismissed.first())
        settings.dismiss("one")
        settings.dismiss("two")
        assertEquals(setOf("one", "two"), settings.dismissed.first())
    }
}

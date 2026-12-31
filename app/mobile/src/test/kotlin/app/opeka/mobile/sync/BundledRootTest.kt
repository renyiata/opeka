package app.opeka.mobile.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.mobile.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** SYS-22. Every start of the app opens the settings again. */
@RunWith(AndroidJUnit4::class)
class BundledRootTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val bundled = BundledRoot(context).certificate().encoded

    private suspend fun <T> start(isNewVersion: Boolean = true, action: suspend (DataStore<Preferences>) -> T): T {
        val job = Job()
        val store = PreferenceDataStoreFactory.create(
            migrations = if (isNewVersion) listOf(BundledRoot(context)) else emptyList(),
            scope = CoroutineScope(job),
        ) { folder.root.resolve("settings.preferences_pb") }
        return action(store).also { job.cancelAndJoin() }
    }

    private suspend fun saved(address: String?, certificate: String? = null) = start(isNewVersion = false) { store ->
        store.edit {
            it.clear()
            if (address == null) return@edit
            it[Settings.SERVER_ADDRESS] = address
            it[Settings.SERVER_TOKEN] = "encrypted token"
            if (certificate != null) it[Settings.SERVER_CERTIFICATE] = certificate
        }
    }

    private suspend fun afterStart() = start { it.data.first() }

    @Test
    fun `the first server gets the bundled certificate and keeps its login`() = runBlocking {
        for (address in listOf("https://brickyard.home.arpa", "https://brickyard.home.arpa:8443")) {
            saved(address)
            val after = afterStart()
            assertEquals(bundled, after[Settings.SERVER_CERTIFICATE])
            assertEquals(listOf(address, "encrypted token"), listOf(after[Settings.SERVER_ADDRESS], after[Settings.SERVER_TOKEN]))
            assertEquals("a second start changes nothing", after, afterStart())
        }
    }

    @Test
    fun `all others are left alone`() = runBlocking {
        for ((address, certificate) in listOf(
            null to null,
            "https://opeka.example.com" to null,
            "https://not-brickyard.home.arpa" to null,
            "https://opeka.home.arpa" to "its own",
            "https://brickyard.home.arpa" to "confirmed by the user",
        )) {
            val before = saved(address, certificate)
            assertEquals(before, afterStart())
        }
    }

    // The settings that the app, the ride-only tablet and the background worker all use
    @Test
    fun `the app's own settings run this at the start`() = runBlocking {
        val settings = Settings(context)
        assertNotNull(RootCertificate.of(bundled).fingerprint)
        assertTrue(Settings.migrations(context).single() is BundledRoot)
        settings.setServer("https://brickyard.home.arpa", FakeCipher.encrypt("token-1"), bundled)
        val server = ServerSettings(settings, FakeCipher).current()!!
        assertEquals(listOf("token-1", bundled), listOf(server.token, server.certificate))
        settings.clear()
    }
}

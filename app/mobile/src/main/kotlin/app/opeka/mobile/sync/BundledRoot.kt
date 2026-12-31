package app.opeka.mobile.sync

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import app.opeka.mobile.R
import app.opeka.mobile.data.Settings
import java.net.URI

/**
 * Temporary, to be removed in the release after 1.3.0 together with res/raw/caddy_root.pem. A device that connected to
 * the first server has no saved root certificate, because the app has it built in. This saves it once, so that the next
 * release can leave it out (SYS-22).
 *
 * As a migration it runs before anything can read the settings, in one transaction.
 */
class BundledRoot(private val context: Context) : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[Settings.SERVER_CERTIFICATE] == null && HOST.equals(currentData[Settings.SERVER_ADDRESS]?.let { URI(it).host }, ignoreCase = true)

    override suspend fun migrate(currentData: Preferences): Preferences =
        currentData.toMutablePreferences().apply { this[Settings.SERVER_CERTIFICATE] = certificate().encoded }

    override suspend fun cleanUp() = Unit

    fun certificate(): RootCertificate = context.resources.openRawResource(R.raw.caddy_root).use { RootCertificate.ofFile(it.readBytes()) }

    private companion object {
        const val HOST = "brickyard.home.arpa"
    }
}

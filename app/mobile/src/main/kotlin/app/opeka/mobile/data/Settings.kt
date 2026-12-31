package app.opeka.mobile.data

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.opeka.core.route.ViewPreset
import app.opeka.core.route.ViewToggle
import app.opeka.mobile.ble.SavedTrainer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    // Settings can be entered again, so an unreadable file must not stop the app from opening.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** Settings in the app's private storage (SYS-15). Personal values have no defaults (SYS-17). */
class Settings(context: Context) {
    private val store = context.applicationContext.settingsStore

    /** The FTP from before database version 5, until [FtpStore] has moved it to User stats. */
    val oldFtpWatts: Flow<Int?> = store.data.map { it[FTP] }

    val trainer: Flow<SavedTrainer?> = store.data.map { saved ->
        val address = saved[TRAINER_ADDRESS] ?: return@map null
        val type = saved[TRAINER_ADDRESS_TYPE] ?: return@map null
        SavedTrainer(address, type, saved[TRAINER_NAME])
    }

    class SavedServer(val address: String, val encryptedToken: String, val certificate: String? = null)

    val server: Flow<SavedServer?> = store.data.map { saved ->
        val address = saved[SERVER_ADDRESS] ?: return@map null
        SavedServer(address, saved[SERVER_TOKEN] ?: return@map null, saved[SERVER_CERTIFICATE])
    }

    suspend fun setServer(address: String, encryptedToken: String, certificate: String? = null) {
        store.edit {
            it[SERVER_ADDRESS] = address
            it[SERVER_TOKEN] = encryptedToken
            if (certificate == null) it.remove(SERVER_CERTIFICATE) else it[SERVER_CERTIFICATE] = certificate
        }
    }

    /**
     * The server that this device had before it was disconnected, so that another one is noticed (SYS-22). Null if it
     * never was.
     */
    val lastServerId: Flow<String?> = store.data.map { it[LAST_SERVER_ID] }

    suspend fun setLastServerId(serverId: String) {
        store.edit { it[LAST_SERVER_ID] = serverId }
    }

    suspend fun forgetServer() {
        store.edit {
            it.remove(SERVER_ADDRESS)
            it.remove(SERVER_TOKEN)
            it.remove(SERVER_CERTIFICATE)
        }
    }

    /** Cards on Home that were answered with "Keep the run" or "OK", so they aren't shown again on this device. */
    val dismissed: Flow<Set<String>> = store.data.map { it[DISMISSED].orEmpty() }

    suspend fun dismiss(key: String) {
        store.edit { it[DISMISSED] = it[DISMISSED].orEmpty() + key }
    }

    /** Whether this ride is shown in 3D. Every new ride turns it on (VIEW-1). */
    val wantsWorld: Flow<Boolean> = store.data.map { it[WORLD] == true }

    suspend fun setWantsWorld(wanted: Boolean) {
        store.edit { it[WORLD] = wanted }
    }

    /** Dark until the user chooses otherwise (UI-16). */
    val light: Flow<Boolean> = store.data.map { it[LIGHT] == true }

    suspend fun setLight(light: Boolean) {
        store.edit { it[LIGHT] = light }
    }

    /** Null until the user chooses one. */
    val viewPreset: Flow<ViewPreset?> = store.data.map { ViewPreset.of(it[VIEW_PRESET]) }

    suspend fun setViewPreset(preset: ViewPreset) {
        store.edit { it[VIEW_PRESET] = preset.wire }
    }

    /** Parts of the 3D view that were turned off to compare. */
    val viewOff: Flow<Set<ViewToggle>> = store.data.map { saved -> ViewToggle.entries.filter { it.wire in saved[VIEW_OFF].orEmpty() }.toSet() }

    suspend fun setViewOff(toggle: ViewToggle, off: Boolean) {
        store.edit { it[VIEW_OFF] = if (off) it[VIEW_OFF].orEmpty() + toggle.wire else it[VIEW_OFF].orEmpty() - toggle.wire }
    }

    /** The theme of the last ride, because none comes twice in a row (VIEW-11). */
    val lastTheme: Flow<String?> = store.data.map { it[LAST_THEME] }

    suspend fun setLastTheme(theme: String) {
        store.edit { it[LAST_THEME] = theme }
    }

    /** Set while a ride is shown in 3D. If it is still set when the app starts, the app closed during 3D. */
    suspend fun markWorldShown(shown: Boolean) {
        store.edit { if (shown) it[WORLD_SHOWN] = true else it.remove(WORLD_SHOWN) }
    }

    /**
     * After such an end the standard screen comes first, until the user turns 3D on again (VIEW-4). True if it was
     * needed.
     */
    suspend fun turnWorldOffAfterCrash(): Boolean {
        var crashed = false
        store.edit {
            crashed = it[WORLD_SHOWN] == true
            if (!crashed) return@edit
            it.remove(WORLD_SHOWN)
            it[WORLD] = false
        }
        return crashed
    }

    /** The user finished or left the first start (UI-14). */
    val introduced: Flow<Boolean> = store.data.map { it[INTRODUCED] == true }

    /**
     * [withTour]: the tour of the app comes next (UI-18), and Home asks about the morning. Not after a restored backup,
     * whose owner knows the app. [isNew]: after the first start, so Home asks what to enter in the morning (WT-1).
     */
    suspend fun setIntroduced(withTour: Boolean, isNew: Boolean = withTour) {
        store.edit {
            it[INTRODUCED] = true
            it[TOUR] = withTour
            if (isNew) it[MORNING_ASK] = true
        }
    }

    /** Whether Home should show the tour. False for users from before there was one. */
    val wantsTour: Flow<Boolean> = store.data.map { it[TOUR] == true }

    suspend fun setWantsTour(wants: Boolean) {
        store.edit { it[TOUR] = wants }
    }

    /** Whether Home asks for the morning values (WT-1). False for users from before it asked. */
    val asksMorning: Flow<Boolean> = store.data.map { it[MORNING_ASK] == true }

    /** The morning values that Home does not ask for. */
    val morningOff: Flow<Set<String>> = store.data.map { it[MORNING_OFF].orEmpty() }

    suspend fun setMorningOff(off: Set<String>) {
        store.edit {
            it[MORNING_OFF] = off
            it.remove(MORNING_ASK)
        }
    }

    /** Whether reminders are on (UI-19). Null until the user chooses. */
    val reminders: Flow<Boolean?> = store.data.map { it[REMINDERS] }

    suspend fun setReminders(on: Boolean) {
        store.edit { it[REMINDERS] = on }
    }

    /** The day of the last backup file (SYS-23). */
    val lastBackup: Flow<String?> = store.data.map { it[LAST_BACKUP] }

    suspend fun setLastBackup(day: String) {
        store.edit { it[LAST_BACKUP] = day }
    }

    suspend fun forgetOldFtp() {
        store.edit { it.remove(FTP) }
    }

    /** Saves the FTP as the app did before database version 5. Only for tests. */
    @VisibleForTesting
    internal suspend fun setOldFtp(watts: Int) {
        store.edit { it[FTP] = watts }
    }

    suspend fun setTrainer(trainer: SavedTrainer) {
        store.edit {
            it[TRAINER_ADDRESS] = trainer.address
            it[TRAINER_ADDRESS_TYPE] = trainer.addressType
            if (trainer.name == null) it.remove(TRAINER_NAME) else it[TRAINER_NAME] = trainer.name
        }
    }

    /** Every test in a process shares one settings file, so a test that writes to it has to empty it again. */
    @VisibleForTesting
    internal suspend fun clear() {
        store.edit { it.clear() }
    }

    private companion object {
        val SERVER_ADDRESS = stringPreferencesKey("server_address")
        val SERVER_CERTIFICATE = stringPreferencesKey("server_certificate")
        val SERVER_TOKEN = stringPreferencesKey("server_token")
        val LAST_SERVER_ID = stringPreferencesKey("last_server_id")
        val FTP = intPreferencesKey("ftp_watts")
        val TRAINER_ADDRESS = stringPreferencesKey("trainer_address")
        val TRAINER_ADDRESS_TYPE = intPreferencesKey("trainer_address_type")
        val TRAINER_NAME = stringPreferencesKey("trainer_name")
        val DISMISSED = stringSetPreferencesKey("dismissed")
        val INTRODUCED = booleanPreferencesKey("introduced")
        val TOUR = booleanPreferencesKey("tour")
        val MORNING_ASK = booleanPreferencesKey("morning_ask")
        val MORNING_OFF = stringSetPreferencesKey("morning_off")
        val REMINDERS = booleanPreferencesKey("reminders")
        val LAST_BACKUP = stringPreferencesKey("last_backup")
        val WORLD = booleanPreferencesKey("world")
        val LIGHT = booleanPreferencesKey("light")
        val VIEW_PRESET = stringPreferencesKey("view_preset")
        val VIEW_OFF = stringSetPreferencesKey("view_off")
        val LAST_THEME = stringPreferencesKey("last_theme")
        val WORLD_SHOWN = booleanPreferencesKey("world_shown")
    }
}

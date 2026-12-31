package app.opeka.mobile

import android.Manifest
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import app.opeka.mobile.ble.TrainerScanner
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.Settings
import app.opeka.mobile.remind.Reminders
import app.opeka.mobile.sync.SyncWorker
import app.opeka.mobile.ui.BackupActions
import app.opeka.mobile.ui.BackupViewModel
import app.opeka.mobile.ui.DeviceActions
import app.opeka.mobile.ui.DeviceViewModel
import app.opeka.mobile.ui.HistoryActions
import app.opeka.mobile.ui.HistoryViewModel
import app.opeka.mobile.ui.LogActions
import app.opeka.mobile.ui.LogViewModel
import app.opeka.mobile.ui.LookChoice
import app.opeka.mobile.ui.OpekaApp
import app.opeka.mobile.ui.OpekaTheme
import app.opeka.mobile.ui.ReminderChoice
import app.opeka.mobile.ui.RideActions
import app.opeka.mobile.ui.RideOnlyApp
import app.opeka.mobile.ui.RideViewModel
import app.opeka.mobile.ui.RideWorld
import app.opeka.mobile.ui.SyncActions
import app.opeka.mobile.ui.SyncViewModel
import app.opeka.mobile.ui.ViewChoice
import app.opeka.mobile.world.WorldView
import app.opeka.mobile.world.WorldViewModel
import kotlin.system.exitProcess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: RideViewModel by viewModels()

    private val history: HistoryViewModel by viewModels()

    private val sync: SyncViewModel by viewModels()

    private val log: LogViewModel by viewModels()

    private val device: DeviceViewModel by viewModels()

    private val world: WorldViewModel by viewModels()

    private val backup: BackupViewModel by viewModels()

    private val networkChanged = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = SyncWorker.soon(applicationContext)
    }

    private var afterPermission: (() -> Unit)? = null
    private val askPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (model.hasPermissions()) afterPermission?.invoke() else model.permissionsRefused()
            afterPermission = null
        }

    /** Whether Android allows the reminders (UI-19). */
    private val mayNotify = MutableStateFlow(true)
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { mayNotify.value = Reminders.isAllowed(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val isRideOnly = RideDatabase.isRideOnly(this)
        if (isRideOnly) {
            shield()
            // Done here, because the app ended right after it became ride-only.
            SyncWorker.regularly(this)
        } else {
            Reminders.arm(this)
        }
        enableEdgeToEdge()
        val actions = RideActions(
            saveFtp = model::saveFtp,
            useOtherFtp = model::useOtherFtp,
            scan = { withPermissions(model::startScan) },
            stopScan = model::stopScan,
            choose = model::choose,
            startWorkout = { id, test -> withPermissions { model.startWorkout(id, test) } },
            resumeUnfinished = { withPermissions(model::resumeUnfinished) },
            finishUnfinished = model::finishUnfinished,
            onRide = model::onRide,
            leaveFinish = model::leaveFinish,
            leaveFirstStart = model::leaveFirstStart,
            wantTour = model::wantTour,
        )
        val historyActions = HistoryActions(
            detail = history::detail,
            answer = history::answer,
            delete = history::delete,
        )
        val logActions = LogActions(log::add, log::correct, log::delete, log::changePlan, log::saveAll, log::replace, log::saveExercises, log::answerReview, log::dismiss, log::explainStall, log::answerCheck, log::useNewRules, log::chooseMorning)
        val syncActions = SyncActions(sync::connect, sync::trust, sync::keepServer, sync::login, sync::syncNow, sync::uploadEarlier, sync::settle, sync::moveTraining, sync::useOther, sync::disconnect)
        val settings = Settings(this)
        val deviceActions = DeviceActions(device::newCode, device::forgetCode, device::check, device::uploadDeclined, device::enroll, device::sendToOther, device::checkErase, device::erase, device::leaveErase)
        val backupActions = BackupActions(backup::save, backup::restore)
        setContent {
            val syncUi by sync.ui.collectAsState()
            val ui by model.ui.collectAsState()
            val logUi by log.ui.collectAsState()
            val saving by log.saving.collectAsState()
            val answering by log.answering.collectAsState()
            val deviceUi by device.ui.collectAsState()
            val worldUi by world.ui.collectAsState()
            val restart by device.restart.collectAsState()
            val backupUi by backup.ui.collectAsState()
            val restored by backup.restart.collectAsState()
            LaunchedEffect(restart, restored) { if (restart || restored) closeForGood() }
            val rideWorld = worldUi.world?.let { row ->
                RideWorld(worldUi.isOn, worldUi.look, world::turn, world::choose, worldUi.notice) { ride, modifier ->
                    WorldView(ride, row.rideId, row.seed, worldUi.look, worldUi.onTarget, world::mark, world::stopped, modifier)
                }
            }
            val viewChoice = worldUi.setup?.let { ViewChoice(it, world::choosePreset, world::turnPart) }
            val light by settings.light.collectAsState(false)
            val look = LookChoice(light) { lifecycleScope.launch { settings.setLight(it) } }
            val remind by settings.reminders.collectAsState(false)
            val isAllowed by mayNotify.collectAsState()
            val reminders = ReminderChoice(remind ?: isAllowed, asks = remind == null && !isAllowed, isBlocked = remind == true && !isAllowed) { wanted ->
                if (wanted && !Reminders.isAllowed(this)) {
                    // Android shows its question only a few times. After that, only its own settings help.
                    if (remind == true) startActivity(Reminders.androidSettings(this)) else askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                lifecycleScope.launch { settings.setReminders(wanted) }
            }
            // No workout is left for the reminder.
            LaunchedEffect(logUi.loaded && logUi.left.isEmpty()) { if (logUi.loaded && logUi.left.isEmpty()) Reminders.clear(this@MainActivity) }
            // A ride is always dark (UI-16).
            val shownLight = light && ui.ride == null
            LaunchedEffect(shownLight) {
                val bars = if (shownLight) SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT) else SystemBarStyle.dark(Color.TRANSPARENT)
                enableEdgeToEdge(bars, bars)
            }
            OpekaTheme(shownLight) {
                Scaffold { padding ->
                    Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                        if (isRideOnly) {
                            RideOnlyApp(ui, actions, logUi, historyActions, syncUi, syncActions, deviceUi, deviceActions, rideWorld, viewChoice, look)
                        } else {
                            OpekaApp(ui, actions, logUi, logActions, historyActions, syncUi, syncActions, saving, answering, deviceUi, deviceActions, rideWorld, backupUi, backupActions, viewChoice, look, reminders)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The user may come back from Android's settings.
        mayNotify.value = Reminders.isAllowed(this)
    }

    override fun onStart() {
        super.onStart()
        // Reports the current network immediately, and again after a change such as coming home (SYS-3).
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networkChanged)
    }

    override fun onStop() {
        super.onStop()
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkChanged)
        // The ride itself continues: the service owns it.
        model.stopScan()
    }

    /**
     * Hides the app's content where Android would show it outside the app (SYS-21). Dialogs and popups take the flag
     * over from this window.
     */
    private fun shield() {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        window.decorView.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
    }

    /**
     * This device just became ride-only (SYS-20), or restored a backup (SYS-23). Nothing may continue with the old
     * database, so the process ends.
     */
    private fun closeForGood() {
        finishAndRemoveTask()
        exitProcess(0)
    }

    private fun withPermissions(action: () -> Unit) {
        if (model.hasPermissions()) {
            action()
        } else {
            afterPermission = action
            // The app also asks for the notification permission, but a ride works without it.
            askPermissions.launch(TrainerScanner.PERMISSIONS + Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

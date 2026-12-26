package app.opeka.mobile.world

import android.os.PowerManager
import android.os.SystemClock
import android.util.AndroidRuntimeException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.opeka.core.ride.RideState
import app.opeka.core.route.FromView
import app.opeka.core.route.OnTarget
import app.opeka.core.route.ViewConfig
import app.opeka.core.route.ViewFeed
import app.opeka.core.route.WorldLook
import kotlinx.coroutines.delay

/**
 * The 3D view of a ride. It only reads [ride]. [onFail] is called at most once, for every way in which it can fail to
 * start or stop working (VIEW-4). [mark] notes on the device that 3D is on, before anything is drawn.
 */
@Composable
fun WorldView(
    ride: RideState,
    rideId: String,
    seed: Int,
    look: WorldLook,
    onTarget: OnTarget,
    mark: suspend () -> Unit,
    onFail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val fail by rememberUpdatedState(onFail)
    val now by rememberUpdatedState(ride)
    val thermalStatus = thermalStatus()
    val warmth = reductionFor(thermalStatus)
    val thermalNow by rememberUpdatedState(thermalStatus)
    val log = remember(rideId) { PerformanceLog.of(context, rideId) }
    val lookNow by rememberUpdatedState(look.copy(leastReduction = warmth))
    var host by remember { mutableStateOf<WorldHost?>(null) }
    var isReady by remember { mutableStateOf(false) }
    var isVisible by remember { mutableStateOf(false) }
    var lastSignMs by remember { mutableLongStateOf(0) }

    LaunchedEffect(Unit) {
        mark()
        host = try {
            WorldHost(
                context,
                onMessage = {
                    lastSignMs = SystemClock.elapsedRealtime()
                    if (it == FromView.Ready) isReady = true
                    if (it is FromView.Performance) log.add(context, it, lookNow, thermalNow)
                },
                onFail = { fail() },
            )
        } catch (_: AndroidRuntimeException) { // Android has no web view, or is updating it.
            fail()
            null
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> { isVisible = true; host?.view?.onResume() }
                Lifecycle.Event.ON_PAUSE -> { isVisible = false; host?.view?.onPause() }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val shown = host ?: return
    AndroidView({ shown.view }, modifier, onRelease = { shown.close() })

    LaunchedEffect(shown, isReady, isVisible) {
        if (!isVisible) return@LaunchedEffect
        val limitMs = ViewConfig.DEFAULT.startLimitSeconds * 1000L
        if (!isReady) {
            delay(limitMs)
            fail()
            return@LaunchedEffect
        }
        // It reports its frame times every few seconds. Silence means that it hangs.
        lastSignMs = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - lastSignMs < 2 * limitMs) delay(1_000)
        fail()
    }
    LaunchedEffect(shown, isReady) {
        if (!isReady) return@LaunchedEffect
        val feed = ViewFeed(seed, lookNow, onTarget)
        snapshotFlow { now to lookNow }.collect { (state, chosen) ->
            feed.change(chosen)
            feed.messages(state, SystemClock.elapsedRealtime()).forEach(shown::send)
        }
    }
}

/** How warm the tablet is (VIEW-14). Frame times alone would show it only once it is too late. */
@Composable
private fun thermalStatus(): Int {
    val context = LocalContext.current
    var status by remember { mutableIntStateOf(PowerManager.THERMAL_STATUS_NONE) }
    DisposableEffect(context) {
        val power = context.getSystemService(PowerManager::class.java)
        val listener = PowerManager.OnThermalStatusChangedListener { status = it }
        power.addThermalStatusListener(context.mainExecutor, listener)
        onDispose { power.removeThermalStatusListener(listener) }
    }
    return status
}

/** How much detail to leave out at least. Android says "light" when it begins to get warm, "moderate" when it starts to slow the tablet down a little, and "severe" when it does so a lot. */
internal fun reductionFor(thermalStatus: Int) = when {
    thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> 4
    thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE -> 2
    thermalStatus >= PowerManager.THERMAL_STATUS_LIGHT -> 1
    else -> 0
}

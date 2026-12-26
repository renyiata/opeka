package app.opeka.mobile.world

import android.app.Instrumentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.opeka.core.ride.ReconnectTiming
import app.opeka.core.ride.RideStatus
import app.opeka.core.workout.SampleWorkouts
import app.opeka.core.workout.WorkoutJson
import app.opeka.mobile.MainActivity
import app.opeka.mobile.ble.FakeGattLink
import app.opeka.mobile.ble.Ftms
import app.opeka.mobile.ble.FtmsTrainer
import app.opeka.mobile.ble.SavedTrainer
import app.opeka.mobile.ble.hex
import app.opeka.mobile.data.FtpStore
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.PlanRow
import app.opeka.mobile.data.PlannedWorkout
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.Settings
import app.opeka.mobile.ride.RideService
import java.time.LocalDate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real 3D view in Android's real web view, with a made-up trainer. For the emulator in GitHub Actions only: never
 * run it on a real device, because it writes an invented ride.
 */
@RunWith(AndroidJUnit4::class)
class WorldOnDeviceTest {
    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val dao get() = RideDatabase.get(context).rides()

    @Volatile
    private var link: FakeGattLink? = null

    @Volatile
    private var isPedaling = true

    @Before
    fun setUp() {
        check("sdk" in android.os.Build.PRODUCT) { "This is not an emulator" }
        for (permission in listOf("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS")) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, "android.permission.$permission")
        }
        val steps = Json.parseToJsonElement(WorkoutJson.write(SampleWorkouts.load().first { it.id == "endurance-45" })).jsonObject
        val plan = SeasonPlan(
            listOf(PlannedWorkout(id = RIDE, day = LocalDate.now().toString(), part = "evening", sport = LoggedSport.INDOOR_BIKE, name = "Invented", minutes = 45, rpe = 3.5, ride = steps)),
        )
        runBlocking {
            val sync = RideDatabase.get(context).sync()
            FtpStore(Settings(context), sync).save(140)
            sync.savePlan(PlanRow(tag = "1", json = plan.toJson()))
            Settings(context).setTrainer(SavedTrainer("00:00:5E:00:53:01", 0, "Test trainer"))
        }
        RideService.newTrainer = { _, _, scope -> FtmsTrainer(scope, SystemClock::elapsedRealtime) { FakeGattLink().also { link = it } } }
        // 25 km/h, 85 rpm, 133 W
        thread(isDaemon = true) {
            while (isPedaling) {
                link?.notify(Ftms.BIKE_DATA, hex("44 00 C4 09 AA 00 85 00"))
                Thread.sleep(1_000)
            }
        }
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { RideService.active.value?.engine?.end() }
        isPedaling = false
    }

    // VIEW-2, VIEW-4, RIDE-7
    @Test
    fun theViewStartsAndItsCrashLosesNothing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // As in real use: the app is open for a moment before I tap Ride.
            waitFor("the web view is loaded", 60_000) { WebViewStart.isOver }
            Thread.sleep(5_000)
            scenario.onActivity { it.startForegroundService(RideService.startIntent(it, RIDE)) }
            waitFor("the ride starts", 30_000) { status() == RideStatus.RIDING }
            // VIEW-1: without a tap
            waitFor("the ride is in 3D") { node("Standard view") != null }
            val turnedOn = samples(RideService.active.value!!.engine.rideId).lastOrNull()?.tMs
            waitFor("the web view is there") { webView(scenario) != null }
            val picture = webView(scenario)!!
            waitFor("the page has a height", detail = { "Page and canvas: ${heights(picture)}, view: ${picture.height}." }) { heights(picture).all { it > 0 } }
            ask(picture, "window.gaps = []; let last = performance.now(); (function next(now) { gaps.push(Math.round(now - last)); last = now; requestAnimationFrame(next) })(last)")
            // Longer than the 10 seconds in which it must say that it is ready.
            val until = SystemClock.elapsedRealtime() + 15_000
            while (SystemClock.elapsedRealtime() < until) {
                assertTrue("the standard screen came back", node("Standard view") != null)
                Thread.sleep(500)
            }
            Log.i(TAG, "ms between pictures: ${ask(picture, "document.visibilityState + ' ' + gaps.join(' ')")}")
            // "Ready" only says that the page runs. On the tablet it once ran without any picture.
            // The emulator sometimes takes too long for a screenshot. Then there is none, and the next try counts.
            waitFor("a landscape is drawn", 60_000, { "Drawn: ${drawnPercent(picture)}%." }) { (drawnPercent(picture) ?: 0) > 50 }
            assertTrue("it was the 3D view that was seen", webView(scenario) === picture && node("Standard view") != null)
            instrumentation.runOnMainSync { checkNotNull(picture.webViewRenderProcess).terminate() }
            waitFor("the standard screen is back") { node("The 3D view stopped", isWhole = false) != null }
            assertTrue(webView(scenario) == null)

            assertEquals(RideStatus.RIDING, status())
            val rideId = RideService.active.value!!.engine.rideId
            val before = samples(rideId).size
            waitFor("samples go on") { samples(rideId).size >= before + 5 }
            val samples = samples(rideId)
            assertEquals(samples.indices.map { it.toLong() }, samples.map { it.seq })
            // The engine shares the main thread with the web view. Opening it must never take so long that the trainer's
            // data would count as lost (docs/trainer.md, section 7). The emulator is too slow to ask for less.
            val late = samples.zipWithNext { a, b -> "${b.tMs - a.tMs} ms before ${b.tMs}".takeIf { b.tMs - a.tMs >= ReconnectTiming.SIGNAL_LOST_MS } }.filterNotNull()
            assertEquals("the ride never stood still. 3D was seen at $turnedOn", emptyList<String>(), late)

            tap("3D view")
            waitFor("3D is back") { node("Standard view") != null }
        }
    }

    private fun status() = RideService.active.value?.engine?.state?.value?.status

    private fun samples(rideId: String) = runBlocking { dao.samples(rideId) }

    /** How much of the middle of the view is not just its empty background. Null without a screenshot. */
    private fun drawnPercent(view: WebView): Int? {
        val at = IntArray(2)
        instrumentation.runOnMainSync { view.getLocationOnScreen(at) }
        val screen = screenshot() ?: return null
        var drawn = 0
        for (x in 0 until 20) for (y in 0 until 20) {
            val color = screen.getPixel(at[0] + view.width * (30 + 2 * x) / 100, at[1] + view.height * (35 + y) / 100)
            val empty = 0xFF14110F.toInt()
            if (listOf(Color.red(color) - Color.red(empty), Color.green(color) - Color.green(empty), Color.blue(color) - Color.blue(empty)).any { abs(it) > 10 }) drawn++
        }
        return drawn * 100 / 400
    }

    /** Also kept as a file, which GitHub Actions saves. */
    private fun screenshot(): Bitmap? {
        shell("screencap -p $PICTURE")
        val png = shell("cat $PICTURE")
        return BitmapFactory.decodeByteArray(png, 0, png.size)
    }

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }

    /** Of the page and its canvas, as the page sees them. The canvas is -1 until the page is loaded. */
    private fun heights(view: WebView): List<Int> =
        Json.decodeFromString<List<Int>>(ask(view, "[innerHeight, document.querySelector('canvas')?.clientHeight ?? -1]")).also { Log.i(TAG, "page and canvas: $it, view: ${view.height}") }

    /** The page's answer, as JSON. */
    private fun ask(view: WebView, script: String): String {
        val answer = CompletableFuture<String>()
        instrumentation.runOnMainSync { view.evaluateJavascript(script, answer::complete) }
        return answer.get(30, TimeUnit.SECONDS)
    }

    private fun waitFor(what: String, limitMs: Long = 20_000, detail: () -> String = { "" }, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + limitMs
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < until) { "Never happened: $what. ${detail()} On the screen: ${nodes().mapNotNull { it.text }}" }
            waitForOtherApp()
            Thread.sleep(250)
        }
    }

    /**
     * On a slow emulator, Android sometimes says that its own launcher isn't responding, on top of the app. That is not
     * about this app, so it is told to wait. The same about Opeka is a real failure, and stays.
     */
    private fun waitForOtherApp() {
        val shown = nodes()
        val title = shown.firstNotNullOfOrNull { it.text?.toString()?.takeIf { text -> "isn't responding" in text } } ?: return
        if ("Opeka" in title) return
        Log.i(TAG, "Told to wait: $title")
        shown.find { it.text?.toString() == "Wait" }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun node(text: String, isWhole: Boolean = true): AccessibilityNodeInfo? =
        nodes().find { it.text?.toString()?.let { shown -> if (isWhole) shown == text else text in shown } == true }

    /** Everything on the screen. Compose doesn't answer Android's own search for a text. */
    private fun nodes(): List<AccessibilityNodeInfo> {
        val found = mutableListOf<AccessibilityNodeInfo>()
        fun add(node: AccessibilityNodeInfo?) {
            if (node == null) return
            found += node
            for (index in 0 until node.childCount) add(node.getChild(index))
        }
        add(instrumentation.uiAutomation.rootInActiveWindow)
        return found
    }

    private fun tap(text: String) {
        var target = checkNotNull(node(text)) { text }
        while (!target.isClickable) target = checkNotNull(target.parent) { "$text can't be tapped" }
        assertTrue(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun webView(scenario: ActivityScenario<MainActivity>): WebView? {
        var found: WebView? = null
        scenario.onActivity { found = it.window.decorView.findWebView() }
        return found
    }

    private fun View.findWebView(): WebView? = when (this) {
        is WebView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findWebView() }
        else -> null
    }

    private companion object {
        const val TAG = "WorldOnDeviceTest"
        const val PICTURE = "/data/local/tmp/3d.png"
        const val RIDE = "0190a1b2-0000-7000-8000-000000000001"
    }
}

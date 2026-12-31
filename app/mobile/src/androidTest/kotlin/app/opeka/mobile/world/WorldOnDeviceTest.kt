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
import app.opeka.core.ride.RideStatus
import app.opeka.core.route.ViewConfig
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
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real 3D view in Android's real web view, with a simulated trainer. For the emulator in GitHub Actions only: never
 * run it on a real device, because it writes a test ride.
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
            listOf(PlannedWorkout(id = RIDE, day = LocalDate.now().toString(), part = "evening", sport = LoggedSport.INDOOR_BIKE, name = "Test ride", minutes = 45, rpe = 3.5, ride = steps)),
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
            // As in real use: the app is open for a moment before the user taps Ride.
            waitFor("the web view is loaded") { WebViewStart.isOver }
            Thread.sleep(5_000)
            scenario.onActivity { it.startForegroundService(RideService.startIntent(it, RIDE)) }
            waitFor("the ride starts") { status() == RideStatus.RIDING }
            // VIEW-1: without a tap
            waitFor("the ride is in 3D") { node("Standard view") != null }
            val turnedOn = samples(RideService.active.value!!.engine.rideId).lastOrNull()?.tMs
            waitFor("the web view is there") { webView(scenario) != null }
            val picture = webView(scenario)!!
            waitFor("the page has a height", detail = { "Page and canvas: ${heights(picture)}, view: ${picture.height}." }) { heights(picture).all { it > 0 } }
            ask(picture, WATCH)
            // Longer than the 10 seconds in which it must say that it is ready.
            val until = SystemClock.elapsedRealtime() + 15_000
            while (SystemClock.elapsedRealtime() < until) {
                if (node("Standard view") == null) {
                    val notice = node("The 3D view stopped", isWhole = false)
                    logPictures(picture)
                    fail("The standard screen came back. Its notice: ${notice != null}. Ride: ${status()}.")
                }
                Thread.sleep(500)
            }
            logPictures(picture)
            // "Ready" only says that the page runs. On the tablet it once ran without any picture.
            // The emulator sometimes takes too long for a screenshot. Then there is none, and the next try counts.
            waitFor("a landscape is drawn", detail = { "Drawn: ${drawnPercent(picture)}%." }) { (drawnPercent(picture) ?: 0) > 50 }
            assertTrue("it was the 3D view that was seen", webView(scenario) === picture && node("Standard view") != null)
            instrumentation.runOnMainSync { checkNotNull(picture.webViewRenderProcess).terminate() }
            waitFor("the standard screen is back") { node("The 3D view stopped", isWhole = false) != null }
            assertTrue(webView(scenario) == null)

            waitFor("the ride goes on") { status() == RideStatus.RIDING }
            val rideId = RideService.active.value!!.engine.rideId
            val before = samples(rideId).size
            waitFor("samples go on") { samples(rideId).size >= before + 5 }
            val samples = samples(rideId)
            assertEquals(samples.indices.map { it.toLong() }, samples.map { it.seq })
            // The engine shares the main thread with the web view. The emulator draws without a graphics chip, so a slow
            // picture there says nothing about a real device: shorter pauses are only logged, and are measured on the
            // tablet (docs/architecture.md, section 9). A pause as long as the start may take is a hang.
            val longest = samples.zipWithNext { a, b -> b.tMs - a.tMs to b.tMs }.sortedByDescending { it.first }.take(5)
            Log.i(TAG, "longest waits: ${longest.joinToString { (wait, at) -> "$wait ms before $at" }}")
            val late = longest.filter { it.first >= ViewConfig.DEFAULT.startLimitSeconds * 1_000L }.map { (wait, at) -> "$wait ms before $at" }
            assertEquals("the ride never hung. 3D was seen at $turnedOn", emptyList<String>(), late)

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

    /** For whoever reads the log after a failure. A page that no longer answers has nothing to tell. */
    private fun logPictures(view: WebView) {
        val pictures = runCatching { ask(view, "document.visibilityState + ' ' + made.join(' ') + ' | ' + gaps.join(' ')") }.getOrElse { "No answer: $it" }
        pictures.chunked(3_000).forEach { Log.i(TAG, "pictures: $it") }
        val world = RideService.active.value?.engine?.rideId?.let { id -> runBlocking { dao.world(id) } }
        Log.i(TAG, "world: ${world?.theme}, ${world?.time}, ${world?.weather}")
    }

    /** The page's answer, as JSON. */
    private fun ask(view: WebView, script: String): String {
        val answer = CompletableFuture<String>()
        instrumentation.runOnMainSync { view.evaluateJavascript(script, answer::complete) }
        return answer.get(30, TimeUnit.SECONDS)
    }

    /** The limit is long because the emulator is slow. It only ends a test that hangs. */
    private fun waitFor(what: String, limitMs: Long = 60_000, detail: () -> String = { "" }, condition: () -> Boolean) {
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
        /**
         * Notes the pictures: quick ones only as a number, and for each long one when it was, how long it took, and what the page
         * did before it: shapes drawn, shaders made, and how long the graphics chip took by its own account.
         */
        const val WATCH = """
            window.gaps = [];
            window.made = [];
            (() => {
                const gl = document.querySelector('canvas').getContext('webgl2');
                const did = { drawElements: 0, drawElementsInstanced: 0, drawArrays: 0, linkProgram: 0 };
                for (const name in did) { const real = gl[name].bind(gl); gl[name] = (...all) => { did[name]++; return real(...all); }; }
                const start = performance.now();
                // Which shaders, by when, kind and length.
                const source = gl.shaderSource.bind(gl);
                gl.shaderSource = (shader, text) => {
                    const kind = (/SHADER_TYPE (\w+)/.exec(text) ?? [])[1];
                    if (gl.getShaderParameter(shader, gl.SHADER_TYPE) === gl.FRAGMENT_SHADER) made.push(((performance.now() - start) / 1000).toFixed(1) + 's:' + kind + '/' + text.length);
                    source(shader, text);
                };
                let last = start, quick = 0, quickShapes = 0, sign = null, signMs = 0, chipMs = 0;
                const next = (now) => {
                    const ms = Math.round(now - last);
                    const shapes = did.drawElements + did.drawElementsInstanced + did.drawArrays;
                    if (sign && gl.getSyncParameter(sign, gl.SYNC_STATUS) === gl.SIGNALED) { gl.deleteSync(sign); sign = null; chipMs = Math.round(now - signMs); }
                    if (!sign && shapes > 0) { sign = gl.fenceSync(gl.SYNC_GPU_COMMANDS_COMPLETE, 0); signMs = now; }
                    if (ms < 100 && shapes < 60) { quick++; quickShapes += shapes; }
                    else {
                        gaps.push(quick + 'q/' + quickShapes + ' ' + ((now - start) / 1000).toFixed(1) + 's:' + ms + 'ms/' + shapes + 'd/' + did.linkProgram + 'p/' + chipMs + 'c');
                        quick = quickShapes = 0;
                    }
                    for (const name in did) did[name] = 0;
                    last = now;
                    requestAnimationFrame(next);
                };
                next(last);
            })()
        """

        const val TAG = "WorldOnDeviceTest"
        const val PICTURE = "/data/local/tmp/3d.png"
        const val RIDE = "0190a1b2-0000-7000-8000-000000000001"
    }
}

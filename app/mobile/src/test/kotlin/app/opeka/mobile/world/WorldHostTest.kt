package app.opeka.mobile.world

import android.app.Application
import android.net.Uri
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** The real web view runs only on the emulator in GitHub Actions: see WorldOnDeviceTest. */
@RunWith(AndroidJUnit4::class)
class WorldHostTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private var fails = 0
    private val host = WorldHost(app, {}, { fails++ })
    private val client get() = shadowOf(host.view).webViewClient

    private class Request(private val address: String, private val main: Boolean) : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(address)
        override fun isForMainFrame() = main
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    // VIEW-3
    @Test
    fun `it has no access to files or the network`() {
        val settings = host.view.settings
        assertFalse(settings.allowFileAccess)
        assertFalse(settings.allowContentAccess)
        assertTrue(settings.blockNetworkLoads)
        assertFalse(settings.domStorageEnabled)
        assertFalse(settings.safeBrowsingEnabled)
    }

    // VIEW-3
    @Test
    fun `every address but its own files gets an empty answer`() {
        for (address in listOf(
            "https://example.com/", "http://appassets.androidplatform.net/world/app.html", "https://brickyard.home.arpa/api",
            "https://appassets.androidplatform.net/", "https://appassets.androidplatform.net/other.txt",
            "https://appassets.androidplatform.net/world/../app.opeka.mobile.data.RideDatabase/16.json",
            "https://appassets.androidplatform.net/world/missing.js", "file:///etc/hosts", "content://contacts",
        )) {
            val answer = checkNotNull(client.shouldInterceptRequest(host.view, Request(address, false))) { address }
            assertEquals(address, 404, answer.statusCode)
            assertEquals(address, 0, answer.data.readBytes().size)
            assertTrue(address, client.shouldOverrideUrlLoading(host.view, Request(address, true)))
        }
    }

    // VIEW-4
    @Test
    fun `a lost renderer keeps the app open and is reported once`() {
        shadowOf(Looper.getMainLooper()).idle()
        fails = 0
        val other = WorldHost(app, {}, { fails++ })
        @Suppress("DEPRECATION") // Android offers no other way to make one.
        val gone = object : RenderProcessGoneDetail() {
            override fun didCrash() = true
            override fun rendererPriorityAtExit() = 0
        }
        val otherClient = shadowOf(other.view).webViewClient
        assertTrue(otherClient.onRenderProcessGone(other.view, gone))
        assertTrue(otherClient.onRenderProcessGone(other.view, gone))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, fails)
        other.close()
    }

    // VIEW-4
    @Test
    fun `only a page that can't be loaded is a failure`() {
        shadowOf(Looper.getMainLooper()).idle()
        fails = 0
        val other = WorldHost(app, {}, { fails++ })
        val otherClient = shadowOf(other.view).webViewClient
        val error = WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "".byteInputStream())
        otherClient.onReceivedHttpError(other.view, Request("https://example.com/icon", false), error)
        assertEquals(0, fails)
        otherClient.onReceivedHttpError(other.view, Request(WorldFiles.PAGE, true), error)
        assertEquals(1, fails)
        other.close()
    }
}

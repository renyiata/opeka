package app.opeka.mobile.world

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.opeka.core.route.FromView

/** The files of the 3D view in the app. Every other address gets an empty answer, so nothing reaches the network (VIEW-3). */
internal class WorldFiles(context: Context) {
    private val assets = WebViewAssetLoader.AssetsPathHandler(context)
    private val loader = WebViewAssetLoader.Builder()
        .setDomain(DOMAIN)
        .addPathHandler("/world/") { path -> assets.handle("world/$path") }
        .build()

    fun answer(url: Uri): WebResourceResponse =
        loader.shouldInterceptRequest(url)?.takeIf { it.data != null } ?: WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "".byteInputStream())

    companion object {
        /** Reserved by Google for this, so it is never a real website. */
        const val DOMAIN = WebViewAssetLoader.DEFAULT_DOMAIN
        const val ORIGIN = "https://$DOMAIN"
        const val PAGE = "$ORIGIN/world/app.html"
    }
}

/**
 * Holds the web view with the 3D world. It knows nothing about the ride or the trainer: messages go in, and only those
 * of [FromView] come out (VIEW-2). After [onFail] it must be closed.
 */
@SuppressLint("ViewConstructor")
internal class WorldHost(context: Context, private val onMessage: (FromView) -> Unit, private val onFail: () -> Unit) {
    val view = WebView(context)
    private val files = WorldFiles(context)
    private var reply: JavaScriptReplyProxy? = null
    private var isOver = false

    init {
        lockDown()
        view.webViewClient = Client()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(view, "opeka", setOf(WorldFiles.ORIGIN)) { _, message, _, isMainFrame, proxy ->
                val read = FromView.read(message.data).takeIf { isMainFrame } ?: return@addWebMessageListener
                reply = proxy
                if (read == FromView.Failed) fail() else if (!isOver) onMessage(read)
            }
            view.loadUrl(WorldFiles.PAGE)
        } else {
            // This web view is too old. The call comes later, so that nobody is called back before the constructor is
            // done.
            view.post(::fail)
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun lockDown() {
        // Without this, Android assumes that the page is as high as its content and gives it no height: the page then
        // runs without a picture.
        view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        view.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            safeBrowsingEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            domStorageEnabled = false
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        // Only a picture. All controls are above it.
        view.setOnTouchListener { _, _ -> true }
        view.isFocusable = false
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        view.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        view.setBackgroundColor(BACKGROUND)
    }

    @SuppressLint("RequiresFeature") // There is a proxy only if the feature exists.
    fun send(message: String) {
        if (!isOver) reply?.postMessage(message)
    }

    fun close() {
        isOver = true
        view.destroy()
    }

    private fun fail() {
        if (isOver) return
        isOver = true
        onFail()
    }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = files.answer(request.url)

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) fail()
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) fail()
        }

        /** Without this, Android closes the whole app (VIEW-4). */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            fail()
            return true
        }
    }

    private companion object {
        const val BACKGROUND = 0xFF14110F.toInt()
    }
}

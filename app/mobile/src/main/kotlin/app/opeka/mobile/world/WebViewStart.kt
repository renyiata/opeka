package app.opeka.mobile.world

import android.content.Context
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

/**
 * Loads Android's web view before a ride. The first one in an app takes long, and part of that blocks the main thread,
 * on which the ride engine runs. So it must not happen when I turn on the 3D view during a ride (VIEW-4).
 */
internal object WebViewStart {
    /** Also after a failure: then the 3D view fails by itself later, and the standard screen stays. */
    @Volatile
    var isOver = false
        private set
    private var hasBegun = false

    /** Only on the main thread. Again does nothing. */
    fun begin(context: Context) {
        if (hasBegun) return
        hasBegun = true
        val config = WebViewStartUpConfig.Builder(Dispatchers.IO.asExecutor()).build()
        WebViewCompat.startUpWebView(
            context.applicationContext,
            config,
            object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                override fun onResult(result: WebViewStartUpResult) {
                    isOver = true
                }

                override fun onError(error: WebViewStartupException) {
                    isOver = true
                }
            },
        )
    }
}

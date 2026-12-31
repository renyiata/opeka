package app.opeka.mobile.sync

import java.net.URI
import java.net.URISyntaxException

/**
 * Where to log in (SYS-22). [certificate] is the root certificate the user confirmed, or null if Android already trusts
 * it.
 */
data class ChosenServer(val address: String, val certificate: String? = null)

/**
 * Turns the typed text into an address the app can use, or null. Always HTTPS, and only a name or number with an
 * optional port.
 */
fun serverAddress(typed: String): String? {
    val text = typed.trim()
    val uri = try {
        URI(if ("://" in text) text else "https://$text")
    } catch (_: URISyntaxException) {
        return null
    }
    val host = uri.host ?: return null
    val isPlain = uri.userInfo == null && uri.query == null && uri.fragment == null && uri.path in setOf("", "/")
    if (!uri.scheme.equals("https", ignoreCase = true) || !isPlain || uri.port !in -1..65_535 || uri.port == 0) return null
    return "https://${host.lowercase()}" + if (uri.port in setOf(-1, 443)) "" else ":${uri.port}"
}

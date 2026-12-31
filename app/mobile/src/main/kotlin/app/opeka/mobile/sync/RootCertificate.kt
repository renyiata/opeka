package app.opeka.mobile.sync

import android.annotation.SuppressLint
import java.io.ByteArrayInputStream
import java.net.URL
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** A server's own root certificate, which the user confirms once by its fingerprint (SYS-22). */
class RootCertificate private constructor(private val certificate: X509Certificate) {
    /** The text form, to save it or to pass it to [ServerApi]. */
    val encoded: String = Base64.getEncoder().encodeToString(certificate.encoded)

    /** SHA-256, as certificate tools show it. */
    val fingerprint: String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString(":") { "%02X".format(it) }

    /** Connections that trust this certificate and nothing else. Android still checks the server's name. */
    fun socketFactory(): SSLSocketFactory = SSLContext.getInstance("TLS").apply { init(null, trust().trustManagers, null) }.socketFactory

    private fun trust(): TrustManagerFactory {
        val only = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("root", certificate)
        }
        return TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(only) }
    }

    private fun covers(chain: List<X509Certificate>): Boolean = try {
        trust().trustManagers.filterIsInstance<X509TrustManager>().first().checkServerTrusted(chain.toTypedArray(), "UNKNOWN")
        true
    } catch (_: CertificateException) {
        false
    }

    /**
     * Remembers the certificates a server shows, and accepts them. Only for [offeredBy], which sends nothing private
     * and trusts no answer.
     */
    @SuppressLint("CustomX509TrustManager")
    private class Witness : X509TrustManager {
        var chain = emptyList<X509Certificate>()

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()

        @SuppressLint("TrustAllX509TrustManager")
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            this.chain = chain.toList()
        }

        override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    }

    companion object {
        private const val MOST_BYTES = 64 * 1024
        private const val TIMEOUT_MS = 10_000

        fun of(encoded: String) = RootCertificate(parse(Base64.getDecoder().decode(encoded)))

        /** From the content of a certificate file. */
        fun ofFile(content: ByteArray) = RootCertificate(parse(content))

        private fun parse(bytes: ByteArray) =
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate

        /**
         * Asks a server that Android doesn't trust for its root certificate: the last one it shows, or the one the
         * Opeka server hands out. Null if there is none, or if the server's own certificate doesn't come from it.
         *
         * This one connection is not protected, so it carries nothing private, and nothing is trusted before the user
         * compared the fingerprint. The login then uses a new connection that trusts only this certificate.
         */
        fun offeredBy(address: String): RootCertificate? {
            val witness = Witness()
            val connection = URL("$address/api/v1/certificate").openConnection() as HttpsURLConnection
            connection.sslSocketFactory = SSLContext.getInstance("TLS").apply { init(null, arrayOf(witness), null) }.socketFactory
            connection.instanceFollowRedirects = false
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            try {
                val status = connection.responseCode
                val shown = witness.chain.lastOrNull()?.takeIf(::isRoot)
                val root = shown ?: if (status == 200) parse(connection.inputStream.use { it.readNBytes(MOST_BYTES) }) else null
                return root?.takeIf(::isRoot)?.let(::RootCertificate)?.takeIf { it.covers(witness.chain) }
            } catch (_: CertificateException) {
                return null
            } finally {
                connection.disconnect()
            }
        }

        private fun isRoot(certificate: X509Certificate): Boolean = try {
            certificate.verify(certificate.publicKey)
            true
        } catch (_: GeneralSecurityException) {
            false
        }
    }
}

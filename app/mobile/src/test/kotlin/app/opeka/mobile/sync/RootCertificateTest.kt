package app.opeka.mobile.sync

import java.io.File
import java.net.InetAddress
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.ClassRule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** SYS-22 against real TLS servers with test certificates, made in the same way as Caddy's. */
class RootCertificateTest {
    // Caddy shows its own and the intermediate certificate, but not the root.
    @Test
    fun `the root the server hands out is offered with its fingerprint, and is then the only one trusted`() = runBlocking {
        val server = TlsServer("mine", withRoot = false, handsOut = "mine")
        val root = api.unknownRoot(server.address)!!
        assertEquals(certificate("mine-root").sha256(), root.fingerprint)
        assertTrue("nothing of mine is sent before I confirm", server.requests.all { it.startsWith("GET ") })
        assertEquals("token-1", api.login(server.address, "test", "Test phone", root.encoded).token)

        val other = TlsServer("other", withRoot = false, handsOut = "other")
        val sent = other.requests.size
        assertEquals(SyncProblem.CERTIFICATE, problem { api.login(other.address, "test", "Test phone", root.encoded) })
        assertEquals("the password never left", sent, other.requests.size)
        assertEquals(SyncProblem.CERTIFICATE, problem { api.login(server.address, "test", "Test phone") })
    }

    // A sync with a saved certificate trusts nothing else.
    @Test
    fun `later requests use only the saved root`() = runBlocking {
        val server = TlsServer("mine", withRoot = false, handsOut = null)
        val (mine, other) = listOf("mine-root", "other-root").map { Base64.getEncoder().encodeToString(certificate(it).encoded) }
        assertEquals("0", api.health(Server(server.address, "token-1", mine)).version)
        val sent = server.requests.size
        assertEquals(SyncProblem.CERTIFICATE, problem { api.health(Server(server.address, "token-1", other)) })
        assertEquals(sent, server.requests.size)
    }

    @Test
    fun `a root that the server shows itself is found without asking for it`() = runBlocking {
        val server = TlsServer("mine", withRoot = true, handsOut = null)
        assertEquals(certificate("mine-root").sha256(), api.unknownRoot(server.address)!!.fingerprint)
    }

    @Test
    fun `without a root, or with one of another server, there is nothing to confirm`() = runBlocking {
        assertEquals(SyncProblem.NO_ROOT, problem { api.unknownRoot(TlsServer("mine", withRoot = false, handsOut = null).address) })
        assertEquals(SyncProblem.NO_ROOT, problem { api.unknownRoot(TlsServer("mine", withRoot = false, handsOut = "other").address) })
    }

    @Test
    fun `a certificate for another name is refused even with the right root`() = runBlocking {
        val server = TlsServer("mine", withRoot = false, handsOut = "mine")
        val root = RootCertificate.of(Base64.getEncoder().encodeToString(certificate("mine-root").encoded))
        val byNumber = server.address.replace("localhost", "127.0.0.1")
        // Java on a computer and Android report this with different errors. Both stop before anything is sent.
        assertTrue(problem { api.login(byNumber, "test", "Test phone", root.encoded) } in setOf(SyncProblem.CERTIFICATE, SyncProblem.OFFLINE))
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `enrolling at another server doesn't give it the old token`() = runBlocking {
        val server = TlsServer("mine", withRoot = false, handsOut = "mine")
        val chosen = ChosenServer(server.address, api.unknownRoot(server.address)!!.encoded)
        api.enroll(chosen, "12345678", "Test tablet", Server("https://old.test", "old"))
        assertTrue(server.tokens.isEmpty())
        api.enroll(chosen, "12345678", "Test tablet", Server(server.address, "mine"))
        assertEquals(listOf("Bearer mine"), server.tokens)
    }

    // SYS-14
    @Test
    fun `an address is only a name with HTTPS`() {
        assertEquals("https://opeka.example.com", serverAddress(" Opeka.Example.com/ "))
        assertEquals("https://opeka.example.com:8443", serverAddress("https://opeka.example.com:8443"))
        assertEquals("https://192.0.2.10", serverAddress("192.0.2.10:443"))
        for (wrong in listOf("", "http://opeka.example.com", "ftp://a.example", "a b", "https://", "https://me:secret@a.example", "a.example/api", "a.example?x", "a.example#x", "a.example:0", "a.example:70000")) {
            assertNull(wrong, serverAddress(wrong))
        }
    }

    private suspend fun problem(action: suspend () -> Unit) = try {
        action()
        null
    } catch (e: SyncException) {
        e.problem
    }

    /** Answers like the Opeka server, one request for each connection. */
    private class TlsServer(name: String, withRoot: Boolean, handsOut: String?) {
        val requests = CopyOnWriteArrayList<String>()
        val tokens = CopyOnWriteArrayList<String>()
        private val socket: SSLServerSocket
        val address get() = "https://localhost:${socket.localPort}"

        init {
            val keys = store("$name-leaf")
            val chain = listOf("leaf", "between", "root").take(if (withRoot) 3 else 2).map { certificate("$name-$it") }
            val shown = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry("server", keys.getKey("$name-leaf", PASSWORD), PASSWORD, chain.toTypedArray())
            }
            val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(shown, PASSWORD) }
            val context = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
            socket = context.serverSocketFactory.createServerSocket(0, 10, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
            open += socket
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    try {
                        socket.accept().use { client ->
                            val input = client.getInputStream().bufferedReader()
                            val first = input.readLine() ?: return@use
                            var length = 0
                            while (true) {
                                val line = input.readLine().orEmpty()
                                if (line.isEmpty()) break
                                if (line.startsWith("Authorization:", ignoreCase = true)) tokens += line.substringAfter(":").trim()
                                if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(":").trim().toInt()
                            }
                            repeat(length) { input.read() }
                            requests += first
                            val root = handsOut?.let { pem(certificate("$it-root")) }
                            val body = when {
                                "/login" in first || "/enroll" in first -> """{"token": "token-1", "server_id": "server-1"}"""
                                "/certificate" in first -> root
                                else -> """{"version": "0", "library": "ok"}"""
                            }
                            val status = if (body == null) "404 Not Found" else "200 OK"
                            val answer = "HTTP/1.1 $status\r\nContent-Length: ${body.orEmpty().length}\r\nConnection: close\r\n\r\n${body.orEmpty()}"
                            client.getOutputStream().write(answer.toByteArray())
                        }
                    } catch (_: SSLException) {
                        // The app did not trust this server.
                    } catch (_: java.io.IOException) {
                        // Closed, by the app or at the end of the tests.
                    }
                }
            }
        }
    }

    companion object {
        @JvmField
        @ClassRule
        val folder = TemporaryFolder()
        private val PASSWORD = "test-password".toCharArray()
        private val api = ServerApi()
        private val open = mutableListOf<SSLServerSocket>()

        private fun X509Certificate.sha256() = RootCertificate.of(Base64.getEncoder().encodeToString(encoded)).fingerprint

        private fun pem(certificate: X509Certificate) = "-----BEGIN CERTIFICATE-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(certificate.encoded) + "\n-----END CERTIFICATE-----\n"

        private fun file(name: String) = File(folder.root, "${name.substringBefore("-")}.p12")

        private fun store(name: String) = KeyStore.getInstance("PKCS12").apply { file(name).inputStream().use { load(it, PASSWORD) } }

        private fun certificate(name: String) = store(name).getCertificate(name) as X509Certificate

        private fun keytool(name: String, vararg more: String) {
            val tool = File(System.getProperty("java.home"), "bin/keytool").path
            val command = listOf(tool, "-genkeypair", "-alias", name, "-dname", "CN=Test $name", "-keyalg", "EC", "-groupname", "secp256r1") +
                listOf("-validity", "2", "-storetype", "PKCS12", "-keystore", file(name).path, "-storepass", String(PASSWORD)) + more
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            check(process.waitFor() == 0) { output }
        }

        @BeforeClass
        @JvmStatic
        fun certificates() = listOf("mine", "other").forEach { one ->
            keytool("$one-root", "-ext", "bc:c")
            keytool("$one-between", "-ext", "bc:c", "-signer", "$one-root")
            keytool("$one-leaf", "-ext", "san=dns:localhost", "-signer", "$one-between")
        }

        @AfterClass
        @JvmStatic
        fun close() = open.forEach { it.close() }
    }
}

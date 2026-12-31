package app.opeka.mobile.sync

import app.opeka.mobile.data.PlanRow
import app.opeka.mobile.data.ReviewAnswer
import app.opeka.mobile.data.SamplesCsv
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Why syncing did not work. The names are stored, so don't rename them. */
enum class SyncProblem { OFFLINE, NO_PERMISSION, CERTIFICATE, LOGIN, WRONG_PASSWORD, TOO_MANY_TRIES, REJECTED, SERVER, NOT_ACCEPTED, RIDING, WRONG_CODE, REVIEW_CHANGED, NO_ROOT }

class SyncException(val problem: SyncProblem, cause: Throwable? = null) : Exception(problem.name, cause)

/** Read only to see that this is an Opeka server. */
@Serializable
data class Health(val version: String, val library: String)

@Serializable
data class LoginAnswer(val token: String, @SerialName("server_id") val serverId: String)

@Serializable
private data class DeviceEntry(val id: String, @SerialName("this_device") val isThis: Boolean)

@Serializable
data class PushAnswer(@SerialName("server_id") val serverId: String, val results: List<Result>) {
    @Serializable
    data class Result(@SerialName("mutation_id") val mutationId: String, val status: String, val reason: String? = null)
}

@Serializable
data class PullAnswer(
    @SerialName("server_id") val serverId: String,
    val changes: List<Change>,
    val cursor: Long,
    val more: Boolean,
) {
    @Serializable
    data class Change(val type: String, val id: String, val data: JsonObject)
}

/** A code for a ride-only device (SYS-19). [validS] is how many seconds it works. */
@Serializable
data class EnrollmentCode(val code: String, @SerialName("valid_s") val validS: Int)

/** Everything a ride-only device gets (SYS-18). */
@Serializable
data class Upcoming(val ftp: Int?, val rides: List<Ride>) {
    @Serializable
    data class Ride(
        val id: String,
        @SerialName("local_date") val day: String,
        val part: String?,
        val name: String,
        val minutes: Int,
        val rpe: Double?,
        val test: Boolean,
        @SerialName("test_values") val testValues: Map<String, Double>,
        val ride: JsonObject,
    )
}

/** What the server holds of a ride (SYS-20). */
@Serializable
data class Receipt(
    @SerialName("samples_sha256") val samplesSha256: String?,
    @SerialName("backed_up") val backedUp: Boolean,
    /** The ride was deleted on the phone. A server from before version 0.26 doesn't send this. */
    val deleted: Boolean = false,
)

/** The server's API, docs/architecture.md section 4. Every failure is a [SyncException]. Logs nothing. */
class ServerApi(engine: HttpClientEngine? = null) {
    private val setUp: HttpClientConfig<*>.() -> Unit = {
        // A redirect could carry the token to another server.
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 30_000
            requestTimeoutMillis = 120_000
        }
    }
    private val client = if (engine == null) HttpClient(Android, setUp) else HttpClient(engine, setUp)
    private val isTest = engine != null
    private val withOwnRoot = ConcurrentHashMap<String, HttpClient>()

    /** One client for each certificate, so a connection made for one is never used for another. */
    private fun client(certificate: String?): HttpClient = if (certificate == null || isTest) client else withOwnRoot.getOrPut(certificate) {
        val only = RootCertificate.of(certificate).socketFactory()
        HttpClient(Android) {
            setUp()
            engine { sslManager = { it.sslSocketFactory = only } }
        }
    }

    /**
     * Before the first login at [address]: null if it is an Opeka server that Android or the app already trusts,
     * otherwise the root certificate that the user has to confirm (SYS-22). Sends nothing private.
     */
    suspend fun unknownRoot(address: String): RootCertificate? {
        try {
            send(HttpMethod.Get, address, null, "/health").read<Health>()
            return null
        } catch (e: SyncException) {
            if (e.problem != SyncProblem.CERTIFICATE) throw e
        }
        return guarded { withContext(Dispatchers.IO) { RootCertificate.offeredBy(address) } } ?: throw SyncException(SyncProblem.NO_ROOT)
    }

    suspend fun login(address: String, password: String, deviceName: String, certificate: String? = null): LoginAnswer {
        val body = buildJsonObject {
            put("password", password)
            put("device_name", deviceName)
        }
        val answer = send(HttpMethod.Post, address, certificate, "/login") { json(body) }
        return when (answer.status.value) {
            200 -> answer.read()
            401 -> throw SyncException(SyncProblem.WRONG_PASSWORD)
            429 -> throw SyncException(SyncProblem.TOO_MANY_TRIES)
            else -> throw SyncException(SyncProblem.SERVER)
        }
    }

    suspend fun health(server: Server): Health = send(HttpMethod.Get, server, "/health").ok().read()

    /** A code for the ride-only tablet, requested by a full device. */
    suspend fun newCode(server: Server): EnrollmentCode =
        send(HttpMethod.Post, server, "/devices/code") { json(JsonObject(emptyMap())) }.ok().read()

    /** [before] is the token this device has now. This call ends it, and only its own server ever gets it. */
    suspend fun enroll(chosen: ChosenServer, code: String, deviceName: String, before: Server?): LoginAnswer {
        val body = buildJsonObject {
            put("code", code)
            put("device_name", deviceName)
        }
        val answer = send(HttpMethod.Post, chosen.address, chosen.certificate, "/enroll") {
            before?.takeIf { it.address == chosen.address }?.let { header(HttpHeaders.Authorization, "Bearer ${it.token}") }
            json(body)
        }
        if (answer.status.value == 401 || answer.status.value == 422) throw SyncException(SyncProblem.WRONG_CODE)
        return answer.ok().read()
    }

    /** Every record on the server, by its ID, requested from the start. Sends nothing. */
    suspend fun everything(server: Server): Map<String, JsonObject> {
        val found = mutableMapOf<String, JsonObject>()
        var cursor = 0L
        do {
            val page = pull(server, cursor)
            page.changes.filter { it.type != "conflict" }.forEach { found[it.id] = it.data }
            cursor = page.cursor
        } while (page.more)
        return found
    }

    /**
     * Ends this device's login there. False if the server can't be reached or refused, for example because the login
     * had already ended.
     */
    suspend fun logOut(server: Server): Boolean = try {
        withTimeoutOrNull(LOGOUT_MS) {
            val answer = send(HttpMethod.Post, server, "/logout") { json(JsonObject(emptyMap())) }
            if (answer.status.value == 404) {
                // A server from before version 0.38. A full device can revoke itself there.
                val devices: List<DeviceEntry> = send(HttpMethod.Get, server, "/devices").ok().read()
                devices.filter { it.isThis }.forEach { send(HttpMethod.Delete, server, "/devices/${it.id}").ok() }
            } else {
                answer.ok()
            }
            true
        } ?: false
    } catch (_: SyncException) {
        false
    }

    /** Makes a verified backup now. Throws if that did not work. */
    suspend fun backUp(server: Server) {
        send(HttpMethod.Post, server, "/backup") { json(JsonObject(emptyMap())) }.ok()
    }

    suspend fun upcoming(server: Server): Upcoming = send(HttpMethod.Get, server, "/ride/upcoming").ok().read()

    /** Null if the server refused the ride. */
    suspend fun sendRide(server: Server, rideId: String, ride: JsonObject): Receipt? {
        val answer = send(HttpMethod.Put, server, "/ride/rides/$rideId") { json(ride) }
        return if (answer.status.value in REFUSED) null else answer.ok().read()
    }

    /** This answer doesn't say whether the server has exactly these samples. Only the [Receipt] does. */
    suspend fun sendRideSamples(server: Server, rideId: String, csv: ByteArray) {
        val answer = putSamples(server, "/ride/rides/$rideId/samples", csv)
        if (answer.status.value !in REFUSED) answer.ok()
    }

    suspend fun push(server: Server, mutations: List<JsonElement>): PushAnswer =
        send(HttpMethod.Post, server, "/sync/push") { json(JsonObject(mapOf("mutations" to JsonArray(mutations)))) }.ok().read()

    suspend fun pull(server: Server, cursor: Long): PullAnswer =
        send(HttpMethod.Get, server, "/sync/pull?cursor=$cursor").ok().read()

    /** The race estimate as JSON. Null if the server is too old to have one. */
    suspend fun estimate(server: Server): String? {
        val answer = send(HttpMethod.Get, server, "/estimate")
        return if (answer.status.value == 404) null else guarded { answer.ok().bodyAsText() }
    }

    /** Every weekly review as JSON. Null if the server is too old to have any. */
    suspend fun reviews(server: Server): String? {
        val answer = send(HttpMethod.Get, server, "/reviews")
        return if (answer.status.value == 404) null else guarded { answer.ok().bodyAsText() }
    }

    /** Every monthly review as JSON. Null if the server is too old to have any. */
    suspend fun months(server: Server): String? {
        val answer = send(HttpMethod.Get, server, "/monthly-reviews")
        return if (answer.status.value == 404) null else guarded { answer.ok().bodyAsText() }
    }

    /** The wear of the equipment as JSON (GEAR-3). Null if the server is too old to know. */
    suspend fun wear(server: Server): String? {
        val answer = send(HttpMethod.Get, server, "/equipment")
        return if (answer.status.value == 404) null else guarded { answer.ok().bodyAsText() }
    }

    /** Answers an equipment check (GEAR-6). Returns every review, as [reviews] does. */
    suspend fun answerCheck(server: Server, reviewId: String, equipmentId: String, answer: String): String {
        val body = buildJsonObject {
            put("equipment_id", equipmentId)
            put("answer", answer)
        }
        val result = send(HttpMethod.Post, server, "/reviews/$reviewId/equipment") { json(body) }
        if (result.status.value == 404 || result.status.value == 409) throw SyncException(SyncProblem.REVIEW_CHANGED)
        return guarded { result.ok().bodyAsText() }
    }

    /**
     * Saves what may explain a stall (PROG-6). Null undoes an earlier answer. Returns every review, as [reviews] does.
     */
    suspend fun explainStall(server: Server, reviewId: String, causes: List<String>?): String {
        val body = buildJsonObject { put("causes", causes?.let { all -> JsonArray(all.map(::JsonPrimitive)) } ?: JsonNull) }
        val answer = send(HttpMethod.Post, server, "/reviews/$reviewId/stall") { json(body) }
        if (answer.status.value == 404) throw SyncException(SyncProblem.REVIEW_CHANGED)
        return guarded { answer.ok().bodyAsText() }
    }

    /** Saves all answers or none. Returns every review, as [reviews] does. */
    suspend fun answer(server: Server, reviewId: String, answers: List<ReviewAnswer>): String {
        val body = buildJsonObject {
            putJsonArray("answers") {
                answers.forEach { one ->
                    addJsonObject {
                        put("item_id", one.itemId)
                        put("answer", one.answer)
                        one.value?.let { put("value", it) }
                    }
                }
            }
        }
        val answer = send(HttpMethod.Post, server, "/reviews/$reviewId/answers") { json(body) }
        if (answer.status.value == 404 || answer.status.value == 409) throw SyncException(SyncProblem.REVIEW_CHANGED)
        return guarded { answer.ok().bodyAsText() }
    }

    /** Null if [knownTag] is still the newest, or the server is too old to send plans. */
    suspend fun plan(server: Server, knownTag: String?): PlanRow? {
        val answer = send(HttpMethod.Get, server, "/plan") { knownTag?.let { header(HttpHeaders.IfNoneMatch, it) } }
        if (answer.status.value == 404 || answer.status.value == 304) return null
        val tag = answer.ok().headers[HttpHeaders.ETag] ?: throw SyncException(SyncProblem.SERVER)
        return PlanRow(tag = tag, json = guarded { answer.bodyAsText() })
    }

    /** False if the server refused them. It never replaces samples it already has. */
    suspend fun sendSamples(server: Server, rideId: String, csv: ByteArray): Boolean {
        val answer = putSamples(server, "/rides/$rideId/samples", csv)
        return when (answer.status.value) {
            204, 409 -> true
            404, 413, 422 -> false
            else -> throw SyncException(SyncProblem.SERVER)
        }
    }

    private suspend fun putSamples(server: Server, path: String, csv: ByteArray): HttpResponse {
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(csv) } }.toByteArray()
        return send(HttpMethod.Put, server, path) {
            header(CHECKSUM, SamplesCsv.sha256(csv))
            setBody(ByteArrayContent(zipped, ContentType.Application.GZip))
        }
    }

    /** Null if they are missing or damaged. */
    suspend fun fetchSamples(server: Server, rideId: String, sha256: String): ByteArray? {
        val answer = send(HttpMethod.Get, server, "/rides/$rideId/samples")
        if (answer.status.value == 404) return null
        val zipped = guarded { answer.ok().bodyAsBytes() }
        val csv = try {
            GZIPInputStream(zipped.inputStream()).use { it.readBytes() }
        } catch (_: IOException) {
            return null
        }
        return csv.takeIf { SamplesCsv.sha256(it) == sha256 }
    }

    /** False if the ride changed since, or the conflict is already settled. Then pull again. */
    suspend fun settle(server: Server, conflictId: String, keepOther: Boolean, revisionId: String): Boolean {
        val body = buildJsonObject {
            put("keep", if (keepOther) "other" else "current")
            put("revision_id", revisionId)
        }
        val answer = send(HttpMethod.Post, server, "/conflicts/$conflictId/resolve") { json(body) }
        if (answer.status.value == 409 || answer.status.value == 404) return false
        answer.ok()
        return true
    }

    private suspend fun send(
        method: HttpMethod,
        server: Server,
        path: String,
        prepare: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse {
        val answer = send(method, server.address, server.certificate, path) {
            header(HttpHeaders.Authorization, "Bearer ${server.token}")
            prepare()
        }
        if (answer.status.value == 401) throw SyncException(SyncProblem.LOGIN)
        return answer
    }

    private suspend fun send(
        method: HttpMethod,
        address: String,
        certificate: String?,
        path: String,
        prepare: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse = guarded {
        client(certificate).request("$address/api/v1$path") {
            this.method = method
            prepare()
        }
    }

    private fun HttpRequestBuilder.json(body: JsonObject) =
        setBody(ByteArrayContent(body.toString().encodeToByteArray(), ContentType.Application.Json))

    private fun HttpResponse.ok(): HttpResponse =
        if (status.value in 200..299) this else throw SyncException(SyncProblem.SERVER)

    private suspend inline fun <reified T> HttpResponse.read(): T = guarded { JSON.decodeFromString(bodyAsText()) }

    private suspend inline fun <T> guarded(action: suspend () -> T): T = try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (e: SyncException) {
        throw e
    } catch (e: SSLHandshakeException) {
        throw SyncException(SyncProblem.CERTIFICATE, e)
    } catch (e: SSLPeerUnverifiedException) {
        throw SyncException(SyncProblem.CERTIFICATE, e)
    } catch (e: IOException) {
        throw SyncException(SyncProblem.OFFLINE, e)
    } catch (e: IllegalStateException) {
        // Ktor throws this when an answer is cut short. It must not stop the app.
        throw SyncException(SyncProblem.SERVER, e)
    } catch (e: SerializationException) {
        // Something else answered, for example a login page of a public Wi-Fi.
        throw SyncException(SyncProblem.SERVER, e)
    }

    private companion object {
        /** Nobody has to wait long for a server that is gone. */
        const val LOGOUT_MS = 10_000L

        const val CHECKSUM = "X-Content-SHA256"
        val REFUSED = setOf(404, 409, 413, 422)

        // A newer server may send more than this version knows.
        val JSON = Json { ignoreUnknownKeys = true }
    }
}

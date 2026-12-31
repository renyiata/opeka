package app.opeka.mobile.sync

import app.opeka.mobile.data.SamplesCsv
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.util.zip.GZIPInputStream

/** A simple server that accepts everything. The real rules are tested in server/tests and in RealServerTest. */
class FakeServer {
    var id = "server-1"
    var token = "token-1"
    var offline = false
    var version = "0.28.0"
    var loseAnswers = false
    var rejectWith: String? = null
    var refuseSamplesOf: String? = null

    /** Null as on a server from before server version 0.11. */
    var estimate: String? = null

    /** Null as on a server from before server version 0.12. */
    var plan: String? = null

    /** Null as on a server from before server version 0.22. */
    var reviews: String? = null

    /** The reviews after an answer. Null if the server refuses it. */
    var reviewsAfter: String? = null
    val reviewAnswers = mutableListOf<String>()
    var months: String? = null

    /** Null as on a server from before server version 0.26. */
    var wear: String? = null

    /** The only code that works, once (SYS-19). */
    var code = "12345678"
    var backups = 0
    val requests = mutableListOf<String>()
    val rides = linkedMapOf<String, JsonObject>()

    /** Types of the records in [rides] that aren't completed workouts. */
    val types = mutableMapOf<String, String>()
    val samples = mutableMapOf<String, ByteArray>()
    val conflicts = linkedMapOf<String, JsonObject>()
    val mutations = mutableListOf<JsonObject>()
    private val answered = mutableSetOf<String>()

    /** How many devices ended their own login. */
    var logouts = 0

    /** False as on a server from before server version 0.38. */
    var hasLogout = true
    var refusePull = false

    val engine = MockEngine { answer(it) }

    suspend fun MockRequestHandleScope.answer(request: HttpRequestData): HttpResponseData {
        val path = request.url.encodedPath.removePrefix("/api/v1")
        requests += "${request.method.value} $path"
        if (offline) throw IOException("No route to host")
        val body = request.body.toByteArray()
        val tag = plan?.let { "\"${it.hashCode()}\"" }.orEmpty()
        val (status, answer) = when {
            path == "/login" ->
                if ("right password" in body.decodeToString()) {
                    HttpStatusCode.OK to json("token" to token, "server_id" to id)
                } else {
                    HttpStatusCode.Unauthorized to ByteArray(0)
                }
            path == "/enroll" && code !in body.decodeToString() -> HttpStatusCode.Unauthorized to ByteArray(0)
            path == "/enroll" -> {
                token = "ride-token"
                HttpStatusCode.OK to json("token" to token, "server_id" to id)
            }
            request.headers[HttpHeaders.Authorization] != "Bearer $token" -> HttpStatusCode.Unauthorized to ByteArray(0)
            path == "/devices" -> HttpStatusCode.OK to """[{"id":"other","this_device":false},{"id":"this-one","this_device":true}]""".encodeToByteArray()
            path == "/sync/pull" && refusePull -> HttpStatusCode.InternalServerError to ByteArray(0)
            path == "/logout" && hasLogout || path == "/devices/this-one" -> {
                logouts++
                token = "ended"
                HttpStatusCode.NoContent to ByteArray(0)
            }
            path == "/sync/push" -> HttpStatusCode.OK to push(Json.parseToJsonElement(body.decodeToString()).jsonObject)
            path == "/health" -> HttpStatusCode.OK to json("version" to version, "library" to "1.0.0")
            path == "/sync/pull" -> HttpStatusCode.OK to pull(request.url.parameters["cursor"]!!.toInt())
            path == "/backup" -> HttpStatusCode.OK to json("made_at" to "test").also { backups++ }
            path == "/estimate" && estimate != null -> HttpStatusCode.OK to checkNotNull(estimate).encodeToByteArray()
            path == "/plan" && plan != null && request.headers[HttpHeaders.IfNoneMatch] == tag -> HttpStatusCode.NotModified to ByteArray(0)
            path == "/plan" && plan != null -> HttpStatusCode.OK to checkNotNull(plan).encodeToByteArray()
            path == "/reviews" && reviews != null -> HttpStatusCode.OK to checkNotNull(reviews).encodeToByteArray()
            path == "/monthly-reviews" && months != null -> HttpStatusCode.OK to checkNotNull(months).encodeToByteArray()
            path == "/equipment" && wear != null -> HttpStatusCode.OK to checkNotNull(wear).encodeToByteArray()
            path.startsWith("/reviews/") -> {
                reviewAnswers += path.split("/")[2] + body.decodeToString()
                reviewsAfter?.let { reviews = it }
                if (reviewsAfter == null) HttpStatusCode.Conflict to ByteArray(0) else HttpStatusCode.OK to checkNotNull(reviews).encodeToByteArray()
            }
            path.endsWith("/samples") -> {
                val ride = path.split("/")[2]
                when {
                    request.method.value == "GET" -> HttpStatusCode.OK to samples.getValue(ride)
                    ride == refuseSamplesOf -> HttpStatusCode.UnprocessableEntity to ByteArray(0)
                    else -> {
                        samples[ride] = body
                        HttpStatusCode.NoContent to ByteArray(0)
                    }
                }
            }
            else -> HttpStatusCode.NotFound to ByteArray(0)
        }
        if (loseAnswers) throw IOException("Connection reset")
        return respond(answer, status, headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.ETag to listOf(tag)))
    }

    private fun push(body: JsonObject): ByteArray {
        val results = body.getValue("mutations").jsonArray.map { entry ->
            val mutation = entry.jsonObject
            val mutationId = mutation.getValue("mutation_id").jsonPrimitive.content
            if (rejectWith == null && answered.add(mutationId)) apply(mutation)
            buildJsonObject {
                put("mutation_id", mutationId)
                put("status", if (rejectWith == null) "applied" else "rejected")
                put("reason", rejectWith)
            }
        }
        return JsonObject(mapOf("server_id" to JsonPrimitive(id), "results" to JsonArray(results))).toString().encodeToByteArray()
    }

    private fun apply(mutation: JsonObject) {
        mutations += mutation
        val ride = mutation.getValue("record_id").jsonPrimitive.content
        val more = if (ride in rides) emptyMap() else mapOf("events" to mutation.getValue("events"))
        types[ride] = mutation.getValue("type").jsonPrimitive.content
        change(ride, mutation.getValue("fields").jsonObject + more)
    }

    /** As if another device had changed the ride. */
    fun change(ride: String, fields: Map<String, JsonElement>) {
        val revision = "revision-${requests.size}-${rides.size}-${fields.hashCode()}"
        rides[ride] = JsonObject(rides[ride].orEmpty() + fields + ("revision_id" to JsonPrimitive(revision)))
    }

    private fun pull(cursor: Int): ByteArray {
        // Everything every time: taking a page over twice must do no harm.
        val changes = rides.map { (ride, data) ->
            val checksum = samples[ride]?.let { zipped -> SamplesCsv.sha256(GZIPInputStream(zipped.inputStream()).readBytes()) }
            change(types[ride] ?: "completed_workout", ride, JsonObject(data + ("samples_sha256" to (checksum?.let(::JsonPrimitive) ?: JsonNull))))
        } + conflicts.map { (conflict, data) -> change("conflict", conflict, data) }
        return JsonObject(
            mapOf(
                "server_id" to JsonPrimitive(id),
                "changes" to JsonArray(changes),
                "cursor" to JsonPrimitive(cursor + 1),
                "more" to JsonPrimitive(false),
            ),
        ).toString().encodeToByteArray()
    }

    private fun change(type: String, id: String, data: JsonObject) =
        JsonObject(mapOf("type" to JsonPrimitive(type), "id" to JsonPrimitive(id), "data" to data))

    private fun json(vararg fields: Pair<String, String>) =
        JsonObject(fields.associate { (name, value) -> name to JsonPrimitive(value) }).toString().encodeToByteArray()
}

package app.opeka.core.planning

import java.io.File
import java.time.LocalDate
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** SYS-24: the same logs and answers give the same plans and reviews as on the server, which wrote these stories. */
class CoachTest {
    @Test
    fun `short stories go as on the server`() = replay(short = true)

    @Test
    fun `whole seasons go as on the server`() = replay(short = false)

    private fun replay(short: Boolean) {
        val files = File(checkNotNull(javaClass.getResource("/planning/stories")).toURI()).listFiles().orEmpty().filter { (' ' !in it.name) == short }
        assertTrue("There are ${files.size} stories", files.size >= if (short) 60 else 4)
        val wanted = System.getProperty("story").orEmpty()
        val problems = files.filter { wanted in it.name }.sorted().parallelStream().map { file -> Story(file).problems.map { "${file.name}, $it" } }.toList().flatten()
        assertEquals("${problems.size} differences:\n" + problems.take(40).joinToString("\n"), 0, problems.size)
    }

    private class Story(file: File) {
        val problems = mutableListOf<String>()
        private val samples = HashMap<String, RidePower>()
        private val records = Records(samples::get)
        private var clock = 0L
        private var made = 0
        private fun coach(state: CoachState) = Coach(records, state, LIBRARY) { "%08x-%04x-7001-8000-%012x".format(clock shr 16, clock and 0xffff, made++) }

        private var coach = coach(CoachState())

        /** The server's record IDs, by the IDs made here. */
        private val ids = HashMap<String, String>()
        private val mine = HashMap<String, String>()

        init {
            val steps = Json.parseToJsonElement(GZIPInputStream(file.inputStream()).reader().readText()).jsonArray
            for ((number, one) in steps.withIndex()) {
                val step = one.jsonObject
                clock = step.getValue("clock").jsonPrimitive.long
                val today = LocalDate.parse(step.text("today"))
                val path = checkNotNull(step.text("path"))
                val answer = try {
                    answer(step, path, today)
                } catch (_: Refusal) {
                    null
                }
                if (answer != null || step["status"] != null) {
                    compare("step $number, $today $path", step["answer"] ?: JsonNull, answer ?: JsonNull)
                }
                if (problems.size > 5) break
                // As if the app was closed and opened again.
                if (number % 7 == 6) coach = coach(WIRE.decodeFromString(WIRE.encodeToString(coach.state)))
            }
        }

        private fun answer(step: JsonObject, path: String, today: LocalDate): JsonElement? {
            val parts = path.trim('/').split('/')
            val body = step["body"] as? JsonObject
            // What the app can't send.
            if ((step["status"] as? JsonPrimitive)?.content == "422") return null
            when {
                path == "/sync/push" -> {
                    val types = step.getValue("records").jsonArray.map { put(it.jsonObject) }
                    if (types.any { it in FOLLOWS }) coach.update(today)
                    return null
                }
                path.endsWith("/samples") -> {
                    val rows = checkNotNull(step.text("csv")).trim().lines().map { it.split(',') }
                    val (power, state) = rows[0].indexOf("power_w") to rows[0].indexOf("state")
                    samples[parts[1]] = RidePower.of(rows.drop(1).map { it[power].toIntOrNull() to it[state] })
                    return null
                }
                path == "/sync/pull" -> return pull(checkNotNull(step["answer"]).jsonObject)
                path == "/plan" -> return plan(step.getValue("answer").jsonObject, today)
                path == "/estimate" -> return FULL.encodeToJsonElement(coach.estimate(today))
                path == "/equipment" -> return FULL.encodeToJsonElement(coach.wear())
                path == "/monthly-reviews" -> return JsonArray(
                    coach.months().map { JsonObject(FULL.encodeToJsonElement(it.content).jsonObject + ("month" to JsonPrimitive(it.month))) },
                )
                path == "/reviews" -> coach.update(today)
                parts[2] == "answers" -> coach.answer(
                    known(parts[1]),
                    checkNotNull(body).getValue("answers").jsonArray.map { it.jsonObject }.map { Answer(known(it.text("item_id")), checkNotNull(it.text("answer")), it.number("value")) },
                    today,
                )
                parts[2] == "stall" -> coach.explainStall(known(parts[1]), (checkNotNull(body)["causes"] as? JsonArray)?.map { it.jsonPrimitive.content })
                parts[2] == "equipment" -> coach.answerCheck(known(parts[1]), known(body?.text("equipment_id")), checkNotNull(body?.text("answer")), today)
                else -> error("Unknown request $path")
            }
            return FULL.encodeToJsonElement(coach.reviews(today))
        }

        private fun known(id: String?) = mine[id] ?: checkNotNull(id)

        /** Records that a review made and nothing named yet are matched in the order in which they were made. */
        private fun pull(expected: JsonObject): JsonObject {
            val made = records.changes.filter { it.isNew && it.id !in ids }.groupBy { it.type }.mapValues { it.value.toMutableList() }
            return JsonObject(
                expected.toSortedMap().mapValues { (id, one) ->
                    val type = checkNotNull(one.jsonObject.text("type"))
                    val here = mine[id] ?: id.takeIf { records.fieldsOf(it) != null } ?: made[type]?.removeFirstOrNull()?.id.orEmpty()
                    if (here != id && here.isNotEmpty()) {
                        mine[id] = here
                        ids[here] = id
                    }
                    JsonObject(records.fieldsOf(here).orEmpty() + ("type" to JsonPrimitive(type)))
                },
            )
        }

        private fun put(one: JsonObject): String {
            val (type, id) = checkNotNull(one.text("type")) to checkNotNull(one.text("record_id"))
            val fields = one["fields"]?.jsonObject ?: JsonObject(emptyMap())
            val events = (one["events"] as? JsonArray).orEmpty().map { it.jsonObject }.filter { it.text("type") == "intensity" }
            val last = events.maxByOrNull { it.getValue("t_ms").jsonPrimitive.long }?.let { jsonObjectOf(it.text("data_json")).number("to_pct") }
            // The server keeps nothing about a part that is gone (GEAR-6).
            if (type == "equipment" && records.find<PartEntry>(known(id))?.deleted == true) return type
            if (records.fieldsOf(known(id)) == null) records.put(type, id, fields, last) else records.edit(known(id), fields)
            return type
        }

        private fun plan(expected: JsonObject, today: LocalDate): JsonObject {
            val all = WIRE.encodeToJsonElement(coach.season(today)).jsonObject
            val until = expected.text("until") ?: return all
            val near = all["workouts"]?.jsonArray.orEmpty().filter { checkNotNull(it.jsonObject.text("local_date")).let { day -> day >= today.toString() && day < until } }
            return JsonObject(mapOf("until" to JsonPrimitive(until), "workouts" to JsonArray(near)) + listOf("breaks", "reach", "started", "settled").associateWith { all[it] ?: JsonNull })
        }

        // --- Comparing ---

        private fun JsonElement?.isNothing(): Boolean = when (this) {
            null, JsonNull -> true
            is JsonPrimitive -> contentOrNull == "" || contentOrNull == "false"
            is JsonArray -> isEmpty()
            is JsonObject -> values.all { it.isNothing() }
        }

        private fun compare(at: String, expected: JsonElement?, found: JsonElement?) {
            if (problems.size > 5 || expected.isNothing() && found.isNothing()) return
            if (expected is JsonObject && found is JsonObject) {
                (expected.keys + found.keys).forEach { compare("$at.$it", expected[it], found[it]) }
            } else if (expected is JsonArray && found is JsonArray) {
                if (expected.size != found.size) problems += "$at: ${expected.size} instead of ${found.size}: ${expected.toString().take(300)} / ${found.toString().take(300)}"
                expected.zip(found).forEachIndexed { index, (one, other) -> compare("$at[$index]", one, other) }
            } else if (!isSame(expected as? JsonPrimitive, found as? JsonPrimitive)) {
                problems += "$at: expected ${expected.toString().take(300)}, found ${found.toString().take(300)}"
            }
        }

        private fun isSame(expected: JsonPrimitive?, found: JsonPrimitive?): Boolean {
            if (expected == null || found == null) return false
            if (!expected.isString && !found.isString) {
                val (one, other) = (expected.doubleOrNull to found.doubleOrNull)
                return if (one != null && other != null) abs(one - other) <= 1e-9 * maxOf(1.0, abs(one)) else expected == found
            }
            val (one, other) = expected.content to found.content
            if (one == other) return true
            // An ID that each side made for the same thing.
            if (one.length != 36 || other.length != 36 || other in ids && ids[other] != one || one in mine && mine[one] != other) return false
            ids[other] = one
            mine[one] = other
            return true
        }
    }

    private companion object {
        val LIBRARY = ActiveLibrary("this", Library.bundled())
        val FULL = Json(WIRE) { encodeDefaults = true }
        val FOLLOWS = setOf(
            "completed_workout", "exercise", "race", "user_stat", "body_weight", "injury_check", "injury_illness", "plan_change", "sleep_score",
            "training_readiness", "weight_phase",
        )
    }
}

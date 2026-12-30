package app.opeka.core.planning

import java.time.LocalDate
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SYS-24: this planner makes the same plans as the server's, whose test_app_copy.py wrote these files. If one of them
 * changed, change the other too.
 */
class PlannerTest {
    private val library = Library.bundled()

    @Test
    fun `usual seasons are the same as on the server`() = compare("usual")

    @Test
    fun `changed seasons are the same as on the server`() = compare("changed")

    @Test
    fun `all distances and levels are the same as on the server`() = compare("goal")

    @Test
    fun `a race that is too close gives the same plan as on the server`() = compare("late")

    @Test
    fun `a start below the level gives the same plan as on the server`() = compare("below")

    // CAL-16 to CAL-18
    @Test
    fun `the season after an A race is the same as on the server`() = compare("after")

    // UI-15
    @Test
    fun `swims in meters are the same as on the server`() = compare("meters")

    // CAL-25, CAL-26
    @Test
    fun `the first days are the same as on the server`() = compare("first")

    // CAL-27
    @Test
    fun `little time gives the same plan as on the server`() = compare("short")

    // CAL-28
    @Test
    fun `the year after a race is the same as on the server`() = compare("year")

    // CAL-1
    @Test
    fun `the same input gives the same plan`() {
        val inputs = inputsOf(read("usual").values.first().jsonObject.getValue("inputs").jsonObject)
        assertEquals(Planner(library, inputs).plan(), Planner(library, inputs).plan())
    }

    private fun compare(kind: String) {
        val all = read(kind)
        assertTrue(all.isNotEmpty())
        val problems = all.flatMap { (title, one) ->
            val inputs = inputsOf(one.jsonObject.getValue("inputs").jsonObject)
            val made = if (kind == "year") YearPlan.of(library, inputs).plan else Planner(library, inputs).plan()
            val expected = one.jsonObject.getValue("workouts").jsonArray.map { it.jsonObject.shown() }
            val found = made.workouts.map { it.shown() }
            val at = expected.indices.firstOrNull { found.getOrNull(it) != expected[it] }
            val notes = one.jsonObject.getValue("notes").jsonArray.map { it.jsonPrimitive.content }
            listOfNotNull(
                at?.let { "$title, workout $it:\n  server ${expected[it]}\n  app    ${found.getOrNull(it)}" },
                "$title: ${found.size} workouts instead of ${expected.size}".takeIf { found.size != expected.size },
                "$title: other notes:\n  server ${notes - made.notes.toSet()}\n  app    ${made.notes - notes.toSet()}".takeIf { notes != made.notes },
            )
        }
        assertEquals("${problems.size} differences", "", problems.take(8).joinToString("\n"))
    }

    private fun read(kind: String): JsonObject =
        Json.parseToJsonElement(GZIPInputStream(checkNotNull(javaClass.getResourceAsStream("/planning/$kind.json.gz"))).reader().readText()).jsonObject

    /** Numbers as numbers: the server writes 5 and 5.0 for the same. */
    private fun JsonElement.plain(): Any? = when (this) {
        is JsonNull -> null
        is JsonPrimitive -> if (isString) content else booleanOrNull ?: double
        is JsonArray -> map { it.plain() }
        is JsonObject -> filterKeys { it != "grows" }.mapValues { it.value.plain() }.filterValues { it != null }.toSortedMap()
    }

    private fun JsonObject.shown() = plain().toString()

    private fun Planned.shown() = mapOf(
        "day" to day.toString(), "week" to week.toDouble(), "part" to part, "sport" to sport, "workout" to workout, "minutes" to minutes.toDouble(),
        "hard" to hard, "test" to test, "place" to place, "half_sets" to halfSets, "fewer_sets" to fewerSets?.toDouble(),
        "slower_percent" to slowerPercent, "note" to note, "steps" to steps.map { Json.encodeToJsonElement(PlannedStep.serializer(), it).plain() },
    ).filterValues { it != null }.toSortedMap().toString()

    private fun inputsOf(one: JsonObject): PlanInputs {
        fun day(value: JsonElement?) = value?.jsonPrimitive?.contentOrNull?.let(LocalDate::parse)
        fun text(value: JsonElement?) = value?.jsonPrimitive?.contentOrNull
        fun numbers(value: JsonElement?) = value!!.jsonObject.mapValues { it.value.jsonPrimitive.double }
        fun list(from: JsonObject, name: String) = from.getValue(name).jsonArray
        fun pairs(value: JsonArray) = value.map { it.jsonArray }
        fun week(value: JsonObject) =
            TrainingWeek(numbers(value["sessions"]).mapValues { it.value.toInt() }, numbers(value["minutes"]), numbers(value["longest"]))
        fun after(value: JsonElement?) = (value as? JsonObject)?.let { after ->
            After(
                text(after["distance"])!!, day(after["raced"])!!, day(after["full_week"])!!, week(after.getValue("week").jsonObject),
                after.getValue("skipped").jsonPrimitive.boolean, after.getValue("run_tested").jsonPrimitive.boolean,
            )
        }
        val goal = one.getValue("goal").jsonObject
        return PlanInputs(
            today = day(one["today"])!!,
            races = list(one, "races").map { it.jsonObject }.map { PlannedRace(text(it["name"])!!, day(it["day"])!!, text(it["priority"])!!, text(it["distance"])!!) },
            available = numbers(one["available"]).mapKeys { (key, _) -> key.startsWith("weekend") to key.substringAfter('_') },
            before = week(one.getValue("before").jsonObject),
            poolPaceS = one.getValue("pool_pace_s").jsonPrimitive.double,
            started = day(one["started"]),
            ftpTested = day(one["ftp_tested"]),
            strengthMinutes = numbers(one["strength_minutes"]),
            strengthSets = one.getValue("strength_sets").jsonObject.mapValues { (_, sets) -> sets.jsonArray.map { it.jsonPrimitive.int } },
            adjustments = list(one, "adjustments").map { it.jsonObject }.map { change ->
                Adjustment(
                    day(change["monday"])!!, text(change["sport"])!!, text(change["zone"])!!, text(change["change"])!!,
                    pairs(list(change, "detail")).map { text(it[0])!! to it[1].jsonPrimitive.double },
                )
            },
            rises = list(one, "rises").map { it.jsonObject }.map { rise ->
                FtpRise(day(rise["day"])!!, rise.getValue("ratio").jsonPrimitive.double, pairs(list(rise, "finished")).map { it[0].jsonPrimitive.double to it[1].jsonPrimitive.double })
            },
            health = (one["health"] as? JsonObject)?.let { health ->
                Health(
                    list(health, "injuries").map { it.jsonObject }.map { injury ->
                        Injury(
                            text(injury["name"])!!, text(injury["location"]),
                            pairs(list(injury, "ratings")).map { day(it[0])!! to it[1].jsonPrimitive.int },
                            pairs(list(injury, "stopped")).map { text(it[0])!! to day(it[1])!! }, day(injury["cleared"]),
                        )
                    },
                    list(health, "illnesses").map { it.jsonObject }.map { Illness(day(it["start"])!!, day(it["well"]), it.getValue("fever").jsonPrimitive.boolean, day(it["cleared"])) },
                    list(health, "stops").map { it.jsonObject }.map { Stop(text(it["sport"])!!, day(it["day"])!!, text(it["reason"])!!) },
                    day(health["ahead"])!!,
                )
            },
            aways = list(one, "aways").map { it.jsonObject }.map { Away(text(it["sport"])!!, day(it["missed"])!!, day(it["back"])!!) },
            goal = Goal(
                text(goal["kind"])!!, text(goal["distance"])!!, text(goal["level"])!!, goal["winter"]!!.jsonPrimitive.booleanOrNull,
                goal.getValue("south").jsonPrimitive.boolean, goal.getValue("carried").jsonPrimitive.boolean, goal.getValue("last_week").jsonPrimitive.int,
                goal.getValue("short_taper").jsonPrimitive.boolean, goal.getValue("moved_up").jsonPrimitive.boolean,
            ),
            after = after(one["after"]),
            until = day(one["until"]),
            wanted = text(one["wanted"]),
            trained = after(one["trained"]),
            metricPool = one.getValue("metric_pool").jsonPrimitive.boolean,
            opening = day(one["opening"]),
            settling = (one["settling"] as? JsonObject)?.let { new ->
                Settling(
                    day(new["since"])!!, day(new["until"])!!, list(new, "sports").map { text(it)!! },
                    list(new, "felt").map { it.jsonObject }.map { Felt(text(it["id"])!!, day(it["day"])!!, text(it["sport"])!!, text(it["kind"])!!) },
                )
            },
        )
    }
}

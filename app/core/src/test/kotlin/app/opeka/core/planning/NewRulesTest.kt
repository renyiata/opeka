package app.opeka.core.planning

import app.opeka.core.uuidV7
import java.io.File
import java.time.LocalDate
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** LIB-7, SYS-24: an update of the app with other training rules changes my plan only after I approved it. */
class NewRulesTest {
    private val monday = LocalDate.of(2027, 2, 8)
    private val records = Records { null }

    private fun stat(name: String, value: Double? = null, text: String? = null) {
        val fields = mapOf("name" to JsonPrimitive(name), "local_date" to JsonPrimitive("2027-02-01"), "value" to JsonPrimitive(value), "text" to JsonPrimitive(text))
        records.put(Records.STAT, uuidV7().toString(), JsonObject(fields.filterValues { it != JsonNull }))
    }

    init {
        listOf("weekday_morning", "weekday_evening", "weekend_morning", "weekend_evening").forEach { stat("available_${it}_s", 7200.0) }
        stat("level", text = "beginner")
        stat("training_for", text = "sprint")
    }

    private val old = Library.bundled()

    /** Another version that makes the same workouts. */
    private val reworded = old.copy(rules = old.rules.copy(version = "other"))

    /** Long rides stay indoors all year. */
    private val changed = old.rules.rules.let { rules ->
        val outdoors = rules.outdoors.with(rules.outdoors.values.copy(outdoorLongRideWeeks = emptyList()))
        old.copy(rules = old.rules.copy(version = "changed", rules = rules.copy(outdoors = outdoors)))
    }

    private fun coach(library: Library, state: CoachState = CoachState()) =
        Coach(records, state, ActiveLibrary(library.rules.version, library)) { uuidV7().toString() }.also { it.update(monday.plusDays(1)) }

    private fun CoachState.workouts() = plans.last().workouts.map { it.copy(id = "") }

    // LIB-7: a plan from before library version 1.21.0 keeps its rules until I approve the new ones.
    @Test
    fun `the rules before the full rest day can still be read`() {
        val text = checkNotNull(Library::class.java.getResource("library.json")).readText()
        val older = text.replace(Regex("""\s*"under_45_min_zones": \[[^]]*],"""), "")
        assertTrue(older.length < text.length)
        val library = Library.parse(older)
        assertNull(library.rules.rules.rpeBase.values.under45Zones)
        assertEquals(4.5, expectedRpe(library.rules.rules, listOf(20.0 to "tempo"), 30.0))
        assertEquals(5.5, expectedRpe(old.rules.rules, listOf(20.0 to "tempo"), 30.0))
        val layout = old.rules.rules.weekLayout.values
        val before = layout.copy(monday = LayoutDay(evening = "upper_body_2"), saturday = LayoutDay(morning = "long_run"))
        assertEquals(listOf(0), Shape.restDays(before))
        assertEquals(listOf(0), Shape.restDays(layout))
    }

    @Test
    fun `rules that give the same plan are used at once`() {
        val before = coach(old).state
        val after = coach(reworded, before).state
        assertNull(after.proposal)
        assertEquals("other", after.plans.last().library)
        assertEquals(before.workouts(), after.workouts())
    }

    @Test
    fun `other rules wait for my yes`() {
        val before = coach(old).state
        val coach = coach(changed, before)
        val today = monday.plusDays(1)
        assertEquals(before.workouts(), coach.state.workouts())
        val proposal = checkNotNull(coach.state.proposal)
        val difference = checkNotNull(coach.proposed(today))
        assertTrue(difference.added.isNotEmpty() || difference.removed.isNotEmpty())
        assertTrue((difference.added + difference.removed).all { it.day >= today })

        // A new day and my logs keep the old rules, and the same question.
        coach.update(today.plusDays(1))
        assertEquals(old.rules.version, coach.state.plans.last().library)
        assertEquals(proposal.id, coach.state.proposal?.id)

        assertThrows(Refusal::class.java) { coach.approveProposal("another", today) }
        coach.approveProposal(proposal.id, today)
        assertNull(coach.state.proposal)
        assertEquals("changed", coach.state.plans.last().library)
        assertNotNull(coach.season(today).started)
        // What is over keeps the rules it was planned with, or there was nothing yet.
        assertTrue(coach.state.libraries.keys.all { one -> coach.state.plans.any { it.library == one } })
    }

    @Test
    fun `going back to the old rules drops the question`() {
        val before = coach(old).state
        val asked = coach(changed, before).state
        assertNotNull(asked.proposal)
        assertNull(coach(old, asked).state.proposal)
    }

    @Test
    fun `it says what is still missing`() {
        val coach = Coach(Records { null }, CoachState(), ActiveLibrary("x", old)) { uuidV7().toString() }
        coach.update(monday)
        assertEquals(3, coach.missing.size)
        assertTrue(coach.season(monday).workouts.isEmpty())
        assertTrue(coach.reviews(monday).isEmpty())
    }

    @Test
    fun `the changes can be read by day`() {
        val today = monday.plusDays(1)
        val coach = coach(changed, coach(old).state)
        val shown = checkNotNull(coach.newRules(today))
        assertEquals(coach.state.proposal?.id, shown.id)
        assertEquals(shown.days.sortedBy { it.day }, shown.days)
        assertTrue(shown.days.flatMap { it.before + it.after }.all { it.isNotBlank() && "null" !in it })
        assertTrue(shown.days.flatMap { it.before }.any { "outdoors" in it })
        assertNull(coach(old).newRules(today))
    }

    @Test
    fun `it is saved in parts, and only what changed`() {
        val before = coach(changed, coach(old).state).state
        val all = SavedState.changes(CoachState(), before)
        assertEquals(before, SavedState.read(all.mapValues { checkNotNull(it.value) }))
        assertTrue(SavedState.changes(before, before).isEmpty())
        val without = SavedState.changes(before, before.copy(proposal = null))
        assertEquals(mapOf(PartKey("proposal", "") to null), without)
    }

    /**
     * What version 0.5.0 saved. If this fails, the new version could not go on with the plan of anyone who uses it
     * without a server: give new fields a default value, and never write this file again.
     */
    @Test
    fun `it reads what the first version saved`() {
        val name = "/planning/saved-0.5.0.json.gz"
        if (System.getenv("OPEKA_WRITE_FIRST_STATE") == "1") {
            val parts = SavedState.changes(CoachState(), checkNotNull(reviewed())).map { (key, json) -> listOf(key.kind, key.id, checkNotNull(json)) }
            GZIPOutputStream(File("src/test/resources$name").outputStream()).writer().use { it.write(Json.encodeToString(parts)) }
        }
        val file = checkNotNull(javaClass.getResource(name)) { "$name is missing" }
        val parts = GZIPInputStream(file.openStream()).reader().use { Json.decodeFromString<List<List<String>>>(it.readText()) }
        val state = SavedState.read(parts.associate { (kind, id, json) -> PartKey(kind, id) to json })
        assertTrue(state.plans.size > 1 && state.reviews.size > 2 && state.months.isNotEmpty())
        val coach = Coach(records, state, ActiveLibrary("older", old)) { uuidV7().toString() }
        coach.update(monday.plusWeeks(6))
        assertTrue(coach.season(monday.plusWeeks(6)).workouts.isNotEmpty())
        assertTrue(coach.reviews(monday.plusWeeks(6)).size > 3)
    }

    /** Six weeks of a season, with reviews. */
    private fun reviewed(): CoachState {
        var state = coach(old).state
        for (day in 2L..42L) {
            val coach = Coach(records, state, ActiveLibrary(old.rules.version, old)) { uuidV7().toString() }
            coach.update(monday.plusDays(day))
            val yesterday = monday.plusDays(day - 1)
            coach.season(monday.plusDays(day)).workouts.filter { it.localDate == yesterday.toString() && it.sport == "run" }.forEach {
                val fields = mapOf(
                    "sport" to JsonPrimitive("run"), "local_date" to JsonPrimitive(it.localDate), "status" to JsonPrimitive("completed"),
                    "duration_s" to JsonPrimitive(it.minutes * 60), "rpe" to JsonPrimitive(8), "plan_id" to JsonPrimitive(it.id),
                )
                records.put(Records.WORKOUT, uuidV7().toString(), JsonObject(fields))
            }
            state = coach.state
        }
        return state
    }
}

package app.opeka.core.planning

import app.opeka.core.uuidV7
import java.time.LocalDate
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
}

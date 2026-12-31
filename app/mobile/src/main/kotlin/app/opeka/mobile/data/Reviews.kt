package app.opeka.mobile.data

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive

/** A weekly review, as the server made it (REV-1). The app only shows it and sends the answers. */
@Serializable
data class Review(
    val id: String,
    /** The first day of the week it changes. The review is about the week before. */
    val monday: String,
    val open: Boolean,
    @SerialName("can_undo") val canUndo: Boolean,
    @SerialName("training_s") val trainingS: Long,
    /** The overview, in sentences. */
    val text: List<String> = emptyList(),
    val items: List<Item> = emptyList(),
    /** Notable workouts (REV-8). */
    val notable: List<Note> = emptyList(),
    val stall: Stall? = null,
    /** Null while the weight follows the phase (WT-5). */
    val weight: Weight? = null,
    val targets: List<Target> = emptyList(),
    /** Equipment to check (GEAR-5). */
    val equipment: List<Check> = emptyList(),
) {
    /** A stall (PROG-6). It only asks, and never waits for an answer. */
    @Serializable
    data class Stall(
        val flat: List<String>,
        /** Null until the user answers. */
        val causes: List<String>? = null,
    )

    @Serializable
    data class Weight(val trend: String, val aim: String, val text: String)

    /** A part to look at. Its ID is that of the [Equipment]. */
    @Serializable
    data class Check(
        val id: String,
        val kind: String,
        val name: String,
        val text: String,
        val signs: List<String>,
        /** `good` or `replaced`. Null until the user answers. A discarded shoe is no longer listed. */
        val answer: String? = null,
    )

    /** A race target that moved (GOAL-7). */
    @Serializable
    data class Target(val title: String, val before: String, val after: String, val reason: String)

    @Serializable
    data class Item(
        val id: String,
        /** `more`, `same`, `less`, `recovery`, or `value` for one without a direction. */
        val change: String,
        /** `waiting`, `approved`, `rejected`, `automatic`, `not_applied` or `undone`. */
        val status: String,
        val title: String,
        val before: String,
        val after: String,
        val reason: String,
        /** Only set for a change that can be edited before it is approved. */
        val edit: Edit? = null,
        /** The name of the change, for a new FTP or pace. Null if its direction already says it. */
        val label: String? = null,
    )

    @Serializable
    data class Edit(val value: Double, val most: Double, val step: Double, val unit: String)

    val firstDay: LocalDate get() = LocalDate.parse(monday)

    /** Open until the end of Monday, even without a connection to the server since (ADJ-7). */
    fun isOpen(today: LocalDate) = open && firstDay == today

    fun waiting(today: LocalDate) = if (isOpen(today)) items.filter { it.status == "waiting" } else emptyList()

    /** The checks that can be answered, on any day of their week (GEAR-5). The next review asks again. */
    fun toCheck(today: LocalDate) = if (today < firstDay.plusWeeks(1)) equipment.filter { it.answer == null } else emptyList()

    /** Whether the badge shows (REV-9): until everything is answered or Monday is over. */
    fun needsMe(today: LocalDate) = isOpen(today) && (waiting(today).isNotEmpty() || toCheck(today).isNotEmpty())

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Newest first. Null if a newer server sent something this version can't read. */
        fun read(json: String?): List<Review>? = try {
            json?.let { JSON.decodeFromString<List<Review>>(it) }
        } catch (_: SerializationException) {
            null
        }
    }
}

/** One line of a list, for example a notable workout. */
@Serializable
data class Note(val day: String, val name: String, val text: String)

/** A monthly review, as the server made it (REV-6, REV-10 to REV-14). The load comes from the logs and the plan on this device. */
@Serializable
data class MonthReview(
    /** The month in which the block ended, for example 2027-01. */
    val month: String,
    @SerialName("done_percent") val donePercent: Int? = null,
    val sections: List<Section> = emptyList(),
    /** The Monday it was made for. Null in one from before server 0.26, which was about a calendar month. */
    val until: String? = null,
    val findings: List<Fact> = emptyList(),
    /** What the time to train holds back, if anything (CAL-30). It needs no answer. */
    @SerialName("time_note") val timeNote: String? = null,
    val metrics: List<Metric> = emptyList(),
    val training: List<Window> = emptyList(),
    val race: Outlook? = null,
    val patterns: List<Section> = emptyList(),
) {
    @Serializable
    data class Section(val title: String, val facts: List<Fact> = emptyList(), val notes: List<Note> = emptyList())

    @Serializable
    data class Fact(val name: String, val value: String)

    /** One value now and earlier (REV-10). */
    @Serializable
    data class Metric(
        val name: String,
        /** Null if only the change is known. */
        val value: String? = null,
        /** How to read the numbers of [points]. */
        val kind: String,
        val compared: List<Fact> = emptyList(),
        val points: List<Point> = emptyList(),
    )

    /** A day and a number, sent as a pair. */
    @Serializable(PointSerializer::class)
    data class Point(val day: LocalDate, val value: Double)

    /** One period of training (REV-11). */
    @Serializable
    data class Window(val weeks: Int, val first: String, val end: String, val sports: List<SportTime>, val text: String? = null)

    @Serializable
    data class SportTime(
        val sport: String,
        val planned: Int,
        val done: Int,
        @SerialName("planned_s") val plannedS: Long,
        @SerialName("done_s") val doneS: Long,
    )

    /** The race outlook (REV-12). */
    @Serializable
    data class Outlook(val text: List<String> = emptyList(), val metrics: List<Metric> = emptyList(), @SerialName("goal_s") val goalS: Long? = null)

    val id get() = until ?: month
    val firstDay: LocalDate get() = YearMonth.parse(month).atDay(1)

    companion object {
        /** The user stats behind Settings (REV-10, REV-11): their names, defaults and choices. */
        val SHORT = Weeks("review_weeks_short", 4, listOf(4, 8))
        val LONG = Weeks("review_weeks_long", 12, listOf(12, 16, 24))

        private val JSON = Json { ignoreUnknownKeys = true }

        /** Newest first. Null if a newer server sent something this version can't read. */
        fun read(json: String?): List<MonthReview>? = try {
            json?.let { JSON.decodeFromString<List<MonthReview>>(it) }
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: DateTimeParseException) {
            null
        }
    }

    data class Weeks(val wire: String, val usual: Int, val options: List<Int>)
}

internal object PointSerializer : KSerializer<MonthReview.Point> {
    override val descriptor = JsonArray.serializer().descriptor

    override fun deserialize(decoder: Decoder): MonthReview.Point {
        val (day, value) = decoder.decodeSerializableValue(JsonArray.serializer()).map { it.jsonPrimitive }
        return MonthReview.Point(LocalDate.parse(day.content), value.double)
    }

    override fun serialize(encoder: Encoder, value: MonthReview.Point) =
        encoder.encodeSerializableValue(JsonArray.serializer(), JsonArray(listOf(JsonPrimitive(value.day.toString()), JsonPrimitive(value.value))))
}

/** The answer to one [Review.Item]: `approve`, `reject`, or `none` to undo an earlier answer. */
data class ReviewAnswer(val itemId: String, val answer: String, val value: Double? = null)

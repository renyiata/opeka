package app.opeka.core.planning

import java.time.LocalDate
import java.util.Locale
import kotlin.math.max
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One part to check, as a weekly review shows it. */
@Serializable
data class CheckOut(
    val id: String,
    val kind: String,
    val name: String,
    val miles: Long,
    val text: String,
    val signs: List<String>,
    /** `good`, `replaced` or `discarded`. Null until the user answers. */
    val answer: String? = null,
)

/** [needsWeight]: indoor rides count for the chain only once a body weight was entered. */
@Serializable
data class WearOut(val id: String, val wearM: Double, val needsWeight: Boolean = false)

/**
 * The wear of shoes, chain and tires, and when to check them (GEAR-1 to GEAR-6), like the server's equipment.py. Every
 * distance is calculated from the logs each time, so a corrected or deleted workout corrects the wear too. The values
 * are P48.
 */
internal class Garage(private val book: Book, private val rules: Rules) {
    private val records = book.records
    private val rule = rules.equipment.values

    fun all(): List<WearOut> = parts().filter { it.kind in ANSWERS }.map(::wear)

    private fun parts() = records.parts.sortedBy { it.id }

    /** The wear of each part in meters (GEAR-3, GEAR-4). A workout without a distance adds nothing. */
    private fun wear(part: PartEntry): WearOut {
        val done = records.workouts
        if (part.kind == "shoe") {
            return WearOut(part.id, part.startM + done.filter { it.shoeId == part.id && it.sport == "run" }.sumOf { it.distanceM ?: 0.0 })
        }
        val sports = if (part.kind == "chain") listOf("outdoor_bike", "indoor_bike") else listOf("outdoor_bike")
        val rides = done.filter { it.sport in sports && (part.startDate == null || (it.localDate ?: it.startedAt.orEmpty().take(10)) >= part.startDate) }
        val total = part.startM + rides.sumOf { it.distanceM ?: 0.0 }
        val indoors = rides.filter { it.sport == "indoor_bike" && it.distanceM == null }
        if (indoors.isEmpty()) return WearOut(part.id, total)
        val weight = records.weights.maxWithOrNull(compareBy({ it.localDate }, { it.id }))?.kilograms ?: return WearOut(part.id, total, needsWeight = true)
        val seconds = LinkedHashMap<Int, Int>()
        for (ride in indoors) records.power(ride.id)?.seconds?.forEach { (watts, count) -> seconds.merge(watts, count, Int::plus) }
        val estimator = Estimator(rules, records)
        return WearOut(part.id, total + seconds.entries.sumOf { (watts, count) -> estimator.flatSpeed(weight, watts.toDouble()) * count })
    }

    /** Whether a part is due for a check (GEAR-5). */
    private fun isDue(part: PartEntry, wearM: Double): Boolean {
        var first = rule.bikeFromMiles
        var every = rule.bikeEveryMiles
        if (part.kind == "shoe") {
            first = (part.lifespanM ?: return false) / METERS_PER_MILE * rule.shoeFromPercent / 100
            every = rule.shoeEveryMiles
        }
        // A distance in meters may miss a whole number of miles by a hair.
        return wearM / METERS_PER_MILE + 1e-6 >= max(first, part.checkedM?.let { it / METERS_PER_MILE + every } ?: 0.0)
    }

    private fun check(part: PartEntry, wearM: Double, parts: List<PartEntry>): CheckOut {
        val miles = (wearM / METERS_PER_MILE).whole()
        val units = TextUnits.of(records)
        val soFar = (wearM / units.meters).whole()
        val name = units.longName
        fun shown(number: Long) = String.format(Locale.ROOT, "%,d", number)
        val (text, signs) = when (part.kind) {
            "shoe" -> {
                val life = (part.lifespanM ?: 0.0) / units.meters
                "${shown(soFar)} of about ${shown(life.whole())} $name (${(soFar / life * 100).fixed(0)}%). Look out for:" to SHOE_SIGNS
            }
            "chain" -> "${shown(soFar)} $name. Indoor $name are estimated from your power." to listOf(
                "Measure it with a chain checker, at a few places",
                "At ${rule.chainReplacePercent.short()}% or more, replace it. A worn chain also wears out the cassette",
            )
            else -> {
                val brakes = parts.filter { it.kind == "brakes" }.map { it.brakeType }
                val pads = PAD_SIGNS.filterKeys { it in brakes }.ifEmpty { PAD_SIGNS }.values
                "${shown(soFar)} $name outdoors. The rear one wears out first. Look for:" to
                    listOf(if ("5000" in part.name) GP5000_SIGN else INDICATOR_SIGN) + TIRE_SIGNS + pads
            }
        }
        return CheckOut(part.id, part.kind, part.name, miles, text, signs)
    }

    /** Follows the logs until Monday is over. Answered checks stay. */
    fun addChecks(today: LocalDate) {
        val review = book.review(today.monday) ?: return
        if (review.checks != null && today != today.monday) return
        val answered = review.checks.orEmpty().filter { it.answer != null }
        val parts = parts()
        val due = parts.filter { part -> part.kind in ANSWERS && answered.none { it.id == part.id } }.mapNotNull { part ->
            val wearM = wear(part).wearM
            if (isDue(part, wearM)) check(part, wearM, parts) else null
        }
        book.save(review.copy(checks = answered + due))
    }

    /** Answers a check, on any day of its week (GEAR-6). */
    fun answer(reviewId: String, partId: String, reply: String, today: LocalDate) {
        val review = book.state.reviews.values.firstOrNull { it.id == reviewId }
        val check = review?.checks.orEmpty().firstOrNull { it.id == partId }
        if (review == null || check == null) throw Refusal("There is no such check.")
        val part = records.find<PartEntry>(partId)?.takeIf { !it.deleted }
        if (check.answer != null || part == null || today.monday.toString() != review.monday) throw Refusal("The review changed. Look at it again.")
        if (reply !in ANSWERS[part.kind].orEmpty()) throw Refusal("This part can't be answered like that.")
        if (reply == "discarded") {
            // Only the ID and the deletion mark stay (GEAR-6). The name and values are erased.
            val nothing = listOf("lifespan_m", "start_date", "brake_type", "checked_m").associateWith { JsonNull }
            records.save(Records.PART, partId, JsonObject(mapOf("deleted" to JsonPrimitive(true), "name" to JsonPrimitive(""), "start_m" to JsonPrimitive(0.0)) + nothing))
            for (one in book.state.reviews.values.filter { one -> one.checks.orEmpty().any { it.id == partId } }) {
                book.save(one.copy(checks = one.checks.orEmpty().filter { it.id != partId }))
            }
            return
        }
        val changed = if (reply == "good") {
            mapOf("checked_m" to JsonPrimitive(wear(part).wearM))
        } else {
            mapOf("start_m" to JsonPrimitive(0.0), "start_date" to JsonPrimitive(today.toString()), "checked_m" to JsonNull)
        }
        records.save(Records.PART, partId, JsonObject(changed))
        book.save(review.copy(checks = review.checks.orEmpty().map { if (it.id == partId) it.copy(answer = reply) else it }))
    }

    private companion object {
        /** Brakes are checked together with the tires and have no miles of their own. */
        val ANSWERS = mapOf("shoe" to listOf("good", "discarded"), "chain" to listOf("good", "replaced"), "tires" to listOf("good", "replaced"))
        val SHOE_SIGNS = listOf(
            "New aches that you only get in these shoes",
            "A worn outsole",
            "A midsole that is compressed or flat",
            "Deep creases in the foam",
            "A lean to one side when they stand on a table",
        )
        val TIRE_SIGNS = listOf(
            "A center that is flat or smooth",
            "Cuts, cracks or a bulge. Replace a tire with a bulge immediately",
            "Another color or threads showing through the rubber. Replace that tire immediately",
            "Flats more often than before",
        )
        const val GP5000_SIGN = "The two small holes in the middle of the tread. Once they are gone, the tire is worn out"
        const val INDICATOR_SIGN = "The wear indicators in the tread, if your tires have them. Once they are gone, the tire is worn out"
        val PAD_SIGNS = mapOf(
            "disc" to "Brake pads: replace them at 1 mm of pad material or less, without the metal plate, or with oil on them",
            "rim" to "Brake pads: replace them once their grooves are gone. Look at the rims for wear too",
        )
    }
}

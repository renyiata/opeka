package app.opeka.mobile.ui

import app.opeka.core.ride.EndReason
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.RideRow
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.json.Json

/** What can be entered in a log form, as typed. A missing field is blank. */
enum class Field {
    HOURS, MINUTES,

    /** "true" while hours and minutes are only the planned time (LOG-2). */
    TIME_ESTIMATED,
    DISTANCE, ELEVATION, HR, MAX_HR, HEAT, WATER, SHOE, RPE, RPE_REASON, RPE_CONFIRMED, STATUS, END_REASON, NOTES,
    CARBS, FLUIDS, SODIUM, FUEL_NOTES,

    /** The exercises of a strength workout, as JSON of [ExerciseInput]s. */
    SETS,
}

typealias LogInput = Map<Field, String>

/** A blank value removes the field. */
fun LogInput.with(field: Field, value: String?): LogInput = if (value.isNullOrEmpty()) this - field else this + (field to value)

/** A new rating needs a new reason (LOG-7, LOG-8). */
fun LogInput.withRpe(rpe: Int?) = with(Field.RPE, rpe?.toString()) - Field.RPE_REASON - Field.RPE_CONFIRMED

/** The unit for the distance of a sport (UI-15). */
fun distanceUnit(sport: LoggedSport) = if (sport == LoggedSport.SWIM) Shown.units.swim else Shown.units.road

fun distanceText(meters: Double, sport: LoggedSport) =
    distanceUnit(sport).fromStored(meters).short(if (sport == LoggedSport.SWIM) 0 else 2)

/** With its unit, for example "6.2 mi". */
fun distanceWithUnit(meters: Double, sport: LoggedSport) = "${distanceText(meters, sport)} ${distanceUnit(sport).label}"

fun elevationText(meters: Double) = Shown.units.climb.fromStored(meters).short(0)

fun fluidsText(milliliters: Int) = Shown.units.fluids.fromStored(milliliters.toDouble()).short(0)

/** At most this many decimals, without zeros at the end. */
private fun Double.short(decimals: Int): String =
    BigDecimal(this).setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

fun LoggedWorkout.toInput(): LogInput = inputOf(
    Field.HOURS to (minutes / 60).takeIf { it > 0 },
    Field.MINUTES to minutes % 60,
    Field.TIME_ESTIMATED to durationEstimated.takeIf { it == true },
    Field.DISTANCE to distanceM?.let { distanceText(it, sport) },
    Field.ELEVATION to elevationM?.let(::elevationText),
    Field.HR to avgHr,
    Field.MAX_HR to maxHr,
    Field.HEAT to heat,
    Field.WATER to water,
    Field.SHOE to shoeId,
    Field.RPE to rpe,
    Field.RPE_REASON to rpeReason,
    Field.RPE_CONFIRMED to rpeConfirmed,
    Field.STATUS to status,
    Field.END_REASON to endReason,
    Field.NOTES to notes,
    Field.CARBS to carbsG,
    Field.FLUIDS to fluidsMl?.let(::fluidsText),
    Field.SODIUM to sodiumMg,
    Field.FUEL_NOTES to fuelNotes,
    Field.SETS to exercises().takeIf { it.isNotEmpty() }?.map(ExerciseInput::of)?.asText(),
)

private val LoggedWorkout.minutes get() = (durationS + 30) / 60

fun RideAnswers.toInput(): LogInput = inputOf(
    Field.HR to avgHr,
    Field.MAX_HR to maxHr,
    Field.RPE to rpe,
    Field.RPE_REASON to rpeReason,
    Field.RPE_CONFIRMED to rpeConfirmed,
    Field.END_REASON to reason?.name?.lowercase(),
    Field.NOTES to notes,
    Field.CARBS to carbsG,
    Field.FLUIDS to fluidsMl?.let(::fluidsText),
    Field.SODIUM to sodiumMg,
    Field.FUEL_NOTES to fuelNotes,
)

private fun inputOf(vararg fields: Pair<Field, Any?>): LogInput =
    fields.mapNotNull { (field, value) -> value?.let { field to it.toString() } }.toMap()

/** Hours or minutes as typed. From then on the time is the user's, also if it is the planned one again (LOG-2). */
fun LogInput.withTime(field: Field, value: String?) = with(field, value) - Field.TIME_ESTIMATED

/** Null without hours and minutes, or if they are 0. */
fun LogInput.enteredSeconds(): Long? =
    (((this[Field.HOURS]?.toLongOrNull() ?: 0) * 60 + (this[Field.MINUTES]?.toLongOrNull() ?: 0)) * 60).takeIf { it > 0 }

/**
 * [shown] with what was entered, or null without a duration. A field that still says what [shown] said keeps its exact
 * stored value, because the display is rounded.
 */
fun LogInput.toLog(shown: LoggedWorkout): LoggedWorkout? {
    val before = shown.toInput()
    val same = this[Field.HOURS] == before[Field.HOURS] && this[Field.MINUTES] == before[Field.MINUTES]
    val seconds = if (same) shown.durationS else enteredSeconds() ?: return null
    val status = this[Field.STATUS] ?: RideRow.COMPLETED
    return shown.copy(
        durationS = seconds,
        durationEstimated = true.takeIf { same && Field.TIME_ESTIMATED in this },
        status = status,
        endReason = this[Field.END_REASON].takeIf { status == RideRow.PARTIAL },
        rpe = this[Field.RPE]?.toIntOrNull(),
        rpeReason = this[Field.RPE_REASON],
        rpeConfirmed = this[Field.RPE_CONFIRMED]?.toBoolean(),
        avgHr = positive(Field.HR),
        maxHr = positive(Field.MAX_HR),
        notes = text(Field.NOTES),
        distanceM = kept(Field.DISTANCE, before, shown.distanceM) { distanceUnit(shown.sport).toStored(it) },
        elevationM = kept(Field.ELEVATION, before, shown.elevationM) { Shown.units.climb.toStored(it) },
        heat = this[Field.HEAT],
        water = this[Field.WATER],
        shoeId = this[Field.SHOE],
        carbsG = this[Field.CARBS]?.toIntOrNull(),
        fluidsMl = kept(Field.FLUIDS, before, shown.fluidsMl) { Shown.units.fluids.toStored(it).roundToInt() },
        sodiumMg = this[Field.SODIUM]?.toIntOrNull(),
        fuelNotes = text(Field.FUEL_NOTES),
        setsJson = if (this[Field.SETS] == before[Field.SETS]) {
            shown.setsJson
        } else {
            exerciseInputs().map { it.toExercise() }.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) }
        },
    )
}

fun LogInput.toAnswers(shown: RideAnswers) = RideAnswers(
    rpe = this[Field.RPE]?.toIntOrNull(),
    avgHr = positive(Field.HR),
    maxHr = positive(Field.MAX_HR),
    notes = text(Field.NOTES),
    reason = EndReason.entries.find { it.name.lowercase() == this[Field.END_REASON] },
    rpeReason = this[Field.RPE_REASON],
    rpeConfirmed = this[Field.RPE_CONFIRMED]?.toBoolean(),
    carbsG = this[Field.CARBS]?.toIntOrNull(),
    fluidsMl = kept(Field.FLUIDS, shown.toInput(), shown.fluidsMl) { Shown.units.fluids.toStored(it).roundToInt() },
    sodiumMg = this[Field.SODIUM]?.toIntOrNull(),
    fuelNotes = text(Field.FUEL_NOTES),
)

private fun LogInput.text(field: Field) = this[field]?.trim()?.ifEmpty { null }

internal fun LogInput.positive(field: Field) = this[field]?.toIntOrNull()?.takeIf { it > 0 }

private fun <T> LogInput.kept(field: Field, before: LogInput, stored: T?, parse: (Double) -> T): T? =
    if (this[field] == before[field]) stored else this[field]?.toDoubleOrNull()?.let(parse)

/** Digits, and one decimal point if [decimals]. A comma counts as a point. */
fun numberTyped(typed: String, digits: Int, decimals: Boolean = false): String {
    if (!decimals) return typed.filter { it in '0'..'9' }.take(digits)
    val clean = typed.replace(',', '.').filter { it in '0'..'9' || it == '.' }
    val whole = clean.substringBefore('.').take(digits)
    return if ('.' in clean) "$whole.${clean.substringAfter('.').filter { it != '.' }.take(2)}" else whole
}

/** For a planned duration in a form. */
fun wholeMinutes(seconds: Long): Long = (seconds / 60.0).roundToLong()

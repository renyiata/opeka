package app.opeka.mobile.ui

import app.opeka.core.DisplayUnit
import app.opeka.core.load.durationText
import app.opeka.core.strength.WeightUnit
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.Stat.Type
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.WeightPhase
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** One box to type a number in. */
class NumberPart(val label: String, val digits: Int, val decimals: Boolean = false)


private const val INCHES = 12
private const val CM_PER_M = 100
private val metric get() = Shown.units.metric
private const val MINUTE = 60

/** Minutes and seconds in two boxes. */
fun minutesTyped(value: Double): List<String> = value.roundToLong().let { listOf("${it / MINUTE}", two(it % MINUTE)) }

/** In seconds. Null if it is blank or can't be right. */
fun minutesParsed(minutes: String, seconds: String): Double? {
    if (minutes.isEmpty() && seconds.isEmpty()) return null
    val (whole, rest) = listOf(minutes, seconds).map { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() ?: return null }
    return (whole * MINUTE + rest).takeIf { rest < MINUTE && it > 0 }
}

/** A swim pace is stored per 100 yards and a run pace per mile. This is the number of those in the shown unit. */
private val Type.paceFactor get() = when (this) {
    Type.SWIM_PACE -> DisplayUnit.YARDS.fromStored(Shown.units.swim.toStored(1.0))
    else -> DisplayUnit.MILES.fromStored(Shown.units.road.toStored(1.0))
}

/** The boxes of a number. Empty if it isn't one. */
fun Type.parts(unit: WeightUnit = Shown.units.weight): List<NumberPart> = when (this) {
    Type.DATE, Type.CHOICE, Type.NOTE -> emptyList()
    Type.HEIGHT -> if (metric) listOf(NumberPart("Centimeters", 3, decimals = true)) else listOf(NumberPart("Feet", 1), NumberPart("Inches", 2, decimals = true))
    Type.GIRTH -> listOf(NumberPart(if (metric) "Centimeters" else "Inches", 3, decimals = true))
    Type.WEIGHT -> listOf(NumberPart("Weight (${unit.label})", 3, decimals = true))
    Type.WATTS -> listOf(NumberPart("Watts", 4))
    Type.BPM -> listOf(NumberPart("bpm", 3))
    Type.SWIM_PACE, Type.RUN_PACE -> listOf(NumberPart("Minutes", 2), NumberPart("Seconds", 2))
    Type.SWIM_DISTANCE -> listOf(NumberPart(if (Shown.units.swim == DisplayUnit.METERS) "Meters" else "Yards", 5))
    Type.ROAD_DISTANCE -> listOf(NumberPart(if (metric) "Kilometers" else "Miles", 3, decimals = true))
    Type.DURATION -> listOf(NumberPart("Hours", 2), NumberPart("Minutes", 2), NumberPart("Seconds", 2))
    Type.LIMIT -> listOf(NumberPart("Hours", 2), NumberPart("Minutes", 2))
}

/** The text of the boxes for a stored value. */
fun Type.typed(value: Double): List<String> {
    val seconds = value.roundToLong()
    return when (this) {
        Type.DATE, Type.CHOICE, Type.NOTE -> emptyList()
        Type.HEIGHT -> if (metric) {
            listOf(centimeters(value))
        } else {
            val tenths = (DisplayUnit.FEET.fromStored(value) * INCHES * 10).roundToInt()
            listOf("${tenths / (INCHES * 10)}", plain(tenths % (INCHES * 10) / 10.0))
        }
        Type.GIRTH -> listOf(if (metric) centimeters(value) else plain((DisplayUnit.FEET.fromStored(value) * INCHES * 10).roundToInt() / 10.0))
        Type.WEIGHT -> listOf(plain(value))
        Type.WATTS, Type.BPM -> listOf("${value.roundToInt()}")
        Type.SWIM_PACE, Type.RUN_PACE -> minutesTyped(value * paceFactor)
        Type.SWIM_DISTANCE -> listOf("${Shown.units.swim.fromStored(value).roundToInt()}")
        Type.ROAD_DISTANCE -> listOf(plain(BigDecimal(Shown.units.road.fromStored(value)).setScale(2, RoundingMode.HALF_UP).toDouble()))
        Type.DURATION -> listOf("${seconds / 3600}", two(seconds / MINUTE % MINUTE), two(seconds % MINUTE))
        Type.LIMIT -> listOf("${seconds / 3600}", two(seconds / MINUTE % MINUTE))
    }
}

/** Null if it is blank or can't be right. If nothing was changed, [shown] keeps its exact value. */
fun Type.parse(typed: List<String>, shown: Double? = null): Double? {
    if (shown != null && typed == typed(shown)) return shown
    if (typed.all { it.isEmpty() }) return null
    // A blank box beside a filled one is zero, for example no hours.
    val numbers = typed.map { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() ?: return null }
    val value = when (this) {
        Type.DATE, Type.CHOICE, Type.NOTE -> return null
        Type.HEIGHT -> when {
            metric -> numbers[0] / CM_PER_M
            numbers[1] >= INCHES -> return null
            else -> DisplayUnit.FEET.toStored(numbers[0] + numbers[1] / INCHES)
        }
        Type.GIRTH -> if (metric) numbers[0] / CM_PER_M else DisplayUnit.FEET.toStored(numbers[0] / INCHES)
        Type.WEIGHT, Type.WATTS, Type.BPM -> numbers[0]
        Type.SWIM_PACE, Type.RUN_PACE -> (minutesParsed(typed[0], typed[1]) ?: return null) / paceFactor
        Type.SWIM_DISTANCE -> Shown.units.swim.toStored(numbers[0])
        Type.ROAD_DISTANCE -> Shown.units.road.toStored(numbers[0])
        Type.DURATION ->
            if (numbers[1] >= MINUTE || numbers[2] >= MINUTE) return null else (numbers[0] * MINUTE + numbers[1]) * MINUTE + numbers[2]
        Type.LIMIT -> if (numbers[1] >= MINUTE) return null else (numbers[0] * MINUTE + numbers[1]) * MINUTE
    }
    return value.takeIf { it > 0 || this == Type.LIMIT }
}

/** For example "5 ft 10 in", "1:50 per 100 yd" or "0:35:20". */
fun UserStat.shownText(): String {
    val type = stat?.type ?: return text ?: value?.let(::plain) ?: "Blank"
    val typed = value?.let(type::typed).orEmpty()
    return when (type) {
        Type.DATE -> text?.let { LocalDate.parse(it).asShortText() }
        Type.CHOICE -> text?.let { stat?.choices?.toMap()?.get(it) ?: it }
        Type.NOTE -> text
        else -> if (typed.isEmpty()) {
            null
        } else {
            when (type) {
                Type.HEIGHT -> if (metric) "${typed[0]} cm" else "${typed[0]} ft ${typed[1]} in"
                Type.GIRTH -> "${typed[0]} ${if (metric) "cm" else "in"}"
                Type.WEIGHT -> weightText(checkNotNull(value), unit)
                Type.WATTS -> "${typed[0]} W"
                Type.BPM -> "${typed[0]} bpm"
                Type.SWIM_PACE -> "${typed.joinToString(":")} per 100 ${Shown.units.swim.label}"
                Type.RUN_PACE -> "${typed.joinToString(":")} per ${Shown.units.road.label}"
                Type.SWIM_DISTANCE -> "${typed[0]} ${Shown.units.swim.label}"
                Type.ROAD_DISTANCE -> "${typed[0]} ${Shown.units.road.label}"
                Type.LIMIT -> if (value == 0.0) "No time" else durationText(checkNotNull(value).roundToLong())
                else -> typed.joinToString(":")
            }
        }
    } ?: "Blank"
}

fun WeightPhase.shownText(): String {
    val change = weeklyChange?.let { ", ${weightText(it, unit)} per week" }.orEmpty()
    return "${kind.replaceFirstChar { it.uppercase() }}$change"
}

fun WeightPhase.datesText() = "${first.asShortText()} to ${last.asShortText()}"

private fun centimeters(meters: Double) = plain((meters * CM_PER_M * 10).roundToInt() / 10.0)

private fun two(value: Long) = "%02d".format(value)

/** For example "1:05:20". */
fun clockText(seconds: Long) = Type.DURATION.typed(seconds.toDouble()).joinToString(":")

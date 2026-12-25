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

val GENDERS = listOf("female" to "Female", "male" to "Male", "other" to "Other")

private const val INCHES = 12
private const val MINUTE = 60

/** The boxes of a number. Empty if it isn't one. */
fun Type.parts(unit: WeightUnit = WeightUnit.LB): List<NumberPart> = when (this) {
    Type.DATE, Type.CHOICE, Type.NOTE -> emptyList()
    Type.HEIGHT -> listOf(NumberPart("Feet", 1), NumberPart("Inches", 2, decimals = true))
    Type.INCHES -> listOf(NumberPart("Inches", 3, decimals = true))
    Type.WEIGHT -> listOf(NumberPart("Weight (${unit.label})", 3, decimals = true))
    Type.WATTS -> listOf(NumberPart("Watts", 4))
    Type.BPM -> listOf(NumberPart("bpm", 3))
    Type.SWIM_PACE, Type.RUN_PACE -> listOf(NumberPart("Minutes", 2), NumberPart("Seconds", 2))
    Type.YARDS -> listOf(NumberPart("Yards", 5))
    Type.MILES -> listOf(NumberPart("Miles", 3, decimals = true))
    Type.DURATION -> listOf(NumberPart("Hours", 2), NumberPart("Minutes", 2), NumberPart("Seconds", 2))
    Type.LIMIT -> listOf(NumberPart("Hours", 2), NumberPart("Minutes", 2))
}

/** What the boxes say for a stored value. */
fun Type.typed(value: Double): List<String> {
    val seconds = value.roundToLong()
    return when (this) {
        Type.DATE, Type.CHOICE, Type.NOTE -> emptyList()
        Type.HEIGHT -> {
            val tenths = (DisplayUnit.FEET.fromStored(value) * INCHES * 10).roundToInt()
            listOf("${tenths / (INCHES * 10)}", plain(tenths % (INCHES * 10) / 10.0))
        }
        Type.INCHES -> listOf(plain((DisplayUnit.FEET.fromStored(value) * INCHES * 10).roundToInt() / 10.0))
        Type.WEIGHT -> listOf(plain(value))
        Type.WATTS, Type.BPM -> listOf("${value.roundToInt()}")
        Type.SWIM_PACE, Type.RUN_PACE -> listOf("${seconds / MINUTE}", two(seconds % MINUTE))
        Type.YARDS -> listOf("${DisplayUnit.YARDS.fromStored(value).roundToInt()}")
        Type.MILES -> listOf(plain(BigDecimal(DisplayUnit.MILES.fromStored(value)).setScale(2, RoundingMode.HALF_UP).toDouble()))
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
        Type.HEIGHT -> if (numbers[1] >= INCHES) return null else DisplayUnit.FEET.toStored(numbers[0] + numbers[1] / INCHES)
        Type.INCHES -> DisplayUnit.FEET.toStored(numbers[0] / INCHES)
        Type.WEIGHT, Type.WATTS, Type.BPM -> numbers[0]
        Type.SWIM_PACE, Type.RUN_PACE -> if (numbers[1] >= MINUTE) return null else numbers[0] * MINUTE + numbers[1]
        Type.YARDS -> DisplayUnit.YARDS.toStored(numbers[0])
        Type.MILES -> DisplayUnit.MILES.toStored(numbers[0])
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
        Type.CHOICE -> text?.let { GENDERS.toMap()[it] ?: it }
        Type.NOTE -> text
        else -> if (typed.isEmpty()) {
            null
        } else {
            when (type) {
                Type.HEIGHT -> "${typed[0]} ft ${typed[1]} in"
                Type.INCHES -> "${typed[0]} in"
                Type.WEIGHT -> weightText(checkNotNull(value), unit)
                Type.WATTS -> "${typed[0]} W"
                Type.BPM -> "${typed[0]} bpm"
                Type.SWIM_PACE -> "${typed.joinToString(":")} per 100 yd"
                Type.RUN_PACE -> "${typed.joinToString(":")} per mi"
                Type.YARDS -> "${typed[0]} yd"
                Type.MILES -> "${typed[0]} mi"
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

private fun two(value: Long) = "%02d".format(value)

/** For example "1:05:20". */
fun clockText(seconds: Long) = Type.DURATION.typed(seconds.toDouble()).joinToString(":")

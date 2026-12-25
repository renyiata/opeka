package app.opeka.core.planning

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.floor

/** Exactly as Python rounds: half to even, from the exact value of the number. Both planners must agree. */
internal fun Double.rounded(digits: Int = 0): Double = BigDecimal(this).setScale(digits, RoundingMode.HALF_EVEN).toDouble()

/** Without ".0". */
internal fun Double.shown(): String = if (this == floor(this)) toLong().toString() else toString()

internal val LocalDate.monday: LocalDate get() = with(DayOfWeek.MONDAY)

/** From 0 for Monday. */
internal val LocalDate.weekday: Int get() = dayOfWeek.value - 1

internal fun daysBetween(first: LocalDate, second: LocalDate): Int = ChronoUnit.DAYS.between(first, second).toInt()

internal val DAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
internal val ENDURANCE = listOf("swim", "bike", "run")
internal val SPORTS = ENDURANCE + "strength"

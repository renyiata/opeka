package app.opeka.core.planning

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.floor
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Exactly as Python rounds: half to even, from the exact value of the number. Both planners must agree. */
internal fun Double.rounded(digits: Int = 0): Double = BigDecimal(this).setScale(digits, RoundingMode.HALF_EVEN).toDouble()

/** Without ".0". */
internal fun Double.shown(): String = if (this == floor(this)) toLong().toString() else toString()

/** Six digits at most, without zeros at the end. */
internal fun Double.short(digits: Int = 6): String =
    if (this == 0.0) "0" else BigDecimal(this).round(MathContext(digits, RoundingMode.HALF_EVEN)).stripTrailingZeros().toPlainString()

/** With exactly this many digits after the point. */
internal fun Double.fixed(digits: Int): String = BigDecimal(this).setScale(digits, RoundingMode.HALF_EVEN).toPlainString()

internal fun Double.whole(): Long = rounded().toLong()

internal fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else sum() / size

/** For example March 8. */
internal fun LocalDate.shown(): String = "${month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} $dayOfMonth"

/** As an ISO date. */
typealias Day = @Serializable(DaySerializer::class) LocalDate

object DaySerializer : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("app.opeka.Day", PrimitiveKind.STRING)
    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())
}

internal val LocalDate.monday: LocalDate get() = with(DayOfWeek.MONDAY)

/** From 0 for Monday. */
internal val LocalDate.weekday: Int get() = dayOfWeek.value - 1

internal fun daysBetween(first: LocalDate, second: LocalDate): Int = ChronoUnit.DAYS.between(first, second).toInt()

internal val DAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
internal val ENDURANCE = listOf("swim", "bike", "run")
internal val SPORTS = ENDURANCE + "strength"

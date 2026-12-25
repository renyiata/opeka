package app.opeka.core

/** Stored in meters and milliliters, shown and entered in the units I use. */
enum class DisplayUnit(val label: String, private val inStored: Double) {
    YARDS("yd", 0.9144),
    MILES("mi", 1609.344),
    FEET("ft", 0.3048),
    FLUID_OUNCES("fl oz", 29.5735295625),
    ;

    fun toStored(value: Double): Double = value * inStored

    fun fromStored(value: Double): Double = value / inStored
}

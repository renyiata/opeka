package app.opeka.core

/** Units for display and entry. Values are stored in meters and milliliters. */
enum class DisplayUnit(val label: String, private val inStored: Double) {
    YARDS("yd", 0.9144),
    MILES("mi", 1609.344),
    FEET("ft", 0.3048),
    FLUID_OUNCES("fl oz", 29.5735295625),
    METERS("m", 1.0),
    KILOMETERS("km", 1000.0),
    MILLILITERS("ml", 1.0),
    ;

    fun toStored(value: Double): Double = value * inStored

    fun fromStored(value: Double): Double = value / inStored
}

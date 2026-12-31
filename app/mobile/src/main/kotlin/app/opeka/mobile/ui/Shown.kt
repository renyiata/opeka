package app.opeka.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.opeka.core.DisplayUnit
import app.opeka.core.strength.WeightUnit
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.UserStat
import java.time.LocalDate
import java.util.Locale

/** The units for display and entry (UI-15). Stored values never change with them. */
data class UnitChoice(val metric: Boolean = false, val pool: String = Stat.YARD_POOL) {
    /** A pool has its own unit, and open water goes with it. */
    val swim = if (pool == Stat.YARD_POOL) DisplayUnit.YARDS else DisplayUnit.METERS

    /** For rides and runs. */
    val road = if (metric) DisplayUnit.KILOMETERS else DisplayUnit.MILES
    val climb = if (metric) DisplayUnit.METERS else DisplayUnit.FEET
    val fluids = if (metric) DisplayUnit.MILLILITERS else DisplayUnit.FLUID_OUNCES

    /** For a new weight. One that is saved keeps the unit it was entered in. */
    val weight = if (metric) WeightUnit.KG else WeightUnit.LB
    val roadName = if (metric) "kilometers" else "miles"

    fun toStats(day: LocalDate) = listOf(
        UserStat(Stat.UNITS.wire, day.toString(), text = if (metric) Stat.METRIC else Stat.US),
        UserStat(Stat.POOL.wire, day.toString(), text = pool),
    )

    companion object {
        /** For a new device, from the region of the phone. */
        fun ofRegion(locale: Locale) = if (locale.country in US_UNITS) UnitChoice() else UnitChoice(metric = true, pool = Stat.METER_POOL)

        /** The United States, Liberia and Myanmar. Also used without a region, because nothing else is known. */
        private val US_UNITS = setOf("US", "LR", "MM", "")
    }
}

/** Null if the user never chose. Then miles and yards apply. */
val LogUi.unitChoice: UnitChoice? get() {
    val (units, pool) = listOf(Stat.UNITS, Stat.POOL).map { history(it).lastOrNull()?.record?.text }
    return if (units == null && pool == null) null else UnitChoice(units == Stat.METRIC, pool ?: Stat.YARD_POOL)
}

/** The units in use. [OpekaApp] keeps them up to date, and whatever reads them is drawn again after a change. */
object Shown {
    var units by mutableStateOf(UnitChoice())
}

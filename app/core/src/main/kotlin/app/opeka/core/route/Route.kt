package app.opeka.core.route

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The road of a workout, as the 3D view draws it (VIEW-5 to VIEW-7). Every place on it is in meters from the start of
 * the ride. It holds no watts, FTP or names (VIEW-3).
 */
@Serializable
data class Route(
    /** The version of the [RouteGenerator] that made it. */
    val version: Int,
    val seed: Int,
    val speedMps: Double,
    /** Where the known road begins. 0, unless the first steps of an old ride are unknown. */
    val fromM: Double,
    val endM: Double,
    /** Null if it is unknown. */
    val startM: Double?,
    /** Null while a test has no fixed end. */
    val finishM: Double?,
    /** Slope in %. It changes evenly from each point to the next one. */
    val slopes: List<RoutePoint>,
    /** Direction in degrees. It eases from each point to the next one. */
    val headings: List<RoutePoint>,
    /** From each point on, the scenery is of this kind. */
    val scenery: List<RoutePoint>,
    /** Where each hard interval begins. */
    val intervals: List<Double>,
) {
    /** Slope in % at a place on the road. */
    fun slopeAt(m: Double): Double {
        val next = slopes.indexOfFirst { it.m > m }
        if (next == 0) return slopes.first().value
        if (next < 0) return slopes.last().value
        val (a, b) = slopes[next - 1] to slopes[next]
        return a.value + (b.value - a.value) * (m - a.m) / (b.m - a.m)
    }

    fun toJson(): String = Json.encodeToString(this)
}

@Serializable
data class RoutePoint(val m: Double, val value: Double)

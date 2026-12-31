package app.opeka.core.route

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The visual defaults of the 3D view, from view.json. `world/` reads the same file. None of them is a training value. */
@Serializable
data class ViewConfig(
    val slope: Slope,
    /** How long a change of slope takes where two stretches meet. */
    val joinSeconds: Double,
    val speedMps: Double,
    /** How far ahead the road is drawn. */
    val viewM: Double,
    val bends: Bends,
    val scenery: Scenery,
    val onTarget: OnTarget,
    /** The standard screen comes back if the view has not started by then (VIEW-4). */
    val startLimitSeconds: Int,
) {
    /** The slopes of the road (VIEW-6). */
    @Serializable
    data class Slope(val levelAtPct: Double, val perPct: Double, val min: Double, val max: Double) {
        /** Slope in % for a target in % of FTP, after the intensity adjustment. */
        fun of(pct: Double): Double = ((pct - levelAtPct) * perPct).coerceIn(min, max)
    }

    @Serializable
    data class Bends(val minM: Double, val maxM: Double, val maxDeg: Double, val straightPart: Double)

    /** The scenery (VIEW-11). */
    @Serializable
    data class Scenery(val minMinutes: Double, val maxMinutes: Double, val kinds: Int)

    /** How the view shows that the rider holds the target (VIEW-10). */
    @Serializable
    data class OnTarget(val withinPct: Double, val seconds: Int)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        val DEFAULT: ViewConfig by lazy {
            val file = checkNotNull(ViewConfig::class.java.getResourceAsStream("/app/opeka/core/route/view.json")) { "view.json is missing" }
            JSON.decodeFromString(file.use { it.readBytes().decodeToString() })
        }
    }
}

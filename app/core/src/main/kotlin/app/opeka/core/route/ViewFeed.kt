package app.opeka.core.route

import app.opeka.core.ride.RideState
import app.opeka.core.ride.RideStatus
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** VIEW-12 */
enum class TimeOfDay {
    DAWN,
    MIDDAY,
    SUNSET,
    NIGHT,
    ;

    /** As it is stored and sent. */
    val wire = name.lowercase()

    companion object {
        fun of(wire: String): TimeOfDay? = entries.find { it.wire == wire }
    }
}

/** What the app sends to the 3D view. Nothing else, so no watts, FTP, heart rate or name can reach it (VIEW-3). */
@Serializable
internal sealed interface ToView {
    @Serializable
    @SerialName("world")
    data class World(val time: String) : ToView

    @Serializable
    @SerialName("route")
    data class Road(val route: Route) : ToView

    @Serializable
    @SerialName("state")
    data class State(val m: Double, val moving: Boolean, val onTarget: Boolean) : ToView
}

/** What the view may send back (VIEW-2). */
sealed interface FromView {
    data object Ready : FromView

    data object Failed : FromView

    data class Performance(val fps: Int, val slowestMs: Int) : FromView

    companion object {
        @Serializable
        private data class Raw(val type: String, val reason: String? = null, val fps: Int? = null, val slowestMs: Int? = null)

        /** Null for anything that is not in the list. */
        fun read(json: String?): FromView? {
            if (json == null || json.length > LONGEST) return null
            val raw = try {
                Json.decodeFromString<Raw>(json)
            } catch (_: IllegalArgumentException) { // Includes SerializationException
                return null
            }
            return when (raw.type) {
                "ready" -> Ready
                "error" -> Failed
                "performance" -> if (raw.fps != null && raw.slowestMs != null) Performance(raw.fps, raw.slowestMs) else null
                else -> null
            }
        }

        private const val LONGEST = 500
    }
}

/** Turns the state of a ride into messages for the 3D view. It only reads: nothing here can reach the engine (VIEW-2). */
class ViewFeed(private val seed: Int, time: TimeOfDay, private val generator: RouteGenerator = RouteGenerator()) {
    private val onTarget = OnTarget()
    private var time: TimeOfDay = time
    private var sentTime: TimeOfDay? = null
    private var sentRoute: Route? = null

    fun changeTime(to: TimeOfDay) {
        time = to
    }

    /** What to send for this state. [nowMs] must never go backwards. */
    fun messages(ride: RideState, nowMs: Long): List<String> = buildList {
        if (sentTime != time) add(ToView.World(time.wire))
        sentTime = time
        val position = ride.position
        if (position == null || ride.steps.isEmpty()) return@buildList
        // A ramp test is always ridden as planned.
        val route = generator.route(ride.steps, position, if (ride.isTest || ride.byFeel) 100 else ride.intensityPercent, seed)
        if (route != sentRoute) add(ToView.Road(route))
        sentRoute = route
        add(ToView.State((generator.metersAt(position) * 1000).roundToLong() / 1000.0, ride.clockRuns, onTarget.isOn(ride, nowMs)))
    }.map { Json.encodeToString<ToView>(it) }
}

/** VIEW-10: the average power of the last seconds is close to the target. Missing power means no. */
internal class OnTarget(private val config: ViewConfig.OnTarget = ViewConfig.DEFAULT.onTarget) {
    private class Reading(val atMs: Long, val watts: Int)

    private val readings = ArrayDeque<Reading>()

    fun isOn(ride: RideState, nowMs: Long): Boolean {
        val watts = ride.readings?.powerWatts
        val target = ride.plannedWatts
        // While resistance is released or returns, the target is not the planned one.
        if (ride.status != RideStatus.RIDING || watts == null || target == null || target <= 0) {
            readings.clear()
            return false
        }
        readings += Reading(nowMs, watts)
        val fromMs = nowMs - config.seconds * 1000L
        // The newest one from before counts until the next one.
        while (readings.size > 1 && readings[1].atMs <= fromMs) readings.removeFirst()
        if (readings.first().atMs > fromMs) return false
        val average = readings.mapIndexed { index, reading ->
            val untilMs = readings.getOrNull(index + 1)?.atMs ?: nowMs
            reading.watts.toDouble() * (untilMs - maxOf(reading.atMs, fromMs))
        }.sum() / (nowMs - fromMs)
        return abs(average - target) <= target * config.withinPct / 100
    }
}

package app.opeka.core.route

import app.opeka.core.ride.RideState
import app.opeka.core.ride.RideStatus
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.random.Random
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The times of day (VIEW-12). */
enum class TimeOfDay {
    DAWN,
    MIDDAY,
    SUNSET,
    DUSK,
    NIGHT,
    ;

    /** The name used in storage and messages. */
    val wire = name.lowercase()

    companion object {
        fun of(wire: String): TimeOfDay? = entries.find { it.wire == wire }
    }
}

/** The weather (VIEW-12). */
enum class Weather {
    CLEAR,
    CLOUDY,
    FOG,
    RAIN,
    SNOW,
    ;

    /** The name used in storage and messages. */
    val wire = name.lowercase()

    companion object {
        fun of(wire: String): Weather? = entries.find { it.wire == wire }
    }
}

private val DAY_AND_NIGHT = listOf(TimeOfDay.DAWN, TimeOfDay.MIDDAY, TimeOfDay.SUNSET, TimeOfDay.NIGHT)

/**
 * The worlds (VIEW-11), with the times of day and the weather that each allows (VIEW-12). The page has the same list in
 * themes.ts.
 */
enum class WorldTheme(val label: String, val times: List<TimeOfDay> = DAY_AND_NIGHT, val weathers: List<Weather> = Weather.entries) {
    MOUNTAIN("Mountain"),
    COAST("Sunset coast", listOf(TimeOfDay.SUNSET, TimeOfDay.DUSK), listOf(Weather.CLEAR, Weather.CLOUDY, Weather.FOG)),
    FOREST("Forest"),
    KART("Cartoon kart"),
    PLATFORMER("Retro platformer"),
    NEON("Neon city", listOf(TimeOfDay.NIGHT), listOf(Weather.CLEAR, Weather.FOG, Weather.RAIN)),
    CITY("City"),
    PLAINS("Plains"),
    ;

    /** The name used in storage and messages. */
    val wire = name.lowercase()

    companion object {
        /** Rides from before there were themes, and those of a newer version, get the first one. */
        fun of(wire: String?): WorldTheme = entries.find { it.wire == wire } ?: MOUNTAIN

        /** Never the same twice in a row. */
        fun next(last: String?, random: Random): WorldTheme = entries.filter { it.wire != last }.random(random)
    }
}

/** How much the 3D view draws at most (VIEW-14). What each means is in `world/src/options.ts`. */
enum class ViewPreset {
    LOW,
    HIGH,
    ;

    val wire = name.lowercase()

    companion object {
        fun of(wire: String?): ViewPreset? = entries.find { it.wire == wire }

        /** High is made for the tablet. A phone, if it ever shows the view, gets Low. */
        fun defaultFor(smallestWidthDp: Int) = if (smallestWidthDp >= 600) HIGH else LOW
    }
}

/** Parts of the picture that can be turned off to find out what they cost. `world/src/options.ts` has the same list. */
enum class ViewToggle(val title: String) {
    CAP("Limit of 60 pictures per second"),
    AO("Soft shadows in corners"),
    BLOBS("Dark spots under trees and buildings"),
    SKIES("Colored skies"),
    HAZE("Haze and colors of each world"),
    LIGHTS("Light around lamps"),
    GROUND("Drawn ground"),
    CUE("On-target effect"),
    ;

    val wire = name.lowercase()
}

/** The user's choices for the 3D view in Settings. */
data class ViewSetup(val preset: ViewPreset, val off: Set<ViewToggle> = emptySet())

/** How the world looks. [leastReduction] is how much detail to leave out at least, 0 to 4, because the tablet is warm (VIEW-14). */
data class WorldLook(val theme: WorldTheme, val time: TimeOfDay, val weather: Weather = Weather.CLEAR, val leastReduction: Int = 0, val setup: ViewSetup = ViewSetup(ViewPreset.HIGH))

/** What the app sends to the 3D view. Nothing else, so no watts, FTP, heart rate or name can reach it (VIEW-3). */
@Serializable
internal sealed interface ToView {
    @Serializable
    @SerialName("world")
    data class World(val theme: String, val time: String, val weather: String, val least: Int, val preset: String, val off: List<String>) : ToView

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

    /**
     * Values of the last seconds. Null where the view didn't send one. [gpuMs] is null where the web view can't measure
     * it.
     */
    data class Performance(
        val fps: Int,
        val slowestMs: Int,
        val cpuMs: Double? = null,
        val slowestCpuMs: Int? = null,
        val gpuMs: Double? = null,
        /** 0 is all detail, 4 the least. */
        val level: Int? = null,
        val width: Int? = null,
        val height: Int? = null,
        val refreshHz: Int? = null,
        val calls: Int? = null,
        val triangles: Int? = null,
    ) : FromView

    companion object {
        @Serializable
        private data class Raw(
            val type: String, val reason: String? = null, val fps: Int? = null, val slowestMs: Int? = null, val cpuMs: Double? = null,
            val slowestCpuMs: Int? = null, val gpuMs: Double? = null, val level: Int? = null, val width: Int? = null, val height: Int? = null,
            val refreshHz: Int? = null, val calls: Int? = null, val triangles: Int? = null,
        )

        /** Null for anything that is not in the list. */
        fun read(json: String?): FromView? {
            if (json == null || json.length > LONGEST) return null
            val raw = try {
                Json.decodeFromString<Raw>(json)
            } catch (_: IllegalArgumentException) { // SerializationException is one of these.
                return null
            }
            return when (raw.type) {
                "ready" -> Ready
                "error" -> Failed
                "performance" -> if (raw.fps != null && raw.slowestMs != null) raw.run { Performance(raw.fps, raw.slowestMs, cpuMs, slowestCpuMs, gpuMs, level, width, height, refreshHz, calls, triangles) } else null
                else -> null
            }
        }

        private const val LONGEST = 500
    }
}

/** Turns the state of a ride into messages for the 3D view. It only reads: nothing here can reach the engine (VIEW-2). */
class ViewFeed(
    private val seed: Int,
    private var look: WorldLook,
    private val onTarget: OnTarget = OnTarget(),
    private val generator: RouteGenerator = RouteGenerator(),
) {
    private var sentLook: WorldLook? = null
    private var sentRoute: Route? = null

    fun change(to: WorldLook) {
        look = to
    }

    /** What to send for this state. [nowMs] must never go backwards. */
    fun messages(ride: RideState, nowMs: Long): List<String> = buildList {
        if (sentLook != look) add(ToView.World(look.theme.wire, look.time.wire, look.weather.wire, look.leastReduction, look.setup.preset.wire, look.setup.off.sorted().map { it.wire }))
        sentLook = look
        val position = ride.position
        if (position == null || ride.steps.isEmpty()) return@buildList
        // A ramp test is always ridden as planned.
        val route = generator.route(ride.steps, position, if (ride.isTest || ride.byFeel) 100 else ride.intensityPercent, seed)
        if (route != sentRoute) add(ToView.Road(route))
        sentRoute = route
        add(ToView.State((generator.metersAt(position) * 1000).roundToLong() / 1000.0, ride.clockRuns, onTarget.isOn(ride, nowMs)))
    }.map { Json.encodeToString<ToView>(it) }
}

/**
 * The average power of the last seconds is close to the target (VIEW-10). Missing power means no. It belongs to the
 * ride and not to the view, so it continues while the standard screen is shown.
 */
class OnTarget(private val config: ViewConfig.OnTarget = ViewConfig.DEFAULT.onTarget) {
    private class Reading(val atMs: Long, val watts: Int)

    private val readings = ArrayDeque<Reading>()

    /** Call it for every state of the ride. */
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

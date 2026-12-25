package app.opeka.core.route

import app.opeka.core.ride.WorkoutClock
import app.opeka.core.ride.WorkoutPosition
import app.opeka.core.workout.Role
import app.opeka.core.workout.SampleWorkouts
import app.opeka.core.workout.WorkoutStep
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Invented rides for the browser preview. `world/` checks its own generator against the roads in them, so both stay the
 * same. To write the file again: `OPEKA_WRITE_SAMPLES=1 ./gradlew :core:test --tests '*SampleRoutesTest'`.
 */
class SampleRoutesTest {
    private val file = File("../../world/preview/samples.json")

    private val workouts = SampleWorkouts.load().associate { it.name to it.expand() } + mapOf(
        "Short and hard" to listOf(WorkoutStep(Role.WARMUP, 300, 50.0, 80.0, null)) +
            List(16) { WorkoutStep(if (it % 2 == 0) Role.WORK else Role.RECOVER, 30, if (it % 2 == 0) 130.0 else 50.0, if (it % 2 == 0) 130.0 else 50.0, null) } +
            WorkoutStep(Role.COOLDOWN, 300, 60.0, 40.0, null),
        "Ramp test" to listOf(WorkoutStep(Role.WARMUP, 300, 50.0, 50.0, null)) +
            List(18) { WorkoutStep(Role.TEST, 60, 50.0 + 6 * it, 50.0 + 6 * it, null) } +
            WorkoutStep(Role.COOLDOWN, 300, 50.0, 40.0, null),
        "No warmup" to listOf(WorkoutStep(Role.STEADY, 600, 65.0, 65.0, null), WorkoutStep(Role.STEADY, 600, 75.0, 75.0, null)),
    )

    private val moments = listOf<Pair<Int, (WorkoutClock) -> Unit>>(
        100 to {},
        100 to { it.advance(200_000); it.skip(); it.advance(45_000) },
        110 to { it.advance(100_000); it.extend(); it.advance(90_000); it.extend(); it.advance(7_250) },
        85 to { it.advance(1_000_000); it.skip(); it.skip() },
    )

    @Test
    fun `the samples of the preview are up to date`() {
        val samples = buildJsonObject {
            putJsonArray("samples") {
                workouts.entries.forEachIndexed { number, (name, steps) ->
                    moments.forEachIndexed { index, (intensity, ride) ->
                        val clock = WorkoutClock(steps).also(ride)
                        val seed = 1_000 * number - 77 * index
                        addJsonObject {
                            put("name", name)
                            putJsonArray("steps") {
                                steps.forEach { addJsonObject { put("role", it.role.name); put("seconds", it.seconds); put("fromPct", it.fromPct); put("toPct", it.toPct) } }
                            }
                            put("position", COMPLETE.encodeToJsonElement(WorkoutPosition.serializer(), clock.position))
                            put("intensity", intensity)
                            put("seed", seed)
                            put("route", Json.encodeToJsonElement(Route.serializer(), RouteGenerator().route(steps, clock.position, intensity, seed)))
                        }
                    }
                }
            }
        }
        if (System.getenv("OPEKA_WRITE_SAMPLES") != null) {
            file.parentFile.mkdirs()
            file.writeText(Json.encodeToString<JsonElement>(samples) + "\n")
        }
        assertEquals(samples, Json.parseToJsonElement(file.readText()))
    }

    private companion object {
        /** TypeScript doesn't know Kotlin's default values. */
        val COMPLETE = Json { encodeDefaults = true }
    }
}

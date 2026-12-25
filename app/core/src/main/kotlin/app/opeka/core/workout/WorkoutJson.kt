package app.opeka.core.workout

import kotlinx.serialization.json.Json

/** The file is not a workout this app can run. The message says why. */
class InvalidWorkoutException(message: String, cause: Throwable) : Exception(message, cause)

object WorkoutJson {
    // Strict on purpose: an unknown field may change what the workout means.
    private val json = Json

    /** @throws InvalidWorkoutException if the text is not a valid workout */
    fun parse(text: String): Workout =
        try {
            json.decodeFromString<Workout>(text)
        } catch (e: IllegalArgumentException) {
            // Covers both malformed JSON and the checks in Workout.
            throw InvalidWorkoutException(e.message ?: "The workout file is not valid", e)
        }

    fun write(workout: Workout): String = json.encodeToString(workout)
}

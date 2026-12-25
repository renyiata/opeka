package app.opeka.core.workout

/** Invented rides, only for tests. */
object SampleWorkouts {
    private val files = listOf(
        "endurance-45.json",
        "endurance-60.json",
        "sample-threshold-3x10.json",
    )

    fun load(): List<Workout> = files.map { file ->
        val stream = checkNotNull(javaClass.getResourceAsStream("/app/opeka/core/workout/$file")) {
            "Sample workout $file is missing"
        }
        WorkoutJson.parse(stream.use { it.readBytes().decodeToString() })
    }
}

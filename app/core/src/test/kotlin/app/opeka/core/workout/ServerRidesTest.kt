package app.opeka.core.workout

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// SYS-5, UI-7: server/tests/test_season.py writes the file, with one ride of each kind in a season.
class ServerRidesTest {
    @Test
    fun `the app can read every ride of the plan`() {
        val rides = Json.parseToJsonElement(File("../../scenarios/rides.json").readText()).jsonObject
        assertTrue(rides.size > 8)
        rides.forEach { (name, ride) -> assertEquals(name, WorkoutJson.parse(ride.toString()).name) }
    }
}

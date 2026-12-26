package app.opeka.mobile.world

import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Test

class WarmthTest {
    // VIEW-14
    @Test
    fun `the warmer the tablet, the less detail`() {
        val levels = listOf(
            PowerManager.THERMAL_STATUS_NONE, PowerManager.THERMAL_STATUS_LIGHT, PowerManager.THERMAL_STATUS_MODERATE,
            PowerManager.THERMAL_STATUS_SEVERE, PowerManager.THERMAL_STATUS_SHUTDOWN,
        )
        assertEquals(listOf(0, 1, 2, 4, 4), levels.map(::reductionFor))
    }
}

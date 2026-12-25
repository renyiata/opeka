package app.opeka.core.workout

import org.junit.Assert.assertEquals
import org.junit.Test

class FtpTest {
    // RIDE-2: the threshold example in requirements section 7, at the sample FTP of 140 W.
    @Test
    fun `threshold example converts to the documented watts`() {
        assertEquals(133.0, percentOfFtpToWatts(95.0, 140), 1e-9)
        assertEquals(77.0, percentOfFtpToWatts(55.0, 140), 1e-9)
        assertEquals(70.0, percentOfFtpToWatts(50.0, 140), 1e-9)
        assertEquals(105.0, percentOfFtpToWatts(75.0, 140), 1e-9)
    }

    @Test
    fun `fractions of a watt are kept`() {
        assertEquals(85.4, percentOfFtpToWatts(61.0, 140), 1e-9)
    }
}

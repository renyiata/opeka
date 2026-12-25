package app.opeka.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UuidV7Test {
    @Test
    fun `it has the version, variant and time of RFC 9562`() {
        val id = uuidV7(unixMs = 0x017F22E279B0)
        assertEquals(7, id.version())
        assertEquals(2, id.variant())
        assertTrue(id.toString().startsWith("017f22e2-79b0-7"))
    }

    @Test
    fun `two IDs from the same millisecond differ, and later ones sort later`() {
        assertNotEquals(uuidV7(1_000), uuidV7(1_000))
        assertTrue(uuidV7(1_000).toString() < uuidV7(1_001).toString())
    }
}

package app.opeka.core.planning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibraryTest {
    // LIB-1, SYS-24
    @Test
    fun `the bundled library is the approved one`() {
        val library = Library.bundled()
        val source = File("../../library/rules.yaml").readText()
        assertEquals(Regex("(?m)^version: (.*)$").find(source)!!.groupValues[1], library.rules.version)
        assertEquals(FIRST_WEEK, library.rules.rules.milestones.values.keys.first())
        assertTrue(library.items.values.all { it.steps.isNotEmpty() || it.test != null || it.parts.isNotEmpty() })
    }

    // LIB-7: a plan keeps the library it was made with
    @Test
    fun `a stored library is read as it was`() {
        val library = Library.bundled()
        assertEquals(library, Library.parse(library.toJson()))
    }

    private companion object {
        const val FIRST_WEEK = 1
    }
}

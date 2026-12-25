package app.opeka.core.backup

import app.opeka.core.backup.BackupException.Problem
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

// SYS-23
class BackupCryptTest {
    private val password = "invented words here".toCharArray()

    /** Random bytes can't be compressed, so this has three parts. */
    private val large = Random(1).nextBytes(2_500_000)

    private fun write(plain: ByteArray, rounds: Int = 10) =
        ByteArrayOutputStream().also { BackupCrypt.write(plain.inputStream(), it, password, rounds) }.toByteArray()

    private fun read(file: ByteArray, with: CharArray = password) =
        ByteArrayOutputStream().also { BackupCrypt.read(file.inputStream(), it, with) }.toByteArray()

    private fun problem(file: ByteArray, with: CharArray = password) =
        assertThrows(BackupException::class.java) { read(file, with) }.problem

    @Test
    fun `what was written comes back`() {
        listOf(ByteArray(0), byteArrayOf(7), Random(2).nextBytes(1 shl 20), large).forEach { assertArrayEquals(it, read(write(it))) }
        assertArrayEquals("with the real number of rounds", byteArrayOf(7), read(ByteArrayOutputStream().also { BackupCrypt.write(byteArrayOf(7).inputStream(), it, password) }.toByteArray()))
    }

    @Test
    fun `nothing readable is in the file, and no two files are the same`() {
        val plain = "invented workout ".repeat(100).toByteArray()
        val file = write(plain)
        assertFalse("invented" in String(file, Charsets.ISO_8859_1))
        assertFalse(file.contentEquals(write(plain)))
    }

    @Test
    fun `a wrong password opens nothing`() = assertEquals(Problem.WRONG_PASSWORD, problem(write(large), "another invented one".toCharArray()))

    @Test
    fun `any change to the file is noticed`() {
        val file = write(large)
        val part = (1 shl 20) + 16
        val header = 33
        fun changed(at: Int) = file.copyOf().also { it[at] = (it[at] + 1).toByte() }
        assertEquals(Problem.NOT_A_BACKUP, problem(changed(0)))
        assertEquals(Problem.TOO_NEW, problem(changed(12)))
        assertEquals("the salt", Problem.WRONG_PASSWORD, problem(changed(20)))
        assertEquals(Problem.DAMAGED, problem(changed(header + part + 5)))
        assertEquals(Problem.DAMAGED, problem(changed(file.size - 1)))
        assertEquals("cut off between two parts", Problem.DAMAGED, problem(file.copyOf(header + 2 * part)))
        assertEquals("cut off within a part", Problem.DAMAGED, problem(file.copyOf(header + part + 99)))
        val swapped = file.copyOf(header) + file.copyOfRange(header + part, header + 2 * part) + file.copyOfRange(header, header + part)
        assertEquals("parts in another order", Problem.WRONG_PASSWORD, problem(swapped + file.copyOfRange(header + 2 * part, file.size)))
        assertEquals(Problem.NOT_A_BACKUP, problem(ByteArray(5)))
        assertEquals(Problem.NOT_A_BACKUP, problem(ByteArray(0)))
    }

    @Test
    fun `a short password is refused`() {
        assertThrows(IllegalArgumentException::class.java) { BackupCrypt.write(large.inputStream(), ByteArrayOutputStream(), "elevenchars".toCharArray()) }
    }
}

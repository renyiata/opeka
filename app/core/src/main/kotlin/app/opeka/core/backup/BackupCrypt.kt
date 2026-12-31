package app.opeka.core.backup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupException(val problem: Problem) : Exception(problem.name) {
    enum class Problem { NOT_A_BACKUP, TOO_NEW, WRONG_PASSWORD, DAMAGED }
}

/**
 * A backup file (SYS-23): compressed, then AES-256-GCM in parts of 1 MiB, so a large one needs little memory. The key
 * comes from the password with PBKDF2 and a new salt for each file.
 *
 * Layout: [MAGIC], format (1 byte), rounds (4), salt (16), then the parts, each with its 16-byte tag. The nonce of a
 * part is its number and whether it is the last one, so parts can't be moved, left out or cut off unnoticed. The
 * header is authenticated with every part.
 */
object BackupCrypt {
    /** Too short a password can be guessed from the file alone. */
    const val LEAST_PASSWORD_LENGTH = 12

    private const val FORMAT = 1
    private const val ROUNDS = 600_000
    private const val MOST_ROUNDS = 10_000_000
    private const val PART = 1 shl 20
    private const val TAG = 16
    private const val SALT = 16
    private val MAGIC = "OPEKA-BACKUP".toByteArray(Charsets.US_ASCII)

    fun write(plain: InputStream, file: OutputStream, password: CharArray, rounds: Int = ROUNDS) {
        require(password.size >= LEAST_PASSWORD_LENGTH) { "The password is too short" }
        val salt = ByteArray(SALT).also(SecureRandom()::nextBytes)
        val header = header(rounds, salt)
        file.write(header)
        val parts = Parts(file, key(password, salt, rounds), header)
        GZIPOutputStream(parts).use { plain.copyTo(it) }
    }

    /** Whoever calls this must not use what was written to [plain] if it throws. */
    fun read(file: InputStream, plain: OutputStream, password: CharArray) {
        val input = DataInputStream(file.buffered())
        val (key, header) = try {
            val magic = ByteArray(MAGIC.size).also(input::readFully)
            if (!magic.contentEquals(MAGIC)) throw BackupException(BackupException.Problem.NOT_A_BACKUP)
            if (input.readUnsignedByte() != FORMAT) throw BackupException(BackupException.Problem.TOO_NEW)
            val rounds = input.readInt()
            if (rounds !in 1..MOST_ROUNDS) throw BackupException(BackupException.Problem.DAMAGED)
            val salt = ByteArray(SALT).also(input::readFully)
            key(password, salt, rounds) to header(rounds, salt)
        } catch (_: EOFException) {
            throw BackupException(BackupException.Problem.NOT_A_BACKUP)
        }
        try {
            GZIPInputStream(Plain(input, key, header)).use { it.copyTo(plain) }
        } catch (_: java.util.zip.ZipException) {
            throw BackupException(BackupException.Problem.DAMAGED)
        } catch (_: EOFException) {
            throw BackupException(BackupException.Problem.DAMAGED)
        }
    }

    private fun header(rounds: Int, salt: ByteArray): ByteArray =
        ByteBuffer.allocate(MAGIC.size + 1 + 4 + SALT).put(MAGIC).put(FORMAT.toByte()).putInt(rounds).put(salt).array()

    private fun key(password: CharArray, salt: ByteArray, rounds: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, rounds, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun cipher(mode: Int, key: SecretKeySpec, header: ByteArray, number: Long, isLast: Boolean): Cipher {
        val nonce = ByteBuffer.allocate(12).putLong(number).putInt(if (isLast) 1 else 0).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG * 8, nonce))
            updateAAD(header)
        }
    }

    private class Parts(private val file: OutputStream, private val key: SecretKeySpec, private val header: ByteArray) : OutputStream() {
        private val part = ByteArray(PART)
        private var filled = 0
        private var number = 0L
        private var closed = false

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            var at = off
            while (at < off + len) {
                // Send this part only when more data follows, because the last part has a mark.
                if (filled == PART) send(isLast = false)
                val count = minOf(PART - filled, off + len - at)
                b.copyInto(part, filled, at, at + count)
                filled += count
                at += count
            }
        }

        private fun send(isLast: Boolean) {
            file.write(cipher(Cipher.ENCRYPT_MODE, key, header, number++, isLast).doFinal(part, 0, filled))
            filled = 0
        }

        override fun close() {
            if (closed) return
            closed = true
            send(isLast = true)
            file.flush()
        }
    }

    private class Plain(private val file: InputStream, private val key: SecretKeySpec, private val header: ByteArray) : InputStream() {
        private var next = file.readNBytes(PART + TAG)
        private var part = ByteArray(0)
        private var at = 0
        private var number = 0L
        private var ended = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (at == part.size) {
                if (ended) return -1
                open()
            }
            val count = minOf(len, part.size - at)
            part.copyInto(b, off, at, at + count)
            at += count
            return count
        }

        private fun open() {
            val sealed = next
            next = if (sealed.size == PART + TAG) file.readNBytes(PART + TAG) else ByteArray(0)
            ended = next.isEmpty()
            part = try {
                cipher(Cipher.DECRYPT_MODE, key, header, number, ended).doFinal(sealed)
            } catch (_: GeneralSecurityException) {
                // A damaged first part looks the same as a wrong password.
                throw BackupException(if (number == 0L) BackupException.Problem.WRONG_PASSWORD else BackupException.Problem.DAMAGED)
            }
            at = 0
            number++
        }
    }
}

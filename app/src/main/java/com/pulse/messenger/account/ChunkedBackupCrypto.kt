package com.pulse.messenger.account

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Streaming, authenticated backup container. The caller must write decryption output to a
 * temporary file and publish it only after [decrypt] returns successfully: individual chunks
 * are authenticated before writing, while the authenticated terminal record detects truncation.
 *
 * Format v2: fixed header + ordered AES-256-GCM chunks + authenticated terminal record.
 * Neither passwords nor derived keys are retained after this call.
 */
object ChunkedBackupCrypto {
    private val MAGIC = "PULSEBACKUP2".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val KDF_PBKDF2_SHA256: Byte = 1
    private const val KDF_PBKDF2_SHA1: Byte = 2 // compatibility fallback for Android providers without SHA-256 PBKDF2
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private const val KEY_BITS = 256
    private const val ITERATIONS = 310_000
    private const val MIN_ITERATIONS = 200_000
    private const val MAX_ITERATIONS = 1_000_000
    private const val DEFAULT_CHUNK_BYTES = 256 * 1024
    private const val MIN_CHUNK_BYTES = 16 * 1024
    private const val MAX_CHUNK_BYTES = 1024 * 1024

    data class Metadata(val plaintextBytes: Long, val chunks: Long, val chunkBytes: Int)

    fun encrypt(
        input: InputStream,
        output: OutputStream,
        password: String,
        chunkBytes: Int = DEFAULT_CHUNK_BYTES
    ): Metadata {
        require(password.length >= 12) { "Пароль резервной копии должен содержать не менее 12 символов." }
        require(chunkBytes in MIN_CHUNK_BYTES..MAX_CHUNK_BYTES) { "Недопустимый размер фрагмента резервной копии." }

        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val kdf = preferredKdf()
        val header = ByteBuffer.allocate(MAGIC.size + 1 + 1 + 4 + 4 + SALT_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC).put(VERSION).put(kdf)
            .putInt(ITERATIONS).putInt(chunkBytes).put(salt).array()
        output.write(header)
        val key = deriveKey(password, salt, kdf, ITERATIONS)
        val buffer = ByteArray(chunkBytes)
        var total = 0L
        var index = 0L
        try {
            while (true) {
                val count = readChunk(input, buffer)
                if (count == 0) break
                val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
                val ciphertext = encryptRecord(key, nonce, header, index, count, buffer.copyOf(count))
                writeInt(output, count)
                output.write(nonce)
                output.write(ciphertext)
                total += count
                index++
                if (count < chunkBytes) break
            }

            // Terminal record authenticates stream length, chunk count and clean EOF.
            val terminal = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
                .putLong(total).putLong(index).array()
            val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
            val encryptedTerminal = encryptRecord(key, nonce, header, index, -1, terminal)
            writeInt(output, -1)
            output.write(nonce)
            output.write(encryptedTerminal)
            output.flush()
            return Metadata(total, index, chunkBytes)
        } finally {
            buffer.fill(0)
        }
    }

    fun decrypt(
        input: InputStream,
        output: OutputStream,
        password: String,
        maxPlaintextBytes: Long = 2_200_000_000L
    ): Metadata {
        require(maxPlaintextBytes in 1L..4_000_000_000L) { "Недопустимый лимит размера резервной копии." }
        require(password.length >= 12) { "Введите пароль резервной копии (не менее 12 символов)." }
        val prefix = readExact(input, MAGIC.size)
        require(prefix.contentEquals(MAGIC)) { "Это не резервная копия Pulse Messenger v2." }
        val fixed = readExact(input, 1 + 1 + 4 + 4 + SALT_BYTES)
        val parsed = ByteBuffer.wrap(fixed).order(ByteOrder.BIG_ENDIAN)
        val version = parsed.get()
        val kdf = parsed.get()
        val iterations = parsed.int
        val chunkBytes = parsed.int
        val salt = ByteArray(SALT_BYTES).also(parsed::get)
        require(version == VERSION && (kdf == KDF_PBKDF2_SHA256 || kdf == KDF_PBKDF2_SHA1)) {
            "Версия алгоритма резервной копии не поддерживается."
        }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Недопустимые параметры защиты резервной копии." }
        require(chunkBytes in MIN_CHUNK_BYTES..MAX_CHUNK_BYTES) { "Недопустимый размер фрагмента резервной копии." }
        val header = MAGIC + fixed
        val key = deriveKey(password, salt, kdf, iterations)
        var total = 0L
        var index = 0L
        var sawShortChunk = false
        while (true) {
            val recordLength = readInt(input)
            require(recordLength == -1 || recordLength in 1..chunkBytes) { "Повреждённая резервная копия: неверный размер фрагмента." }
            val nonce = readExact(input, NONCE_BYTES)
            val cipherBytes = readExact(input, (if (recordLength == -1) 16 else recordLength) + TAG_BYTES)
            val plain = try {
                decryptRecord(key, nonce, header, index, recordLength, cipherBytes)
            } catch (_: AEADBadTagException) {
                throw IllegalArgumentException("Неверный пароль или резервная копия повреждена.")
            }
            if (recordLength == -1) {
                require(plain.size == 16) { "Повреждён завершающий блок резервной копии." }
                val terminal = ByteBuffer.wrap(plain).order(ByteOrder.BIG_ENDIAN)
                val expectedTotal = terminal.long
                val expectedChunks = terminal.long
                require(expectedTotal == total && expectedChunks == index) {
                    "Резервная копия неполная или содержит повреждённые фрагменты."
                }
                require(input.read() == -1) { "После завершающего блока обнаружены лишние данные." }
                return Metadata(total, index, chunkBytes)
            }
            require(!sawShortChunk) { "Повреждён порядок фрагментов резервной копии." }
            if (recordLength < chunkBytes) sawShortChunk = true
            require(total <= maxPlaintextBytes - plain.size.toLong()) {
                "Расшифрованная резервная копия превышает допустимый размер ${maxPlaintextBytes / (1024L * 1024L)} МБ."
            }
            output.write(plain)
            total += plain.size
            index++
            plain.fill(0)
        }
    }

    private fun encryptRecord(
        key: SecretKey, nonce: ByteArray, header: ByteArray, index: Long, length: Int, plain: ByteArray
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, nonce))
        cipher.updateAAD(aad(header, index, length))
        return cipher.doFinal(plain).also { plain.fill(0) }
    }

    private fun decryptRecord(
        key: SecretKey, nonce: ByteArray, header: ByteArray, index: Long, length: Int, encrypted: ByteArray
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, nonce))
        cipher.updateAAD(aad(header, index, length))
        return cipher.doFinal(encrypted)
    }

    private fun aad(header: ByteArray, index: Long, length: Int): ByteArray =
        header + ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN).putLong(index).putInt(length).array()

    private fun preferredKdf(): Byte = try {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        KDF_PBKDF2_SHA256
    } catch (_: NoSuchAlgorithmException) {
        KDF_PBKDF2_SHA1
    }

    private fun deriveKey(password: String, salt: ByteArray, kdf: Byte, iterations: Int): SecretKeySpec {
        val algorithm = when (kdf) {
            KDF_PBKDF2_SHA256 -> "PBKDF2WithHmacSHA256"
            KDF_PBKDF2_SHA1 -> "PBKDF2WithHmacSHA1"
            else -> throw IllegalArgumentException("Неизвестный алгоритм резервной копии.")
        }
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        chars.fill('\u0000')
        return try {
            val bytes = SecretKeyFactory.getInstance(algorithm).generateSecret(spec).encoded
            try { SecretKeySpec(bytes, "AES") } finally { bytes.fill(0) }
        } finally {
            spec.clearPassword()
        }
    }

    private fun readChunk(input: InputStream, buffer: ByteArray): Int {
        var count = 0
        while (count < buffer.size) {
            val read = input.read(buffer, count, buffer.size - count)
            if (read < 0) break
            if (read == 0) continue
            count += read
        }
        return count
    }

    private fun readExact(input: InputStream, length: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(result, offset, length - offset)
            if (read < 0) throw EOFException("Резервная копия обрезана.")
            if (read == 0) continue
            offset += read
        }
        return result
    }

    private fun readInt(input: InputStream): Int =
        ByteBuffer.wrap(readExact(input, 4)).order(ByteOrder.BIG_ENDIAN).int

    private fun writeInt(output: OutputStream, value: Int) {
        output.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array())
    }
}

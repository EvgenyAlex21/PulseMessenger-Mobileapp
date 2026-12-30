package com.pulse.messenger.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.UnrecoverableKeyException
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID

/**
 * Installation identity and proof-of-possession key for Pulse device enrollment.
 *
 * This ECDSA P-256 key is an enrollment/management key only. It is NOT an MLS identity
 * key, does not encrypt messages, and must never be described as E2E encryption.
 * The private half is non-exportable and is kept by Android Keystore.
 */
class DeviceProofKeyStore(context: Context) {
    private val appContext = context.applicationContext
    private val installationIdFile = File(appContext.noBackupFilesDir, INSTALLATION_ID_FILE)

    fun installationId(): String = synchronized(INSTALLATION_LOCK) {
        installationIdFile.readTextOrNull()?.trim()?.takeIf(::isUuid)?.let { return@synchronized it }
        val id = UUID.randomUUID().toString()
        val temp = File(installationIdFile.parentFile, "$INSTALLATION_ID_FILE.tmp")
        temp.writeText(id, Charsets.US_ASCII)
        check(temp.renameTo(installationIdFile) || runCatching {
            installationIdFile.writeText(id, Charsets.US_ASCII)
            temp.delete()
            true
        }.getOrDefault(false)) { "Не удалось сохранить идентификатор установки Pulse." }
        id
    }

    /** Returns the X.509 SubjectPublicKeyInfo for this account's P-256 proof key. */
    fun publicKeyBase64Url(userId: String): String = synchronized(INSTALLATION_LOCK) {
        requireValidUserId(userId)
        var deviceId = installationId()
        var alias = aliasFor(userId, deviceId)
        val keyPair = try {
            getOrCreateKeyPair(alias, fingerprintFileFor(userId, deviceId)).also(::ensureSigningKeyUsable)
        } catch (_: DeviceProofKeyMissingException) {
            // Keystore invalidation/loss must not silently replace a server-registered key under
            // the same device id. Start a new installation identity; the old server record remains
            // visible and can be revoked explicitly by the account owner.
            deviceId = rotateInstallationId()
            alias = aliasFor(userId, deviceId)
            getOrCreateKeyPair(alias, fingerprintFileFor(userId, deviceId)).also(::ensureSigningKeyUsable)
        }
        Base64.encodeToString(keyPair.public.encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /** Sign a canonical server-provided payload with this installation's non-exportable proof key. */
    fun signPayload(userId: String, payload: String): String = synchronized(INSTALLATION_LOCK) {
        requireValidUserId(userId)
        require(payload.isNotBlank() && payload.length <= 2048) { "Некорректные данные подтверждения устройства." }
        val deviceId = installationId()
        val keyPair = getOrCreateKeyPair(aliasFor(userId, deviceId), fingerprintFileFor(userId, deviceId))
        val signer = Signature.getInstance(SIGNATURE_ALGORITHM)
        try {
            signer.initSign(keyPair.private)
        } catch (_: KeyPermanentlyInvalidatedException) {
            throw DeviceProofKeyMissingException("Ключ Android Keystore был окончательно инвалидирован; повторно подтвердите установку.")
        }
        signer.update(payload.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(EcdsaSignatureCodec.derToJose(signer.sign(), P256_COMPONENT_BYTES), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /** Sign the exact canonical enrollment payload; private key bytes never leave Keystore. */
    fun signEnrollment(
        userId: String,
        deviceId: String,
        challengeId: String,
        nonce: String,
        publicKeyBase64Url: String
    ): String = synchronized(INSTALLATION_LOCK) {
        requireValidUserId(userId)
        require(isUuid(deviceId)) { "Некорректный идентификатор устройства." }
        require(isUuid(challengeId)) { "Некорректный идентификатор challenge." }
        require(nonce.length in 32..256) { "Некорректный challenge." }
        require(publicKeyBase64Url.length in 80..512) { "Некорректный публичный ключ." }
        val deviceIdNow = installationId()
        check(deviceId == deviceIdNow) { "Challenge предназначен для другой установки Pulse." }
        val keyPair = getOrCreateKeyPair(aliasFor(userId, deviceIdNow), fingerprintFileFor(userId, deviceIdNow))
        val expectedPublic = Base64.encodeToString(
            keyPair.public.encoded,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        check(MessageDigest.isEqual(
            expectedPublic.toByteArray(Charsets.US_ASCII),
            publicKeyBase64Url.toByteArray(Charsets.US_ASCII)
        )) { "Публичный ключ не соответствует локальному закрытому ключу." }

        val payload = enrollmentPayload(userId, deviceId, challengeId, nonce, publicKeyBase64Url)
        val signer = Signature.getInstance(SIGNATURE_ALGORITHM)
        try {
            signer.initSign(keyPair.private)
        } catch (_: KeyPermanentlyInvalidatedException) {
            throw DeviceProofKeyMissingException("Ключ Android Keystore был окончательно инвалидирован; повторно подтвердите установку.")
        }
        signer.update(payload)
        val derSignature = signer.sign()
        val rawSignature = EcdsaSignatureCodec.derToJose(derSignature, P256_COMPONENT_BYTES)
        Base64.encodeToString(rawSignature, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /** Verify a peer's device-proof signature over a canonical payload. */
    fun verifyPeerPayload(publicKeyBase64Url: String, payload: String, signatureBase64Url: String): Boolean = runCatching {
        require(publicKeyBase64Url.length in 80..512 && signatureBase64Url.length in 80..128)
        val publicBytes = Base64.decode(publicKeyBase64Url, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val publicKey = java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(publicBytes))
        val signatureBytes = Base64.decode(signatureBase64Url, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val der = EcdsaSignatureCodec.joseToDer(signatureBytes, P256_COMPONENT_BYTES)
        java.security.Signature.getInstance(SIGNATURE_ALGORITHM).run {
            initVerify(publicKey)
            update(payload.toByteArray(Charsets.UTF_8))
            verify(der)
        }
    }.getOrDefault(false)

    private fun rotateInstallationId(): String = synchronized(INSTALLATION_LOCK) {
        val id = UUID.randomUUID().toString()
        val temp = File(installationIdFile.parentFile, "$INSTALLATION_ID_FILE.tmp")
        temp.writeText(id, Charsets.US_ASCII)
        check(temp.renameTo(installationIdFile) || runCatching {
            installationIdFile.writeText(id, Charsets.US_ASCII)
            temp.delete()
            true
        }.getOrDefault(false)) { "Не удалось обновить идентификатор установки Pulse." }
        id
    }

    private fun ensureSigningKeyUsable(keyPair: KeyPair) {
        try {
            val probe = Signature.getInstance(SIGNATURE_ALGORITHM)
            probe.initSign(keyPair.private)
            probe.update("PULSE-DEVICE-KEY-CHECK-v1".toByteArray(Charsets.US_ASCII))
            probe.sign()
        } catch (_: KeyPermanentlyInvalidatedException) {
            throw DeviceProofKeyMissingException("Ключ Android Keystore был окончательно инвалидирован.")
        }
    }

    private fun getOrCreateKeyPair(alias: String, fingerprintFile: File): KeyPair {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val existingPrivate = try {
            keyStore.getKey(alias, null)
        } catch (_: UnrecoverableKeyException) {
            throw DeviceProofKeyMissingException("Закрытый ключ устройства больше недоступен.")
        }
        val existingPublic = keyStore.getCertificate(alias)?.publicKey
        if (existingPrivate != null && existingPublic != null) {
            val fingerprint = sha256Hex(existingPublic.encoded)
            val storedFingerprint = fingerprintFile.readTextOrNull()?.trim()
            if (storedFingerprint != null && storedFingerprint != fingerprint) {
                throw DeviceProofKeyMissingException("Отпечаток ключа установки повреждён; требуется новая идентичность установки.")
            }
            writeFingerprint(fingerprintFile, fingerprint)
            return KeyPair(existingPublic, existingPrivate as java.security.PrivateKey)
        }
        if (existingPrivate != null || existingPublic != null) {
            throw DeviceProofKeyMissingException("В Android Keystore обнаружена неполная запись ключа устройства.")
        }
        if (fingerprintFile.exists()) {
            throw DeviceProofKeyMissingException("Закрытый ключ устройства потерян или недоступен.")
        }
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEY_STORE)
        generator.initialize(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build()
        )
        val generated = generator.generateKeyPair()
        writeFingerprint(fingerprintFile, sha256Hex(generated.public.encoded))
        return generated
    }

    private fun aliasFor(userId: String, deviceId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$userId:$deviceId".toByteArray(Charsets.UTF_8))
        val suffix = digest.take(16).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "$KEY_ALIAS_PREFIX$suffix"
    }

    private fun fingerprintFileFor(userId: String, deviceId: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest("$userId:$deviceId".toByteArray(Charsets.UTF_8))
        val suffix = digest.take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return File(appContext.noBackupFilesDir, "pulse_device_proof_$suffix.fp")
    }

    private fun writeFingerprint(file: File, fingerprint: String) {
        if (file.exists()) {
            val existing = file.readTextOrNull()?.trim()
            if (existing != fingerprint) {
                throw DeviceProofKeyMissingException("Отпечаток ключа установки изменился; требуется новая идентичность установки.")
            }
            return
        }
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(fingerprint, Charsets.US_ASCII)
        check(temp.renameTo(file) || runCatching {
            file.writeText(fingerprint, Charsets.US_ASCII)
            temp.delete()
            true
        }.getOrDefault(false)) { "Не удалось сохранить отпечаток ключа устройства." }
    }

    private fun sha256Hex(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun requireValidUserId(userId: String) {
        require(userId.matches(Regex("^[0-9a-fA-F-]{36}$"))) { "Некорректный идентификатор аккаунта." }
    }

    private fun isUuid(value: String): Boolean = runCatching { UUID.fromString(value).toString() == value.lowercase() }.getOrDefault(false)

    private fun File.readTextOrNull(): String? = runCatching {
        if (exists() && isFile && length() in 1..64) readText(Charsets.US_ASCII) else null
    }.getOrNull()

    companion object {
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
        private const val KEY_ALIAS_PREFIX = "com.pulse.messenger.device-proof.p256.v1."
        private const val INSTALLATION_ID_FILE = "pulse_installation_id_v1"
        private const val P256_COMPONENT_BYTES = 32
        private val INSTALLATION_LOCK = Any()

        fun enrollmentPayload(
            userId: String,
            deviceId: String,
            challengeId: String,
            nonce: String,
            publicKeyBase64Url: String
        ): ByteArray = listOf(
            "PULSE-DEVICE-ENROLLMENT-v1",
            userId,
            deviceId,
            challengeId,
            nonce,
            publicKeyBase64Url
        ).joinToString("\n").toByteArray(Charsets.UTF_8)
    }
}

private class DeviceProofKeyMissingException(message: String) : IllegalStateException(message)

/** Converts the DER ECDSA signature returned by JCA into the 64-byte WebCrypto/JWS form. */
internal object EcdsaSignatureCodec {
    fun derToJose(der: ByteArray, componentBytes: Int): ByteArray {
        require(componentBytes in 1..66) { "Invalid EC component size." }
        var offset = 0
        require(readByte(der, offset++) == 0x30) { "Invalid ECDSA DER sequence." }
        val sequenceLength = readLength(der, offset).also { offset = it.second }.first
        require(sequenceLength == der.size - offset) { "Invalid ECDSA DER sequence length." }

        fun readInteger(): ByteArray {
            require(readByte(der, offset++) == 0x02) { "Invalid ECDSA DER integer." }
            val lengthResult = readLength(der, offset)
            val length = lengthResult.first
            offset = lengthResult.second
            require(length in 1..(componentBytes + 1) && offset + length <= der.size) { "Invalid ECDSA DER integer length." }
            var value = der.copyOfRange(offset, offset + length)
            offset += length
            while (value.size > componentBytes && value.first() == 0.toByte()) value = value.copyOfRange(1, value.size)
            require(value.size <= componentBytes) { "ECDSA integer exceeds curve size." }
            return ByteArray(componentBytes - value.size) + value
        }

        val r = readInteger()
        val s = readInteger()
        require(offset == der.size) { "Unexpected trailing ECDSA DER data." }
        return r + s
    }

    fun joseToDer(jose: ByteArray, componentBytes: Int): ByteArray {
        require(componentBytes in 1..66 && jose.size == componentBytes * 2) { "Invalid JOSE ECDSA signature." }
        fun integerPart(source: ByteArray): ByteArray {
            var start = 0
            while (start < source.size - 1 && source[start] == 0.toByte()) start++
            val trimmed = source.copyOfRange(start, source.size)
            val needsZero = (trimmed[0].toInt() and 0x80) != 0
            val value = if (needsZero) byteArrayOf(0) + trimmed else trimmed
            return byteArrayOf(0x02, value.size.toByte()) + value
        }
        val r = integerPart(jose.copyOfRange(0, componentBytes))
        val s = integerPart(jose.copyOfRange(componentBytes, jose.size))
        val content = r + s
        require(content.size < 128) { "ECDSA signature is too large." }
        return byteArrayOf(0x30, content.size.toByte()) + content
    }

    private fun readByte(data: ByteArray, index: Int): Int {
        require(index in data.indices) { "Truncated ECDSA DER data." }
        return data[index].toInt() and 0xff
    }

    private fun readLength(data: ByteArray, start: Int): Pair<Int, Int> {
        val first = readByte(data, start)
        if (first < 0x80) return first to (start + 1)
        val count = first and 0x7f
        require(count in 1..2 && start + 1 + count <= data.size) { "Invalid ECDSA DER length." }
        var length = 0
        repeat(count) { index -> length = (length shl 8) or readByte(data, start + 1 + index) }
        require(length >= 0x80) { "Non-canonical ECDSA DER length." }
        return length to (start + 1 + count)
    }
}

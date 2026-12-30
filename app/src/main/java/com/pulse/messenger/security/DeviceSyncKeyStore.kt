package com.pulse.messenger.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pairwise ECDH key material for linked-device application-state sync.
 * API 31+ uses a non-exportable ECDH key in Android Keystore. API 24–30
 * wraps a generated ECDH private key with a per-account Keystore AES-GCM key.
 * It is intentionally distinct from the ECDSA device-proof
 * key and from MLS identity/message keys.
 */
class DeviceSyncKeyStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("pulse_device_sync_keys_v1", Context.MODE_PRIVATE)

    data class Envelope(val ciphertext: String, val sha256: String)

    fun publicKeyBase64Url(userId: String): String = b64(getOrCreate(userId).public.encoded)

    fun fingerprint(userId: String): String = sha256(getOrCreate(userId).public.encoded)

    fun encryptForPeer(
        userId: String,
        senderDeviceProofId: String,
        recipientDeviceProofId: String,
        syncKind: String,
        revision: Long,
        peerPublicKeyBase64Url: String,
        plaintext: ByteArray
    ): Envelope {
        validateContext(userId, senderDeviceProofId, recipientDeviceProofId, syncKind, revision)
        require(plaintext.size in 1..MAX_PLAINTEXT_BYTES) { "Пакет синхронизации пуст или слишком велик." }
        val peerPublic = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(unb64(peerPublicKeyBase64Url)))
        val aad = aad(userId, senderDeviceProofId, recipientDeviceProofId, syncKind, revision)
        val key = deriveKey(getOrCreate(userId).private, peerPublic, userId, aad)
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad)
            val encrypted = cipher.doFinal(plaintext)
            val packed = byteArrayOf(FORMAT_VERSION) + nonce + encrypted
            val encoded = b64(packed)
            Envelope(encoded, sha256(encoded.toByteArray(Charsets.UTF_8)))
        } finally {
            key.fill(0)
            nonce.fill(0)
            aad.fill(0)
        }
    }

    fun decryptFromPeer(
        userId: String,
        senderDeviceProofId: String,
        recipientDeviceProofId: String,
        syncKind: String,
        revision: Long,
        senderPublicKeyBase64Url: String,
        ciphertextBase64Url: String,
        expectedSha256: String
    ): ByteArray {
        validateContext(userId, senderDeviceProofId, recipientDeviceProofId, syncKind, revision)
        require(expectedSha256.matches(Regex("^[0-9a-f]{64}$"))) { "Некорректная контрольная сумма." }
        require(MessageDigest.isEqual(sha256(ciphertextBase64Url.toByteArray(Charsets.UTF_8)).toByteArray(), expectedSha256.toByteArray())) {
            "Контрольная сумма пакета синхронизации не совпадает."
        }
        val packed = unb64(ciphertextBase64Url)
        require(packed.size in (1 + 12 + 16)..MAX_PACKED_BYTES && packed[0] == FORMAT_VERSION) {
            "Неизвестный формат пакета синхронизации."
        }
        val senderPublic = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(unb64(senderPublicKeyBase64Url)))
        val aad = aad(userId, senderDeviceProofId, recipientDeviceProofId, syncKind, revision)
        val key = deriveKey(getOrCreate(userId).private, senderPublic, userId, aad)
        val nonce = packed.copyOfRange(1, 13)
        val encrypted = packed.copyOfRange(13, packed.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad)
            cipher.doFinal(encrypted).also { plain ->
                require(plain.size in 1..MAX_PLAINTEXT_BYTES) { "Пакет синхронизации превышает допустимый размер." }
            }
        } finally {
            key.fill(0)
            nonce.fill(0)
            encrypted.fill(0)
            packed.fill(0)
            aad.fill(0)
        }
    }

    private fun getOrCreate(userId: String): KeyPair {
        require(userId.matches(Regex("^[0-9a-fA-F-]{36}$"))) { "Некорректный аккаунт." }
        val publicKeyName = publicPref(userId)
        val encryptedPrivateName = privatePref(userId)
        val encodedPublic = prefs.getString(publicKeyName, null)
        val encodedPrivate = prefs.getString(encryptedPrivateName, null)
        if (encodedPublic != null && encodedPrivate != null) {
            val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(unb64(encodedPublic)))
            val privateBytes = unwrapPrivate(userId, unb64(encodedPrivate))
            return try {
                val privateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(privateBytes))
                KeyPair(publicKey, privateKey)
            } finally { privateBytes.fill(0) }
        }

        // Android 12+ supports ECDH key agreement in Android Keystore. Prefer a genuinely
        // non-exportable agreement key there; older releases use a software EC keypair wrapped
        // by a hardware-/Keystore-backed AES-GCM key for API compatibility.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val store = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            val alias = agreementAlias(userId)
            val existingPrivate = store.getKey(alias, null) as? java.security.PrivateKey
            if (encodedPublic != null && encodedPrivate == null && existingPrivate != null) {
                val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(unb64(encodedPublic)))
                val certPublic = store.getCertificate(alias)?.publicKey
                    ?: throw SecurityException("В Keystore отсутствует сертификат ECDH-ключа.")
                require(MessageDigest.isEqual(certPublic.encoded, publicKey.encoded)) { "Публичный ECDH-ключ не соответствует ключу Keystore." }
                return KeyPair(publicKey, existingPrivate)
            }
            require(encodedPublic == null && encodedPrivate == null && existingPrivate == null) {
                "Неполная запись ECDH-ключа устройства; требуется повторная привязка."
            }
            val generator = KeyPairGenerator.getInstance("EC", ANDROID_KEY_STORE)
            generator.initialize(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_AGREE_KEY)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build()
            )
            val generated = generator.generateKeyPair()
            check(prefs.edit().putString(publicKeyName, b64(generated.public.encoded)).commit()) {
                "Не удалось сохранить публичный ключ синхронизации."
            }
            return generated
        }

        require(encodedPublic == null && encodedPrivate == null) {
            "Неполная запись ECDH-ключа устройства; требуется повторная привязка."
        }
        val generated = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        }.generateKeyPair()
        val privateBytes = generated.private.encoded
        val wrapped = try { wrapPrivate(userId, privateBytes) } finally { privateBytes.fill(0) }
        check(prefs.edit().putString(publicKeyName, b64(generated.public.encoded))
            .putString(encryptedPrivateName, b64(wrapped)).commit()) { "Не удалось сохранить ключ синхронизации." }
        wrapped.fill(0)
        return generated
    }

    private fun wrappingKey(userId: String): SecretKey {
        val alias = wrappingAlias(userId)
        val store = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKey()
    }

    private fun wrapPrivate(userId: String, privateBytes: ByteArray): ByteArray {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey(userId), GCMParameterSpec(128, nonce))
        cipher.updateAAD(privateAad(userId))
        return try { nonce + cipher.doFinal(privateBytes) } finally { nonce.fill(0) }
    }

    private fun unwrapPrivate(userId: String, packed: ByteArray): ByteArray {
        require(packed.size in 29..4096) { "Зашифрованный ECDH-ключ повреждён." }
        val nonce = packed.copyOfRange(0, 12)
        val ciphertext = packed.copyOfRange(12, packed.size)
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, wrappingKey(userId), GCMParameterSpec(128, nonce))
                updateAAD(privateAad(userId))
                doFinal(ciphertext)
            }
        } finally { nonce.fill(0); ciphertext.fill(0); packed.fill(0) }
    }

    private fun deriveKey(privateKey: java.security.PrivateKey, peerPublic: java.security.PublicKey, userId: String, info: ByteArray): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(peerPublic, true)
        val shared = agreement.generateSecret()
        val salt = MessageDigest.getInstance("SHA-256").digest("PULSE-LINKED-DEVICE-SYNC-v1|$userId".toByteArray())
        return try { hkdf(shared, salt, info, 32) } finally { shared.fill(0); salt.fill(0) }
    }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray {
        val extract = Mac.getInstance("HmacSHA256")
        extract.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = extract.doFinal(ikm)
        return try {
            val expand = Mac.getInstance("HmacSHA256")
            expand.init(SecretKeySpec(prk, "HmacSHA256"))
            val out = ByteArray(size)
            var previous = ByteArray(0)
            var offset = 0
            var counter = 1
            while (offset < size) {
                expand.reset(); expand.update(previous); expand.update(info); expand.update(counter.toByte())
                val block = expand.doFinal()
                val count = minOf(block.size, size - offset)
                block.copyInto(out, offset, 0, count)
                offset += count
                previous.fill(0); previous = block
                counter++
            }
            previous.fill(0)
            out
        } finally { prk.fill(0) }
    }

    private fun aad(userId: String, sender: String, recipient: String, kind: String, revision: Long): ByteArray =
        listOf("PULSE-DEVICE-SYNC-AEAD-v1", userId, sender, recipient, kind, revision.toString())
            .joinToString("\n").toByteArray(Charsets.UTF_8)

    private fun privateAad(userId: String): ByteArray = "PULSE-DEVICE-SYNC-PRIVATE-v1|$userId".toByteArray(Charsets.UTF_8)

    private fun validateContext(userId: String, sender: String, recipient: String, kind: String, revision: Long) {
        require(userId.matches(Regex("^[0-9a-fA-F-]{36}$")))
        require(sender.matches(Regex("^[0-9a-fA-F-]{36}$")) && recipient.matches(Regex("^[0-9a-fA-F-]{36}$")) && sender != recipient)
        require(kind in setOf("preferences", "drafts", "local_index", "other") && revision > 0)
    }

    private fun wrappingAlias(userId: String): String = "com.pulse.messenger.device-sync.wrap.v1." + digestPrefix(userId)
    private fun agreementAlias(userId: String): String = "com.pulse.messenger.device-sync.ecdh.v1." + digestPrefix(userId)
    private fun publicPref(userId: String) = "public_${digestPrefix(userId)}"
    private fun privatePref(userId: String) = "private_${digestPrefix(userId)}"
    private fun digestPrefix(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    private fun b64(value: ByteArray) = Base64.encodeToString(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun unb64(value: String): ByteArray = Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(value).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    companion object {
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val FORMAT_VERSION: Byte = 1
        private const val MAX_PLAINTEXT_BYTES = 256 * 1024
        private const val MAX_PACKED_BYTES = MAX_PLAINTEXT_BYTES + 64
    }
}

package com.pulse.messenger.data

import android.content.Context

private var assertions = 0
private fun checkCase(name: String, condition: Boolean) {
    assertions++
    check(condition) { "FAIL: $name" }
    println("PASS: $name")
}

fun main() {
    val local = EncryptedDraftSnapshot("chat", "device-a", 4, "opaque-a", "a", 100)
    val remoteOlder = EncryptedDraftSnapshot("chat", "device-b", 3, "opaque-b", "b", 900)
    checkCase("draft revision wins over clock skew", resolveDraftConflict(local, remoteOlder).resolution == DraftConflictResolution.LOCAL_WINS)

    val remoteConflict = EncryptedDraftSnapshot("chat", "device-b", 4, "opaque-b", "b", 90)
    val conflict = resolveDraftConflict(local, remoteConflict)
    checkCase("equal revision different payload requires review", conflict.requiresUserReview)
    checkCase("both opaque draft versions are preserved", conflict.conflictingSnapshots.size == 2)

    checkCase("read-based TTL waits until first read", MessageRetentionPolicy.expiresAtEpochMs(10_000, 3_600, null, true) == null)
    checkCase("read-based TTL is calculated from read time", MessageRetentionPolicy.expiresAtEpochMs(10_000, 3_600, 20_000, true) == 3_620_000L)
    checkCase("send-based TTL is calculated from send time", MessageRetentionPolicy.expiresAtEpochMs(10_000, 86_400) == 86_410_000L)
    checkCase("zero TTL disables expiry", MessageRetentionPolicy.expiresAtEpochMs(10_000, 0) == null)

    val account = "user-123"
    val chat = "chat-abc"
    val clearText = "Черновик для безопасной синхронизации между устройствами"
    val envelope = PortableDraftCrypto.encrypt(account, chat, clearText, "a-strong-shared-passphrase".toCharArray())
    checkCase("cloud envelope does not contain draft plaintext", !envelope.ciphertext.contains(clearText))
    val decrypted = PortableDraftCrypto.decrypt(account, chat, envelope.ciphertext, envelope.sha256, "a-strong-shared-passphrase".toCharArray())
    checkCase("portable draft AES-GCM roundtrip", decrypted == clearText)
    val wrongPassphraseRejected = runCatching {
        PortableDraftCrypto.decrypt(account, chat, envelope.ciphertext, envelope.sha256, "a-different-shared-passphrase".toCharArray())
    }.isFailure
    checkCase("wrong shared passphrase is rejected", wrongPassphraseRejected)
    val wrongScopeRejected = runCatching {
        PortableDraftCrypto.decrypt(account, "another-chat", envelope.ciphertext, envelope.sha256, "a-strong-shared-passphrase".toCharArray())
    }.isFailure
    checkCase("draft ciphertext is scoped to account and chat", wrongScopeRejected)
    val draftContext = Context()
    checkCase("draft device ids are stable in preferences", PortableDraftCrypto.deviceId(draftContext) == PortableDraftCrypto.deviceId(draftContext))

    println("POLICY SMOKE: $assertions assertions PASS")
}

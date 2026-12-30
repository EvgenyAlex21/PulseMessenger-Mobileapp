package com.pulse.messenger.cloud

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object SessionRefreshPolicy {
    fun isSuperseded(expectedUserId: String, currentUserId: String): Boolean = expectedUserId != currentUserId

    fun wasRotatedByAnotherComponent(expectedRefreshToken: String, currentRefreshToken: String): Boolean =
        expectedRefreshToken != currentRefreshToken
}

sealed class SessionRefreshOutcome {
    data class Active(val session: SupabaseSession) : SessionRefreshOutcome()
    data class Retryable(val message: String?) : SessionRefreshOutcome()
    /** The store is empty or this caller's previously active session was revoked. */
    object SignedOut : SessionRefreshOutcome()
    /** Another account replaced the session; the stale caller must stop without touching it. */
    object Superseded : SessionRefreshOutcome()
}

/**
 * Serializes refresh-token rotation across the app process. Supabase refresh tokens are normally
 * single-use; activity and Firebase service must not race with the same token.
 */
object SessionRefreshCoordinator {
    private val mutex = Mutex()

    /** Serialize sign-in replacement with refresh so an old refresh cannot resurrect a signed-out session. */
    suspend fun persistSession(store: SecureSessionStore, session: SupabaseSession): Boolean = mutex.withLock {
        store.write(session)
    }

    /** Serialize local sign-out with refresh-token rotation. */
    suspend fun clearSession(store: SecureSessionStore, deleteKey: Boolean = true) = mutex.withLock {
        store.clear(deleteKey = deleteKey)
    }

    suspend fun refreshIfNeeded(
        gateway: SupabaseGateway,
        store: SecureSessionStore,
        expected: SupabaseSession,
        force: Boolean = false,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L
    ): SessionRefreshOutcome = mutex.withLock {
        val current = store.read() ?: return@withLock SessionRefreshOutcome.SignedOut
        // The store is the source of truth. A user may have signed out and another user
        // signed in while this caller was waiting. Stop the old caller without clearing or
        // handing it the new account's session (which could execute work as the wrong user).
        if (SessionRefreshPolicy.isSuperseded(expected.userId, current.userId)) {
            return@withLock SessionRefreshOutcome.Superseded
        }
        // Another component may already have rotated the token while this caller was waiting.
        if (SessionRefreshPolicy.wasRotatedByAnotherComponent(expected.refreshToken, current.refreshToken) &&
            current.expiresAtEpochSeconds > nowEpochSeconds + 60L) {
            return@withLock SessionRefreshOutcome.Active(current)
        }
        if (!force && current.expiresAtEpochSeconds > nowEpochSeconds + 60L) {
            return@withLock SessionRefreshOutcome.Active(current)
        }

        val result = gateway.refresh(current)
        val refreshed = result.value
        if (refreshed != null) {
            if (!store.write(refreshed)) return@withLock SessionRefreshOutcome.Retryable("Не удалось сохранить обновлённую сессию на устройстве.")
            return@withLock SessionRefreshOutcome.Active(refreshed)
        }

        if (gateway.isTerminalRefreshFailure(result)) {
            val latest = store.read()
            // Do not erase a newer token written by another sign-in or refresh operation.
            if (latest?.refreshToken == current.refreshToken) store.clear(deleteKey = true)
            return@withLock if (store.read() == null) SessionRefreshOutcome.SignedOut
                else SessionRefreshOutcome.Retryable(result.error)
        }
        SessionRefreshOutcome.Retryable(result.error)
    }
}

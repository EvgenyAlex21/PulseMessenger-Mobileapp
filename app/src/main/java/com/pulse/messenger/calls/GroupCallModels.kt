package com.pulse.messenger.calls

/** API response issued by the authenticated livekit-token Edge Function. */
data class GroupCallJoinCredentials(
    val token: String,
    val serverUrl: String,
    val roomName: String,
    val expiresInSeconds: Long
)

data class GroupCallParticipantUi(
    val identity: String,
    val displayName: String,
    val isSpeaking: Boolean = false,
    val microphoneEnabled: Boolean = true,
    val cameraEnabled: Boolean = false,
    val isLocal: Boolean = false
)

enum class GroupCallState { IDLE, CONNECTING, CONNECTED, RECONNECTING, ENDED, FAILED }

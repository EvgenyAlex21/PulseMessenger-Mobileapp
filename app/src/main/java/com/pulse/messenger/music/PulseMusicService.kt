package com.pulse.messenger.music

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/** Owns playback outside the Compose screen and exposes standard Android media controls. */
class PulseMusicService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val exoPlayer = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            repeatMode = Player.REPEAT_MODE_OFF
            playWhenReady = false
        }
        player = exoPlayer
        mediaSession = MediaSession.Builder(this, exoPlayer).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: android.content.Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE_PLAYBACK) {
            player?.pause()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    companion object {
        const val ACTION_PAUSE_PLAYBACK = "com.pulse.messenger.music.PAUSE_PLAYBACK"
    }

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        // Do not stop playback when the activity/task is swiped away. The service
        // remains foreground while media is playing and obeys system media controls.
        if (player?.isPlaying != true) stopSelf()
    }

    override fun onDestroy() {
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        super.onDestroy()
    }
}

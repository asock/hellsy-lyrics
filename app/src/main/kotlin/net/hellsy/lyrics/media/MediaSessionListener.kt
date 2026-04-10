package net.hellsy.lyrics.media

import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.*
import net.hellsy.lyrics.HellsyApp
import net.hellsy.lyrics.overlay.LyricsOverlayService
// NowPlaying is defined in NowPlayingParcel.kt as @Parcelize data class

/**
 * Hooks into the system MediaSessionManager to detect the currently-playing track.
 *
 * On each new track:
 *   1. Broadcasts [NowPlaying] state to [LyricsOverlayService]
 *   2. Records the play in the DB (bumps play_count)
 *
 * We use [NotificationListenerService] as the entry point because it gives us
 * permission to read active MediaSessions — no root, no special system access.
 */
class MediaSessionListener : NotificationListenerService() {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var sessionManager: MediaSessionManager? = null
    private var currentTrackKey: String? = null

    private val sessionCallback = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        controllers?.forEach { controller -> controller.registerCallback(mediaCallback) }
    }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (state?.state == PlaybackState.STATE_PLAYING) refreshNowPlaying()
        }
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            refreshNowPlaying()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        sessionManager = getSystemService(MediaSessionManager::class.java)
        sessionManager?.addOnActiveSessionsChangedListener(
            sessionCallback,
            componentName
        )
        // Attach to any already-active sessions
        sessionManager?.getActiveSessions(componentName)
            ?.forEach { it.registerCallback(mediaCallback) }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        sessionManager?.removeOnActiveSessionsChangedListener(sessionCallback)
        scope.cancel()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Trigger a refresh in case a music app posted but we missed the session callback
        refreshNowPlaying()
    }

    // ─── Core logic ──────────────────────────────────────────────────────────

    private fun refreshNowPlaying() {
        val controllers = sessionManager?.getActiveSessions(componentName) ?: return
        val playing = controllers.firstOrNull { controller ->
            controller.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: return

        val meta = playing.metadata ?: return
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: return
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return
        val album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM)
        val durationMs = meta.getLong(MediaMetadata.METADATA_KEY_DURATION)

        val trackKey = "$artist::$title"
        if (trackKey == currentTrackKey) return   // same track — no-op
        currentTrackKey = trackKey

        val nowPlaying = NowPlaying(
            artist = artist,
            title = title,
            album = album,
            durationSec = if (durationMs > 0) (durationMs / 1000).toInt() else null,
            positionMs = playing.playbackState?.position ?: 0L
        )

        // Broadcast to overlay
        LyricsOverlayService.updateTrack(this, nowPlaying)

        // Record play in DB
        scope.launch {
            val app = application as HellsyApp
            app.repo.recordPlay(artist, title)
        }
    }
}

// NowPlaying is declared as @Parcelize in NowPlayingParcel.kt

package net.hellsy.lyrics.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.*
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import kotlinx.coroutines.*
import net.hellsy.lyrics.HellsyApp
import net.hellsy.lyrics.MainActivity
import net.hellsy.lyrics.R
import net.hellsy.lyrics.data.LrcParser
import net.hellsy.lyrics.data.LrcLine
import net.hellsy.lyrics.data.api.LyricResult
import net.hellsy.lyrics.media.NowPlaying

/**
 * Floating lyrics overlay drawn directly via [WindowManager].
 *
 * Lifecycle:
 *   - Started as a foreground service from [MainActivity] when the user enables overlay
 *   - Receives [NowPlaying] updates via [updateTrack] companion (LocalBroadcast equivalent)
 *   - Fetches lyrics via [LyricsRepository] and renders a draggable Compose overlay
 *
 * Dragging: touch-intercept on the drag handle only — lyrics area scrolls normally.
 */
class LyricsOverlayService : Service(), LifecycleOwner, SavedStateRegistryOwner {

    // ─── Lifecycle boilerplate for ComposeView outside Activity ──────────────

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    // ─── State ───────────────────────────────────────────────────────────────

    private lateinit var windowManager: WindowManager
    private var overlayView: ComposeView? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    // Compose state — driven by incoming NowPlaying broadcasts
    private val nowPlayingState = mutableStateOf<NowPlaying?>(null)
    private val lyricResultState = mutableStateOf<LyricResult?>(null)
    private val lrcLinesState = mutableStateOf<List<LrcLine>>(emptyList())
    private val isLoadingState = mutableStateOf(false)
    private val isCollapsedState = mutableStateOf(false)

    // ─── Window params ───────────────────────────────────────────────────────

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.START
        x = 32
        y = 120
    }

    // ─── Service lifecycle ───────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        windowManager = getSystemService(WindowManager::class.java)
        createOverlayView()
        startForeground(NOTIF_ID, buildNotification())

        // Register receiver for track updates from MediaSessionListener
        pendingIntent = this

        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_UPDATE_TRACK -> {
                @Suppress("DEPRECATION")
                val np = intent.getParcelableExtra<NowPlaying>(EXTRA_NOW_PLAYING) ?: return START_STICKY
                onNewTrack(np)
            }
            ACTION_STOP -> stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        overlayView?.let { windowManager.removeView(it) }
        overlayView = null
        scope.cancel()
        pendingIntent = null
        HellsyApp.prefs(this).edit().putBoolean("overlay_enabled", false).apply()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ─── Overlay view ─────────────────────────────────────────────────────────

    private fun createOverlayView() {
        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@LyricsOverlayService)
            setViewTreeSavedStateRegistryOwner(this@LyricsOverlayService)
            setContent {
                LyricsOverlay(
                    nowPlaying = nowPlayingState.value,
                    lyricResult = lyricResultState.value,
                    lrcLines = lrcLinesState.value,
                    isLoading = isLoadingState.value,
                    isCollapsed = isCollapsedState.value,
                    onToggleCollapse = { isCollapsedState.value = !isCollapsedState.value }
                )
            }
        }

        // Touch handling: move window on drag, pass through otherwise
        var initX = 0; var initY = 0; var initTouchX = 0f; var initTouchY = 0f
        view.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x; initY = params.y
                    initTouchX = ev.rawX; initTouchY = ev.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - initTouchX).toInt()
                    val dy = (ev.rawY - initTouchY).toInt()
                    if (dx * dx + dy * dy > 100) {   // moved >10px — it's a drag
                        params.x = initX + dx
                        params.y = initY - dy
                        windowManager.updateViewLayout(view, params)
                        true
                    } else false
                }
                else -> false
            }
        }

        windowManager.addView(view, params)
        overlayView = view
    }

    // ─── Track change ─────────────────────────────────────────────────────────

    private fun onNewTrack(np: NowPlaying) {
        nowPlayingState.value = np
        lyricResultState.value = null
        lrcLinesState.value = emptyList()
        isLoadingState.value = true

        scope.launch {
            val repo = (application as HellsyApp).repo
            val result = repo.get(
                artist = np.artist,
                title = np.title,
                album = np.album,
                durationSec = np.durationSec
            )
            lyricResultState.value = result
            lrcLinesState.value = result?.syncedLyrics
                ?.let { LrcParser.parse(it) }
                ?: emptyList()
            isLoadingState.value = false
        }
    }

    // ─── Foreground notification ───────────────────────────────────────────────

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(NOTIF_CHANNEL, "Lyrics Overlay", NotificationManager.IMPORTANCE_LOW)
        )
        val tapIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, LyricsOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, NOTIF_CHANNEL)
            .setSmallIcon(R.drawable.ic_lyrics_notif)
            .setContentTitle("hellsy lyrics")
            .setContentText("Overlay active")
            .setContentIntent(tapIntent)
            .addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
            .setOngoing(true)
            .build()
    }

    // ─── Companion (static entry points) ─────────────────────────────────────

    companion object {
        const val ACTION_UPDATE_TRACK = "net.hellsy.lyrics.UPDATE_TRACK"
        const val ACTION_STOP = "net.hellsy.lyrics.STOP"
        const val EXTRA_NOW_PLAYING = "now_playing"
        private const val NOTIF_ID = 1001
        private const val NOTIF_CHANNEL = "hellsy_lyrics_overlay"

        @Volatile private var pendingIntent: Context? = null

        /** Called by [MediaSessionListener] when a new track starts */
        fun updateTrack(ctx: Context, np: NowPlaying) {
            pendingIntent ?: return   // service not running
            val intent = Intent(ctx, LyricsOverlayService::class.java).apply {
                action = ACTION_UPDATE_TRACK
                putExtra(EXTRA_NOW_PLAYING, np)
            }
            ctx.startService(intent)
        }

        fun start(ctx: Context) {
            HellsyApp.prefs(ctx).edit().putBoolean("overlay_enabled", true).apply()
            ctx.startForegroundService(Intent(ctx, LyricsOverlayService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, LyricsOverlayService::class.java).setAction(ACTION_STOP))
        }
    }
}

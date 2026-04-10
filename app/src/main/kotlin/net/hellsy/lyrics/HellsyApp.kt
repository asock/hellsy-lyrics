package net.hellsy.lyrics

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import net.hellsy.lyrics.data.db.LyricsDatabase
import net.hellsy.lyrics.data.repository.LyricsRepository
import net.hellsy.lyrics.overlay.LyricsOverlayService

class HellsyApp : Application() {

    val db by lazy { LyricsDatabase.getInstance(this) }
    val repo by lazy { LyricsRepository(db.lyricsDao()) }

    override fun onCreate() {
        super.onCreate()
        // Nothing heavy here — DB is lazy
    }

    companion object {
        fun prefs(ctx: Context): SharedPreferences =
            ctx.getSharedPreferences("hellsy_lyrics", Context.MODE_PRIVATE)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val wasRunning = HellsyApp.prefs(context)
                .getBoolean("overlay_enabled", false)
            if (wasRunning) {
                LyricsOverlayService.start(context)
            }
        }
    }
}

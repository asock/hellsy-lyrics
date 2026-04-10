package net.hellsy.lyrics.media

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

// Re-declare NowPlaying as @Parcelize so it can travel in Intents
@Parcelize
data class NowPlaying(
    val artist: String,
    val title: String,
    val album: String? = null,
    val durationSec: Int? = null,
    val positionMs: Long = 0L
) : Parcelable

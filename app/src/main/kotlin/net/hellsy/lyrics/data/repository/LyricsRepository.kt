package net.hellsy.lyrics.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.hellsy.lyrics.data.api.LyricsApiClient
import net.hellsy.lyrics.data.api.LyricResult
import net.hellsy.lyrics.data.db.GzipHelper
import net.hellsy.lyrics.data.db.LyricsDao
import net.hellsy.lyrics.data.db.LyricsEntity

/**
 * Single source of truth for lyrics.
 *
 * Flow:
 *   1. Hit Room cache → return immediately if fresh
 *   2. On miss or stale → fetch from network (LRCLIB → lyrics.ovh)
 *   3. Compress and persist to Room
 *   4. Return result (or null if all sources fail)
 */
class LyricsRepository(
    private val dao: LyricsDao,
    private val api: LyricsApiClient = LyricsApiClient()
) {

    /**
     * Get lyrics for [artist]/[title]. Checks cache first.
     * @param forceRefresh bypass cache and re-fetch from network
     */
    suspend fun get(
        artist: String,
        title: String,
        album: String? = null,
        durationSec: Int? = null,
        forceRefresh: Boolean = false
    ): LyricResult? = withContext(Dispatchers.IO) {
        val key = normalize(artist) to normalize(title)

        // 1. Cache hit
        val cached = dao.get(key.first, key.second)
        if (cached != null && !forceRefresh && !cached.isStale()) {
            return@withContext cached.toResult()
        }

        // 2. Network fetch
        val result = api.fetch(artist, title, album, durationSec)
            ?: return@withContext cached?.toResult()  // serve stale rather than nothing

        // 3. Persist (compressed)
        dao.upsert(
            LyricsEntity(
                artist = key.first,
                title = key.second,
                album = result.album,
                durationSec = result.durationSec,
                plainLyricsGz = result.plainLyrics?.let { GzipHelper.compress(it) },
                syncedLyricsGz = result.syncedLyrics?.let { GzipHelper.compress(it) },
                source = result.source,
                // preserve play stats from existing record
                playCount = cached?.playCount ?: 0,
                lastPlayed = cached?.lastPlayed ?: 0
            )
        )

        result
    }

    /** Called by MediaSessionListener on each new track */
    suspend fun recordPlay(artist: String, title: String) = withContext(Dispatchers.IO) {
        dao.recordPlay(normalize(artist), normalize(title))
    }

    /** Pre-fetch a batch (used by learning worker) */
    suspend fun prefetchIfMissing(
        artist: String,
        title: String,
        album: String? = null,
        durationSec: Int? = null
    ) = withContext(Dispatchers.IO) {
        val key = normalize(artist) to normalize(title)
        val cached = dao.get(key.first, key.second)
        if (cached == null || cached.isStale()) {
            get(artist, title, album, durationSec)
        }
    }

    suspend fun dbStats(): DbStats = withContext(Dispatchers.IO) {
        DbStats(
            trackCount = dao.count(),
            compressedBytes = dao.totalCompressedBytes() ?: 0L
        )
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    /** Normalize artist/title for consistent cache keying */
    private fun normalize(s: String) = s.trim().lowercase()

    private fun LyricsEntity.toResult() = LyricResult(
        artist = artist,
        title = title,
        album = album,
        durationSec = durationSec,
        plainLyrics = plainLyrics(),
        syncedLyrics = syncedLyrics(),
        source = source
    )
}

data class DbStats(val trackCount: Int, val compressedBytes: Long) {
    val compressedKb get() = compressedBytes / 1024
}

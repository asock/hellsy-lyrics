package net.hellsy.lyrics.learning

import android.content.Context
import androidx.work.*
import net.hellsy.lyrics.HellsyApp
import java.util.concurrent.TimeUnit

/**
 * Background learning worker — runs every 12 hours via [WorkManager].
 *
 * Does three things:
 *   1. **Refetch stale lyrics** — popular tracks (playCount >= 3) whose lyrics
 *      are older than 30 days get silently re-fetched and re-compressed.
 *   2. **Prune cold entries** — tracks not played in 90 days with <3 plays
 *      are deleted to keep the DB lean.
 *   3. **Stats log** — logs DB size after maintenance.
 */
class LyricsWorker(
    ctx: Context,
    params: WorkerParameters
) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as HellsyApp
        val dao = app.db.lyricsDao()
        val repo = app.repo

        return try {
            // ── 1. Refetch stale popular tracks ──────────────────────────────
            val staleMs = System.currentTimeMillis() - STALE_THRESHOLD_MS
            val stale = dao.getStalePopular(olderThanMs = staleMs, minPlays = 3, limit = 50)
            stale.forEach { entity ->
                repo.prefetchIfMissing(entity.artist, entity.title, entity.album, entity.durationSec)
            }

            // ── 2. Prune cold entries ─────────────────────────────────────────
            val coldThresholdMs = System.currentTimeMillis() - COLD_THRESHOLD_MS
            val pruned = dao.pruneUnplayed(maxPlays = 2, unplayedSinceMs = coldThresholdMs)

            // ── 3. Stats ──────────────────────────────────────────────────────
            val stats = repo.dbStats()
            android.util.Log.i(
                TAG,
                "Learning run complete: refreshed=${stale.size} pruned=$pruned " +
                "tracks=${stats.trackCount} size=${stats.compressedKb}KB"
            )

            Result.success()
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Learning worker failed", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "HellsyLearner"
        private const val WORK_NAME = "hellsy_lyrics_learning"
        private val STALE_THRESHOLD_MS = 30L * 24 * 60 * 60 * 1000   // 30 days
        private val COLD_THRESHOLD_MS  = 90L * 24 * 60 * 60 * 1000   // 90 days

        /** Enqueue the periodic worker. Safe to call multiple times — de-duped by name. */
        fun schedule(ctx: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()

            val request = PeriodicWorkRequestBuilder<LyricsWorker>(12, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.HOURS)
                .build()

            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        /** Cancel — called when user disables the app entirely */
        fun cancel(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork(WORK_NAME)
        }
    }
}

package net.hellsy.lyrics.data.db

import android.content.Context
import androidx.room.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

// ─── Entity ──────────────────────────────────────────────────────────────────

@Entity(
    tableName = "lyrics",
    indices = [Index(value = ["artist", "title"], unique = true)]
)
data class LyricsEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,

    @ColumnInfo(name = "artist") val artist: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "album") val album: String? = null,
    @ColumnInfo(name = "duration_sec") val durationSec: Int? = null,

    /** Plain text lyrics — stored as GZIP-compressed blob. ~65% smaller than raw UTF-8. */
    @ColumnInfo(name = "plain_lyrics_gz", typeAffinity = ColumnInfo.BLOB)
    val plainLyricsGz: ByteArray? = null,

    /** LRC synced lyrics (timestamps + text) — compressed. */
    @ColumnInfo(name = "synced_lyrics_gz", typeAffinity = ColumnInfo.BLOB)
    val syncedLyricsGz: ByteArray? = null,

    /** Unix millis when this record was last fetched from network */
    @ColumnInfo(name = "fetched_at") val fetchedAt: Long = System.currentTimeMillis(),

    /** Unix millis when track was last played (updated by MediaSessionListener) */
    @ColumnInfo(name = "last_played") val lastPlayed: Long = 0,

    /** Total play count — drives learning/pre-fetch priority */
    @ColumnInfo(name = "play_count") val playCount: Int = 0,

    /** Source: "lrclib" | "lyrics.ovh" | "manual" */
    @ColumnInfo(name = "source") val source: String = "lrclib"
) {
    /** Decompress plain lyrics on access */
    fun plainLyrics(): String? = plainLyricsGz?.let { GzipHelper.decompress(it) }

    /** Decompress synced lyrics on access */
    fun syncedLyrics(): String? = syncedLyricsGz?.let { GzipHelper.decompress(it) }

    /** Staleness: refetch if >30 days old */
    fun isStale(): Boolean =
        System.currentTimeMillis() - fetchedAt > 30L * 24 * 60 * 60 * 1000
}

// ─── GZIP helper ─────────────────────────────────────────────────────────────

object GzipHelper {
    fun compress(text: String): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz -> gz.write(text.toByteArray(Charsets.UTF_8)) }
        return baos.toByteArray()
    }

    fun decompress(bytes: ByteArray): String {
        GZIPInputStream(ByteArrayInputStream(bytes)).use { gz ->
            return gz.readBytes().toString(Charsets.UTF_8)
        }
    }
}

// ─── DAO ─────────────────────────────────────────────────────────────────────

@Dao
interface LyricsDao {

    @Query("SELECT * FROM lyrics WHERE artist = :artist AND title = :title LIMIT 1")
    suspend fun get(artist: String, title: String): LyricsEntity?

    @Query("SELECT * FROM lyrics WHERE artist = :artist LIMIT 20")
    suspend fun getByArtist(artist: String): List<LyricsEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LyricsEntity): Long

    /** Bump play count + last_played on each listen */
    @Query("""
        UPDATE lyrics SET
            play_count = play_count + 1,
            last_played = :nowMs
        WHERE artist = :artist AND title = :title
    """)
    suspend fun recordPlay(artist: String, title: String, nowMs: Long = System.currentTimeMillis())

    /** Learning: find stale entries that are still played regularly */
    @Query("""
        SELECT * FROM lyrics
        WHERE fetched_at < :olderThanMs
          AND play_count >= :minPlays
        ORDER BY play_count DESC
        LIMIT :limit
    """)
    suspend fun getStalePopular(
        olderThanMs: Long,
        minPlays: Int = 3,
        limit: Int = 50
    ): List<LyricsEntity>

    /** Prune: remove low-play, long-unplayed entries to cap DB size */
    @Query("""
        DELETE FROM lyrics
        WHERE play_count < :maxPlays
          AND last_played < :unplayedSinceMs
    """)
    suspend fun pruneUnplayed(maxPlays: Int = 2, unplayedSinceMs: Long): Int

    /** DB stats for debug/settings screen */
    @Query("SELECT COUNT(*) FROM lyrics")
    suspend fun count(): Int

    @Query("SELECT SUM(LENGTH(plain_lyrics_gz) + LENGTH(synced_lyrics_gz)) FROM lyrics")
    suspend fun totalCompressedBytes(): Long?
}

// ─── Database ────────────────────────────────────────────────────────────────

@Database(entities = [LyricsEntity::class], version = 1, exportSchema = false)
abstract class LyricsDatabase : RoomDatabase() {
    abstract fun lyricsDao(): LyricsDao

    companion object {
        @Volatile
        private var INSTANCE: LyricsDatabase? = null

        fun getInstance(ctx: Context): LyricsDatabase =
            INSTANCE ?: synchronized(this) {
                Room.databaseBuilder(
                    ctx.applicationContext,
                    LyricsDatabase::class.java,
                    "hellsy_lyrics.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
    }
}

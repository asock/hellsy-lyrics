package net.hellsy.lyrics.data.api

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Unified lyrics fetcher.
 *
 * Priority chain:
 *   1. LRCLIB  — free, no auth, returns synced LRC + plain text
 *   2. lyrics.ovh — free fallback, plain text only
 *
 * Both return [LyricResult] or null on miss/error.
 */
class LyricsApiClient {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header("User-Agent", "hellsy-lyrics/1.0 (https://hellsy.net)")
                .build()
            chain.proceed(req)
        }
        .build()

    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val lrclibAdapter = moshi.adapter(LrclibResponse::class.java)

    // ─── Public ──────────────────────────────────────────────────────────────

    /** Fetch lyrics for a track. Returns null if nothing found on any source. */
    suspend fun fetch(
        artist: String,
        title: String,
        album: String? = null,
        durationSec: Int? = null
    ): LyricResult? {
        return fetchFromLrclib(artist, title, album, durationSec)
            ?: fetchFromLyricsOvh(artist, title)
    }

    // ─── LRCLIB ──────────────────────────────────────────────────────────────

    private fun fetchFromLrclib(
        artist: String,
        title: String,
        album: String?,
        durationSec: Int?
    ): LyricResult? {
        val sb = StringBuilder("https://lrclib.net/api/get?")
        sb.append("artist_name=").append(artist.urlEncode())
        sb.append("&track_name=").append(title.urlEncode())
        album?.let { sb.append("&album_name=").append(it.urlEncode()) }
        durationSec?.let { sb.append("&duration=").append(it) }

        val req = Request.Builder().url(sb.toString()).build()

        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val parsed = lrclibAdapter.fromJson(body) ?: return null
                if (parsed.instrumental == true) return null   // skip karaoke instrumentals

                LyricResult(
                    artist = artist,
                    title = title,
                    album = parsed.albumName,
                    durationSec = parsed.duration?.toInt(),
                    plainLyrics = parsed.plainLyrics,
                    syncedLyrics = parsed.syncedLyrics,
                    source = "lrclib"
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    // ─── lyrics.ovh fallback ─────────────────────────────────────────────────

    private fun fetchFromLyricsOvh(artist: String, title: String): LyricResult? {
        val url = "https://api.lyrics.ovh/v1/${artist.urlEncode()}/${title.urlEncode()}"
        val req = Request.Builder().url(url).build()

        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                // Response: {"lyrics":"..."} or {"error":"..."}
                if (body.contains("\"error\"")) return null
                val lyricsStart = body.indexOf("\"lyrics\":")
                if (lyricsStart < 0) return null
                val start = body.indexOf('"', lyricsStart + 9) + 1
                val end = body.lastIndexOf('"')
                if (end <= start) return null
                val lyrics = body.substring(start, end)
                    .replace("\\n", "\n")
                    .replace("\\r", "")
                    .replace("\\\"", "\"")

                LyricResult(
                    artist = artist,
                    title = title,
                    plainLyrics = lyrics,
                    syncedLyrics = null,
                    source = "lyrics.ovh"
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private fun String.urlEncode(): String = URLEncoder.encode(this, "UTF-8")
}

// ─── DTOs ─────────────────────────────────────────────────────────────────────

@JsonClass(generateAdapter = true)
data class LrclibResponse(
    val id: Int? = null,
    @Json(name = "trackName") val trackName: String? = null,
    @Json(name = "artistName") val artistName: String? = null,
    @Json(name = "albumName") val albumName: String? = null,
    val duration: Double? = null,
    val instrumental: Boolean? = null,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null
)

// ─── Result model ─────────────────────────────────────────────────────────────

data class LyricResult(
    val artist: String,
    val title: String,
    val album: String? = null,
    val durationSec: Int? = null,
    val plainLyrics: String?,
    val syncedLyrics: String?,   // LRC format: "[mm:ss.xx] line text"
    val source: String
) {
    fun hasSynced() = !syncedLyrics.isNullOrBlank()
    fun hasAny() = !plainLyrics.isNullOrBlank() || hasSynced()
}

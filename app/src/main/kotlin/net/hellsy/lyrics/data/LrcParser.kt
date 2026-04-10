package net.hellsy.lyrics.data

/**
 * Parses LRC format into a sorted list of [LrcLine].
 *
 * Example input:
 *   [00:12.34] Some lyric line
 *   [00:16.00] Another line
 *   [00:18.50]
 */
object LrcParser {

    private val LINE_REGEX = Regex("""^\[(\d{2}):(\d{2})\.(\d{2,3})\](.*)$""")

    fun parse(lrc: String): List<LrcLine> {
        return lrc.lines()
            .mapNotNull { line ->
                val match = LINE_REGEX.matchEntire(line.trim()) ?: return@mapNotNull null
                val (min, sec, csec, text) = match.destructured
                val ms = min.toLong() * 60_000 +
                         sec.toLong() * 1_000 +
                         // handle both centiseconds (2 digits) and milliseconds (3 digits)
                         if (csec.length == 3) csec.toLong() else csec.toLong() * 10
                LrcLine(ms, text.trim())
            }
            .sortedBy { it.timeMs }
    }

    /**
     * Given current playback position [posMs], returns the index of the active line.
     * Returns -1 if before the first line.
     */
    fun activeIndex(lines: List<LrcLine>, posMs: Long): Int {
        if (lines.isEmpty()) return -1
        var idx = lines.indexOfLast { it.timeMs <= posMs }
        return idx
    }
}

data class LrcLine(
    val timeMs: Long,
    val text: String
) {
    val isEmpty get() = text.isBlank()
}

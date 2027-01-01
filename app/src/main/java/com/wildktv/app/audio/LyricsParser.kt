package com.wildktv.app.audio

data class LyricWord(
    val startMs: Long,
    val durationMs: Long,
    val text: String
)

data class LyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList()
)

object LyricsParser {
    private val lrcTimeRegex = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    private val yrcLineRegex = Regex("^\\[(\\d+),(\\d+)](.*)$")
    private val yrcWordRegex = Regex("\\((\\d+),(\\d+),\\d+\\)([^(]*)")

    fun parse(raw: String?): List<LyricLine> {
        if (raw.isNullOrBlank()) return emptyList()
        val lines = raw.lines()

        // Try YRC (word-by-word NetEase karaoke format) first
        val yrcParsed = mutableListOf<LyricLine>()
        for (line in lines) {
            val trimmed = line.trim()
            val m = yrcLineRegex.matchEntire(trimmed) ?: continue
            val startMs = m.groupValues[1].toLongOrNull() ?: continue
            val durMs = m.groupValues[2].toLongOrNull() ?: 3000L
            val body = m.groupValues[3]
            val words = mutableListOf<LyricWord>()
            val fullText = StringBuilder()
            for (wm in yrcWordRegex.findAll(body)) {
                val wStart = wm.groupValues[1].toLongOrNull() ?: startMs
                val wDur = wm.groupValues[2].toLongOrNull() ?: 200L
                val wText = wm.groupValues[3]
                if (wText.isNotEmpty()) {
                    words.add(LyricWord(wStart, wDur, wText))
                    fullText.append(wText)
                }
            }
            val cleanedFull = fullText.toString().trimEnd()
            if (cleanedFull.isNotBlank()) {
                yrcParsed.add(LyricLine(startMs, startMs + durMs, cleanedFull, words))
            }
        }
        if (yrcParsed.size >= 3) {
            val sortedYrc = yrcParsed.sortedBy { it.startMs }.toMutableList()
            val yrcMaxMs = sortedYrc.last().endMs
            // If NetEase YRC was truncated and supplemented with trailing standard LRC lines, merge them cleanly
            val trailingLrc = parseStandardLrc(lines).filter { it.startMs > yrcMaxMs + 2500L }
            if (trailingLrc.isNotEmpty()) {
                sortedYrc.addAll(trailingLrc)
            }
            return sortedYrc
        }

        return parseStandardLrc(lines)
    }

    private fun parseStandardLrc(lines: List<String>): List<LyricLine> {
        val rawEntries = mutableListOf<Pair<Long, String>>()
        for (line in lines) {
            val matches = lrcTimeRegex.findAll(line).toList()
            if (matches.isEmpty()) continue
            val text = line.replace(lrcTimeRegex, "").trim()
            if (text.isEmpty()) continue
            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = m.groupValues[3]
                val ms = when (fracRaw.length) {
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    3 -> fracRaw.toLongOrNull() ?: 0L
                    else -> 0L
                }
                val ts = min * 60_000L + sec * 1_000L + ms
                rawEntries.add(ts to text)
            }
        }

        val sorted = rawEntries.sortedBy { it.first }
        return sorted.mapIndexed { idx, (start, text) ->
            val nextStart = sorted.getOrNull(idx + 1)?.first ?: (start + 5000L)
            val end = (nextStart - 80L).coerceAtLeast(start + 1000L).coerceAtMost(start + 12000L)
            LyricLine(startMs = start, endMs = end, text = text)
        }
    }

    /**
     * O(log N) binary search for the active lyric line index at [positionMs].
     * Returns -1 if [lyrics] is empty or [positionMs] is before the first line.
     */
    fun findActiveLineIndex(lyrics: List<LyricLine>, positionMs: Long): Int {
        if (lyrics.isEmpty()) return -1
        var lo = 0
        var hi = lyrics.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lyrics[mid].startMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    /**
     * Computes exact fractional character position (0f .. line.text.length) at [positionMs]
     * for pixel-accurate single-line and multi-line karaoke sweep via TextLayoutResult.
     */
    fun charProgress(line: LyricLine, positionMs: Long): Float {
        val totalChars = line.text.length
        if (totalChars <= 0 || positionMs <= line.startMs) return 0f
        if (positionMs >= line.endMs) return totalChars.toFloat()

        if (line.words.isNotEmpty()) {
            var coveredChars = 0f
            for (w in line.words) {
                val wEnd = w.startMs + w.durationMs.coerceAtLeast(1L)
                when {
                    positionMs >= wEnd -> coveredChars += w.text.length
                    positionMs > w.startMs -> {
                        val frac = (positionMs - w.startMs).toFloat() / (wEnd - w.startMs).toFloat()
                        coveredChars += w.text.length * frac.coerceIn(0f, 1f)
                        break
                    }
                    else -> break
                }
            }
            return coveredChars.coerceIn(0f, totalChars.toFloat())
        }

        val span = (line.endMs - line.startMs).coerceAtLeast(1L)
        val frac = ((positionMs - line.startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
        return frac * totalChars.toFloat()
    }

    /**
     * Computes 0f..1f horizontal color-wipe progress for a given line at [positionMs].
     */
    fun lineProgress(line: LyricLine, positionMs: Long): Float {
        val totalChars = line.text.length.coerceAtLeast(1)
        return (charProgress(line, positionMs) / totalChars.toFloat()).coerceIn(0f, 1f)
    }
}

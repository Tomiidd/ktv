package com.wildktv.app.network

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Fetches synced karaoke lyrics (LRC / YRC word-by-word) from NetEase public API
 * with aggressive Bilibili KTV title cleaning and LRCLIB fallback.
 */
class LyricsApi(
    private val client: OkHttpClient = BilibiliApi.defaultClient()
) {
    companion object {
        private const val TAG = "WildKTV_Lyrics"
        private val PUNCT_REGEX = Regex("[【】\\[\\]()（）《》「」『』<>|｜/\\\\—–\\-_·•:：,，!！?？~～]")
        private val NOISE_TAG_REGEX = Regex(
            "(?i)(ktv版?|纯?伴奏版?|消音版?|高清mv|官方mv|mv|原唱|原版|完整版|无水印|动态歌词|滚动歌词|带歌词|纯享版|立体声|无损|卡拉ok|hi-?res音频?|hi-?res|4k画质重制|4k|1080p|60fps|男女对唱|合唱版|降调版|升调版|歌词版|字幕版|字幕|高音质|hd)"
        )
        private val GENERIC_ARTIST_REGEX = Regex("^(本地曲库|U盘曲库|U盘视频|U盘音频|未知歌手|U盘 ·.*)$")
        private val YRC_LINE_START_REGEX = Regex("^\\[(\\d+),(\\d+)]")
        private val LRC_LINE_START_REGEX = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")
        private val MULTI_SPACE_REGEX = Regex("\\s+")

        fun cleanForLyrics(raw: String): String {
            return raw
                .replace(PUNCT_REGEX, " ")
                .replace(NOISE_TAG_REGEX, " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
        }
    }

    suspend fun fetchLyrics(title: String, artist: String, durationSec: Int = 0): String? = withContext(Dispatchers.IO) {
        val cleanedTitle = cleanForLyrics(title)
        val cleanedArtist = cleanForLyrics(artist)
        if (cleanedTitle.isEmpty() && cleanedArtist.isEmpty()) return@withContext null

        val queries = linkedSetOf<String>()
        val hasUsefulArtist = cleanedArtist.isNotBlank() &&
            !GENERIC_ARTIST_REGEX.matches(artist.trim()) &&
            !cleanedTitle.contains(cleanedArtist, ignoreCase = true)
        // 1. Combined title + artist first when artist looks meaningful (handles swapped/split Bilibili titles
        //    such as title="刀郎【Hi", artist="冲动的惩罚" so we don't search bare "刀郎"!)
        if (cleanedTitle.isNotBlank() && hasUsefulArtist) {
            queries.add("$cleanedTitle $cleanedArtist")
        }
        // 2. Clean title alone (handles when artist is an unrelated Bilibili uploader nickname)
        if (cleanedTitle.isNotBlank()) queries.add(cleanedTitle)
        // 3. Clean artist alone as fallback if title got mangled to just singer/tag
        if (hasUsefulArtist && cleanedArtist.length >= 2) queries.add(cleanedArtist)
        // 4. Individual tokens if multi-word title still had extra words
        val tokens = cleanedTitle.split(" ").filter { it.length >= 2 }
        if (tokens.size >= 2) {
            queries.add("${tokens[0]} ${tokens[1]}")
            queries.add(tokens.last())
            queries.add(tokens.first())
        }

        for (q in queries) {
            val lrc = fetchFromNetEase(q, durationSec)
            if (!lrc.isNullOrBlank()) {
                Log.i(TAG, "Matched NetEase lyrics for query='$q' dur=${durationSec}s (${lrc.length} chars)")
                return@withContext lrc
            }
        }

        // Fallback: LRCLIB open karaoke lyrics database (with duration matching)
        fetchFromLrcLib(cleanedTitle.ifBlank { title }, cleanedArtist, durationSec)
    }

    private fun fetchFromNetEase(query: String, durationSec: Int): String? = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val searchReq = Request.Builder()
            .url("https://music.163.com/api/search/get/web?s=$encoded&type=1&limit=8")
            .header("User-Agent", BilibiliApi.USER_AGENT)
            .header("Referer", "https://music.163.com/")
            .build()

        // Pair of (songId, durationMs)
        val candidates = mutableListOf<Pair<Long, Long>>()
        client.newCall(searchReq).execute().use { resp ->
            val root = JSONObject(resp.body?.string().orEmpty())
            val songs = root.optJSONObject("result")?.optJSONArray("songs")
            if (songs != null) {
                for (i in 0 until songs.length().coerceAtMost(8)) {
                    val obj = songs.getJSONObject(i)
                    val id = obj.optLong("id", 0L)
                    val durMs = obj.optLong("duration", 0L)
                    if (id > 0L) candidates.add(id to durMs)
                }
            }
        }

        val orderedCandidates = if (durationSec > 10 && candidates.size > 1) {
            val targetMs = durationSec * 1000L
            candidates.sortedBy { (_, durMs) ->
                if (durMs > 0L) kotlin.math.abs(durMs - targetMs) else Long.MAX_VALUE / 2
            }.take(4)
        } else {
            candidates.take(4)
        }

        val targetMs = durationSec * 1000L
        var fallbackLrc: String? = null
        var fallbackDiffMs = Long.MAX_VALUE
        for ((songId, durMs) in orderedCandidates) {
            val diffMs = if (durationSec > 10 && durMs > 0L) kotlin.math.abs(durMs - targetMs) else 0L
            val lyricReq = Request.Builder()
                .url("https://music.163.com/api/song/lyric?id=$songId&lv=1&kv=1&yv=1")
                .header("User-Agent", BilibiliApi.USER_AGENT)
                .header("Referer", "https://music.163.com/")
                .build()

            client.newCall(lyricReq).execute().use { resp ->
                val root = JSONObject(resp.body?.string().orEmpty())
                val yrc = root.optJSONObject("yrc")?.optString("lyric").orEmpty()
                val lrc = root.optJSONObject("lrc")?.optString("lyric").orEmpty()
                val hasYrc = yrc.isNotBlank() && yrc.contains("[") && yrc.length > 60
                val hasLrc = lrc.isNotBlank() && lrc.contains("[") && lrc.length > 60

                // Never let a wildly mismatched duration (e.g. a 376s Live edit vs 472s studio)
                // steal priority from a duration-matched candidate just because it has YRC.
                if (hasYrc && (fallbackLrc == null || diffMs <= 15_000L || diffMs <= fallbackDiffMs + 5_000L)) {
                    return@runCatching mergeTruncatedYrcWithLrc(yrc, lrc)
                }
                if (hasLrc && fallbackLrc == null) {
                    fallbackLrc = lrc
                    fallbackDiffMs = diffMs
                }
            }
        }
        fallbackLrc
    }.getOrNull()

    /**
     * Some NetEase YRC word-by-word entries are truncated before the song's final chorus/reprise
     * (e.g. stopping at 06:03 while standard LRC continues to 07:37). When that happens, append
     * the missing trailing LRC lines so word-by-word precision is preserved without losing the ending.
     */
    private fun mergeTruncatedYrcWithLrc(yrc: String, lrc: String): String {
        if (lrc.isBlank() || !lrc.contains("[")) return yrc
        var maxYrcMs = 0L
        for (line in yrc.lines()) {
            val m = YRC_LINE_START_REGEX.find(line.trim()) ?: continue
            val s = m.groupValues[1].toLongOrNull() ?: continue
            val d = m.groupValues[2].toLongOrNull() ?: 0L
            if (s + d > maxYrcMs) maxYrcMs = s + d
        }
        if (maxYrcMs <= 0L) return yrc

        val extraLines = mutableListOf<String>()
        var maxLrcMs = 0L
        for (line in lrc.lines()) {
            val m = LRC_LINE_START_REGEX.find(line) ?: continue
            val min = m.groupValues[1].toLongOrNull() ?: continue
            val sec = m.groupValues[2].toLongOrNull() ?: continue
            val frac = m.groupValues[3]
            val ms = when (frac.length) {
                1 -> (frac.toLongOrNull() ?: 0L) * 100L
                2 -> (frac.toLongOrNull() ?: 0L) * 10L
                3 -> frac.toLongOrNull() ?: 0L
                else -> 0L
            }
            val ts = min * 60_000L + sec * 1_000L + ms
            if (ts > maxLrcMs) maxLrcMs = ts
            if (ts > maxYrcMs + 2500L) {
                extraLines.add(line)
            }
        }
        return if (maxLrcMs - maxYrcMs >= 20_000L && extraLines.isNotEmpty()) {
            yrc.trimEnd() + "\n" + extraLines.joinToString("\n")
        } else {
            yrc
        }
    }

    private fun fetchFromLrcLib(title: String, artist: String, durationSec: Int): String? = runCatching {
        val q = URLEncoder.encode("$title $artist".trim(), "UTF-8")
        val req = Request.Builder()
            .url("https://lrclib.net/api/search?q=$q")
            .header("User-Agent", "WildKTV/2.0")
            .build()
        client.newCall(req).execute().use { resp ->
            val arr = org.json.JSONArray(resp.body?.string().orEmpty())
            var bestLrc: String? = null
            var bestDiff = Int.MAX_VALUE
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val synced = obj.optString("syncedLyrics")
                if (synced.isBlank() || !synced.contains("[")) continue
                if (durationSec <= 10) return@runCatching synced
                val dur = obj.optDouble("duration", -1.0).toInt()
                val diff = if (dur > 0) kotlin.math.abs(dur - durationSec) else 9999
                if (diff < bestDiff) {
                    bestDiff = diff
                    bestLrc = synced
                }
            }
            bestLrc
        }
    }.getOrNull()
}

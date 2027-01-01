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
            "(?i)(ktv版?|纯?伴奏版?|消音版?|高清mv|官方mv|mv|原唱|原版|完整版|无水印|动态歌词|滚动歌词|带歌词|纯享版|立体声|无损|卡拉ok|4k|1080p|60fps|男女对唱|合唱版|降调版|升调版|歌词版|字幕版|字幕|高音质|hd)"
        )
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
        // 1. Clean title alone first (Bilibili KTV titles usually already contain "Artist Song",
        //    whereas `artist` is often the Bilibili uploader's random nickname!)
        if (cleanedTitle.isNotBlank()) queries.add(cleanedTitle)
        // 2. Clean title + artist (for when title is just "泡沫" and artist is "邓紫棋")
        if (cleanedTitle.isNotBlank() && cleanedArtist.isNotBlank() && !cleanedTitle.contains(cleanedArtist, ignoreCase = true)) {
            queries.add("$cleanedTitle $cleanedArtist")
        }
        // 3. Individual tokens if multi-word title still had extra words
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

        val orderedIds = if (durationSec > 10 && candidates.size > 1) {
            val targetMs = durationSec * 1000L
            candidates.sortedBy { (_, durMs) ->
                if (durMs > 0L) kotlin.math.abs(durMs - targetMs) else Long.MAX_VALUE / 2
            }.take(4).map { it.first }
        } else {
            candidates.take(4).map { it.first }
        }

        var fallbackLrc: String? = null
        for (songId in orderedIds) {
            val lyricReq = Request.Builder()
                .url("https://music.163.com/api/song/lyric?id=$songId&lv=1&kv=1&yv=1")
                .header("User-Agent", BilibiliApi.USER_AGENT)
                .header("Referer", "https://music.163.com/")
                .build()

            client.newCall(lyricReq).execute().use { resp ->
                val root = JSONObject(resp.body?.string().orEmpty())
                val yrc = root.optJSONObject("yrc")?.optString("lyric").orEmpty()
                if (yrc.isNotBlank() && yrc.contains("[") && yrc.length > 60) return@runCatching yrc
                val lrc = root.optJSONObject("lrc")?.optString("lyric").orEmpty()
                if (fallbackLrc == null && lrc.isNotBlank() && lrc.contains("[") && lrc.length > 60) {
                    fallbackLrc = lrc
                }
            }
        }
        fallbackLrc
    }.getOrNull()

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

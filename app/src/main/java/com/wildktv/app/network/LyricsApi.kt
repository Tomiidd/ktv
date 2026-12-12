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

    suspend fun fetchLyrics(title: String, artist: String): String? = withContext(Dispatchers.IO) {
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
            val lrc = fetchFromNetEase(q)
            if (!lrc.isNullOrBlank()) {
                Log.i(TAG, "Matched NetEase lyrics for query='$q' (${lrc.length} chars)")
                return@withContext lrc
            }
        }

        // Fallback: LRCLIB open karaoke lyrics database
        fetchFromLrcLib(cleanedTitle.ifBlank { title }, cleanedArtist)
    }

    private fun fetchFromNetEase(query: String): String? = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val searchReq = Request.Builder()
            .url("https://music.163.com/api/search/get/web?s=$encoded&type=1&limit=5")
            .header("User-Agent", BilibiliApi.USER_AGENT)
            .header("Referer", "https://music.163.com/")
            .build()

        val candidateIds = mutableListOf<Long>()
        client.newCall(searchReq).execute().use { resp ->
            val root = JSONObject(resp.body?.string().orEmpty())
            val songs = root.optJSONObject("result")?.optJSONArray("songs")
            if (songs != null) {
                for (i in 0 until songs.length().coerceAtMost(3)) {
                    val id = songs.getJSONObject(i).optLong("id", 0L)
                    if (id > 0L) candidateIds.add(id)
                }
            }
        }

        for (songId in candidateIds) {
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
                if (lrc.isNotBlank() && lrc.contains("[") && lrc.length > 60) return@runCatching lrc
            }
        }
        null
    }.getOrNull()

    private fun fetchFromLrcLib(title: String, artist: String): String? = runCatching {
        val q = URLEncoder.encode("$title $artist".trim(), "UTF-8")
        val req = Request.Builder()
            .url("https://lrclib.net/api/search?q=$q")
            .header("User-Agent", "WildKTV/2.0")
            .build()
        client.newCall(req).execute().use { resp ->
            val arr = org.json.JSONArray(resp.body?.string().orEmpty())
            for (i in 0 until arr.length()) {
                val synced = arr.getJSONObject(i).optString("syncedLyrics")
                if (synced.isNotBlank() && synced.contains("[")) return@runCatching synced
            }
        }
        null
    }.getOrNull()
}

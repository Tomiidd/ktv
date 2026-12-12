package com.wildktv.app.network

import android.util.Log
import com.wildktv.app.data.OnlineTrack
import com.wildktv.app.data.SearchCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.TreeMap
import java.util.concurrent.TimeUnit

class BilibiliApi(
    val okHttpClient: OkHttpClient = defaultClient()
) {
    @Volatile
    private var cachedCookie: String? = null

    @Volatile
    private var cachedMixinKey: String? = null

    @Volatile
    private var mixinKeyFetchedAt: Long = 0L

    companion object {
        private const val TAG = "WildKTV_Bili"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        const val REFERER = "https://www.bilibili.com/"

        private val MIXIN_KEY_ENC_TAB = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
            37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52
        )

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private suspend fun ensureCookie(forceRefresh: Boolean = false): String = withContext(Dispatchers.IO) {
        if (!forceRefresh) cachedCookie?.let { return@withContext it }
        val fallback = "buvid3=WILDKTV-${System.currentTimeMillis()}-001infoc"
        runCatching {
            val req = Request.Builder()
                .url("https://api.bilibili.com/x/frontend/finger/spi")
                .header("User-Agent", USER_AGENT)
                .header("Referer", REFERER)
                .header("Accept", "application/json, text/plain, */*")
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val data = JSONObject(body).optJSONObject("data")
                val b3 = data?.optString("b_3").orEmpty()
                val b4 = data?.optString("b_4").orEmpty()
                if (b3.isNotBlank()) {
                    val ck = if (b4.isNotBlank()) "buvid3=$b3; buvid4=$b4" else "buvid3=$b3"
                    cachedCookie = ck
                    return@withContext ck
                }
            }
        }.onFailure {
            Log.w(TAG, "ensureCookie failed: ${it.message}")
        }
        cachedCookie = fallback
        fallback
    }

    private suspend fun ensureWbiMixinKey(): String? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (cachedMixinKey != null && now - mixinKeyFetchedAt < 30 * 60_000L) {
            return@withContext cachedMixinKey
        }
        runCatching {
            val cookie = ensureCookie()
            val req = Request.Builder()
                .url("https://api.bilibili.com/x/web-interface/nav")
                .header("User-Agent", USER_AGENT)
                .header("Referer", REFERER)
                .header("Cookie", cookie)
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                val data = JSONObject(resp.body?.string().orEmpty()).optJSONObject("data")
                val wbiImg = data?.optJSONObject("wbi_img")
                val imgUrl = wbiImg?.optString("img_url").orEmpty()
                val subUrl = wbiImg?.optString("sub_url").orEmpty()
                val imgKey = imgUrl.substringAfterLast("/").substringBefore(".")
                val subKey = subUrl.substringAfterLast("/").substringBefore(".")
                val orig = imgKey + subKey
                if (orig.length >= 64) {
                    val sb = StringBuilder(32)
                    for (i in 0 until 32) {
                        sb.append(orig[MIXIN_KEY_ENC_TAB[i]])
                    }
                    cachedMixinKey = sb.toString()
                    mixinKeyFetchedAt = now
                    return@withContext cachedMixinKey
                }
            }
        }
        null
    }

    private fun buildWbiQuery(params: Map<String, String>, mixinKey: String): String {
        val sorted = TreeMap<String, String>()
        for ((k, v) in params) {
            sorted[k] = v.replace(Regex("[!'()*]"), "")
        }
        sorted["wts"] = (System.currentTimeMillis() / 1000L).toString()
        val query = sorted.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8").replace("+", "%20")}=${URLEncoder.encode(v, "UTF-8").replace("+", "%20")}"
        }
        val md5 = MessageDigest.getInstance("MD5")
            .digest((query + mixinKey).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "$query&w_rid=$md5"
    }

    private fun buildApiRequest(url: String, cookie: String): Request {
        return Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", REFERER)
            .header("Origin", "https://www.bilibili.com")
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Cookie", cookie)
            .build()
    }

    suspend fun searchTracks(
        keyword: String,
        category: SearchCategory = SearchCategory.KTV,
        page: Int = 1
    ): List<OnlineTrack> = withContext(Dispatchers.IO) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val cookie = ensureCookie()
        val query = if (category == SearchCategory.ALL ||
            trimmed.contains("ktv", ignoreCase = true) ||
            trimmed.contains("伴奏")
        ) {
            trimmed
        } else {
            trimmed + category.suffix
        }

        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword=$encoded&page=$page&page_size=24"

        okHttpClient.newCall(buildApiRequest(url, cookie)).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val root = JSONObject(body)
            val data = root.optJSONObject("data") ?: return@withContext emptyList()
            val results = data.optJSONArray("result") ?: return@withContext emptyList()

            val list = mutableListOf<OnlineTrack>()
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val bvid = item.optString("bvid")
                if (bvid.isBlank()) continue
                val rawTitle = decodeHtml(item.optString("title"))
                val author = decodeHtml(item.optString("author"))
                val durationSec = parseDuration(item.optString("duration"))
                if (durationSec in 1..44 || durationSec > 960) continue

                var pic = item.optString("pic")
                if (pic.startsWith("//")) pic = "https:$pic"

                val playCount = item.optLong("play", 0L)
                val playText = when {
                    playCount >= 10000 -> String.format("%.1f万播放", playCount / 10000.0)
                    playCount > 0 -> "${playCount}播放"
                    else -> ""
                }

                val (inferredTitle, inferredArtist) = extractSongMeta(rawTitle, author)
                val isKtv = rawTitle.contains("ktv", ignoreCase = true) ||
                    rawTitle.contains("伴奏") ||
                    rawTitle.contains("消音") ||
                    rawTitle.contains("卡拉ok", ignoreCase = true)

                list.add(
                    OnlineTrack(
                        id = "bili_$bvid",
                        bvid = bvid,
                        title = rawTitle,
                        cleanTitle = inferredTitle,
                        artist = inferredArtist,
                        durationSec = durationSec,
                        coverUrl = pic,
                        playCountText = playText,
                        isKtvLikely = isKtv
                    )
                )
            }
            list
        }
    }

    data class StreamInfo(
        val mp4Url: String,
        val backupUrls: List<String>,
        val sizeBytes: Long,
        val durationSec: Int
    ) {
        fun allCandidateUrls(): List<String> = (listOf(mp4Url) + backupUrls).filter { it.isNotBlank() }.distinct()
    }

    private suspend fun resolveCidAndDuration(bvid: String, cookie: String): Pair<Long, Int> {
        // Tier 1: pagelist (lightweight, almost never 412 rate-limited)
        runCatching {
            okHttpClient.newCall(
                buildApiRequest("https://api.bilibili.com/x/player/pagelist?bvid=$bvid", cookie)
            ).execute().use { resp ->
                if (resp.isSuccessful) {
                    val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data")
                    if (arr != null && arr.length() > 0) {
                        val first = arr.getJSONObject(0)
                        val cid = first.optLong("cid", 0L)
                        val dur = first.optInt("duration", 0)
                        if (cid > 0L) return cid to dur
                    }
                } else {
                    Log.w(TAG, "pagelist HTTP ${resp.code} for $bvid")
                }
                Unit
            }
        }

        // Tier 2: web-interface/view
        runCatching {
            okHttpClient.newCall(
                buildApiRequest("https://api.bilibili.com/x/web-interface/view?bvid=$bvid", cookie)
            ).execute().use { resp ->
                if (resp.isSuccessful) {
                    val data = JSONObject(resp.body?.string().orEmpty()).optJSONObject("data")
                    val cid = data?.optLong("cid", 0L) ?: 0L
                    val dur = data?.optInt("duration", 0) ?: 0
                    if (cid > 0L) return cid to dur
                } else {
                    Log.w(TAG, "view HTTP ${resp.code} for $bvid")
                }
                Unit
            }
        }

        // Tier 3: Parse video page HTML for cid
        runCatching {
            okHttpClient.newCall(
                buildApiRequest("https://www.bilibili.com/video/$bvid/", cookie)
            ).execute().use { resp ->
                val html = resp.body?.string().orEmpty()
                val m = Regex("\"cid\"\\s*:\\s*(\\d{6,})").find(html)
                val cid = m?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                if (cid > 0L) return cid to 0
                Unit
            }
        }

        return 0L to 0
    }

    suspend fun resolveMp4Stream(bvid: String): StreamInfo? = withContext(Dispatchers.IO) {
        var cookie = ensureCookie()
        var (cid, durationSec) = resolveCidAndDuration(bvid, cookie)

        // If cid failed (possibly stale cookie / 412), refresh cookie once and retry
        if (cid == 0L) {
            cookie = ensureCookie(forceRefresh = true)
            val retried = resolveCidAndDuration(bvid, cookie)
            cid = retried.first
            durationSec = retried.second
        }
        if (cid == 0L) {
            Log.e(TAG, "Failed to resolve cid for $bvid")
            return@withContext null
        }

        val candidates = mutableListOf<String>()
        // Tier 1: WBI-signed HTML5 high-quality progressive MP4
        ensureWbiMixinKey()?.let { mixin ->
            val q1 = buildWbiQuery(
                mapOf(
                    "bvid" to bvid,
                    "cid" to cid.toString(),
                    "qn" to "64",
                    "fnval" to "1",
                    "platform" to "html5",
                    "high_quality" to "1"
                ),
                mixin
            )
            candidates.add("https://api.bilibili.com/x/player/wbi/playurl?$q1")

            val q2 = buildWbiQuery(
                mapOf(
                    "bvid" to bvid,
                    "cid" to cid.toString(),
                    "qn" to "32",
                    "fnval" to "1"
                ),
                mixin
            )
            candidates.add("https://api.bilibili.com/x/player/wbi/playurl?$q2")
        }

        // Tier 2..5: Classic progressive MP4 endpoints
        candidates.add("https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=64&fnval=1&platform=html5&high_quality=1")
        candidates.add("https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=32&fnval=1&platform=html5")
        candidates.add("https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=64&fnval=1")
        candidates.add("https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=32&fnval=1")

        for (url in candidates) {
            val info = tryFetchDurl(url, cookie, durationSec)
            if (info != null) return@withContext info
        }
        null
    }

    /**
     * Searches Bilibili specifically for pure studio instrumental backing tracks matching [cleanQuery],
     * filtering out covers/piano/guitar/DJ/pitch-shifted versions and ranking by duration closeness.
     */
    suspend fun searchBackingTracks(
        cleanQuery: String,
        excludeBvid: String?,
        targetDurationSec: Int
    ): List<OnlineTrack> = withContext(Dispatchers.IO) {
        val q = cleanQuery.trim()
        if (q.isEmpty()) return@withContext emptyList()

        val raw = (runCatching { searchTracks("$q 纯伴奏", SearchCategory.ALL) }.getOrDefault(emptyList()) +
            runCatching { searchTracks("$q 伴奏", SearchCategory.ALL) }.getOrDefault(emptyList()))
            .distinctBy { it.bvid }

        val badKeywords = listOf("降调", "升调", "钢琴", "吉他", "翻唱", "教学", "串烧", "dj", "remix", "八音盒", "古筝", "二胡", "小提琴", "唢呐", "live", "现场")
        val goodKeywords = listOf("纯伴奏", "官方伴奏", "原版伴奏", "无损伴奏", "消音伴奏", "伴奏", "ktv")

        raw.filter { track ->
            if (!excludeBvid.isNullOrBlank() && track.bvid.equals(excludeBvid, ignoreCase = true)) return@filter false
            val lower = track.title.lowercase()
            if (badKeywords.any { lower.contains(it) }) return@filter false
            if (targetDurationSec > 30 && track.durationSec > 0 && kotlin.math.abs(track.durationSec - targetDurationSec) > 35) {
                return@filter false
            }
            goodKeywords.any { lower.contains(it) }
        }.sortedBy { track ->
            val lower = track.title.lowercase()
            val bonus = when {
                lower.contains("纯伴奏") || lower.contains("官方伴奏") || lower.contains("原版伴奏") -> 0
                lower.contains("伴奏") -> 15
                else -> 35
            }
            val durDiff = if (targetDurationSec > 0 && track.durationSec > 0) {
                kotlin.math.abs(track.durationSec - targetDurationSec)
            } else 10
            bonus + durDiff
        }.take(4)
    }

    /**
     * Resolves an audio-only DASH .m4a stream (~3-4MB, downloads in ~1 second!) for ultra-fast
     * pure backing track pairing, falling back to progressive MP4 if DASH is unavailable.
     */
    suspend fun resolveAudioOnlyStream(bvid: String): StreamInfo? = withContext(Dispatchers.IO) {
        var cookie = ensureCookie()
        var (cid, durationSec) = resolveCidAndDuration(bvid, cookie)
        if (cid == 0L) {
            cookie = ensureCookie(forceRefresh = true)
            val retried = resolveCidAndDuration(bvid, cookie)
            cid = retried.first
            durationSec = retried.second
        }
        if (cid == 0L) return@withContext null

        val dashUrls = mutableListOf<String>()
        ensureWbiMixinKey()?.let { mixin ->
            val q = buildWbiQuery(
                mapOf("bvid" to bvid, "cid" to cid.toString(), "qn" to "64", "fnval" to "16"),
                mixin
            )
            dashUrls.add("https://api.bilibili.com/x/player/wbi/playurl?$q")
        }
        dashUrls.add("https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=64&fnval=16")

        for (url in dashUrls) {
            val info = tryFetchDashAudio(url, cookie, durationSec)
            if (info != null) return@withContext info
        }
        // Fallback for older uploads without DASH streams
        resolveMp4Stream(bvid)
    }

    private fun tryFetchDashAudio(url: String, cookie: String, durationSec: Int): StreamInfo? {
        return runCatching {
            okHttpClient.newCall(buildApiRequest(url, cookie)).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val root = JSONObject(resp.body?.string().orEmpty())
                if (root.optInt("code", -1) != 0) return null
                val audios = root.optJSONObject("data")?.optJSONObject("dash")?.optJSONArray("audio")
                    ?: return null
                if (audios.length() == 0) return null

                // Pick highest-bandwidth AAC audio track (id 30280 / 30232 / 30216)
                var bestObj = audios.getJSONObject(0)
                var bestBw = bestObj.optLong("bandwidth", 0L)
                for (i in 1 until audios.length()) {
                    val obj = audios.getJSONObject(i)
                    val bw = obj.optLong("bandwidth", 0L)
                    if (bw > bestBw) {
                        bestBw = bw
                        bestObj = obj
                    }
                }
                val baseUrl = bestObj.optString("baseUrl").ifBlank { bestObj.optString("base_url") }
                val backups = mutableListOf<String>()
                val bArr = bestObj.optJSONArray("backupUrl") ?: bestObj.optJSONArray("backup_url")
                if (bArr != null) {
                    for (i in 0 until bArr.length()) {
                        bArr.optString(i).takeIf { it.isNotBlank() }?.let { backups.add(it) }
                    }
                }
                if (baseUrl.isNotBlank()) {
                    val estSize = if (durationSec > 0 && bestBw > 0) (bestBw * durationSec) / 8L else 3_500_000L
                    return StreamInfo(baseUrl, backups, estSize, durationSec)
                }
            }
            null
        }.getOrNull()
    }

    private fun tryFetchDurl(url: String, cookie: String, durationSec: Int): StreamInfo? {
        return runCatching {
            okHttpClient.newCall(buildApiRequest(url, cookie)).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "playurl HTTP ${resp.code} for $url")
                    return null
                }
                val body = resp.body?.string().orEmpty()
                val root = JSONObject(body)
                val code = root.optInt("code", -1)
                if (code != 0) {
                    Log.w(TAG, "playurl code=$code msg=${root.optString("message")}")
                    return null
                }
                val data = root.optJSONObject("data") ?: return null
                val durl = data.optJSONArray("durl")
                if (durl != null && durl.length() > 0) {
                    val first = durl.getJSONObject(0)
                    val mp4 = first.optString("url")
                    val size = first.optLong("size", 0L)
                    val backups = mutableListOf<String>()
                    val bArr = first.optJSONArray("backup_url")
                    if (bArr != null) {
                        for (i in 0 until bArr.length()) {
                            bArr.optString(i).takeIf { it.isNotBlank() }?.let { backups.add(it) }
                        }
                    }
                    if (mp4.isNotBlank()) {
                        return StreamInfo(mp4, backups, size, durationSec)
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun decodeHtml(raw: String): String {
        return raw
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .trim()
    }

    private fun parseDuration(text: String): Int {
        val parts = text.split(":").mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }

    private fun extractSongMeta(rawTitle: String, fallbackAuthor: String): Pair<String, String> {
        val cleaned = rawTitle
            .replace(Regex("[【\\[(（][^】\\])）]*?(KTV|ktv|伴奏|纯伴奏|原唱|歌词|高清|MV|mv|消音|完整版|无损|动态歌词|立体声|卡拉OK|4K|1080P)[^】\\])）]*?[】\\])）]"), "")
            .replace(Regex("(?i)(KTV版?|纯伴奏|伴奏版|伴奏|高清MV|官方MV|MV|原唱|动态歌词|滚动歌词|纯享版|完整版|无水印)"), "")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', '—', '_', '|', '/', '《', '》')

        val guillemet = Regex("《([^》]+)》").find(rawTitle)
        if (guillemet != null) {
            val songName = guillemet.groupValues[1].trim()
            val before = cleaned.substringBefore("《").trim(' ', '-', '—', '_', '|', ':')
            val artist = if (before.length in 1..16) before else fallbackAuthor
            return songName to artist
        }

        val sepRegex = Regex("\\s*[-—–_|/]\\s*")
        val parts = cleaned.split(sepRegex).map { it.trim() }.filter { it.isNotEmpty() }
        return when {
            parts.size >= 2 -> {
                val a = parts[0]
                val b = parts[1]
                if (a.length <= 14) b to a else a to fallbackAuthor
            }
            cleaned.isNotBlank() -> cleaned to fallbackAuthor
            else -> rawTitle to fallbackAuthor
        }
    }
}

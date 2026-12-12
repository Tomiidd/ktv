package com.wildktv.app.server

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.wildktv.app.data.OnlineTrack
import com.wildktv.app.data.QueueItemEntity
import com.wildktv.app.data.SearchCategory
import com.wildktv.app.data.SongEntity
import com.wildktv.app.data.VocalMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.util.LinkedHashMap
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

interface KtvRemoteBridge {
    fun getNowPlayingJson(): JSONObject
    suspend fun getQueueList(): List<QueueItemEntity>
    suspend fun getLocalSongs(): List<SongEntity>
    suspend fun searchOnline(keyword: String, page: Int = 1, allMode: Boolean = false): List<OnlineTrack>
    suspend fun enqueueLocal(songId: String, orderedBy: String)
    suspend fun enqueueOnline(track: OnlineTrack, orderedBy: String, autoDownload: Boolean)
    suspend fun onRemotePinQueueItem(queueId: Long)
    suspend fun onRemoteRemoveQueueItem(queueId: Long)
    fun remoteControl(action: String)
    fun postDanmaku(text: String, sender: String)
}

/**
 * Lightweight pure-Kotlin HTTP server (:8899) turning the Redmi K20 Pro into
 * a multi-phone Hotspot/Wi-Fi KTV host! Friends scan the QR code to browse offline songs,
 * search & download online songs, queue/cut songs, switch vocal/accompaniment, and send cheers.
 */
class KtvHttpServer(
    private val bridge: KtvRemoteBridge,
    preferredPort: Int = 18899
) {
    private val candidatePorts = listOf(preferredPort, 18900, 18901, 18902, 18903, 0).distinct()

    @Volatile
    var port: Int = preferredPort
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile
    var isRunning: Boolean = false
        private set

    fun start(): Boolean {
        if (isRunning) return true
        for (p in candidatePorts) {
            val bound = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(p))
                }
            }.getOrNull()
            if (bound != null) {
                serverSocket = bound
                port = bound.localPort
                isRunning = true
                acceptJob = scope.launch {
                    while (isActive && !bound.isClosed) {
                        val client = runCatching { bound.accept() }.getOrNull() ?: break
                        launch { handleClient(client) }
                    }
                }
                return true
            }
        }
        isRunning = false
        return false
    }

    fun stop() {
        isRunning = false
        acceptJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    fun detectHostIps(): List<String> {
        val ips = mutableListOf<String>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        // Prefer hotspot/Wi-Fi private ranges first
                        if (ip.startsWith("192.168.") || ip.startsWith("172.") || ip.startsWith("10.")) {
                            ips.add(0, ip)
                        } else {
                            ips.add(ip)
                        }
                    }
                }
            }
        }
        return ips.distinct()
    }

    private val qrCache = object : LinkedHashMap<String, Bitmap>(6, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 4
    }

    fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap? {
        val cacheKey = "$sizePx:$content"
        synchronized(qrCache) {
            qrCache[cacheKey]?.let { if (!it.isRecycled) return it }
        }
        val bmp = runCatching {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.MARGIN to 1
            )
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val pixels = IntArray(sizePx * sizePx)
            var idx = 0
            for (y in 0 until sizePx) {
                for (x in 0 until sizePx) {
                    pixels[idx++] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565).apply {
                setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            }
        }.getOrNull() ?: return null

        synchronized(qrCache) {
            qrCache[cacheKey] = bmp
        }
        return bmp
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10000
            val input = BufferedInputStream(s.getInputStream(), 8192)
            val out = BufferedOutputStream(s.getOutputStream(), 16384)

            val requestLine = readLineCrLf(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val rawPath = parts[1]

            var contentLength = 0
            while (true) {
                val header = readLineCrLf(input) ?: break
                if (header.isEmpty()) break
                if (header.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = header.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            val bodyStr = if (contentLength > 0 && contentLength < 1024 * 1024) {
                val buf = ByteArray(contentLength)
                var offset = 0
                while (offset < contentLength) {
                    val r = input.read(buf, offset, contentLength - offset)
                    if (r <= 0) break
                    offset += r
                }
                String(buf, 0, offset, StandardCharsets.UTF_8)
            } else ""

            val path = rawPath.substringBefore("?")
            val queryStr = rawPath.substringAfter("?", "")
            val queryParams = parseQuery(queryStr)

            try {
                when {
                    method == "GET" && (path == "/" || path == "/index.html") -> {
                        writeResponseBytes(out, 200, "text/html; charset=utf-8", MOBILE_WEB_HTML_BYTES)
                    }
                    method == "GET" && path == "/api/state" -> {
                        val json = bridge.getNowPlayingJson()
                        val queueArr = JSONArray()
                        for (q in bridge.getQueueList()) {
                            queueArr.put(
                                JSONObject()
                                    .put("queueId", q.queueId)
                                    .put("songId", q.songId)
                                    .put("title", q.title)
                                    .put("artist", q.artist)
                                    .put("orderedBy", q.orderedBy)
                            )
                        }
                        json.put("queue", queueArr)
                        writeResponse(out, 200, "application/json; charset=utf-8", json.toString())
                    }
                    method == "GET" && path == "/api/local" -> {
                        val arr = JSONArray()
                        for (song in bridge.getLocalSongs()) {
                            arr.put(
                                JSONObject()
                                    .put("id", song.id)
                                    .put("title", song.title)
                                    .put("artist", song.artist)
                                    .put("pinyin", song.pinyinInitials)
                                    .put("durationSec", song.durationSec)
                            )
                        }
                        writeResponse(out, 200, "application/json; charset=utf-8", arr.toString())
                    }
                    method == "GET" && path == "/api/search" -> {
                        val q = queryParams["q"].orEmpty()
                        val page = queryParams["page"]?.toIntOrNull()?.coerceIn(1, 10) ?: 1
                        val allMode = queryParams["cat"].equals("ALL", ignoreCase = true)
                        val list = bridge.searchOnline(q, page, allMode)
                        val arr = JSONArray()
                        for (t in list) {
                            arr.put(
                                JSONObject()
                                    .put("id", t.id)
                                    .put("bvid", t.bvid)
                                    .put("title", t.title)
                                    .put("cleanTitle", t.cleanTitle)
                                    .put("artist", t.artist)
                                    .put("durationSec", t.durationSec)
                                    .put("coverUrl", t.coverUrl)
                                    .put("isKtvLikely", t.isKtvLikely)
                            )
                        }
                        writeResponse(out, 200, "application/json; charset=utf-8", arr.toString())
                    }
                    method == "POST" && path == "/api/queue/local" -> {
                        val obj = JSONObject(bodyStr.ifBlank { "{}" })
                        val songId = obj.optString("songId")
                        val sender = obj.optString("sender", "扫码点歌").ifBlank { "扫码点歌" }
                        if (songId.isNotBlank()) bridge.enqueueLocal(songId, sender)
                        writeResponse(out, 200, "application/json; charset=utf-8", """{"ok":true}""")
                    }
                    method == "POST" && path == "/api/queue/online" -> {
                        val obj = JSONObject(bodyStr.ifBlank { "{}" })
                        val track = OnlineTrack(
                            id = obj.optString("id"),
                            bvid = obj.optString("bvid"),
                            title = obj.optString("title"),
                            cleanTitle = obj.optString("cleanTitle"),
                            artist = obj.optString("artist"),
                            durationSec = obj.optInt("durationSec", 0),
                            coverUrl = obj.optString("coverUrl"),
                            isKtvLikely = obj.optBoolean("isKtvLikely", true)
                        )
                        val sender = obj.optString("sender", "扫码点歌").ifBlank { "扫码点歌" }
                        val download = obj.optBoolean("download", true)
                        if (track.bvid.isNotBlank()) bridge.enqueueOnline(track, sender, download)
                        writeResponse(out, 200, "application/json; charset=utf-8", """{"ok":true}""")
                    }
                    method == "POST" && path == "/api/queue/pin" -> {
                        val obj = JSONObject(bodyStr.ifBlank { "{}" })
                        bridge.onRemotePinQueueItem(obj.optLong("queueId", -1L))
                        writeResponse(out, 200, "application/json; charset=utf-8", """{"ok":true}""")
                    }
                    method == "POST" && path == "/api/queue/remove" -> {
                        val obj = JSONObject(bodyStr.ifBlank { "{}" })
                        bridge.onRemoteRemoveQueueItem(obj.optLong("queueId", -1L))
                        writeResponse(out, 200, "application/json; charset=utf-8", """{"ok":true}""")
                    }
                    method == "POST" && path == "/api/control" -> {
                        val obj = JSONObject(bodyStr.ifBlank { "{}" })
                        bridge.remoteControl(obj.optString("action"))
                        writeResponse(out, 200, "application/json; charset=utf-8", """{"ok":true}""")
                    }
                    method == "POST" && path == "/api/danmaku" -> {
                        val obj = JSONObject(bodyStr.ifBlank { "{}" })
                        val text = obj.optString("text").trim()
                        val sender = obj.optString("sender", "好友").ifBlank { "好友" }
                        if (text.isNotEmpty()) bridge.postDanmaku(text, sender)
                        writeResponse(out, 200, "application/json; charset=utf-8", """{"ok":true}""")
                    }
                    else -> {
                        writeResponse(out, 404, "text/plain; charset=utf-8", "Not Found")
                    }
                }
            } catch (e: Exception) {
                writeResponse(
                    out,
                    500,
                    "application/json; charset=utf-8",
                    JSONObject().put("error", e.message ?: "server error").toString()
                )
            }
        }
    }

    private fun readLineCrLf(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString("UTF-8")
            }
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, StandardCharsets.UTF_8)
            }
            baos.write(b)
            prev = b
        }
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in query.split("&")) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                map[k] = v
            }
        }
        return map
    }

    private fun writeResponse(
        out: java.io.OutputStream,
        status: Int,
        contentType: String,
        body: String
    ) {
        writeResponseBytes(out, status, contentType, body.toByteArray(StandardCharsets.UTF_8))
    }

    private fun writeResponseBytes(
        out: java.io.OutputStream,
        status: Int,
        contentType: String,
        bytes: ByteArray
    ) {
        val statusText = when (status) {
            200 -> "OK"
            404 -> "Not Found"
            else -> "Error"
        }
        val header = "HTTP/1.1 $status $statusText\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(StandardCharsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    companion object {
        private val MOBILE_WEB_HTML_BYTES: ByteArray by lazy {
            val html = KtvHttpServer::class.java
                .getResourceAsStream("/wildktv_remote.html")
                ?.bufferedReader(StandardCharsets.UTF_8)
                ?.use { it.readText() }
                ?: "<html><body><h1>WildKTV Remote</h1></body></html>"
            html.toByteArray(StandardCharsets.UTF_8)
        }
    }
}

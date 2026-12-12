package com.wildktv.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.wildktv.app.audio.BackingTrackMatcher
import com.wildktv.app.audio.KtvAudioProcessor
import com.wildktv.app.audio.ScoringEngine
import com.wildktv.app.data.KtvDatabase
import com.wildktv.app.data.UsbStorageManager
import com.wildktv.app.network.BilibiliApi
import com.wildktv.app.network.LyricsApi
import com.wildktv.app.network.SongDownloader
import java.io.File

class WildKtvApp : Application(), ImageLoaderFactory {
    lateinit var database: KtvDatabase
        private set
    lateinit var bilibiliApi: BilibiliApi
        private set
    lateinit var lyricsApi: LyricsApi
        private set
    lateinit var downloader: SongDownloader
        private set
    lateinit var audioProcessor: KtvAudioProcessor
        private set
    lateinit var backingMatcher: BackingTrackMatcher
        private set
    lateinit var scoringEngine: ScoringEngine
        private set
    lateinit var usbStorageManager: UsbStorageManager
        private set

    override fun onCreate() {
        super.onCreate()
        database = KtvDatabase.getInstance(this)
        bilibiliApi = BilibiliApi(this)
        lyricsApi = LyricsApi(bilibiliApi.okHttpClient)
        downloader = SongDownloader(this, database.ktvDao(), bilibiliApi, lyricsApi)
        audioProcessor = KtvAudioProcessor()
        backingMatcher = BackingTrackMatcher(this, database.ktvDao(), bilibiliApi)
        scoringEngine = ScoringEngine()
        usbStorageManager = UsbStorageManager(this)
    }

    override fun newImageLoader(): ImageLoader {
        // Share OkHttpClient connection pool, enable safe RGB_565 decoding (50% less RAM on 32-bit TV),
        // disable hardware bitmaps for universal TV GPU compatibility, and bound memory/disk caches.
        return ImageLoader.Builder(this)
            .okHttpClient { bilibiliApi.okHttpClient }
            .allowRgb565(true)
            .allowHardware(false)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_covers"))
                    .maxSizeBytes(32L * 1024L * 1024L)
                    .build()
            }
            .crossfade(false)
            .build()
    }
}

package com.wildktv.app

import android.app.Application
import com.wildktv.app.audio.BackingTrackMatcher
import com.wildktv.app.audio.KtvAudioProcessor
import com.wildktv.app.audio.ScoringEngine
import com.wildktv.app.data.KtvDatabase
import com.wildktv.app.data.UsbStorageManager
import com.wildktv.app.network.BilibiliApi
import com.wildktv.app.network.LyricsApi
import com.wildktv.app.network.SongDownloader

class WildKtvApp : Application() {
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
}

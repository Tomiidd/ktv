package com.wildktv.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PortableLibraryHelperTest {

    @Test
    fun scanLibraryDir_readsMetaAndManualVideosAndSkipsPartFiles() {
        val root = Files.createTempDirectory("wildktv_usb_scan").toFile()
        try {
            val wildDir = File(root, "WildKTV").apply { mkdirs() }
            // Video outside WildKTV/ should NOT be scanned when scanning wildDir
            File(root, "movie.mp4").writeBytes(ByteArray(4096) { 1 })

            // 1. App-downloaded song with .meta.json + _backing.wav + .lrc + .jpg
            val appMp4 = File(wildDir, "bili_BV1xx411c7mD.mp4").apply { writeBytes(ByteArray(8192) { 2 }) }
            File(wildDir, "bili_BV1xx411c7mD_backing.wav").writeBytes(ByteArray(4096) { 3 })
            File(wildDir, "bili_BV1xx411c7mD.lrc").writeText("[00:01.00]测试歌词第一句\n")
            File(wildDir, "bili_BV1xx411c7mD.jpg").writeBytes(ByteArray(512) { 4 })
            val originalMeta = SongEntity(
                id = "bili_BV1xx411c7mD",
                title = "泡沫",
                artist = "邓紫棋",
                pinyinInitials = "PMDZQ",
                durationSec = 258,
                sourceBvid = "BV1xx411c7mD",
                lyricsOffsetMs = -500L,
                isDownloaded = true
            )
            PortableLibraryHelper.writeMetaJson(wildDir, "bili_BV1xx411c7mD", originalMeta)

            // 2. Manually copied video in subfolder inside WildKTV/
            val subDir = File(wildDir, "经典老歌").apply { mkdirs() }
            File(subDir, "周杰伦 - 晴天.mp4").writeBytes(ByteArray(4096) { 5 })

            // 3. Incomplete .part file & hidden file should be ignored
            File(wildDir, "downloading.mp4.part").writeBytes(ByteArray(4096) { 6 })
            File(wildDir, ".hidden.mp4").writeBytes(ByteArray(4096) { 7 })

            val scanned = PortableLibraryHelper.scanLibraryDir(wildDir)
            assertEquals(2, scanned.size)

            val foam = scanned.first { it.id == "bili_BV1xx411c7mD" }
            assertEquals("泡沫", foam.title)
            assertEquals("邓紫棋", foam.artist)
            assertEquals("BV1xx411c7mD", foam.sourceBvid)
            assertEquals(-500L, foam.lyricsOffsetMs)
            assertTrue(foam.isUsbStorage)
            assertEquals(appMp4.absolutePath, foam.localVideoPath)
            assertNotNull(foam.localBackingPath)
            assertNotNull(foam.localLyricsPath)
            assertNotNull(foam.localCoverPath)

            val qingtian = scanned.first { it.title == "晴天" }
            assertEquals("周杰伦", qingtian.artist)
            assertTrue(qingtian.isUsbStorage)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun migrateLocalSongsToDir_deduplicatesSmartMergesAndFreesLocal() {
        val localDir = Files.createTempDirectory("wildktv_local").toFile()
        val usbDir = Files.createTempDirectory("wildktv_usb_target").toFile()
        try {
            // Existing song already on USB (without backing wav yet)
            File(usbDir, "bili_BV1DUP000001.mp4").writeBytes(ByteArray(4096) { 9 })
            PortableLibraryHelper.writeMetaJson(
                usbDir,
                "bili_BV1DUP000001",
                SongEntity(
                    id = "bili_BV1DUP000001",
                    title = "月亮之上",
                    artist = "凤凰传奇",
                    pinyinInitials = "YLZSFHCQ",
                    durationSec = 240,
                    sourceBvid = "BV1DUP000001",
                    isDownloaded = true
                )
            )

            // Local song 1: duplicate of USB song, BUT local has _backing.wav -> should smart-merge backing & delete local!
            val localDupMp4 = File(localDir, "bili_BV1DUP000001.mp4").apply { writeBytes(ByteArray(4096) { 9 }) }
            val localDupWav = File(localDir, "bili_BV1DUP000001_backing.wav").apply { writeBytes(ByteArray(2048) { 8 }) }
            val songDup = SongEntity(
                id = "bili_BV1DUP000001",
                title = "月亮之上",
                artist = "凤凰传奇",
                pinyinInitials = "YLZSFHCQ",
                durationSec = 240,
                localVideoPath = localDupMp4.absolutePath,
                localBackingPath = localDupWav.absolutePath,
                sourceBvid = "BV1DUP000001",
                isDownloaded = true
            )

            // Local song 2: unique song -> should copy mp4 + lrc + meta.json to USB and delete local!
            val localNewMp4 = File(localDir, "bili_BV1NEW000002.mp4").apply { writeBytes(ByteArray(5000) { 3 }) }
            val localNewLrc = File(localDir, "bili_BV1NEW000002.lrc").apply { writeText("[00:05.00]新歌歌词\n") }
            val songNew = SongEntity(
                id = "bili_BV1NEW000002",
                title = "后来",
                artist = "刘若英",
                pinyinInitials = "HLLRY",
                durationSec = 310,
                localVideoPath = localNewMp4.absolutePath,
                localLyricsPath = localNewLrc.absolutePath,
                sourceBvid = "BV1NEW000002",
                isDownloaded = true
            )

            val deletedFromDb = mutableListOf<String>()
            val result = PortableLibraryHelper.migrateLocalSongsToDir(
                localSongs = listOf(songDup, songNew),
                targetUsbDir = usbDir,
                freeBytesProvider = { 10L * 1024L * 1024L * 1024L },
                onDeleteLocalSong = { deletedFromDb.add(it.id) }
            )

            assertEquals(1, result.migratedCount)
            assertEquals(1, result.skippedDuplicateCount)
            assertEquals(0, result.failedCount)
            assertEquals(setOf("bili_BV1DUP000001", "bili_BV1NEW000002"), deletedFromDb.toSet())
            assertFalse(localDupMp4.exists())
            assertFalse(localNewMp4.exists())

            val scannedAfter = PortableLibraryHelper.scanLibraryDir(usbDir)
            assertEquals(2, scannedAfter.size)
            val usbDup = scannedAfter.first { it.id == "bili_BV1DUP000001" }
            assertNotNull("Smart merge should copy missing backing track to USB", usbDup.localBackingPath)
            val usbNew = scannedAfter.first { it.id == "bili_BV1NEW000002" }
            assertEquals("后来", usbNew.title)
            assertNotNull(usbNew.localLyricsPath)
        } finally {
            localDir.deleteRecursively()
            usbDir.deleteRecursively()
        }
    }

    @Test
    fun mergeWithoutDuplicates_prefersUsbAndHidesDuplicateLocal() {
        val local = listOf(
            SongEntity(id = "bili_BV1A", title = "晴天", artist = "周杰伦", pinyinInitials = "QT", durationSec = 260, sourceType = "bilibili", sourceBvid = "BV1A", isDownloaded = true),
            SongEntity(id = "bili_BV1B", title = "稻香", artist = "周杰伦", pinyinInitials = "DX", durationSec = 220, sourceType = "bilibili", sourceBvid = "BV1B", isDownloaded = true)
        )
        val usb = listOf(
            SongEntity(id = "usb_qingtian", title = "晴天", artist = "周杰伦", pinyinInitials = "QT", durationSec = 260, sourceType = "usb", sourceBvid = "BV1A", isDownloaded = true)
        )

        val merged = PortableLibraryHelper.mergeWithoutDuplicates(local, usb)
        assertEquals(2, merged.size)
        val qt = merged.first { it.title == "晴天" }
        assertTrue(qt.isUsbStorage)
    }

    @Test
    fun scanUsbVolume_scansFullUsbMp3Mp4SkipsJunkAndAvoidsChineseIdCollisions() {
        val root = Files.createTempDirectory("wildktv_full_usb").toFile()
        try {
            val payload = ByteArray(24 * 1024) { 7 }

            // 1. WildKTV app-managed song + its _backing.wav sidecar (backing wav must NOT become a separate song)
            val wildDir = File(root, "WildKTV").apply { mkdirs() }
            File(wildDir, "bili_BV1TEST00001.mp4").writeBytes(payload)
            File(wildDir, "bili_BV1TEST00001_backing.wav").writeBytes(payload)
            PortableLibraryHelper.writeMetaJson(
                wildDir,
                "bili_BV1TEST00001",
                SongEntity(
                    id = "bili_BV1TEST00001",
                    title = "成都",
                    artist = "赵雷",
                    pinyinInitials = "CDZL",
                    durationSec = 300,
                    sourceBvid = "BV1TEST00001",
                    isDownloaded = true
                )
            )

            // 2. Non-WildKTV Chinese files of the EXACT same character length (regression test for ID collisions)
            val moviesDir = File(root, "广场舞视频").apply { mkdirs() }
            File(moviesDir, "海阔天空.mp4").writeBytes(payload)
            File(moviesDir, "青花瓷呢.mp4").writeBytes(payload)

            // 3. MP3 & FLAC audio files in nested folders (including identical filename in two folders)
            val musicA = File(root, "Music/周杰伦").apply { mkdirs() }
            val musicB = File(root, "Music/林俊杰").apply { mkdirs() }
            File(musicA, "01.mp3").writeBytes(payload)
            File(musicA, "01.lrc").writeText("[00:01.00]歌词\n")
            File(musicB, "01.mp3").writeBytes(payload)
            File(root, "邓丽君 - 甜蜜蜜.flac").writeBytes(payload)

            // 4. Junk / system / hidden / tiny files that MUST be skipped
            File(root, "\$RECYCLE.BIN").apply { mkdirs() }.let { File(it, "deleted.mp4").writeBytes(payload) }
            File(root, "Android/data/com.example").apply { mkdirs() }.let { File(it, "cache.mp3").writeBytes(payload) }
            File(root, ".trash-storage").apply { mkdirs() }.let { File(it, "trashed.mp4").writeBytes(payload) }
            File(root, "._macos_fork.mp3").writeBytes(payload)
            File(root, "tiny_click.mp3").writeBytes(ByteArray(1024) { 1 })

            val scanned = PortableLibraryHelper.scanUsbVolume(root)
            // Expect: 成都 (WildKTV) + 海阔天空.mp4 + 青花瓷呢.mp4 + Music/周杰伦/01.mp3 + Music/林俊杰/01.mp3 + 甜蜜蜜.flac = 6
            assertEquals(6, scanned.size)
            assertEquals(6, scanned.map { it.id }.toSet().size)

            assertTrue(scanned.any { it.id == "bili_BV1TEST00001" && it.title == "成都" && it.localBackingPath != null })
            assertTrue(scanned.any { it.title == "海阔天空" && it.artist == "U盘 · 广场舞视频" })
            assertTrue(scanned.any { it.title == "青花瓷呢" && it.artist == "U盘 · 广场舞视频" })
            assertTrue(scanned.any { it.title == "甜蜜蜜" && it.artist == "邓丽君" && PortableLibraryHelper.isAudioFile(it.localVideoPath) })
            assertTrue(scanned.any { it.title == "01" && it.artist == "U盘 · 周杰伦" && it.localLyricsPath != null })
            assertTrue(scanned.any { it.title == "01" && it.artist == "U盘 · 林俊杰" })
            assertFalse(scanned.any { it.title.contains("backing", ignoreCase = true) })
            assertFalse(scanned.any { it.title == "deleted" || it.title == "cache" || it.title == "trashed" || it.title == "tiny_click" })
        } finally {
            root.deleteRecursively()
        }
    }
}

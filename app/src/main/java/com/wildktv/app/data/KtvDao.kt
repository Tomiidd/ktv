package com.wildktv.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface KtvDao {
    // --- Songs ---
    @Query("SELECT * FROM songs WHERE isDownloaded = 1 ORDER BY addedAt DESC")
    fun observeDownloadedSongs(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs ORDER BY playCount DESC, addedAt DESC")
    fun observeAllSongs(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE isDownloaded = 1 ORDER BY addedAt DESC")
    suspend fun getDownloadedSongsSync(): List<SongEntity>

    @Query("SELECT * FROM songs WHERE id = :id LIMIT 1")
    suspend fun getSongById(id: String): SongEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSong(song: SongEntity)

    @Query("UPDATE songs SET playCount = playCount + 1 WHERE id = :id")
    suspend fun incrementPlayCount(id: String)

    @Query("UPDATE songs SET lyricsOffsetMs = :offsetMs WHERE id = :id")
    suspend fun updateLyricsOffset(id: String, offsetMs: Long)

    @Query("UPDATE songs SET localLyricsPath = :path WHERE id = :id")
    suspend fun updateLocalLyricsPath(id: String, path: String)

    @Query("UPDATE songs SET localBackingPath = :path WHERE id = :id")
    suspend fun updateLocalBackingPath(id: String, path: String)

    @Query("DELETE FROM songs WHERE id = :id")
    suspend fun deleteSongById(id: String)

    // --- Queue ---
    @Query("SELECT * FROM queue_items ORDER BY position ASC")
    fun observeQueue(): Flow<List<QueueItemEntity>>

    @Query("SELECT * FROM queue_items ORDER BY position ASC")
    suspend fun getQueueSync(): List<QueueItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQueueItem(item: QueueItemEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQueueItems(items: List<QueueItemEntity>)

    @Transaction
    suspend fun replaceQueue(items: List<QueueItemEntity>) {
        clearQueue()
        if (items.isNotEmpty()) {
            insertQueueItems(items)
        }
    }

    @Query("UPDATE queue_items SET position = :newPos WHERE queueId = :queueId")
    suspend fun updateQueuePosition(queueId: Long, newPos: Long)

    @Query("DELETE FROM queue_items WHERE queueId = :queueId")
    suspend fun deleteQueueItem(queueId: Long)

    @Query("DELETE FROM queue_items")
    suspend fun clearQueue()

    @Query("DELETE FROM queue_items WHERE orderedBy IN ('随机循环', '循环队列')")
    suspend fun clearLegacyLoopItems()

    // --- Scores ---
    @Query("SELECT * FROM score_records ORDER BY score DESC, timestamp DESC LIMIT 50")
    fun observeTopScores(): Flow<List<ScoreRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertScoreRecord(record: ScoreRecordEntity)
}

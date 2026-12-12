package com.wildktv.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SongEntity::class, QueueItemEntity::class, ScoreRecordEntity::class],
    version = 2,
    exportSchema = false
)
abstract class KtvDatabase : RoomDatabase() {
    abstract fun ktvDao(): KtvDao

    companion object {
        @Volatile
        private var INSTANCE: KtvDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE songs ADD COLUMN localBackingPath TEXT")
            }
        }

        fun getInstance(context: Context): KtvDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    KtvDatabase::class.java,
                    "wild_ktv_v2.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

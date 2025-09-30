package com.example.cardapp.model.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.cardapp.model.BatchCard
import com.example.cardapp.model.VerifiedCard

@Database(
    entities = [BatchCard::class, VerifiedCard::class, OfflineCard::class],
    version = 2,
    exportSchema = false
)
abstract class CardDatabase : RoomDatabase() {
    abstract fun batchCardDao(): BatchCardDao
    abstract fun verifiedCardDao(): VerifiedCardDao
    abstract fun offlineCardDao(): OfflineCardDao

    companion object {
        @Volatile
        private var INSTANCE: CardDatabase? = null

        fun getDatabase(context: Context): CardDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    CardDatabase::class.java,
                    "card_database"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
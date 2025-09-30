package com.example.cardapp.model.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update

@Entity(tableName = "offline_cards")
data class OfflineCard(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val cardId: String,
    val timestamp: Long = System.currentTimeMillis(),
    val holderName: String? = null,
    val additionalData: String? = null,
    val isProcessed: Boolean = false,
    val matchedJob: String? = null,
    val verificationStatus: String = "PENDING"
)

@Dao
interface OfflineCardDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOfflineCard(card: OfflineCard): Long

    @Update
    suspend fun updateOfflineCard(card: OfflineCard)

    @Query("SELECT * FROM offline_cards WHERE isProcessed = 0 ORDER BY timestamp DESC")
    suspend fun getUnprocessedCards(): List<OfflineCard>

    @Query("SELECT * FROM offline_cards ORDER BY timestamp DESC")
    suspend fun getAllOfflineCards(): List<OfflineCard>

    @Query("SELECT COUNT(*) FROM offline_cards WHERE isProcessed = 0")
    suspend fun getUnprocessedCount(): Int

    @Query("SELECT * FROM offline_cards WHERE cardId = :cardId LIMIT 1")
    suspend fun getOfflineCardById(cardId: String): OfflineCard?

    @Query("UPDATE offline_cards SET isProcessed = 1, matchedJob = :batchName, verificationStatus = :status WHERE cardId = :cardId")
    suspend fun markCardAsProcessed(cardId: String, batchName: String, status: String)

    @Query("DELETE FROM offline_cards WHERE isProcessed = 1")
    suspend fun deleteProcessedCards()

    @Query("DELETE FROM offline_cards WHERE cardId = :cardId")
    suspend fun deleteOfflineCard(cardId: String)

    @Query("DELETE FROM offline_cards")
    suspend fun deleteAllOfflineCards()

    @Query("SELECT * FROM offline_cards WHERE verificationStatus = :status ORDER BY timestamp DESC")
    suspend fun getCardsByStatus(status: String): List<OfflineCard>

    @Query("SELECT COUNT(*) FROM offline_cards WHERE verificationStatus = 'MATCHED'")
    suspend fun getMatchedCount(): Int

    @Query("SELECT COUNT(*) FROM offline_cards WHERE verificationStatus = 'NOT_MATCHED'")
    suspend fun getNotMatchedCount(): Int
}
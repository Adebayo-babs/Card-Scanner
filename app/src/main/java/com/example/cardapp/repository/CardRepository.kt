package com.example.cardapp.repository

import android.util.Log
import com.example.cardapp.ApiCardRepository
import com.example.cardapp.CardEnquiryResult
import com.example.cardapp.VerificationStats
import com.example.cardapp.model.BatchCard
import com.example.cardapp.model.OfflineCardProcessResult
import com.example.cardapp.model.SubmitScannedCardsRequest
import com.example.cardapp.model.SubmitScannedCardsResponse
import com.example.cardapp.model.VerificationResult
import com.example.cardapp.model.VerifiedCard
import com.example.cardapp.model.database.BatchCardDao
import com.example.cardapp.model.database.OfflineCard
import com.example.cardapp.model.database.OfflineCardDao
import com.example.cardapp.model.database.VerifiedCardDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CardRepository(
    private val batchCardDao: BatchCardDao,
    private val verifiedCardDao: VerifiedCardDao,
    private val offlineCardDao: OfflineCardDao? = null
) {

    // API repository for network calls
    private val apiRepository = ApiCardRepository()

    // Track currently loaded batch to avoid unnecessary API calls
    private var currentlyLoadedBatch: String? = null
    private var availableBatches: List<String> = emptyList()

    // Cache for current batch card IDs (Local Verification)
    private var currentBatchCardIds: List<String> = emptyList()

    companion object {
        private const val TAG = "CardRepository"
    }

    // Store card offline when network is unavailable
    suspend fun storeCardOffline(
        cardId: String,
        holderName: String? = null,
        additionalData: Map<String, String> = emptyMap()
    ): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val offlineCard = OfflineCard(
                    cardId = cardId,
                    holderName = holderName,
                    additionalData = if (additionalData.isNotEmpty()) {
                        additionalData.entries.joinToString(", ") { "${it.key}: ${it.value}" }
                    } else null
                )

                offlineCardDao?.insertOfflineCard(offlineCard)
                Log.d(TAG, "Card $cardId stored offline successfully")
                true
            } catch (e: Exception) {
                Log.e(TAG, "Error storing card offline: ${e.message}")
                false
            }
        }
    }

    // Get all unprocessed offline cards
    suspend fun getOfflineCards(): List<OfflineCard> {
        return withContext(Dispatchers.IO) {
            try {
                offlineCardDao?.getUnprocessedCards() ?: emptyList()
            } catch (e: Exception) {
                Log.e(TAG, "Error getting offline cards: ${e.message}")
                emptyList()
            }
        }
    }

    // Process offline cards against loaded batch
    suspend fun processOfflineCardsAgainstBatch(batchName: String): List<OfflineCardProcessResult> {
        return withContext(Dispatchers.IO) {
            try {
                val offlineCards = offlineCardDao?.getUnprocessedCards() ?: emptyList()
                val results = mutableListOf<OfflineCardProcessResult>()

                Log.d(TAG, "Processing ${offlineCards.size} offline cards against $batchName")
                for (offlineCard in offlineCards) {
                    try {
                        val verification = verifyScannedCardAgainstBatch(
                            scannedCardId = offlineCard.cardId,
                            targetBatchName = batchName,
                            holderName = offlineCard.holderName,
                            additionalData = emptyMap()
                        )

                        if (verification.isSuccess) {
                            // Mark as processed and matched
                            offlineCardDao?.markCardAsProcessed(
                                offlineCard.cardId,
                                batchName,
                                "MATCHED"
                            )

                            results.add(OfflineCardProcessResult(
                                cardId = offlineCard.cardId,
                                success = true,
                                message = "Found in $batchName",
                                batchCard = verification.batchCard
                            ))
                        } else {
                            // Mark as processed but not matched
                            offlineCardDao?.markCardAsProcessed(
                                offlineCard.cardId,
                                batchName,
                                "NOT_MATCHED"
                            )

                            results.add(OfflineCardProcessResult(
                                cardId = offlineCard.cardId,
                                success = false,
                                message = "Not found in $batchName"
                            ))
                        }

                    } catch (e: Exception) {
                        Log.e(TAG, "Error processing offline card ${offlineCard.cardId}: ${e.message}")

                        offlineCardDao?.markCardAsProcessed(
                            offlineCard.cardId,
                            batchName,
                            "ERROR"
                        )

                        results.add(
                            OfflineCardProcessResult(
                            cardId = offlineCard.cardId,
                            success = false,
                            message = "Processing error: ${e.message}"
                        )
                        )
                    }
                }
                Log.d(TAG, "Processed ${results.size} offline cards")
                results
            } catch (e: Exception) {
                Log.e(TAG, "Error processing offline cards: ${e.message}")
                emptyList()
            }
        }
    }

    // Load specific batch (Called when search button is clicked)
    suspend fun loadSpecificBatch(batchName: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                Log.d(TAG, "Loading batch: $batchName")
                val batchNumber = batchNameToBatchNumber(batchName)
                val batchData = apiRepository.fetchBatchWithCache(batchNumber)

                if (batchData == null) {
                    Log.w(TAG, "Failed to load batch data for $batchName")
                    return@withContext false
                }

                //Cache the card IDs for fast local verification
                currentBatchCardIds = batchData.cardIds
                currentlyLoadedBatch = batchName

                // Store in local database for persistence
                val batchCards = batchData.cardIds.map { cardId ->
                    BatchCard(
                        cardId = cardId,
                        batchName = batchName,
                        description = "Card from ${batchData.batchName}",
                        cardOwner = null
                    )
                }

                if (batchCards.isNotEmpty()) {
                    // Clear previous batch data first
                    batchCardDao.deleteCardsByBatch(batchName)
                    insertCards(batchCards)
                }

                Log.d(TAG, "Batch loaded successfully with ${currentBatchCardIds.size} cards")
                return@withContext true
            } catch (e: Exception) {
                Log.e(TAG, "Error loading batch $batchName: ${e.message}")
                return@withContext false
            }
        }
    }

//    Load Job by job number
    suspend fun loadJobByJobNumber(jobNumber: String): String? {
        return withContext(Dispatchers.IO) {
            try {
                Log.d(TAG, "Loading Job by job number: $jobNumber")

                val batchData = apiRepository.fetchJobByJobNumber(jobNumber)
                if (batchData == null) {
                    Log.w(TAG, "Failed to load job data for job $jobNumber")
                    return@withContext null
                }

                val batchName = "Batch ${batchData.batchNumber}"

                // Cache the card IDs for fast local verification
                currentBatchCardIds = batchData.cardIds
                currentlyLoadedBatch = batchName

                Log.d(TAG, "Job $jobNumber loaded successfully as $batchName with ${currentBatchCardIds.size} cards")

                // Clear any previous batch data from local database
                if (currentlyLoadedBatch != null) {
                    batchCardDao.deleteCardsByBatch(currentlyLoadedBatch!!)
                    Log.d(TAG, "Cleared previous batch data: $currentlyLoadedBatch")
                }

                // Store batch cards in local database for fast lookups
                val batchCards = batchData.cardIds.map { cardId ->
                    BatchCard(
                        cardId = cardId,
                        batchName = batchName,
                        description = "Card from ${batchData.batchName}",
                        cardOwner = null
                    )
                }

                if (batchCards.isNotEmpty()) {
                    insertCards(batchCards)
                    Log.d(TAG, "Inserted ${batchCards.size} cards into local database")
                }

                return@withContext batchName

            }catch (e: Exception) {
                Log.e(TAG, "Error loading job by job number $jobNumber: ${e.message}")
                return@withContext null
            }
        }
    }

    // Clear processed offline cards
    suspend fun clearProcessedOfflineCards() {
        withContext(Dispatchers.IO) {
            try {
                offlineCardDao?.deleteProcessedCards()
                Log.d(TAG, "Processed offline cards cleared")
            } catch (e: Exception) {
                Log.e(TAG, "Error clearing processed offline cards: ${e.message}")
            }
        }
    }

    // Get count of unprocessed offline cards
    suspend fun getOfflineCardCount(): Int {
        return withContext(Dispatchers.IO) {
            try {
                offlineCardDao?.getUnprocessedCount() ?: 0
            } catch (e: Exception) {
                Log.e(TAG, "Error getting offline card count: ${e.message}")
                0
            }
        }
    }

    suspend fun performGlobalEnquiry(cardId: String): CardEnquiryResult {
        return try {
            Log.d("CardRepository", "Starting global enquiry for card: $cardId")

            // Get all available batches
            val availableBatches = getAvailableBatches()
            Log.d("CardRepository", "Searching through ${availableBatches.size} batches")

            if (availableBatches.isEmpty()) {
                return CardEnquiryResult(
                    cardExists = false,
                    batchName = null,
                    isVerified = false,
                    message = "No batches available to search",
                    batchCard = null,
                    verifiedCard = null
                )
            }

            // Search through each batch
            for (batchName in availableBatches) {
                Log.d("CardRepository", "Searching in batch: $batchName")

                try {
                    // Load batch data from API if not already loaded
                    loadSpecificBatch(batchName)

                    // Check if card exists in this batch's database
                    val batchCard = batchCardDao.getCardById(cardId)

                    if (batchCard != null && batchCard.batchName == batchName) {
                        Log.d("CardRepository", "Card found in batch: $batchName")

                        // Check if it's also been verified (scanned)
                        val verifiedCard = verifiedCardDao.getVerifiedCardById(cardId)
                        val isVerified = verifiedCard != null

                        return CardEnquiryResult(
                            cardExists = true,
                            batchName = batchName,
                            isVerified = isVerified,
                            message = if (isVerified) {
                                "Card found in $batchName and has been verified ✓"
                            } else {
                                "Card found in $batchName but not yet verified"
                            },
                            batchCard = batchCard,
                            verifiedCard = verifiedCard
                        )
                    }

                } catch (e: Exception) {
                    Log.e("CardRepository", "Error searching batch $batchName: ${e.message}")
                    // Continue searching other batches even if one fails
                    continue
                }
            }

            // Card not found in any batch
            Log.d("CardRepository", "Card not found in any of the ${availableBatches.size} batches")
            CardEnquiryResult(
                cardExists = false,
                batchName = null,
                isVerified = false,
                message = "Card ID '$cardId' was not found in any of the ${availableBatches.size} available batches",
                batchCard = null,
                verifiedCard = null
            )

        } catch (e: Exception) {
            Log.e("CardRepository", "Error during global enquiry: ${e.message}")
            CardEnquiryResult(
                cardExists = false,
                batchName = null,
                isVerified = false,
                message = "Error during enquiry: ${e.message}",
                batchCard = null,
                verifiedCard = null
            )
        }
    }

    // Initialize repository with API data
    suspend fun initializeWithApi() {
        withContext(Dispatchers.IO) {
            try {
                Log.d(TAG, "Initializing repository with API data...")

                // Get available batches from API
                availableBatches = apiRepository.getAvailableBatches()
                Log.d(TAG, "Available batches from API: $availableBatches")

                Log.d(TAG, "Repository initialization complete - loaded ${availableBatches.size} available batches")
            } catch (e: Exception) {
                Log.e(TAG, "Error initializing repository: ${e.message}")
                throw e
            }
        }
    }

    // Get available batches (convert API batch numbers to display names)
    fun getAvailableBatches(): List<String> {
        return availableBatches.map { batchNumber ->
            "Batch $batchNumber"
        }
    }

    // Convert batch name to batch number for API calls
    private fun batchNameToBatchNumber(batchName: String): Int {
        return batchName.replace("Batch", "").trim().toInt()
    }

    // Load specific batch on demand with offline persistence
    suspend fun loadBatchIfNeeded(batchName: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                Log.d(TAG, "Loading batch if needed: $batchName")

                // Check if batch is already loaded AND we have local data
                if (currentlyLoadedBatch == batchName && currentBatchCardIds.isNotEmpty()) {
                    Log.d(TAG, "Batch $batchName already loaded, skipping")
                    return@withContext true
                }

                // Try to load from local database first (for offline support)
                val localCards = batchCardDao.getCardsByBatch(batchName)
                if (localCards.isNotEmpty()) {
                    currentBatchCardIds = localCards.map { it.cardId }
                    currentlyLoadedBatch = batchName
                    Log.d(TAG, "Loaded batch $batchName from local database with ${localCards.size} cards")
                    return@withContext true
                }

                // If not in local DB, try to fetch from API
                val batchNumber = batchNameToBatchNumber(batchName)
                val batchData = apiRepository.fetchBatchWithCache(batchNumber)

                if (batchData == null) {
                    Log.w(TAG, "Failed to load batch data for $batchName")
                    return@withContext false
                }

                Log.d(TAG, "Loaded batch: ${batchData.batchName}")
                Log.d(TAG, "Total cards: ${batchData.totalCards}")

                // Clear any previous batch data from local database
                if (currentlyLoadedBatch != null) {
                    batchCardDao.deleteCardsByBatch(currentlyLoadedBatch!!)
                    Log.d(TAG, "Cleared previous batch data: $currentlyLoadedBatch")
                }

                // Store batch cards in local database for fast lookups AND offline access
                val batchCards = batchData.cardIds.map { cardId ->
                    BatchCard(
                        cardId = cardId,
                        batchName = batchName,
                        description = "Card from ${batchData.batchName}",
                        cardOwner = null
                    )
                }

                if (batchCards.isNotEmpty()) {
                    insertCards(batchCards)
                    Log.d(TAG, "Inserted ${batchCards.size} cards into local database")
                }

                // Cache for fast access
                currentBatchCardIds = batchData.cardIds
                currentlyLoadedBatch = batchName

                true
            } catch (e: Exception) {
                Log.e(TAG, "Error loading batch $batchName: ${e.message}")
                false
            }
        }
    }

    // Local verification (No API calls to other batches)
    suspend fun verifyScannedCardAgainstBatch(
        scannedCardId: String,
        targetBatchName: String,
        holderName: String?,
        additionalData: Map<String, String> = emptyMap()
    ): VerificationResult {
        return withContext(Dispatchers.IO) {
            try {
                Log.d(TAG, "LOCAL BATCH VERIFICATION ")
                Log.d(TAG, "Verifying card ID: '$scannedCardId'")
                Log.d(TAG, "Against loaded batch: '$targetBatchName'")

                // First try in-memory cache (fastest)
                if (currentlyLoadedBatch == targetBatchName && currentBatchCardIds.isNotEmpty()) {
                    val isFound = currentBatchCardIds.any { it.equals(scannedCardId, ignoreCase = true)}

                    if (isFound) {
                        return@withContext createSuccessfulVerification(
                            scannedCardId,
                            targetBatchName,
                            holderName,
                            additionalData
                        )
                    }
                }

                // Fallback to database lookup (for offline scenarios)
                val batchCard = batchCardDao.getCardById(scannedCardId)
                val isFoundInDB = batchCard != null && batchCard.batchName == targetBatchName

                if (isFoundInDB) {
                    Log.d(TAG, "Card found in local database")
                    return@withContext createSuccessfulVerification(
                        scannedCardId,
                        targetBatchName,
                        holderName,
                        additionalData
                    )
                }

                Log.d(TAG, "CARD NOT FOUND in current batch or local database")
                return@withContext VerificationResult(
                    isSuccess = false,
                    message = "Card not found in $targetBatchName"
                )
            } catch (e: Exception) {
                Log.e(TAG, "Error during fast verification: ${e.message}")
                return@withContext VerificationResult(
                    isSuccess = false,
                    message = "Verification error: ${e.message}"
                )
            }
        }
    }

    private suspend fun createSuccessfulVerification(
        cardId: String,
        batchName: String,
        holderName: String?,
        additionalData: Map<String, String>
    ): VerificationResult {
        val batchCard = BatchCard(
            cardId = cardId,
            batchName = batchName,
            description = "Verified card from $batchName",
            cardOwner = holderName
        )

        // Check if already verified to avoid duplicates
        val existingVerification = verifiedCardDao.getVerifiedCardById(cardId)
        var verifiedId = existingVerification?.id

        if (existingVerification == null) {
            val verifiedCard = VerifiedCard(
                cardId = cardId,
                batchName = batchName,
                holderName = holderName,
                additionalData = additionalData.takeIf { it.isNotEmpty() }?.let { data ->
                    data.entries.joinToString(", ") { "${it.key}: ${it.value}" }
                }
            )
            verifiedId = insertVerifiedCard(verifiedCard)
            Log.d(TAG, "Added new verification record (ID: $verifiedId)")
        }
        return VerificationResult(
            isSuccess = true,
            message = "Card found in $batchName",
            batchCard = batchCard,
            verifiedCardId = verifiedId
        )

    }

    suspend fun getCurrentBatchStats(batchName: String): VerificationStats {
        return withContext(Dispatchers.IO) {
            try {
                val totalCards = if (currentlyLoadedBatch == batchName) {
                    currentBatchCardIds.size
                } else {
                    batchCardDao.getCardCountInBatch(batchName)
                }
                val verifiedCards = getUniqueVerifiedCountInBatch(batchName)
                val totalScans = getVerifiedCountInBatch(batchName)

                VerificationStats(
                    totalCards = totalCards,
                    verifiedCards = verifiedCards,
                    totalScans = totalScans
                )
            }catch (e: Exception) {
                Log.e(TAG, "Error getting current batch stats: ${e.message}")
                VerificationStats(0, 0, 0)
            }
        }
    }

    // Clear current batch data
    suspend fun clearCurrentBatch() {
        withContext(Dispatchers.IO) {
            currentlyLoadedBatch = null
            currentBatchCardIds = emptyList()
            Log.d(TAG, "Current batch data cleared")
        }
    }

    // NEW: Remove specific verified card
    suspend fun removeVerifiedCard(cardId: String) {
        withContext(Dispatchers.IO) {
            try {
                verifiedCardDao.deleteVerifiedCard(cardId)
                Log.d(TAG, "Removed verified card: $cardId")
            } catch (e: Exception) {
                Log.e(TAG, "Error removing verified card: ${e.message}")
            }
        }
    }



    // Find card in any batch using API
    suspend fun findCardInAnyBatch(cardId: String): BatchCard? {
        return withContext(Dispatchers.IO) {
            try {
                val cardLocation = apiRepository.findCardInAnyBatch(cardId)

                if (cardLocation != null) {
                    BatchCard(
                        cardId = cardId,
                        batchName = "Batch ${cardLocation.batchNumber}",
                        description = "Found in ${cardLocation.batchName}",
                        cardOwner = null
                    )
                } else null
            } catch (e: Exception) {
                Log.e(TAG, "Error finding card in any batch: ${e.message}")
                null
            }
        }
    }

    // Enquire about a scanned card using API
    suspend fun enquireScannedCard(scannedCardId: String): CardEnquiryResult {
        return withContext(Dispatchers.IO) {
            try {
                Log.d(TAG, "Enquiring about card ID via API: $scannedCardId")

                val apiResponse = apiRepository.enquireCard(scannedCardId)
                val cardData = apiResponse.data

                CardEnquiryResult(
                    cardExists = cardData?.found == true,
                    batchName = cardData?.batchName,
                    batchNumber = cardData?.batchNumber,
                    isVerified = false,
                    message = apiResponse.message,
                    batchCard = if (cardData?.found == true && cardData.batchName != null) {
                        BatchCard(
                            cardId = scannedCardId,
                            batchName = cardData.batchName,
                            description = "Found via enquiry",
                            cardOwner = cardData.cardHolder?.firstname
                        )
                    } else null,
                    verifiedCard = verifiedCardDao.getVerifiedCardById(scannedCardId)

                )
            } catch (e: Exception) {
                Log.e(TAG, "Error during API card enquiry: ${e.message}")
                CardEnquiryResult(
                    cardExists = false,
                    batchName = null,
                    batchNumber = null,
                    isVerified = false,
                    message = "❌ ERROR: API enquiry failed - ${e.message}"
                )
            }
        }
    }

    // Get verification statistics
    suspend fun getVerificationStats(batchName: String): VerificationStats {
        return withContext(Dispatchers.IO) {
            try {
                val batchNumber = batchNameToBatchNumber(batchName)

                // Try to get stats from API first
                val apiStats = apiRepository.getBatchCompletion(batchNumber)

                if (apiStats != null) {
                    VerificationStats(
                        totalCards = apiStats.totalCards,
                        verifiedCards = apiStats.verifiedCards,
                        totalScans = apiStats.scannedCards
                    )
                } else {
                    // Fallback: use batch data from API and local verification count
                    val batchData = apiRepository.fetchBatchWithCache(batchNumber)
                    VerificationStats(
                        totalCards = batchData?.totalCards ?: 0,
                        verifiedCards = getUniqueVerifiedCountInBatch(batchName),
                        totalScans = getVerifiedCountInBatch(batchName)
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error getting verification stats: ${e.message}")
                VerificationStats(
                    totalCards = 0,
                    verifiedCards = getUniqueVerifiedCountInBatch(batchName),
                    totalScans = getVerifiedCountInBatch(batchName)
                )
            }
        }
    }

    suspend fun resetBatchVerification(batchName: String) {
        withContext(Dispatchers.IO) {
            try {
                verifiedCardDao.deleteVerifiedCardsByBatch(batchName)
                Log.d(TAG, "Verification data cleared for batch: $batchName")
            } catch (e: Exception) {
                Log.e(TAG, "Error clearing batch verification: ${e.message}")
            }
        }
    }

    // Database operations
    suspend fun getCardById(cardId: String): BatchCard? = batchCardDao.getCardById(cardId)

    suspend fun insertCards(cards: List<BatchCard>) = batchCardDao.insertCards(cards)

    suspend fun getCardCountInBatch(batchName: String): Int = batchCardDao.getCardCountInBatch(batchName)

    suspend fun insertVerifiedCard(verifiedCard: VerifiedCard): Long = verifiedCardDao.insertVerifiedCard(verifiedCard)

    suspend fun getVerifiedCountInBatch(batchName: String): Int = verifiedCardDao.getVerifiedCountInBatch(batchName)

    suspend fun getUniqueVerifiedCountInBatch(batchName: String): Int = verifiedCardDao.getUniqueVerifiedCountInBatch(batchName)

    suspend fun clearAllVerifiedCards() {
        withContext(Dispatchers.IO) {
            try {
                verifiedCardDao.deleteAllVerifiedCards()
                Log.d(TAG, "All verified cards cleared")
            } catch (e: Exception) {
                Log.e(TAG, "Error clearing verified cards: ${e.message}")
            }
        }
    }

    suspend fun submitScannedCards(request: SubmitScannedCardsRequest): SubmitScannedCardsResponse {
        return withContext(Dispatchers.IO) {
            try {
                Log.d(TAG, "Submitting ${request.scannedCards.size} cards to API...")
                apiRepository.submitScannedCards(request)
            } catch (e: Exception) {
                Log.e(TAG, "Error submitting cards: ${e.message}")
                SubmitScannedCardsResponse(
                    status = "error",
                    statusCode = 500,
                    message = "Submission failed: ${e.message}"
                )
            }
        }
    }

}
package com.example.cardapp.viewmodel

import android.content.ContentValues.TAG
import android.content.Context
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cardapp.ApiService
import com.example.cardapp.CardEnquiryResult
import com.example.cardapp.NetworkConnectivityManager
import com.example.cardapp.VerificationStats
import com.example.cardapp.model.CardInfo
import com.example.cardapp.model.ScanningSession
import com.example.cardapp.model.SubmitScannedCardsRequest
import com.example.cardapp.model.SubmitScannedCardsResponse
import com.example.cardapp.model.SubmittedCardData
import com.example.cardapp.model.database.OfflineCard
import com.example.cardapp.model.database.OfflineCardDao
import com.example.cardapp.repository.CardRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class CardReaderViewModel(
    private val context: Context,
    private val offlineCardDao: OfflineCardDao? = null
) : ViewModel() {

    // Dialog state data class
    data class DialogState(
        val showDialog: Boolean = false,
        val title: String = "",
        val message: String = ""
    )


    data class BatchStats(
        val totalCards: Int = 0,
        val verifiedCards: Int = 0,
        val completionPercentage: Double = if (totalCards > 0) (verifiedCards.toDouble()/totalCards) * 100 else 0.0
    )

    data class EnquiryTrigger(
        val result: CardEnquiryResult,
        val cardId: String,
        val readTimeMs: Long,
        val timestamp: Long = System.currentTimeMillis()
    )

    // Offline functionality state
    data class OfflineState(
        val isOfflineMode: Boolean = false,
        val offlineCardCount: Int = 0,
        val showOfflineDialog: Boolean = false,
        val batchScanResults: BatchScanResult? = null
    )

    data class BatchScanResult(
        val totalCards: Int,
        val matchedCards: Int,
        val notMatchedCards: Int,
        val errorCards: Int,
        val details: List<OfflineCardResult>
    )

    data class OfflineCardResult(
        val cardId: String,
        val status: String,
        val message: String
    )



    // Network connectivity manager
    private var networkManager: NetworkConnectivityManager? = null
    val isConnected: StateFlow<Boolean> get() = networkManager?.isConnected ?: MutableStateFlow(false).asStateFlow()


    companion object {
        fun create(context: Context, offlineCardDao: OfflineCardDao?): CardReaderViewModel {
            return CardReaderViewModel(context, offlineCardDao)
        }
        var instance: CardReaderViewModel? = null
            private set

        fun initialize(context: Context, offlineCardDao: OfflineCardDao?) {
            if (instance == null) {
                instance = CardReaderViewModel(context, offlineCardDao)
            }
        }
//        val instance by lazy {  CardReaderViewModel(context = LocalContext.current, offlineCardDao = null) }
    }

    // Using StateFlow for better Compose integration
    private val _cards = MutableStateFlow<List<CardInfo>>(emptyList())
    val cards: StateFlow<List<CardInfo>> = _cards.asStateFlow()

    // Available Batches
    private val _availableBatches = MutableStateFlow<List<String>>(emptyList())
    val availableBatches: StateFlow<List<String>> = _availableBatches

    // Batch Selection
    private val _selectedBatch = MutableStateFlow("") // Default batch
    val selectedBatch: StateFlow<String> = _selectedBatch.asStateFlow()

    // Batch Statistics
    private val _batchStats = MutableStateFlow(BatchStats(0,0))
    val batchStats: StateFlow<BatchStats> = _batchStats.asStateFlow()

    // State for card IDs in a batch
    private val _batchCardIds = MutableStateFlow<List<String>>(emptyList())
    val batchCardIds: StateFlow<List<String>> = _batchCardIds

    private val _dialogState = MutableStateFlow(DialogState())
    val dialogState: StateFlow<DialogState> = _dialogState.asStateFlow()

    private val _enquiryResult = MutableStateFlow<EnquiryTrigger?>(null)
    val enquiryResult: StateFlow<EnquiryTrigger?> = _enquiryResult.asStateFlow()


    private val _currentSession = MutableStateFlow<ScanningSession?>(null)
    val currentSession = _currentSession.asStateFlow()

    // Add to CardReaderViewModel
    private val _isEnquirySearching = MutableStateFlow(false)
    val isEnquirySearching: StateFlow<Boolean> = _isEnquirySearching.asStateFlow()

    // Offline functionality Stateflow
    private val _offlineState = MutableStateFlow(OfflineState())
    val offlineState: StateFlow<OfflineState> = _offlineState.asStateFlow()

    private val _offlineCards = MutableStateFlow<List<OfflineCard>>(emptyList())
    val offlineCards: StateFlow<List<OfflineCard>> = _offlineCards.asStateFlow()



    init {

        // Initialize network connectivity manager
        networkManager = NetworkConnectivityManager(context)

        // Load offline cards on startup
        loadOfflineCards()

        // Auto-cleanup any leftover processed cards
        viewModelScope.launch {
            offlineCardDao?.deleteProcessedCards()
            loadOfflineCards()
        }

        // Monitor network changes
        viewModelScope.launch {
            networkManager?.isConnected?.collect { connected ->
                handleNetworkChange(connected)
            }
        }


        // Load available batches at startup if online
        viewModelScope.launch {
            if (isConnected.value) {
                _availableBatches.value = repository?.getAvailableBatches() ?: emptyList()
            }
        }
    }

    private fun handleNetworkChange(connected: Boolean) {
        Log.d(TAG, "Network status changed: $connected")

        if (connected) {
            // Coming back online
            val offlineCount = _offlineState.value.offlineCardCount
            val hasLoadedJob = _selectedBatch.value.isNotEmpty()

            if (offlineCount > 0) {
                if (hasLoadedJob) {
                    // Job already loaded - process offline cards automatically
                    showNotFoundDialog(
                        title = "Back online",
                        "Internet connection restored. You have $offlineCount cards scanned offline. Processing them against ${_selectedBatch.value}..."
                    )

                    // Auto-process offline cards against already loaded job
                    viewModelScope.launch {
                        try {
                            processOfflineCards(_selectedBatch.value)
                        }catch (e: Exception) {
                            Log.e(TAG, "Error auto-processing offline cards: ${e.message}")
                        }
                    }
                }else {
                    // No job loaded yet - ask user to enter job number
                    showNotFoundDialog(
                        title = "Back online",
                        message = "Internet connection restored. You have $offlineCount cards scanned offline. Enter a job number to process them"
                    )
                }
            }


            // Load available jobs only if not already loaded
            if (_availableBatches.value.isEmpty()) {
                viewModelScope.launch {
                    try {
                        _availableBatches.value = repository?.getAvailableBatches() ?: emptyList()
                    } catch (e: Exception) {
                        Log.e(TAG, "Error loading batches after reconnect: ${e.message}")
                    }
                }
            }
        } else {
            // Going offline
            val hasLoadedJob = _selectedBatch.value.isNotEmpty()

            if (hasLoadedJob) {
                showNotFoundDialog(
                    title = "Connection lost",
                    message = "Internet connection lost. You can continue scanning cards offline. " +
                            "Submission will be available when connection is restored."
                )
            } else {
                showNotFoundDialog(
                    title = "Connection lost",
                    message = "Internet connection lost. You can scan cards offline, but you'll need to " +
                            "fetch a job when connection is restored."
                )
            }
        }

        // Update offline mode state
        _offlineState.value = _offlineState.value.copy(
            isOfflineMode = !connected
        )
    }
    // Mutable list for backward compatibility
    val cardList = mutableStateListOf<CardInfo>()

    // Repository for enquiry operations
    private var repository: CardRepository? = null

    fun setRepository(cardRepository: CardRepository) {
        this.repository = cardRepository
    }

    fun setEnquirySearching(searching: Boolean) {
        _isEnquirySearching.value = searching
    }

    private fun loadOfflineCards() {
        viewModelScope.launch {
            try {
                val cards = offlineCardDao?.getUnprocessedCards() ?: emptyList()
                _offlineCards.value = cards
                _offlineState.value = _offlineState.value.copy(
                    offlineCardCount = cards.size
                )
                Log.d(TAG, "Loaded ${cards.size} offline card")
            } catch (e: Exception) {
                Log.e(TAG, "Error loading offline cards: ${e.message}")
            }
        }
    }

    // Add card to offline storage when offline
    fun addCardOffline(cardId: String, holderName: String? = null,
                       additionalData: Map<String, String> = emptyMap()
    ) {
        viewModelScope.launch {
            try {
                val offlineCard = OfflineCard(
                    cardId = cardId,
                    holderName = holderName,
                    additionalData = if (additionalData.isNotEmpty()) {
                        additionalData.entries.joinToString(",") { "${it.key}: ${it.value}" }
                    } else null
                )

                offlineCardDao?.insertOfflineCard(offlineCard)
                loadOfflineCards() // Refresh the list

                // Show in current UI as offline card
                val cardInfo = CardInfo(
                    id = cardId,
                    isVerified = false,
                    verificationStatus = "OFFLINE",
                    verificationMessage = "Stored offline - will process when online",
                    batchName = "Offline Storage",
                    timestamp = System.currentTimeMillis(),
                    additionalInfo = "Scanned offline at ${System.currentTimeMillis()}\nWaiting for network connection",
                    techList = emptyList()
                )

                val currentCards = _cards.value.toMutableList()
                currentCards.add(cardInfo)
                _cards.value = currentCards

                Log.d(TAG, "Card $cardId added to offline storage")
            } catch (e: Exception) {
                Log.e(TAG, "Error adding card offline: ${e.message}")
                showNotFoundDialog(
                    title = "Error",
                    message = "Failed to store card offline: ${e.message}"
                )
            }
        }
    }

    // Process offline cards against a newly loaded batch
    suspend fun processOfflineCards(batchName: String): BatchScanResult {
        return try {
            Log.d(TAG, "Processing offline cards against batch: $batchName")

            val offlineCards = offlineCardDao?.getUnprocessedCards() ?: emptyList()
            val results = mutableListOf<OfflineCardResult>()

            var matchedCount = 0
            var notMatchedCount = 0
            var errorCount = 0

            for (offlineCard in offlineCards) {
                try {
                    val verification = repository?.verifyScannedCardAgainstBatch(
                        scannedCardId = offlineCard.cardId,
                        targetBatchName = batchName,
                        holderName = offlineCard.holderName,
                        additionalData = emptyMap()
                    )

                    if (verification?.isSuccess == true) {
                        matchedCount++
                        offlineCardDao?.markCardAsProcessed(offlineCard.cardId, batchName, "MATCHED")
                        offlineCardDao?.deleteOfflineCard(offlineCard.cardId)
                        results.add(OfflineCardResult(
                            cardId = offlineCard.cardId,
                            status = "MATCHED",
                            message = "Found in $batchName"
                        ))

                        // Add to current verified cards list
                        val cardInfo = CardInfo(
                            id = offlineCard.cardId,
                            isVerified = true,
                            verificationStatus = "VERIFIED",
                            verificationMessage = "Verified against $batchName",
                            batchName = batchName,
                            timestamp = offlineCard.timestamp,
                            additionalInfo = "Originally scanned offline",
                            techList = emptyList()
                        )
                        addCardToCurrentList(cardInfo)
                    } else {
                        notMatchedCount++
                        offlineCardDao?.markCardAsProcessed(offlineCard.cardId, batchName, "NOT_MATCHED")
                        results.add(OfflineCardResult(
                            cardId = offlineCard.cardId,
                            status = "NOT_MATCHED",
                            message = "Not found in $batchName"
                        ))
                    }

                } catch (e: Exception) {
                    errorCount++
                    offlineCardDao?.markCardAsProcessed(offlineCard.cardId, batchName, "ERROR")
                    results.add(OfflineCardResult(
                        cardId = offlineCard.cardId,
                        status = "ERROR",
                        message = "Error: ${e.message}"
                    ))
                    Log.e(TAG, "Error processing offline card ${offlineCard.cardId}: ${e.message}")
                }
            }

            // Refresh offline cards list
            loadOfflineCards()

            val batchResult = BatchScanResult(
                totalCards = offlineCards.size,
                matchedCards = matchedCount,
                notMatchedCards = notMatchedCount,
                errorCards = errorCount,
                details = results
            )

            _offlineState.value = _offlineState.value.copy(
                batchScanResults = batchResult,
                showOfflineDialog = true
            )

            Log.d(TAG, "Offline processing complete: $matchedCount matched, $notMatchedCount not matched, $errorCount errors")
            batchResult

        } catch (e: Exception) {
            Log.e(TAG, "Error processing offline cards: ${e.message}")
            val errorResult = BatchScanResult(
                totalCards = 0,
                matchedCards = 0,
                notMatchedCards = 0,
                errorCards = 1,
                details = listOf(OfflineCardResult("", "ERROR", e.message ?: "Unknown error"))
            )
            _offlineState.value = _offlineState.value.copy(
                batchScanResults = errorResult,
                showOfflineDialog = true
            )
            errorResult
        }
    }

    private fun addCardToCurrentList(cardInfo: CardInfo) {
        val currentCards = _cards.value.toMutableList()
        currentCards.add(cardInfo)
        _cards.value = currentCards

        // Add to current session if it exists and card is verified
        _currentSession.value?.let { session ->
            if (cardInfo.isVerified) {
                val scanTime = Instant.ofEpochMilli(cardInfo.timestamp)
                    .atOffset(ZoneOffset.UTC)
                    .format(DateTimeFormatter.ISO_INSTANT)
                session.addScannedCard(cardInfo.id, scanTime)
            }
        }
    }

    fun dismissOfflineDialog() {
        _offlineState.value = _offlineState.value.copy(
            showOfflineDialog = false,
            batchScanResults = null
        )
    }

    fun clearProcessedOfflineCards() {
        viewModelScope.launch {
            try {
                offlineCardDao?.deleteProcessedCards()
                loadOfflineCards()
                Log.d(TAG, "Processed offline cards cleared")
            } catch (e: Exception) {
                Log.e(TAG, "Error clearing processed cards: ${e.message}")
            }
        }
    }



    // Trigger enquiry result without adding to cards list
    fun triggerEnquiryResult(result: CardEnquiryResult, cardId: String, readTimeMs: Long){
        _enquiryResult.value = EnquiryTrigger(result, cardId, readTimeMs)
    }

    //Clear Enquiry Result
    fun clearEnquiryResult() {
        _enquiryResult.value = null
    }

    fun getRepository(): CardRepository? = repository

    // Load specific batch when search button is clicked
    suspend fun loadSpecificBatch(batchName: String): Boolean {
        return try {
            repository?.loadSpecificBatch(batchName) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Error loading batch: ${e.message}")
            false
        }
    }

    fun endCurrentSession() {
        viewModelScope.launch {
            try {
                Log.d(TAG, "========== ENDING CURRENT SESSION ==========")
                Log.d(TAG, "Current session ID: ${_currentSession.value?.sessionId}")
                Log.d(TAG, "Total cards in session: ${_currentSession.value?.scannedCards?.size ?: 0}")

                // Clear the current session
                _currentSession.value = null

                // Clear scanned cards list
                _cards.value = emptyList()

                Log.d(TAG, "✅ Session ended successfully - ready for new session")

            } catch (e: Exception) {
                Log.e(TAG, "Error ending session: ${e.message}")
            }
        }
    }

    // Set selected batch
    fun setSelectedBatch(batch: String) {
        _selectedBatch.value = batch
    }

    fun showNotFoundDialog(title: String, message: String) {
        _dialogState.value = DialogState(
            showDialog = true,
            title = title,
            message = message
        )
    }

    fun dismissDialog() {
        _dialogState.value = DialogState(
            showDialog = false,
            title = "",
            message = ""
        )
    }

    // Get current selected batch
    fun getCurrentBatch(): String = _selectedBatch.value


    fun resetCurrentBatch() {
        viewModelScope.launch {
            try {
                // Clear local state
                _cards.value = emptyList()
                _batchStats.value = BatchStats(0, 0)

                // Clear repository cache
                repository?.clearCurrentBatch()

                Log.d(TAG, "Current batch reset")
            } catch (e: Exception) {
                Log.e(TAG, "Error resetting batch: ${e.message}")
            }
        }
    }

    fun updateAvailableBatches(batches: List<String>) {
        _availableBatches.value = batches
    }

    fun clearCards() {
        cardList.clear()
        _cards.value = emptyList()
    }


    fun removeCard(cardInfo: CardInfo) {
        viewModelScope.launch {
            try {
                Log.d(TAG, "=== REMOVING CARD DEBUG ===")
                Log.d(TAG, "Card to remove: ${cardInfo.id}")
                Log.d(TAG, "Card isVerified: ${cardInfo.isVerified}")
                Log.d(TAG, "Card verificationStatus: ${cardInfo.verificationStatus}")

                // Log current session state BEFORE removal
                _currentSession.value?.let { session ->
                    Log.d(TAG, "Session cards BEFORE removal: ${session.scannedCards.size}")
                    Log.d(TAG, "Session card IDs: ${session.scannedCards.map { it.cardId }}")
                }

                val currentCards = _cards.value.toMutableList()
                currentCards.remove(cardInfo)
                _cards.value = currentCards

                // Always try to remove from session
                _currentSession.value?.let { session ->
                    session.removeScannedCard(cardInfo.id)

                    // Log session state AFTER removal
                    Log.d(TAG, "Session cards AFTER removal: ${session.scannedCards.size}")
                    Log.d(TAG, "Session card IDs: ${session.scannedCards.map { it.cardId }}")
                }

                Log.d(TAG, "UI cards remaining: ${_cards.value.size}")
                Log.d(TAG, "=== END REMOVE CARD DEBUG ===")

                updateBatchStatsIfNeeded()
            } catch (e: Exception) {
                Log.e(TAG, "Error removing card: ${e.message}")
            }
        }
    }


    // NEW: Method to clear everything after successful submission
    fun clearSessionAfterSubmission() {
        viewModelScope.launch {
            try {
                // Clear cards list
                _cards.value = emptyList()

                // Clear selected batch
                _selectedBatch.value = ""

                // Reset batch stats
                _batchStats.value = BatchStats(0, 0)

                // Clear any cached batch data
                repository?.clearCurrentBatch()

                Log.d(TAG, "Session cleared after successful submission")

            } catch (e: Exception) {
                Log.e(TAG, "Error clearing session: ${e.message}")
            }
        }
    }

    // UPDATED: Get stats from current loaded batch
    private suspend fun updateBatchStatsIfNeeded() {
        val currentBatch = _selectedBatch.value
        if (currentBatch.isNotEmpty()) {
            repository?.let { repo ->
                try {
                    val stats = repo.getCurrentBatchStats(currentBatch)
                    _batchStats.value = BatchStats(
                        totalCards = stats.totalCards,
                        verifiedCards = stats.verifiedCards,
                        completionPercentage = stats.completionPercentage
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Error updating batch stats: ${e.message}")
                }
            }
        }
    }

    // Perform enquiry for specific card
    suspend fun performEnquiry(cardId: String): CardEnquiryResult? {
        return try {
            repository?.enquireScannedCard(cardId)
        } catch (e: Exception) {
            Log.e(TAG, "Error performing enquiry: ${e.message}")
            null
        }
    }

    suspend fun loadJobByJobNumber(jobNumber: String, processOfflineCards: Boolean = false): String? {
        return try {
            val batchName = repository?.loadJobByJobNumber(jobNumber)
            if (batchName != null && processOfflineCards) {
                // Process offline cards against this batch
                processOfflineCards(batchName)
            }
            batchName
        } catch (e: Exception) {
            Log.e(TAG, "Error loading batch by job: ${e.message}")
            null
        }
    }
    fun startSession(batchNumber: Int) {
        val currentTime = Instant.now().atOffset(ZoneOffset.UTC)
            .format(DateTimeFormatter.ISO_INSTANT)

        val session = ScanningSession(
            batchNumber = batchNumber,
            startTime = currentTime
        )
        _currentSession.value = session
        Log.d(TAG, "Started new scanning session: ${session.sessionId}")
    }


    // New StateFlow specifically for enquiry cards
    private val _enquiryCards = MutableStateFlow<List<CardInfo>>(emptyList())
    val enquiryCards: StateFlow<List<CardInfo>> = _enquiryCards.asStateFlow()

    // In CardReaderViewModel, replace the addCard method with this:
    fun addCard(cardInfo: CardInfo) {
        val hasLoadedJob = _selectedBatch.value.isNotEmpty()

        // If offline
        if (!isConnected.value && cardInfo.verificationStatus != "OFFLINE") {
            if (hasLoadedJob) {
                // We have a job loaded locally - verify against it offline
                viewModelScope.launch {
                    try {
                        val verification = repository?.verifyScannedCardAgainstBatch(
                            scannedCardId = cardInfo.id,
                            targetBatchName = _selectedBatch.value,
                            holderName = null,
                            additionalData = emptyMap()
                        )

                        if (verification?.isSuccess == true) {
                            // Card matched - add as verified
                            val verifiedCard = cardInfo.copy(
                                isVerified = true,
                                verificationStatus = "VERIFIED",
                                verificationMessage = "Verified offline against ${_selectedBatch.value}",
                                batchName = _selectedBatch.value
                            )

                            val currentCards = _cards.value.toMutableList()
                            currentCards.add(verifiedCard)
                            _cards.value = currentCards

                            // Add to session if exists
                            _currentSession.value?.let { session ->
                                val scanTime = Instant.ofEpochMilli(verifiedCard.timestamp)
                                    .atOffset(ZoneOffset.UTC)
                                    .format(DateTimeFormatter.ISO_INSTANT)
                                session.addScannedCard(verifiedCard.id, scanTime)
                            }
                            Log.d(TAG, "Card ${cardInfo.id} verified offline against loaded batch")
                        }
//                        else {
//                            // Card not in job - store as offline for later processing
//                            addCardOffline(
//                                cardId = cardInfo.id,
//                                holderName = null,
//                                additionalData = emptyMap()
//                            )
//                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error verifying offline: ${e.message}")
                        // On error, store offline
                        addCardOffline(
                            cardId = cardInfo.id,
                            holderName = null,
                            additionalData = emptyMap()
                        )
                    }
                }
            } else {
                // No batch loaded - just store offline
                addCardOffline(
                    cardId = cardInfo.id,
                    holderName = null,
                    additionalData = emptyMap()
                )
            }
            return
        }

        // Regular online processing
        val currentCards = _cards.value.toMutableList()

        // For enquiry cards, add temporarily for detection but don't add to session
        if (cardInfo.verificationStatus == "ENQUIRY") {
            currentCards.add(cardInfo)
            _cards.value = currentCards
            Log.d(TAG, "Added enquiry card (temporary): ${cardInfo.id}")
            return
        }

        // For verification cards, add to both list and session
        currentCards.add(cardInfo)
        _cards.value = currentCards

        // Add to current session if it exists and card is verified
        _currentSession.value?.let { session ->
            if (cardInfo.isVerified) {
                val scanTime = Instant.ofEpochMilli(cardInfo.timestamp)
                    .atOffset(ZoneOffset.UTC)
                    .format(DateTimeFormatter.ISO_INSTANT)

                session.addScannedCard(cardInfo.id, scanTime)
                Log.d(TAG, "Added card to session: ${cardInfo.id}")
            }
        }
    }

    fun canSubmit(): Boolean {
        return isConnected.value && _currentSession.value != null
    }

    fun getOfflineCardsCount(): Int = _offlineState.value.offlineCardCount

    override fun onCleared() {
        super.onCleared()
        networkManager?.cleanup()
    }

    // Clear only enquiry cards (not verification cards)
    fun clearEnquiryCards() {
        viewModelScope.launch {
            val currentCards = _cards.value.toMutableList()
            currentCards.removeAll { it.verificationStatus == "ENQUIRY" }
            _cards.value = currentCards
            Log.d(TAG, "Cleared enquiry cards")
        }
    }

    // Method to check if we have any enquiry cards
    fun hasEnquiryCards(): Boolean {
        return _cards.value.any { it.verificationStatus == "ENQUIRY" }
    }

    suspend fun getCurrentBatchStats(): VerificationStats? {
        return repository?.getVerificationStats(_selectedBatch.value)
    }

    suspend fun submitCurrentSession(notes: String? = null): SubmitScannedCardsResponse? {
        val session = _currentSession.value ?: return null

        return try {

            Log.d(TAG, "=== SUBMISSION DEBUG ===")
            Log.d(TAG, "Cards in UI list: ${_cards.value.size}")
            Log.d(TAG, "UI card IDs: ${_cards.value.map { "${it.id} (verified: ${it.isVerified}, status: ${it.verificationStatus})" }}")
            Log.d(TAG, "Cards in session: ${session.scannedCards.size}")
            Log.d(TAG, "Session card IDs: ${session.scannedCards.map { it.cardId }}")

            val endTime = Instant.now().atOffset(ZoneOffset.UTC)
                .format(DateTimeFormatter.ISO_INSTANT)

            val request = session.createSubmissionRequest(endTime, notes)

            Log.d(TAG, "Submitting session with ${request.scannedCards.size} cards")

            Log.d(TAG, "Request will submit ${request.scannedCards.size} cards")
            Log.d(TAG, "Request card IDs: ${request.scannedCards.map { it.cardId }}")
            Log.d(TAG, "=== END SUBMISSION DEBUG ===")

            val response = repository?.submitScannedCards(request)

            if (response?.status == "success") {
                // Clear session after successful submission
                _currentSession.value = null
                Log.d(TAG, "Session submitted successfully")
            }

            response
        } catch (e: Exception) {
            Log.e(TAG, "Error submitting session: ${e.message}")
            null
        }
    }

    suspend fun submitVerifiedCardsOnly(notes: String? = null): SubmitScannedCardsResponse? {
        return try {

            // Check if batch is selected
            if (_selectedBatch.value.isEmpty()) {
                return SubmitScannedCardsResponse(
                    status = "error",
                    statusCode = 400,
                    message = "No batch selected"
                )
            }

            // Check if session exists
            if (_currentSession.value == null) {
                Log.w(TAG, "No active session, creating one for submission")
                val batchNumber = _selectedBatch.value
                    .replace("Batch", "")
                    .trim()
                    .toIntOrNull() ?: return SubmitScannedCardsResponse(
                    status = "error",
                    statusCode = 400,
                    message = "Invalid batch number"
                )
                startSession(batchNumber)
            }
            val verifiedCards = _cards.value.filter { it.isVerified && it.verificationStatus == "VERIFIED" }

            if (verifiedCards.isEmpty()) {
                return SubmitScannedCardsResponse(
                    status = "error",
                    statusCode = 400,
                    message = "No verified cards to submit"
                )
            }

            // Extract batch number from selected batch name
            val batchNumber = _selectedBatch.value
                .replace("Batch", "")
                .trim()
                .toIntOrNull() ?: run {
                Log.e(TAG, "Invalid batch number from: ${_selectedBatch.value}")
                return SubmitScannedCardsResponse(
                    status = "error",
                    statusCode = 400,
                    message = "Invalid batch number"
                )
            }

            val scannedCardsData = verifiedCards.map { card ->
                SubmittedCardData(
                    cardId = card.id,
                    scanTime = Instant.ofEpochMilli(card.timestamp)
                        .atOffset(ZoneOffset.UTC)
                        .format(DateTimeFormatter.ISO_INSTANT)
                )
            }


            val currentTime = Instant.now().atOffset(ZoneOffset.UTC)
                .format(DateTimeFormatter.ISO_INSTANT)
            val currentSession = _currentSession.value


            val request = SubmitScannedCardsRequest(
                batchNumber = batchNumber,
                sessionStartTime = currentSession?.startTime ?: currentTime,
                sessionEndTime = currentTime,
                deviceId = android.os.Build.MODEL + "_" + android.os.Build.ID,
                operatorId = "USER_${System.currentTimeMillis()}",
                scannedCards = scannedCardsData,
                notes = notes
            )

            Log.d(TAG, "Submitting ${scannedCardsData.size} verified cards for batch $batchNumber")

            val apiResponse = ApiService.api.submitScannedCards(request)
            val responseBody = apiResponse.body()

            if (apiResponse.isSuccessful && responseBody != null) {
                Log.d(TAG, "Submission successful: ${responseBody.status}")
                responseBody
            } else {
                val errorBody = apiResponse.errorBody()?.string()
                Log.e(TAG, "Submission failed: ${apiResponse.code()} - $errorBody")
                SubmitScannedCardsResponse(
                    status = "error",
                    statusCode = apiResponse.code(),
                    message = "API error: ${apiResponse.message()} - $errorBody"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error submitting verified cards: ${e.message}")
            e.printStackTrace()
            SubmitScannedCardsResponse(
                status = "error",
                statusCode = 500,
                message = "Submission failed: ${e.message}"
            )
        }
    }


    // Also add a method to clean up unverified cards after successful submission
    fun clearUnverifiedCardsAfterSubmission() {
        val verifiedCards = _cards.value.filter { card ->
            card.verificationStatus == "VERIFIED" && card.isVerified
        }

        Log.d("CardReaderViewModel", "Removing ${_cards.value.size - verifiedCards.size} unverified cards from UI after submission")

        // Keep only verified cards that were successfully submitted
        // Or clear all if submission was successful
        _cards.value = emptyList()
    }


    // Add method to get current session stats
    fun getCurrentSessionStats(): SessionStats {
        val session = _currentSession.value
        val verifiedCards = _cards.value.count { it.isVerified }

        return SessionStats(
            sessionId = session?.sessionId ?: "",
            totalScanned = verifiedCards,
            sessionActive = session != null,
            startTime = session?.startTime ?: ""
        )
    }

    data class SessionStats(
        val sessionId: String,
        val totalScanned: Int,
        val sessionActive: Boolean,
        val startTime: String
    )


}
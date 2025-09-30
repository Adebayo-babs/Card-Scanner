package com.example.cardapp.model

data class OfflineCardProcessResult(
    val cardId: String,
    val success: Boolean,
    val message: String,
    val batchCard: BatchCard? = null
)

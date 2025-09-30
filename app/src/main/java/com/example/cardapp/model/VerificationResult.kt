package com.example.cardapp.model

data class VerificationResult(
    val isSuccess: Boolean,
    val message: String,
    val batchCard: BatchCard? = null,
    val verifiedCardId: Long? = null
)

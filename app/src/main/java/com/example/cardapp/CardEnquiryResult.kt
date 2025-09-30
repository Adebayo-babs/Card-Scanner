package com.example.cardapp

import com.example.cardapp.model.BatchCard
import com.example.cardapp.model.VerifiedCard

data class CardEnquiryResult(
    val cardExists: Boolean,
    val batchName: String?,
    val batchNumber: Int? = null,
    val isVerified: Boolean,
    val message: String,
    val batchCard: BatchCard? = null,
    val verifiedCard: VerifiedCard? = null
)

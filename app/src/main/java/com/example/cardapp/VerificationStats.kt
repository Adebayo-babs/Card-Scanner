package com.example.cardapp

data class VerificationStats(
    val totalCards: Int,
    val verifiedCards: Int,
    val totalScans: Int
) {
    val remainingCards: Int get() = totalCards - verifiedCards
    val completionPercentage: Double get() = if (totalCards > 0) (verifiedCards.toDouble() / totalCards) * 100 else 0.0
}

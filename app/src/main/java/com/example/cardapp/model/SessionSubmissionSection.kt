package com.example.cardapp.model


import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.cardapp.viewmodel.CardReaderViewModel
import kotlinx.coroutines.launch

@Composable
fun SessionSubmissionSection(
    viewModel: CardReaderViewModel,
    modifier: Modifier = Modifier,
    onSubmissionSuccess: () -> Unit = {},
    currentCardCount: Int = 0,
    isConnected: Boolean = true
) {

    val sessionStatsData = viewModel.getCurrentSessionStats()
    val coroutineScope = rememberCoroutineScope()

    var showSubmissionDialog by remember { mutableStateOf(false) }
    var submissionNotes by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var submissionResult by remember { mutableStateOf<SubmitScannedCardsResponse?>(null) }

    // Get verified cards count
    val allCards = viewModel.cards.collectAsState().value
    val verifiedCards = allCards.filter { card ->
        card.verificationStatus == "VERIFIED" && card.isVerified
    }
    val verifiedCardCount = verifiedCards.size

    Column(modifier = Modifier) {
        // Offline warning card
        if (!isConnected && sessionStatsData.sessionActive) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Clear,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Offline Mode",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = "Submission requires internet connection",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    // Submit button - only show if we have verified cards
    if (sessionStatsData.sessionActive && currentCardCount > 0) {
        Button(
            onClick = {
                if (!isConnected) {
                    // Show offline error
                    submissionResult = SubmitScannedCardsResponse(
                        status = "error",
                        statusCode = 0,
                        message = "Cannot submit while offline. Please connect to internet and try again."
                    )
                    showSubmissionDialog = true
                } else {
                    showSubmissionDialog = true
                }
            },
            enabled = currentCardCount > 0 && !isSubmitting,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (!isConnected) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Clear,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Submit Job (Offline)",
                        fontSize = 14.sp
                    )
                }
            } else {
                Text(
                    text = if (isSubmitting) "Submitting..." else "Submit Job with ${verifiedCardCount} cards",
                    fontSize = 14.sp
                )
            }
        }
    }

    // 🔹 Submission Dialog
    if (showSubmissionDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!isSubmitting) {
                    showSubmissionDialog = false
                    submissionResult = null
                }
                               },
            title = {
                Text(
                    if (submissionResult == null) "Submit Session to API"
                    else if (submissionResult?.status == "success") "Submission Successful"
                    else "Submission Failed"
                )
            },
            text = {
                if (submissionResult == null) {
                    // Normal submit form
                    Column {
                        Text(
                            text = "You are about to submit $verifiedCardCount matched cards to the API.",
                            modifier = Modifier.padding(bottom = 16.dp)
                        )

                        OutlinedTextField(
                            value = submissionNotes,
                            onValueChange = { submissionNotes = it },
                            label = { Text("Notes (optional)") },
                            placeholder = { Text("Add any notes about this batch...") },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 3
                        )
                    }
                } else if (submissionResult?.status == "success") {
                    // Success message
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        Text(
                            text = "✅ Submission Successful!",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = submissionResult?.message ?: "",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                } else {
                    // Error Message
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        Text(
                            text = "Submission Failed",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = submissionResult?.message ?: "Unknown error occurred",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            },
            confirmButton = {
                if (submissionResult == null) {
                    TextButton(
                        onClick = {
                            if (!isConnected) {
                                submissionResult = SubmitScannedCardsResponse(
                                    status = "error",
                                    statusCode = 0,
                                    message = "Cannot submit while offline. Please connect to internet and try again."
                                )
                                return@TextButton
                            }
                            isSubmitting = true
                            coroutineScope.launch {
                                try {
                                    val result = viewModel.submitVerifiedCardsOnly(
                                        notes = submissionNotes.takeIf { it.isNotBlank() }
                                    )
                                    submissionResult = result
                                    if (result?.status == "success") {
                                        viewModel.clearSessionAfterSubmission()
                                        onSubmissionSuccess()
                                    }
                                } catch (e: Exception) {
                                    submissionResult = SubmitScannedCardsResponse(
                                        status = "error",
                                        statusCode = 500,
                                        message = "Failed to submit: ${e.message}"
                                    )
                                } finally {
                                    isSubmitting = false
                                    submissionNotes = ""
                                }
                            }
                        },
                        enabled = !isSubmitting && isConnected
                    ) {
                        Text(if (isSubmitting) "Submitting..." else "Submit")
                    }
                } else {
                    // Continue button after success
                    TextButton(
                        onClick = {
                            submissionResult = null
                            showSubmissionDialog = false
                        }
                    ) {
                        Text("Continue")
                    }
                }
            },
            dismissButton = {
                if (submissionResult == null) {
                    TextButton(onClick = {
                        showSubmissionDialog = false
                        submissionNotes = ""
                    }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }
}
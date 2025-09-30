package com.example.cardapp


import android.annotation.SuppressLint
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.cardapp.model.CardInfo
import com.example.cardapp.model.CardInfoItem
import com.example.cardapp.model.EmptyStateCard
import com.example.cardapp.model.SessionSubmissionSection
import com.example.cardapp.repository.CardRepository
import com.example.cardapp.viewmodel.CardReaderViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat

@RequiresApi(Build.VERSION_CODES.O)
@SuppressLint("DefaultLocale")
@Composable
fun CardReaderScreen(
    onBackClick: () -> Unit = {},
    viewModel: CardReaderViewModel = viewModel { CardReaderViewModel.instance!! }
) {

    BackHandler {
        onBackClick()
    }

    val cards by viewModel.cards.collectAsState()
    val selectedBatch by viewModel.selectedBatch.collectAsState()
    val isConnected by viewModel.isConnected.collectAsState()
    val offlineState by viewModel.offlineState.collectAsState()
    val context = LocalContext.current

    // Dialog state from ViewModel
    val dialogState by viewModel.dialogState.collectAsState()

    val dateFormatter =
        remember { SimpleDateFormat("HH:mm:ss dd/MM/yyyy", java.util.Locale.getDefault()) }
    val coroutineScope = rememberCoroutineScope()

    var enquiryDialogCard by remember { mutableStateOf<CardInfo?>(null) }
    var enquiryResult by remember { mutableStateOf<CardEnquiryResult?>(null) }
    var jobNumberInput by remember { mutableStateOf("") }
    var isValidInput by remember { mutableStateOf(true) }
    var isSearching by remember { mutableStateOf(false) }
    var jobFetched by remember { mutableStateOf(false) }
    var fetchedJobInfo by remember { mutableStateOf("") }
    var showSearchSection by remember { mutableStateOf(true) }

    // Validate job number input
    val validateInput: (String) -> Unit = { input ->
        jobNumberInput = input
        // Job number validation - check if it matches pattern like "JOB04735191636"
        if (input.isNotEmpty()) {
            isValidInput = input.matches(Regex("^JOB\\d+$", RegexOption.IGNORE_CASE))
        } else {
            isValidInput = true
        }

        // Reset job fetched state when input changes
        jobFetched = false
        fetchedJobInfo = ""
    }

    // Button Search Click
    val searchJob: () -> Unit = searchJob@{
        if (!isConnected) {
            viewModel.showNotFoundDialog(
                title = "No Internet Connection",
                message = "Cannot fetch job while offline. Please connect to internet and try again  or you can scan offline"
            )
            return@searchJob
        }
        if (jobNumberInput.isNotEmpty() && isValidInput) {
            coroutineScope.launch {
                isSearching = true
                jobFetched = false
                try {
                    // Job number search
                    val shouldProcessOffline = offlineState.offlineCardCount > 0
                    val loadedBatchName = viewModel.loadJobByJobNumber(jobNumberInput, shouldProcessOffline)
                    if (loadedBatchName != null) {
                        viewModel.setSelectedBatch(loadedBatchName)
                        jobFetched = true
                        fetchedJobInfo = jobNumberInput
                        showSearchSection = false

                        Toast.makeText(
                            context,
                            "Job loaded successfully",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        viewModel.showNotFoundDialog(
                            title = "Job not found",
                            message = "Job ${jobNumberInput} is not available or active"
                        )
                    }
                } catch (e: Exception) {
                    viewModel.showNotFoundDialog(
                        title = "Error",
                        message = "Failed to load job: ${e.message}"
                    )
                } finally {
                    isSearching = false
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .statusBarsPadding()
    ) {
        // Header with Enquiry Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackClick) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                text = "Card Job Verification",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )

            // Connection Status Indicator
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (isConnected) Color.Green else Color.Red
                        )
                )

                Icon(
                    imageVector = if (isConnected) Icons.Default.Star else Icons.Default.Clear,
                    contentDescription = if (isConnected) "Online" else "Offline",
                    tint = if (isConnected) Color.Green else Color.Red,
                    modifier = Modifier.size(16.dp)
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Toggle search section button
            if (!showSearchSection && selectedBatch.isNotEmpty()) {
                OutlinedButton(
                    onClick = { showSearchSection = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("Change Job", fontSize = 11.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Offline Cards Indicator (when offline cards exist)
        if (offlineState.offlineCardCount > 0 && isConnected) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "${offlineState.offlineCardCount} cards scanned offline",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Enter job number to process them",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            // Clear offline cards
                            viewModel.clearProcessedOfflineCards()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text("Clear", fontSize = 10.sp)
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        // Job Search Section
        if (showSearchSection) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(12.dp)
                ) {
                    Text(
                        text = "Enter Job Number",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )

                    // Input field and search button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        OutlinedTextField(
                            value = jobNumberInput,
                            onValueChange = { validateInput(it) },
                            label = {
                                Text(
                                    "Job Number",
                                    fontSize = 11.sp
                                )
                            },
                            placeholder = {
                                Text(
                                    "JOB04735191636",
                                    fontSize = 11.sp
                                )
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text
                            ),
                            isError = !isValidInput,
                            modifier = Modifier.weight(1f),
                            textStyle = TextStyle(fontSize = 13.sp),
                            singleLine = true
                        )

                        OutlinedButton(
                            onClick = searchJob,
                            enabled = jobNumberInput.isNotEmpty() && isValidInput && !isSearching,
                            modifier = Modifier.padding(top = 8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (isSearching) "..." else "Search",
                                fontSize = 11.sp
                            )
                        }
                    }

                    // Status messages
                    when {
                        !isConnected -> {
                            Text(
                                text = "Internet connection required to fetch jobs",
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        !isValidInput -> {
                            Text(
                                text = "Enter valid job number (e.g., JOB04735191636)",
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        jobFetched -> {
                            Text(
                                text = "${fetchedJobInfo} loaded",
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }

                    if (isSearching) {
                        Spacer(modifier = Modifier.height(4.dp))
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        } else if (selectedBatch.isNotEmpty()) {
            // Minimal job indicator
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.15f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Current: $fetchedJobInfo",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )

                    if (!isConnected) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Default.Clear,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Offline Mode",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        // Header row with count and clear button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Scanned Cards (${cards.size})",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (cards.isNotEmpty()) {
                    val verifiedCount = cards.count { it.isVerified }
                    val offlineCount = cards.count { it.verificationStatus == "OFFLINE"}


                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (verifiedCount > 0) {
                            Text(
                                text = "✅ $verifiedCount verified",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                        if (offlineCount > 0) {
                            Text(
                                text = "📱 $offlineCount offline",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                    }
                }
            }
            if (cards.isNotEmpty()) {
                OutlinedButton(
                    onClick = { viewModel.clearCards() },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text("Clear All", fontSize = 11.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Cards list
        Box(modifier = Modifier.weight(1f)) {

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(
                    items = cards.reversed(), // Show most recent first
                    key = { cardInfo -> "${cardInfo.id}_${cardInfo.timestamp}" }
                ) { cardInfo ->
                    CardInfoItem(
                        cardInfo = cardInfo,
                        dateFormatter = dateFormatter,
                        onRemove = { viewModel.removeCard(cardInfo) },
                        onEnquiry = { card ->
                            if (!isConnected) {
                                Toast.makeText(
                                    context,
                                    "Enquiry requires internet connection",
                                    Toast.LENGTH_SHORT
                                ).show()
                                return@CardInfoItem
                            }
                            // Perform enquiry when button is clicked
                            coroutineScope.launch {
                                try {
                                    enquiryResult = viewModel.performEnquiry(card.id)
                                    enquiryDialogCard = card
                                } catch (e: Exception) {
                                    Toast.makeText(
                                        context,
                                        "Enquiry failed: ${e.message}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    )
                }
            }

        }

        Spacer(modifier = Modifier.height(8.dp))

        SessionSubmissionSection(
            viewModel = viewModel,
            modifier = Modifier.padding(bottom = 8.dp),
            currentCardCount = cards.size,
            isConnected = isConnected,
            onSubmissionSuccess = {
                // Clear all after successful submission
                viewModel.clearCards()
                viewModel.setSelectedBatch("")
                jobNumberInput = ""
                jobFetched = false
                fetchedJobInfo = ""
                showSearchSection = true
            }
        )
    }

    NotFoundDialog(
        showDialog = dialogState.showDialog,
        title = dialogState.title,
        message = dialogState.message,
        onDismiss = { viewModel.dismissDialog()}
    )

    // Offline Batch Scan Results Dialog
    if (offlineState.showOfflineDialog && offlineState.batchScanResults != null) {
        OfflineBatchScanDialog(
            batchScanResult = offlineState.batchScanResults!!,
            onDismiss = { viewModel.dismissOfflineDialog() },
            onClearProcessed = { viewModel.clearProcessedOfflineCards() }
        )
    }

    // Enquiry Result Dialog
    enquiryDialogCard?.let { card ->
        enquiryResult?.let { result ->
            EnquiryResultDialog(
                cardInfo = card,
                enquiryResult = result,
                onDismiss = {
                    enquiryDialogCard = null
                    enquiryResult = null
                }
            )
        }
    }
}

@Composable
fun NotFoundDialog(
    showDialog: Boolean,
    title: String,
    message: String,
    onDismiss: () -> Unit
) {
    if (showDialog) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text("OK")
                }
            },
            icon = {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null
                )
            }
        )
    }
}
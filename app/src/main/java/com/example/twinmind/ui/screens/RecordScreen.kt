package com.example.twinmind.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBackIosNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.twinmind.data.entity.SummaryStatus
import com.example.twinmind.viewmodel.RecordingViewModel
import com.example.twinmind.viewmodel.SummaryViewModel
import com.example.twinmind.viewmodel.TranscriptViewModel
import com.example.twinmind.ui.components.PlaybackControls
import com.example.twinmind.tools.StructuredSummary
import com.example.twinmind.tools.parseStructuredSummary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordScreen(
    onNavigateBack: () -> Unit,
    sessionId: Long = -1L,
    recordingViewModel: RecordingViewModel = hiltViewModel(),
    transcriptViewModel: TranscriptViewModel = hiltViewModel(),
    summaryViewModel: SummaryViewModel = hiltViewModel()
) {
    // Load session if provided
    LaunchedEffect(sessionId) {
        if (sessionId > 0) {
            transcriptViewModel.loadSession(sessionId)
            summaryViewModel.loadSession(sessionId)
        }
    }
    val recordingState by recordingViewModel.uiState.collectAsState()
    val transcriptState by transcriptViewModel.uiState.collectAsState()
    val summaryState by summaryViewModel.uiState.collectAsState()
    
    val scrollState = rememberScrollState()
    
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("TwinMind") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = androidx.compose.material.icons.Icons.Default.ArrowBackIosNew,
                            contentDescription = "Back to Dashboard"
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (recordingState.isRecording) {
                    if (recordingState.isPaused) {
                        FloatingActionButton(
                            onClick = { recordingViewModel.resumeRecording() }
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Resume")
                        }
                    } else {
                        FloatingActionButton(
                            onClick = { recordingViewModel.pauseRecording() }
                        ) {
                            Icon(Icons.Default.Pause, contentDescription = "Pause")
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    FloatingActionButton(
                        onClick = { recordingViewModel.stopRecording() }
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = "Stop")
                    }
                } else {
                    FloatingActionButton(
                        onClick = { recordingViewModel.startRecording() }
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = "Record")
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Status and timer
            RecordingStatusCard(
                isRecording = recordingState.isRecording,
                isPaused = recordingState.isPaused,
                formattedTime = recordingState.formattedTime,
                statusMessage = recordingState.statusMessage
            )
            
            // Transcript
            TranscriptCard(
                transcript = transcriptState.transcript,
                isComplete = transcriptState.isComplete,
                isLoading = transcriptState.isLoading,
                errorChunks = transcriptState.errorChunks,
                onRetryChunk = { chunkId -> transcriptViewModel.retryTranscription(chunkId) }
            )
            
            // Summary
            SummaryCard(
                title = summaryState.title,
                summary = summaryState.summary,
                actionItems = summaryState.actionItems,
                keyPoints = summaryState.keyPoints,
                draft = summaryState.draft,
                status = summaryState.status,
                error = summaryState.error,
                isGenerating = summaryState.isGenerating,
                canGenerate = summaryState.canGenerate,
                onGenerateClick = { summaryViewModel.generateSummary() }
            )
            
            // Playback controls
            recordingState.currentSession?.let { session ->
                if (!recordingState.isRecording && session.id > 0) {
                    Spacer(modifier = Modifier.height(16.dp))
                    PlaybackControls(sessionId = session.id)
                }
            }
        }
    }
}

@Composable
fun RecordingStatusCard(
    isRecording: Boolean,
    isPaused: Boolean,
    formattedTime: String,
    statusMessage: String
) {
    Card(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = formattedTime,
                style = MaterialTheme.typography.displayLarge
            )
            
            Spacer(modifier = Modifier.height(8.dp))
            
            val color = when {
                isPaused -> MaterialTheme.colorScheme.error
                isRecording -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            }
            
            Text(
                text = statusMessage,
                style = MaterialTheme.typography.bodyLarge,
                color = color
            )
            
            if (isRecording && !isPaused) {
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(0.8f)
                )
            }
        }
    }
}

@Composable
fun TranscriptCard(
    transcript: String,
    isComplete: Boolean,
    isLoading: Boolean,
    errorChunks: List<com.example.twinmind.data.entity.AudioChunkEntity>,
    onRetryChunk: (Long) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "TRANSCRIPT",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                when {
                    errorChunks.isNotEmpty() -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Error,
                                contentDescription = "Needs retry",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Retry needed",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    isComplete -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = "Complete",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Complete",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    else -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Processing…",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Icon(
                                    Icons.Default.Timer,
                                    contentDescription = "In progress",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "In progress",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            Divider(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            when {
                errorChunks.isNotEmpty() -> {
                    Text(
                        text = "Some chunks failed to transcribe. Retry individually:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    errorChunks.forEach { chunk ->
                        OutlinedButton(
                            onClick = { onRetryChunk(chunk.id) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Retry chunk #${chunk.indexInSession}")
                        }
                    }
                }

                transcript.isNotBlank() -> {
                    Text(
                        text = transcript.trim(),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                isLoading -> {
                    Text(
                        text = "Waiting for transcript…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                else -> {
                    Text(
                        text = "Complete the recording to see the transcript.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!isComplete && transcript.isNotBlank() && isLoading) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Transcript is still updating as new audio is processed…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun SummaryCard(
    title: String,
    summary: String,
    actionItems: List<String>,
    keyPoints: List<String>,
    draft: String?,
    status: SummaryStatus,
    error: String?,
    isGenerating: Boolean,
    canGenerate: Boolean,
    onGenerateClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "SUMMARY",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                when {
                    status == SummaryStatus.DONE -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = "Complete",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Complete",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    status == SummaryStatus.ERROR -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Error,
                                contentDescription = "Error",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Failed",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    isGenerating -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Generating…",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Divider(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            when {
                isGenerating -> {
                    Text(
                        text = "Generating summary…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    CircularProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(16.dp)
                    )
                    
                    draft?.let {
                        StreamingSummaryPreview(parseStructuredSummary(it))
                    }
                }
                
                status == SummaryStatus.DONE -> {
                    SummaryContent(
                        title = title,
                        summary = summary,
                        actionItems = actionItems,
                        keyPoints = keyPoints
                    )
                }
                
                error != null -> {
                    Text(
                        text = "Error generating summary: $error",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    Button(
                        onClick = onGenerateClick,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Retry")
                    }
                }
                
                canGenerate -> {
                    Text(
                        text = "Transcription complete. Ready to generate summary.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    Button(
                        onClick = onGenerateClick,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Generate Summary")
                    }
                }
                
                else -> {
                    Text(
                        text = "Complete the recording and transcription to generate a summary.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            }
        }
    }
}

@Composable
private fun StreamingSummaryPreview(data: StructuredSummary) {
    val hasContent = data.summaryBullets.isNotEmpty() ||
        data.actionItems.isNotEmpty() ||
        data.keyPoints.isNotEmpty()

    if (!hasContent) {
        Text(
            text = "Waiting for summary details…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
        return
    }

    Spacer(modifier = Modifier.height(8.dp))

    Text(
        text = data.title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface
    )

    if (data.summaryBullets.isNotEmpty()) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Summary",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        data.summaryBullets.forEach { bullet ->
            Row(verticalAlignment = Alignment.Top) {
                Text("• ")
                Text(bullet)
            }
        }
    }

    if (data.actionItems.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Action Items",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        data.actionItems.forEach { bullet ->
            Row(verticalAlignment = Alignment.Top) {
                Text("• ")
                Text(bullet)
            }
        }
    }

    if (data.keyPoints.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Key Points",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        data.keyPoints.forEach { bullet ->
            Row(verticalAlignment = Alignment.Top) {
                Text("• ")
                Text(bullet)
            }
        }
    }
}

@Composable
private fun SummaryContent(
    title: String,
    summary: String,
    actionItems: List<String>,
    keyPoints: List<String>
) {
    if (title.isNotBlank()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(8.dp))
    }

    val summaryBullets = summary.lines()
        .map { it.removePrefix("• ").trim() }
        .filter { it.isNotBlank() }

    if (summaryBullets.isNotEmpty()) {
        Text(
            text = "Summary",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        summaryBullets.forEach { bullet ->
            Row(verticalAlignment = Alignment.Top) {
                Text("• ")
                Text(bullet, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    if (actionItems.isNotEmpty()) {
        Text(
            text = "Action Items",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        actionItems.forEach { bullet ->
            Row(verticalAlignment = Alignment.Top) {
                Text("• ")
                Text(bullet, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    if (keyPoints.isNotEmpty()) {
        Text(
            text = "Key Points",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        keyPoints.forEach { bullet ->
            Row(verticalAlignment = Alignment.Top) {
                Text("• ")
                Text(bullet, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    if (
        title.isBlank() &&
        summaryBullets.isEmpty() &&
        actionItems.isEmpty() &&
        keyPoints.isEmpty()
    ) {
        Text(
            text = "Summary not available.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

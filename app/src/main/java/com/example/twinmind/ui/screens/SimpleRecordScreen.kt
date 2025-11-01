package com.example.twinmind.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.twinmind.data.entity.ChunkStatus
import com.example.twinmind.ui.components.WaveformView
import com.example.twinmind.viewmodel.SimpleRecordingViewModel
import com.example.twinmind.viewmodel.SummaryViewModel
import com.example.twinmind.viewmodel.TranscriptionViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SimpleRecordScreen(
    onNavigateBack: () -> Unit,
    sessionId: Long = -1L,
    viewModel: SimpleRecordingViewModel = hiltViewModel(),
    transcriptionViewModel: TranscriptionViewModel = hiltViewModel(),
    summaryViewModel: SummaryViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()
    val transcriptionState by transcriptionViewModel.uiState.collectAsState()
    val summaryState by summaryViewModel.uiState.collectAsState()
    val scrollState = rememberScrollState()
    
    // Load session if provided
    LaunchedEffect(sessionId) {
        if (sessionId > 0) {
            viewModel.loadSession(sessionId)
            transcriptionViewModel.loadSession(sessionId)
            summaryViewModel.loadSession(sessionId)
        }
    }
    
    // Keep summary view model in sync once we know the active session from chunks
    LaunchedEffect(transcriptionState.chunks) {
        val sessionFromChunks = transcriptionState.chunks.firstOrNull()?.sessionId ?: return@LaunchedEffect
        if (sessionFromChunks > 0) {
            summaryViewModel.loadSession(sessionFromChunks)
        }
    }
    
    LaunchedEffect(uiState.currentSession?.id, uiState.isRecording) {
        val activeSessionId = uiState.currentSession?.id ?: return@LaunchedEffect
        if (!uiState.isRecording) {
            viewModel.loadSession(activeSessionId)
            transcriptionViewModel.loadSession(activeSessionId)
            summaryViewModel.loadSession(activeSessionId)
        }
    }
    
    // Audio playback state
    var isPlaying by remember { mutableStateOf(false) }
    var audioFilePath by remember { mutableStateOf<String?>(null) }
    val mediaPlayer = remember { MediaPlayer() }
    
    // Clean up MediaPlayer when leaving the screen
    DisposableEffect(Unit) {
        onDispose {
            if (mediaPlayer.isPlaying) {
                mediaPlayer.stop()
            }
            mediaPlayer.release()
        }
    }
    
    // Update audio file path when session is loaded
    LaunchedEffect(uiState.filePath) {
        if (uiState.filePath.isNotEmpty()) {
            audioFilePath = uiState.filePath
        }
    }
    
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted && !uiState.isRecording) {
            viewModel.startRecording()
        }
    }
    
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("TwinMind") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Back"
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
                FloatingActionButton(
                    onClick = {
                        if (uiState.isRecording) {
                            if (uiState.isPaused) {
                                viewModel.resumeRecording()
                            } else {
                                viewModel.pauseRecording()
                            }
                        } else {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                viewModel.startRecording()
                            } else {
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    }
                ) {
                    Icon(
                        imageVector = when {
                            uiState.isRecording && !uiState.isPaused -> Icons.Default.Pause
                            uiState.isRecording && uiState.isPaused -> Icons.Default.PlayArrow
                            else -> Icons.Default.Mic
                        },
                        contentDescription = when {
                            uiState.isRecording && !uiState.isPaused -> "Pause"
                            uiState.isRecording && uiState.isPaused -> "Resume"
                            else -> "Record"
                        }
                    )
                }
                
                if (uiState.isRecording) {
                    Spacer(modifier = Modifier.width(8.dp))
                    FloatingActionButton(
                        onClick = { viewModel.stopRecording() },
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = "Stop")
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scrollState)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Status card
            Card(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = uiState.statusMessage,
                        style = MaterialTheme.typography.titleMedium
                    )
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    Text(
                        text = uiState.formattedTime,
                        style = MaterialTheme.typography.headlineLarge,
                        textAlign = TextAlign.Center
                    )
                }
            }

            WaveformView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp),
                isRecording = uiState.isRecording && !uiState.isPaused,
                amplitude = uiState.maxAmplitude
            )
            
            // Recording instructions or audio playback controls
            if (!uiState.isRecording) {
                Card(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        if (audioFilePath != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Audio Playback",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                
                                Row {
                                    if (isPlaying) {
                                        Button(
                                            onClick = {
                                                mediaPlayer.stop()
                                                mediaPlayer.reset()
                                                isPlaying = false
                                            }
                                        ) {
                                            Icon(Icons.Default.Stop, contentDescription = "Stop")
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Stop")
                                        }
                                    } else {
                                        Button(
                                            onClick = {
                                                try {
                                                    mediaPlayer.reset()
                                                    mediaPlayer.setDataSource(audioFilePath)
                                                    mediaPlayer.prepare()
                                                    mediaPlayer.start()
                                                    isPlaying = true
                                                    
                                                    // Reset playing state when playback completes
                                                    mediaPlayer.setOnCompletionListener {
                                                        isPlaying = false
                                                    }
                                                } catch (e: Exception) {
                                                    e.printStackTrace()
                                                }
                                            }
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Play")
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Play")
                                        }
                                    }
                                }
                            }
                            
                            Spacer(modifier = Modifier.height(8.dp))
                            
                            Text(
                                text = "File path: ${audioFilePath?.substringAfterLast('/')}"
                            )
                        } else {
                            Text(
                                text = "Recording Instructions",
                                style = MaterialTheme.typography.titleMedium
                            )
                            
                            Spacer(modifier = Modifier.height(8.dp))
                            
                            Text(
                                text = "Press the microphone button to start recording. " +
                                    "You can pause and resume recording at any time. " +
                                    "Press the stop button when you're done."
                            )
                        }
                    }
                }
            }
            
            val errorChunks = remember(transcriptionState.chunks) {
                transcriptionState.chunks.filter { it.status == ChunkStatus.ERROR }
            }

            TranscriptCard(
                transcript = transcriptionState.transcript,
                isComplete = transcriptionState.isComplete,
                isLoading = transcriptionState.isTranscribing,
                errorChunks = errorChunks,
                onRetryChunk = { transcriptionViewModel.retryTranscription() }
            )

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
        }
    }
}

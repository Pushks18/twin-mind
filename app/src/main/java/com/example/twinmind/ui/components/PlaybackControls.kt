package com.example.twinmind.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.twinmind.viewmodel.PlaybackUiState
import com.example.twinmind.viewmodel.PlaybackViewModel

@Composable
fun PlaybackControls(
    sessionId: Long,
    viewModel: PlaybackViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    var hasLoadedSession by remember { mutableStateOf(false) }
    
    // Load session data
    LaunchedEffect(sessionId) {
        if (sessionId > 0) {
            try {
                viewModel.loadSession(sessionId)
                hasLoadedSession = true
            } catch (e: Exception) {
                android.util.Log.e("PlaybackControls", "Error loading session", e)
            }
        }
    }
    
    PlaybackControlsContent(
        uiState = uiState,
        hasLoadedSession = hasLoadedSession,
        onPlay = { 
            try {
                viewModel.play() 
            } catch (e: Exception) {
                android.util.Log.e("PlaybackControls", "Error playing audio", e)
            }
        },
        onPause = { 
            try {
                viewModel.pause() 
            } catch (e: Exception) {
                android.util.Log.e("PlaybackControls", "Error pausing audio", e)
            }
        },
        onStop = { 
            try {
                viewModel.stop() 
            } catch (e: Exception) {
                android.util.Log.e("PlaybackControls", "Error stopping audio", e)
            }
        },
        onSeek = { 
            try {
                viewModel.seekTo(it) 
            } catch (e: Exception) {
                android.util.Log.e("PlaybackControls", "Error seeking audio", e)
            }
        },
        onChunkSelect = { 
            try {
                viewModel.playChunk(it) 
            } catch (e: Exception) {
                android.util.Log.e("PlaybackControls", "Error selecting chunk", e)
            }
        }
    )
}

@Composable
fun PlaybackControlsContent(
    uiState: PlaybackUiState,
    hasLoadedSession: Boolean = false,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit,
    onSeek: (Int) -> Unit,
    onChunkSelect: (Int) -> Unit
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
                text = "Playback",
                style = MaterialTheme.typography.titleLarge
            )
            
            Spacer(modifier = Modifier.height(16.dp))
            
            // Show message if no audio is available
            if (hasLoadedSession && uiState.totalChunks == 0) {
                Text(
                    text = "No audio recordings found for this session",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                return@Column
            }
            
            // Chunk selector
            if (uiState.totalChunks > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Chunk: ${uiState.currentChunkIndex + 1}/${uiState.totalChunks}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    
                    Row {
                        IconButton(
                            onClick = {
                                if (uiState.currentChunkIndex > 0) {
                                    onChunkSelect(uiState.currentChunkIndex - 1)
                                }
                            },
                            enabled = uiState.currentChunkIndex > 0
                        ) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "Previous chunk")
                        }
                        
                        IconButton(
                            onClick = {
                                if (uiState.currentChunkIndex < uiState.totalChunks - 1) {
                                    onChunkSelect(uiState.currentChunkIndex + 1)
                                }
                            },
                            enabled = uiState.currentChunkIndex < uiState.totalChunks - 1
                        ) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Next chunk")
                        }
                    }
                }
                
                Spacer(modifier = Modifier.height(8.dp))
            }
            
            // Seek bar
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                Slider(
                    value = uiState.currentPosition.toFloat(),
                    onValueChange = { onSeek(it.toInt()) },
                    valueRange = 0f..uiState.duration.toFloat().coerceAtLeast(1f),
                    enabled = uiState.duration > 0
                )
                
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = uiState.formattedPosition,
                        style = MaterialTheme.typography.bodySmall
                    )
                    
                    Text(
                        text = uiState.formattedDuration,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            
            // Play controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { onStop() }
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop")
                }
                
                Spacer(modifier = Modifier.width(16.dp))
                
                FloatingActionButton(
                    onClick = {
                        if (uiState.isPlaying) {
                            onPause()
                        } else {
                            onPlay()
                        }
                    }
                ) {
                    Icon(
                        if (uiState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (uiState.isPlaying) "Pause" else "Play"
                    )
                }
            }
            
            if (uiState.isError) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Error playing audio",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

package com.example.twinmind.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.twinmind.data.entity.AudioChunkEntity
import com.example.twinmind.repository.PlaybackRepository
import com.example.twinmind.repository.PlaybackState
import com.example.twinmind.repository.RecordingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PlaybackUiState(
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val currentPosition: Int = 0,
    val duration: Int = 0,
    val currentChunkIndex: Int = 0,
    val totalChunks: Int = 0,
    val chunks: List<AudioChunkEntity> = emptyList(),
    val formattedPosition: String = "00:00",
    val formattedDuration: String = "00:00",
    val isError: Boolean = false
)

@HiltViewModel
class PlaybackViewModel @Inject constructor(
    private val playbackRepository: PlaybackRepository,
    private val recordingRepository: RecordingRepository
) : ViewModel() {
    
    private val _sessionId = MutableStateFlow<Long>(-1)
    private val _chunks = MutableStateFlow<List<AudioChunkEntity>>(emptyList())
    
    val uiState = combine(
        playbackRepository.playbackState,
        playbackRepository.currentPosition,
        playbackRepository.duration,
        playbackRepository.currentChunkIndex,
        _chunks
    ) { state, position, duration, chunkIndex, chunks ->
        val isPlaying = state == PlaybackState.PLAYING
        val isPaused = state == PlaybackState.PAUSED
        
        val minutes = (position / 60000).toInt()
        val seconds = ((position / 1000) % 60).toInt()
        val formattedPosition = String.format("%02d:%02d", minutes, seconds)
        
        val durationMinutes = (duration / 60000).toInt()
        val durationSeconds = ((duration / 1000) % 60).toInt()
        val formattedDuration = String.format("%02d:%02d", durationMinutes, durationSeconds)
        
        PlaybackUiState(
            isPlaying = isPlaying,
            isPaused = isPaused,
            currentPosition = position,
            duration = duration,
            currentChunkIndex = chunkIndex,
            totalChunks = chunks.size,
            chunks = chunks,
            formattedPosition = formattedPosition,
            formattedDuration = formattedDuration,
            isError = state == PlaybackState.ERROR
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PlaybackUiState()
    )
    
    fun loadSession(sessionId: Long) {
        _sessionId.value = sessionId
        viewModelScope.launch {
            try {
                val chunks = recordingRepository.observeSessionChunks(sessionId).first()
                _chunks.value = chunks.sortedBy { it.indexInSession }
                
                if (chunks.isNotEmpty()) {
                    val paths = chunks.map { it.filePath }
                    
                    // Log the paths to verify they exist
                    paths.forEach { path ->
                        val file = java.io.File(path)
                        if (!file.exists()) {
                            android.util.Log.e("PlaybackViewModel", "Audio file does not exist: $path")
                        } else {
                            android.util.Log.d("PlaybackViewModel", "Audio file exists: $path, size: ${file.length()} bytes")
                        }
                    }
                    
                    playbackRepository.setChunks(paths)
                } else {
                    android.util.Log.w("PlaybackViewModel", "No audio chunks found for session $sessionId")
                }
            } catch (e: Exception) {
                android.util.Log.e("PlaybackViewModel", "Error loading session", e)
            }
        }
    }
    
    fun playChunk(index: Int) {
        playbackRepository.playChunk(index)
    }
    
    fun play() {
        playbackRepository.play()
    }
    
    fun pause() {
        playbackRepository.pause()
    }
    
    fun stop() {
        playbackRepository.stop()
    }
    
    fun seekTo(position: Int) {
        playbackRepository.seekTo(position)
    }
    
    override fun onCleared() {
        super.onCleared()
        playbackRepository.release()
    }
}

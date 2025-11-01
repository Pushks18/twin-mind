package com.example.twinmind.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.twinmind.data.entity.AudioChunkEntity
import com.example.twinmind.repository.RecordingRepository
import com.example.twinmind.repository.TranscriptionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TranscriptUiState(
    val transcript: String = "",
    val isComplete: Boolean = false,
    val errorChunks: List<AudioChunkEntity> = emptyList(),
    val isLoading: Boolean = false
)

@HiltViewModel
class TranscriptViewModel @Inject constructor(
    private val recordingRepository: RecordingRepository,
    private val transcriptionRepository: TranscriptionRepository
) : ViewModel() {
    
    private val _isLoading = MutableStateFlow(false)
    private val _sessionId = MutableStateFlow<Long>(-1L)
    
    val uiState: StateFlow<TranscriptUiState> = combine(
        recordingRepository.currentSessionId,
        _sessionId,
        _isLoading
    ) { currentSessionId, manualSessionId, isLoading ->
        val sessionId = if (manualSessionId > 0) manualSessionId else currentSessionId
        sessionId to isLoading
    }.flatMapLatest { (sessionId, isLoading) ->
        if (sessionId <= 0) {
            flowOf(TranscriptUiState(isLoading = isLoading))
        } else {
            combine(
                transcriptionRepository.observeTranscript(sessionId),
                transcriptionRepository.observeTranscriptionStatus(sessionId),
                transcriptionRepository.observeErrorChunks(sessionId)
            ) { transcript, isComplete, errorChunks ->
                TranscriptUiState(
                    transcript = transcript,
                    isComplete = isComplete,
                    errorChunks = errorChunks,
                    isLoading = isLoading
                )
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TranscriptUiState()
    )
    
    fun retryTranscription(chunkId: Long) {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                transcriptionRepository.retryTranscription(chunkId)
            } finally {
                _isLoading.value = false
            }
        }
    }
    
    fun loadSession(sessionId: Long) {
        _sessionId.value = sessionId
    }
}
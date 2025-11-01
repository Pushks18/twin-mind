package com.example.twinmind.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.twinmind.data.entity.RecordingStatus
import com.example.twinmind.data.entity.SessionEntity
import com.example.twinmind.repository.RecordingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class RecordingUiState(
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val elapsedTimeMs: Long = 0,
    val currentSession: SessionEntity? = null,
    val formattedTime: String = "00:00",
    val statusMessage: String = "Ready to record"
)

@HiltViewModel
class RecordingViewModel @Inject constructor(
    private val recordingRepository: RecordingRepository
) : ViewModel() {
    
    private val _elapsedTimeMs = MutableStateFlow(0L)
    private val _timerActive = MutableStateFlow(false)
    private val _statusMessage = MutableStateFlow("Ready to record")
    
    val uiState = combine(
        recordingRepository.recordingStatus,
        recordingRepository.observeCurrentSession(),
        _elapsedTimeMs,
        _statusMessage
    ) { status, session, elapsedTimeMs, statusMessage ->
        val isRecording = status == RecordingStatus.RECORDING
        val isPaused = status == RecordingStatus.PAUSED
        
        val minutes = (elapsedTimeMs / 60000).toInt()
        val seconds = ((elapsedTimeMs / 1000) % 60).toInt()
        val formattedTime = String.format("%02d:%02d", minutes, seconds)
        
        RecordingUiState(
            isRecording = isRecording,
            isPaused = isPaused,
            elapsedTimeMs = elapsedTimeMs,
            currentSession = session,
            formattedTime = formattedTime,
            statusMessage = statusMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RecordingUiState()
    )
    
    private var startTimeMs = 0L
    private var timerJob: kotlinx.coroutines.Job? = null
    
    fun startRecording() {
        viewModelScope.launch {
            _elapsedTimeMs.value = 0L // Reset timer
            startTimeMs = System.currentTimeMillis()
            _statusMessage.value = "Recording..."
            startTimer() // Start timer immediately
            recordingRepository.startRecording() // Start recording service
            
            // Log for debugging
            android.util.Log.d("RecordingViewModel", "Recording started, timer active: ${_timerActive.value}")
        }
    }
    
    fun stopRecording() {
        viewModelScope.launch {
            recordingRepository.stopRecording()
            stopTimer()
            _statusMessage.value = "Recording stopped"
        }
    }
    
    fun pauseRecording(reason: String = "") {
        viewModelScope.launch {
            recordingRepository.pauseRecording(reason)
            pauseTimer()
            _statusMessage.value = "Paused - $reason"
        }
    }
    
    fun resumeRecording() {
        viewModelScope.launch {
            recordingRepository.resumeRecording()
            resumeTimer()
            _statusMessage.value = "Recording..."
        }
    }
    
    private fun startTimer() {
        stopTimer()
        _timerActive.value = true
        startTimeMs = System.currentTimeMillis() - _elapsedTimeMs.value
        timerJob = viewModelScope.launch {
            while (_timerActive.value) {
                _elapsedTimeMs.value = System.currentTimeMillis() - startTimeMs
                kotlinx.coroutines.delay(100)
            }
        }
    }
    
    private fun stopTimer() {
        _timerActive.value = false
        timerJob?.cancel()
        timerJob = null
    }
    
    private fun pauseTimer() {
        _timerActive.value = false
        timerJob?.cancel()
        timerJob = null
    }
    
    private fun resumeTimer() {
        _timerActive.value = true
        startTimeMs = System.currentTimeMillis() - _elapsedTimeMs.value
        timerJob = viewModelScope.launch {
            while (_timerActive.value) {
                _elapsedTimeMs.value = System.currentTimeMillis() - startTimeMs
                kotlinx.coroutines.delay(100)
            }
        }
    }
    
    override fun onCleared() {
        super.onCleared()
        stopTimer()
    }
}

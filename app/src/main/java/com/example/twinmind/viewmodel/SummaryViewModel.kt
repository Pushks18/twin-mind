package com.example.twinmind.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.twinmind.data.entity.SummaryEntity
import com.example.twinmind.data.entity.SummaryStatus
import com.example.twinmind.repository.RecordingRepository
import com.example.twinmind.repository.SummaryRepository
import com.example.twinmind.repository.TranscriptionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SummaryUiState(
    val title: String = "",
    val summary: String = "",
    val actionItems: List<String> = emptyList(),
    val keyPoints: List<String> = emptyList(),
    val draft: String? = null,
    val status: SummaryStatus = SummaryStatus.PENDING,
    val error: String? = null,
    val isGenerating: Boolean = false,
    val canGenerate: Boolean = false
)

@HiltViewModel
class SummaryViewModel @Inject constructor(
    private val recordingRepository: RecordingRepository,
    private val transcriptionRepository: TranscriptionRepository,
    private val summaryRepository: SummaryRepository
) : ViewModel() {
    
    private val _isLoading = MutableStateFlow(false)
    private val _sessionId = MutableStateFlow<Long>(-1L)
    
    val uiState: StateFlow<SummaryUiState> = combine(
        recordingRepository.currentSessionId,
        _sessionId,
        _isLoading
    ) { currentSessionId, manualSessionId, isLoading ->
        val sessionId = if (manualSessionId > 0) manualSessionId else currentSessionId
        sessionId to isLoading
    }.flatMapLatest { (sessionId, isLoading) ->
        if (sessionId <= 0) {
            flowOf(SummaryUiState(isGenerating = isLoading))
        } else {
            combine(
                summaryRepository.observeSummary(sessionId),
                transcriptionRepository.observeTranscriptionStatus(sessionId)
            ) { summary, isTranscriptionComplete ->
                SummaryUiState(
                    title = summary?.title ?: "",
                    summary = summary?.summary ?: "",
                    actionItems = summary?.actionItems ?: emptyList(),
                    keyPoints = summary?.keyPoints ?: emptyList(),
                    draft = summary?.draft,
                    status = summary?.status ?: SummaryStatus.PENDING,
                    error = summary?.error,
                    isGenerating = isLoading || summary?.status == SummaryStatus.GENERATING,
                    canGenerate = isTranscriptionComplete && (summary == null || summary.status == SummaryStatus.ERROR)
                )
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SummaryUiState()
    )
    
    fun generateSummary() {
        val sessionId = _sessionId.value.takeIf { it > 0 } ?: recordingRepository.currentSessionId.value
        if (sessionId <= 0) return
        
        viewModelScope.launch {
            _isLoading.value = true
            try {
                summaryRepository.generateSummary(sessionId)
            } finally {
                _isLoading.value = false
            }
        }
    }
    
    fun loadSession(sessionId: Long) {
        _sessionId.value = sessionId
    }
}
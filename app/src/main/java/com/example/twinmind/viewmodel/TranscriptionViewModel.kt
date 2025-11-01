package com.example.twinmind.viewmodel

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.twinmind.data.db.AppDatabase
import com.example.twinmind.data.entity.AudioChunkEntity
import com.example.twinmind.data.entity.ChunkStatus
import com.example.twinmind.work.WhisperTranscriptionWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TranscriptionUiState(
    val transcript: String = "",
    val isTranscribing: Boolean = false,
    val isComplete: Boolean = false,
    val hasError: Boolean = false,
    val errorMessage: String = "",
    val chunks: List<AudioChunkEntity> = emptyList()
)

@HiltViewModel
class TranscriptionViewModel @Inject constructor(
    application: Application,
    private val db: AppDatabase
) : AndroidViewModel(application) {
    
    private val _uiState = MutableStateFlow(TranscriptionUiState())
    val uiState: StateFlow<TranscriptionUiState> = _uiState.asStateFlow()
    
    private var currentSessionId: Long = -1L
    
    private val transcriptionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log.i(TAG, "📣 Received broadcast: ${intent.action}")
            
            if (intent.action != WhisperTranscriptionWorker.ACTION_TRANSCRIPTION_UPDATE) {
                Log.w(TAG, "⚠️ Unexpected action: ${intent.action}")
                return
            }
            
            val chunkId = intent.getLongExtra(WhisperTranscriptionWorker.EXTRA_CHUNK_ID, -1L)
            val transcript = intent.getStringExtra(WhisperTranscriptionWorker.EXTRA_TRANSCRIPT) ?: ""
            val isComplete = intent.getBooleanExtra(WhisperTranscriptionWorker.EXTRA_IS_COMPLETE, false)
            val isError = intent.getBooleanExtra(WhisperTranscriptionWorker.EXTRA_IS_ERROR, false)
            
            Log.i(TAG, "📋 Transcription update: chunkId=$chunkId, isComplete=$isComplete, isError=$isError")
            Log.d(TAG, "📝 Transcript: ${if (transcript.length > 50) transcript.substring(0, 50) + "..." else transcript}")
            
            if (isError) {
                Log.w(TAG, "⚠️ Transcription error: $transcript")
                _uiState.value = _uiState.value.copy(
                    isTranscribing = false,
                    hasError = true,
                    errorMessage = transcript
                )
                Log.d(TAG, "✅ Updated UI state with error")
            } else if (isComplete) {
                Log.i(TAG, "✅ Transcription complete, loading chunks from database")
                // If we have a valid session ID, refresh chunks from database
                if (currentSessionId > 0) {
                    loadSessionChunks(currentSessionId)
                } else {
                    // If no session ID, just update the transcript directly
                    Log.i(TAG, "📝 No valid session ID, updating transcript directly")
                    _uiState.value = _uiState.value.copy(
                        isTranscribing = false,
                        isComplete = true,
                        transcript = transcript
                    )
                }
                
                // Try to find the session ID for this chunk if we don't have one
                if (currentSessionId <= 0 && chunkId > 0) {
                    viewModelScope.launch {
                        try {
                            val chunk = db.audioChunkDao().getChunkById(chunkId)
                            if (chunk != null && chunk.sessionId > 0) {
                                Log.i(TAG, "🔍 Found session ID ${chunk.sessionId} for chunk $chunkId")
                                currentSessionId = chunk.sessionId
                                loadSessionChunks(currentSessionId)
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "❌ Error finding session for chunk", e)
                        }
                    }
                }
            } else {
                Log.i(TAG, "🔄 Transcription in progress")
                // Update in-progress transcription
                _uiState.value = _uiState.value.copy(
                    isTranscribing = true,
                    transcript = transcript
                )
                Log.d(TAG, "✅ Updated UI state with in-progress transcript")
            }
        }
    }
    
    init {
        Log.i(TAG, "🚀 TranscriptionViewModel initialized")
        
        // Register for transcription updates
        try {
            val filter = IntentFilter(WhisperTranscriptionWorker.ACTION_TRANSCRIPTION_UPDATE)
            LocalBroadcastManager.getInstance(getApplication()).registerReceiver(
                transcriptionReceiver,
                filter
            )
            Log.i(TAG, "✅ Registered broadcast receiver for ${WhisperTranscriptionWorker.ACTION_TRANSCRIPTION_UPDATE}")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Failed to register broadcast receiver", e)
        }
    }
    
    fun loadSession(sessionId: Long) {
        Log.i(TAG, "🔄 Loading session: $sessionId")
        
        if (sessionId <= 0) {
            Log.w(TAG, "⚠️ Invalid session ID: $sessionId")
            return
        }
        
        currentSessionId = sessionId
        loadSessionChunks(sessionId)
    }
    
    private fun loadSessionChunks(sessionId: Long) {
        Log.i(TAG, "🔄 Loading chunks for session: $sessionId")
        
        viewModelScope.launch {
            try {
                // Get all chunks for this session
                val chunks = db.audioChunkDao().getChunksBySession(sessionId)
                Log.d(TAG, "📋 Found ${chunks.size} chunks for session $sessionId")
                
                // Debug: Log each chunk's details
                chunks.forEach { chunk ->
                    Log.d(TAG, "🔹 Chunk ${chunk.id}: index=${chunk.indexInSession}, " +
                          "status=${chunk.status}, transcript=${chunk.transcript?.take(30) ?: "null"}")
                }
                
                // Build combined transcript in correct order
                val transcripts = chunks
                    .sortedBy { it.indexInSession }
                    .mapNotNull { it.transcript }
                
                // Join transcripts with a space between chunks
                val combinedTranscript = transcripts.joinToString(" ")
                
                // Determine transcription status
                val hasError = chunks.any { it.status == ChunkStatus.ERROR }
                val isComplete = chunks.isNotEmpty() && chunks.all { it.status == ChunkStatus.DONE }
                val isTranscribing = chunks.any { it.status == ChunkStatus.TRANSCRIBING || it.status == ChunkStatus.PENDING }
                
                // Create a meaningful display transcript
                val displayTranscript = when {
                    // If we have actual transcript content, use it
                    combinedTranscript.isNotBlank() -> combinedTranscript
                    
                    // If we have chunks but no transcript yet
                    chunks.isNotEmpty() -> {
                        if (isTranscribing) "Transcribing audio... Please wait."
                        else if (hasError) "Transcription failed. Please try again."
                        else "No transcript available yet."
                    }
                    
                    // No chunks at all
                    else -> "No recording available for transcription."
                }
                
                // Debug log the transcript status
                Log.i(TAG, "Transcript status: hasContent=${combinedTranscript.isNotBlank()}, " +
                      "isComplete=$isComplete, isTranscribing=$isTranscribing, hasError=$hasError")
                
                Log.i(TAG, "📊 Status: isComplete=$isComplete, isTranscribing=$isTranscribing, hasError=$hasError")
                Log.d(TAG, "📝 Combined transcript: ${displayTranscript.take(50)}${if (displayTranscript.length > 50) "..." else ""}")
                
                _uiState.value = _uiState.value.copy(
                    transcript = displayTranscript,
                    chunks = chunks,
                    isTranscribing = isTranscribing,
                    isComplete = isComplete,
                    hasError = hasError,
                    errorMessage = if (hasError) {
                        chunks.firstOrNull { it.status == ChunkStatus.ERROR }?.error ?: "Unknown error"
                    } else ""
                )
                
                Log.d(TAG, "✅ Updated UI state with ${chunks.size} chunks")
            } catch (e: Exception) {
                Log.e(TAG, "❌ Error loading chunks", e)
                _uiState.value = _uiState.value.copy(
                    hasError = true,
                    errorMessage = "Failed to load transcripts: ${e.message}"
                )
            }
        }
    }
    
    fun retryTranscription() {
        viewModelScope.launch {
            try {
                // Get all error chunks for this session
                val errorChunks = _uiState.value.chunks.filter { it.status == ChunkStatus.ERROR }
                
                if (errorChunks.isEmpty()) {
                    Log.d(TAG, "No error chunks to retry")
                    return@launch
                }
                
                Log.d(TAG, "Retrying transcription for ${errorChunks.size} chunks")
                
                // Reset error state
                _uiState.value = _uiState.value.copy(
                    hasError = false,
                    errorMessage = "",
                    isTranscribing = true
                )
                
                // Retry each error chunk
                for (chunk in errorChunks) {
                    // Update chunk status to PENDING
                    db.audioChunkDao().updateStatus(chunk.id, ChunkStatus.PENDING)
                    
                    // Enqueue transcription worker
                    val constraints = androidx.work.Constraints.Builder()
                        .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                        .build()

                      val transcriptionWorkRequest = OneTimeWorkRequestBuilder<WhisperTranscriptionWorker>()
                          .setInputData(
                              workDataOf(
                                  WhisperTranscriptionWorker.KEY_FILE_PATH to chunk.filePath,
                                  WhisperTranscriptionWorker.KEY_CHUNK_ID to chunk.id,
                                  WhisperTranscriptionWorker.KEY_USE_MOCK to true
                              )
                          )
                          .setConstraints(constraints)
                          .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
                          .build()
                    
                    WorkManager.getInstance(getApplication()).enqueue(transcriptionWorkRequest)
                    Log.d(TAG, "Re-enqueued transcription worker for chunk ${chunk.id}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error retrying transcription", e)
                _uiState.value = _uiState.value.copy(
                    hasError = true,
                    errorMessage = "Failed to retry transcription: ${e.message}"
                )
            }
        }
    }
    
    override fun onCleared() {
        super.onCleared()
        // Unregister broadcast receiver
        LocalBroadcastManager.getInstance(getApplication()).unregisterReceiver(transcriptionReceiver)
    }
    
    companion object {
        private const val TAG = "TranscriptionViewModel"
    }
}

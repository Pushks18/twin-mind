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
import com.example.twinmind.SimpleRecordingService
import com.example.twinmind.data.db.AppDatabase
import com.example.twinmind.data.entity.RecordingStatus
import com.example.twinmind.data.entity.SessionEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val TAG = "SimpleRecordingViewModel"

data class SimpleRecordingUiState(
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val formattedTime: String = "00:00.00",
    val statusMessage: String = "Ready to record",
    val currentSession: SessionEntity? = null,
    val maxAmplitude: Int = 0,
    val filePath: String = ""
)

@HiltViewModel
class SimpleRecordingViewModel @Inject constructor(
    application: Application,
    private val db: AppDatabase
) : AndroidViewModel(application) {
    
    private val _uiState = MutableStateFlow(SimpleRecordingUiState())
    val uiState: StateFlow<SimpleRecordingUiState> = _uiState.asStateFlow()
    
    private var isRecording = false
    private var isPaused = false
    private var currentSessionId: Long = -1L
    
    private val timerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val duration = intent.getStringExtra(SimpleRecordingService.EXTRA_TIMER) ?: "00:00.00"
            Log.d(TAG, "Received timer update: $duration")
            _uiState.value = _uiState.value.copy(formattedTime = duration)
        }
    }

    private val amplitudeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val amplitude = intent.getIntExtra(SimpleRecordingService.EXTRA_AMPLITUDE, 0)
            _uiState.value = _uiState.value.copy(maxAmplitude = amplitude)
        }
    }
    
    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val isRec = intent.getBooleanExtra(SimpleRecordingService.EXTRA_IS_RECORDING, false)
            val isPaused = intent.getBooleanExtra(SimpleRecordingService.EXTRA_IS_PAUSED, false)
            Log.d(TAG, "Received status update: isRecording=$isRec, isPaused=$isPaused")
            
            isRecording = isRec
            this@SimpleRecordingViewModel.isPaused = isPaused
            
            _uiState.value = _uiState.value.copy(
                isRecording = isRec,
                isPaused = isPaused,
                statusMessage = when {
                    isRec && isPaused -> "Paused"
                    isRec -> "Recording..."
                    else -> "Stopped"
                }
            )
        }
    }
    
    init {
        // Register broadcast receivers
        val context = getApplication<Application>()
        LocalBroadcastManager.getInstance(context).apply {
            registerReceiver(
                timerReceiver,
                IntentFilter(SimpleRecordingService.ACTION_TIMER_UPDATE)
            )
            registerReceiver(
                amplitudeReceiver,
                IntentFilter(SimpleRecordingService.ACTION_AMPLITUDE_UPDATE)
            )
            registerReceiver(
                statusReceiver,
                IntentFilter(SimpleRecordingService.ACTION_RECORDING_STATUS_CHANGED)
            )
        }
        
        // Load current session if any
        viewModelScope.launch {
            val latestSession = db.sessionDao().observeLatestSession().stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = null
            )
            
            latestSession.collect { session ->
                session?.let {
                    currentSessionId = it.id
                    isRecording = it.status == RecordingStatus.RECORDING
                    isPaused = it.status == RecordingStatus.PAUSED

                    _uiState.value = _uiState.value.copy(
                        isRecording = isRecording,
                        isPaused = isPaused,
                        currentSession = it,
                        statusMessage = when (it.status) {
                            RecordingStatus.RECORDING -> "Recording..."
                            RecordingStatus.PAUSED -> "Paused"
                            RecordingStatus.STOPPED -> "Stopped"
                            RecordingStatus.ERROR -> "Error"
                        }
                    )
                }
            }
        }
        
        Log.d(TAG, "SimpleRecordingViewModel initialized")
    }
    
    fun startRecording() {
        // If already recording, just return
        if (isRecording) return
        
        // Update local state
        isRecording = true
        isPaused = false
        
        // Update UI state immediately for responsiveness
        _uiState.value = _uiState.value.copy(
            isRecording = true,
            isPaused = false,
            statusMessage = "Recording...",
            formattedTime = "00:00.00", // Reset timer display
            maxAmplitude = 0
        )
        
        // Start the service
        val intent = Intent(getApplication(), SimpleRecordingService::class.java).apply {
            action = SimpleRecordingService.ACTION_START
        }
        
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            getApplication<Application>().startForegroundService(intent)
        } else {
            getApplication<Application>().startService(intent)
        }
        
        Log.d(TAG, "Started recording service")
    }
    
    fun stopRecording() {
        // If not recording, just return
        if (!isRecording) return
        
        // Update local state
        isRecording = false
        isPaused = false
        
        // Update UI state immediately for responsiveness
        _uiState.value = _uiState.value.copy(
            isRecording = false,
            isPaused = false,
            statusMessage = "Stopping recording...",
            maxAmplitude = 0
        )
        
        // Stop the service
        val intent = Intent(getApplication(), SimpleRecordingService::class.java).apply {
            action = SimpleRecordingService.ACTION_STOP
        }
        getApplication<Application>().startService(intent)
        
        Log.d(TAG, "Stopped recording service")
    }
    
    fun pauseRecording() {
        if (!isRecording || isPaused) return
        
        isPaused = true
        
        _uiState.value = _uiState.value.copy(
            isPaused = true,
            statusMessage = "Paused"
        )
        
        // Pause the service
        val intent = Intent(getApplication(), SimpleRecordingService::class.java).apply {
            action = SimpleRecordingService.ACTION_PAUSE
        }
        getApplication<Application>().startService(intent)
        
        Log.d(TAG, "Paused recording service")
    }
    
    fun resumeRecording() {
        if (!isRecording || !isPaused) return
        
        isPaused = false
        
        _uiState.value = _uiState.value.copy(
            isPaused = false,
            statusMessage = "Recording..."
        )
        
        // Resume the service
        val intent = Intent(getApplication(), SimpleRecordingService::class.java).apply {
            action = SimpleRecordingService.ACTION_RESUME
        }
        getApplication<Application>().startService(intent)
        
        Log.d(TAG, "Resumed recording service")
    }
    
    fun loadSession(sessionId: Long) {
        viewModelScope.launch {
            val session = db.sessionDao().getSessionById(sessionId)
            if (session != null) {
                currentSessionId = sessionId
                
                // Get the audio file path for this session
                val chunks = db.audioChunkDao().getChunksBySession(sessionId)
                val filePath = if (chunks.isNotEmpty()) {
                    chunks.firstOrNull()?.filePath ?: ""
                } else {
                    ""
                }
                
                _uiState.value = _uiState.value.copy(
                    currentSession = session,
                    filePath = filePath
                )
                
                Log.d(TAG, "Loaded session $sessionId with file path: $filePath")
            }
        }
    }
    
    override fun onCleared() {
        super.onCleared()
        // Unregister broadcast receivers
        val context = getApplication<Application>()
       LocalBroadcastManager.getInstance(context).apply {
           unregisterReceiver(timerReceiver)
            unregisterReceiver(amplitudeReceiver)
           unregisterReceiver(statusReceiver)
       }
   }
}

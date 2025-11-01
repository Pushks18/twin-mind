package com.example.twinmind.repository

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.twinmind.RecordingService
import com.example.twinmind.data.dao.AudioChunkDao
import com.example.twinmind.data.dao.SessionDao
import com.example.twinmind.data.entity.AudioChunkEntity
import com.example.twinmind.data.entity.ChunkStatus
import com.example.twinmind.data.entity.RecordingStatus
import com.example.twinmind.data.entity.SessionEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RecordingRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionDao: SessionDao,
    private val audioChunkDao: AudioChunkDao
) {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val _currentSessionId = MutableStateFlow<Long>(-1)
    val currentSessionId: StateFlow<Long> = _currentSessionId.asStateFlow()
    
    private val _recordingStatus = MutableStateFlow(RecordingStatus.STOPPED)
    val recordingStatus: StateFlow<RecordingStatus> = _recordingStatus.asStateFlow()
    
    init {
        scope.launch {
            val latestSession = sessionDao.observeLatestSession().first()
            latestSession?.let {
                if (it.status == RecordingStatus.RECORDING || it.status == RecordingStatus.PAUSED) {
                    _currentSessionId.value = it.id
                    _recordingStatus.value = it.status
                }
            }
        }
    }
    
    fun observeSessions(): Flow<List<SessionEntity>> = sessionDao.observeSessions()
    
    fun observeCurrentSession() = sessionDao.observeLatestSession()
    
    fun observeSessionChunks(sessionId: Long): Flow<List<AudioChunkEntity>> = 
        audioChunkDao.observeChunks(sessionId)
    
    suspend fun startRecording() {
        val sessionId = withContext(Dispatchers.IO) {
            sessionDao.insert(
                SessionEntity(
                    startedAt = System.currentTimeMillis(),
                    status = RecordingStatus.RECORDING
                )
            )
        }
        _currentSessionId.value = sessionId
        _recordingStatus.value = RecordingStatus.RECORDING
        
        val intent = Intent(context, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START
            putExtra(RecordingService.EXTRA_SESSION_ID, sessionId)
        }
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(context, intent)
        } else {
            context.startService(intent)
        }
    }
    
    suspend fun stopRecording() {
        val sessionId = _currentSessionId.value
        if (sessionId <= 0) return
        
        val intent = Intent(context, RecordingService::class.java).apply {
            action = RecordingService.ACTION_STOP
        }
        context.startService(intent)
        
        withContext(Dispatchers.IO) {
            sessionDao.closeSession(sessionId, System.currentTimeMillis(), RecordingStatus.STOPPED)
        }
        
        _recordingStatus.value = RecordingStatus.STOPPED
    }
    
    suspend fun pauseRecording(reason: String = "") {
        val sessionId = _currentSessionId.value
        if (sessionId <= 0) return
        
        val intent = Intent(context, RecordingService::class.java).apply {
            action = RecordingService.ACTION_PAUSE
            putExtra(RecordingService.EXTRA_PAUSE_REASON, reason)
        }
        context.startService(intent)
        
        withContext(Dispatchers.IO) {
            sessionDao.updateStatus(sessionId, RecordingStatus.PAUSED)
        }
        
        _recordingStatus.value = RecordingStatus.PAUSED
    }
    
    suspend fun resumeRecording() {
        val sessionId = _currentSessionId.value
        if (sessionId <= 0) return
        
        val intent = Intent(context, RecordingService::class.java).apply {
            action = RecordingService.ACTION_RESUME
        }
        context.startService(intent)
        
        withContext(Dispatchers.IO) {
            sessionDao.updateStatus(sessionId, RecordingStatus.RECORDING)
        }
        
        _recordingStatus.value = RecordingStatus.RECORDING
    }
    
    suspend fun saveChunk(sessionId: Long, index: Int, filePath: String, durationMs: Long): Long {
        return withContext(Dispatchers.IO) {
            val chunk = AudioChunkEntity(
                sessionId = sessionId,
                indexInSession = index,
                filePath = filePath,
                durationMs = durationMs,
                status = ChunkStatus.PENDING
            )
            audioChunkDao.insert(chunk)
        }
    }
    
    suspend fun getRecordingDirectory(sessionId: Long): File {
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        val sessionDir = File(baseDir, "recordings/$sessionId")
        if (!sessionDir.exists()) {
            sessionDir.mkdirs()
        }
        return sessionDir
    }
    
    fun checkStorageSpace(): Long {
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        return baseDir.freeSpace
    }
    
    companion object {
        private const val TAG = "RecordingRepository"
        const val MIN_STORAGE_BYTES = 5 * 1024 * 1024 // 5MB
    }
}

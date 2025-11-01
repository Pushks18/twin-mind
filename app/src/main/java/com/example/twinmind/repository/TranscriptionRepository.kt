package com.example.twinmind.repository

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.twinmind.data.dao.AudioChunkDao
import com.example.twinmind.data.dao.SessionDao
import com.example.twinmind.data.entity.AudioChunkEntity
import com.example.twinmind.data.entity.ChunkStatus
import com.example.twinmind.work.TranscribeChunkWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TranscriptionRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionDao: SessionDao,
    private val audioChunkDao: AudioChunkDao
) {
    private val scope = CoroutineScope(Dispatchers.IO)
    
    fun observeTranscript(sessionId: Long): Flow<String> {
        return audioChunkDao.observeChunks(sessionId)
            .map { chunks ->
                chunks.sortedBy { it.indexInSession }
                    .mapNotNull { it.transcript }
                    .joinToString("\n\n")
            }
    }
    
    fun observeChunksForSession(sessionId: Long): Flow<List<AudioChunkEntity>> {
        return audioChunkDao.observeChunks(sessionId)
    }
    
    fun observeTranscriptionStatus(sessionId: Long): Flow<Boolean> {
        return audioChunkDao.countPendingChunks(sessionId)
            .map { pendingCount -> pendingCount == 0 }
    }
    
    fun observeErrorChunks(sessionId: Long): Flow<List<AudioChunkEntity>> {
        return audioChunkDao.observeErrorChunks(sessionId)
    }
    
    suspend fun processNewChunk(sessionId: Long, chunkId: Long, filePath: String) {
        withContext(Dispatchers.IO) {
            val file = File(filePath)
            if (!file.exists()) {
                Log.e(TAG, "Chunk file does not exist: $filePath")
                audioChunkDao.updateError(chunkId, "File not found", ChunkStatus.ERROR)
                return@withContext
            }
            
            // Update status to UPLOADING
            audioChunkDao.updateStatus(chunkId, ChunkStatus.UPLOADING)
            
            // Create work request
            val workData = workDataOf(
                TranscribeChunkWorker.KEY_CHUNK_ID to chunkId,
                TranscribeChunkWorker.KEY_FILE_PATH to filePath
            )
            
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            
            val workRequest = OneTimeWorkRequestBuilder<TranscribeChunkWorker>()
                .setConstraints(constraints)
                .setInputData(workData)
                .build()
            
            // Enqueue work
            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    "transcribe_${sessionId}_${chunkId}",
                    ExistingWorkPolicy.REPLACE,
                    workRequest
                )
        }
    }
    
    suspend fun retryTranscription(chunkId: Long) {
        val chunk = withContext(Dispatchers.IO) {
            audioChunkDao.update(
                AudioChunkEntity(
                    id = chunkId,
                    sessionId = 0, // Will be updated from DB
                    indexInSession = 0, // Will be updated from DB
                    filePath = "", // Will be updated from DB
                    durationMs = 0, // Will be updated from DB
                    status = ChunkStatus.PENDING
                )
            )
        }
    }
    
    companion object {
        private const val TAG = "TranscriptionRepository"
    }
}

package com.example.twinmind.work

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.twinmind.data.dao.AudioChunkDao
import com.example.twinmind.data.dao.SessionDao
import com.example.twinmind.data.entity.AudioChunkEntity
import com.example.twinmind.data.entity.ChunkStatus
import com.example.twinmind.data.entity.RecordingStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Worker to handle process death recovery during recording.
 * It finalizes the last recording chunk and ensures transcription continues.
 */
@HiltWorker
class TerminationWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sessionDao: SessionDao,
    private val audioChunkDao: AudioChunkDao
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val sessionId = inputData.getLong(KEY_SESSION_ID, -1L)
        val filePath = inputData.getString(KEY_FILE_PATH)
        
        if (sessionId <= 0) {
            Log.e(TAG, "Invalid session ID")
            return Result.failure()
        }
        
        Log.d(TAG, "Processing termination for session $sessionId")
        
        return try {
            // Update session status to ERROR or STOPPED
            sessionDao.updateStatus(sessionId, RecordingStatus.STOPPED)
            
            // If we have a valid file path, save it as the final chunk
            if (!filePath.isNullOrEmpty()) {
                val file = File(filePath)
                if (file.exists()) {
                    Log.d(TAG, "Found final chunk file: $filePath")
                    
                    // Get the last chunk index
                    val lastChunkIndex = withContext(Dispatchers.IO) {
                        audioChunkDao.getMaxChunkIndex(sessionId) ?: 0
                    }
                    
                    // Save the final chunk
                    val chunkId = audioChunkDao.insert(
                        AudioChunkEntity(
                            sessionId = sessionId,
                            indexInSession = lastChunkIndex + 1,
                            filePath = filePath,
                            durationMs = 0,
                            status = ChunkStatus.PENDING
                        )
                    )
                    
                    // Enqueue transcription for this chunk
                    enqueueTranscription(filePath, chunkId)
                    
                    Log.d(TAG, "Saved final chunk with ID: $chunkId")
                } else {
                    Log.w(TAG, "Final chunk file not found: $filePath")
                }
            }
            
            // Close the session
            sessionDao.closeSession(sessionId, System.currentTimeMillis(), RecordingStatus.STOPPED)
            
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Error in termination worker", e)
            Result.failure(workDataOf("error" to e.message))
        }
    }
    
    private fun enqueueTranscription(path: String, chunkId: Long) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val req = OneTimeWorkRequestBuilder<WhisperTranscriptionWorker>()
            .setInputData(
                workDataOf(
                    WhisperTranscriptionWorker.KEY_FILE_PATH to path,
                    WhisperTranscriptionWorker.KEY_CHUNK_ID to chunkId
                )
            )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(applicationContext).enqueue(req)
    }

    companion object {
        private const val TAG = "TerminationWorker"
        const val KEY_SESSION_ID = "session_id"
        const val KEY_FILE_PATH = "file_path"
    }
}

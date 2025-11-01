package com.example.twinmind.work

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.twinmind.api.OpenAIClient
import com.example.twinmind.data.dao.AudioChunkDao
import com.example.twinmind.data.entity.ChunkStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Worker that handles transcription of audio chunks using OpenAI's Whisper API.
 */
@HiltWorker
class WhisperTranscriptionWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val openAIClient: OpenAIClient,
    private val audioChunkDao: AudioChunkDao
) : CoroutineWorker(context, params) {
    
    override suspend fun doWork(): Result {
        Log.i(TAG, "🔄 WhisperTranscriptionWorker started")
        
        val filePath = inputData.getString(KEY_FILE_PATH)
        val chunkId = inputData.getLong(KEY_CHUNK_ID, -1L)
        val requestedMock = inputData.getBoolean(KEY_USE_MOCK, false)
        val shouldUseMock = requestedMock || !openAIClient.hasValidApiKey()
        
        Log.d(TAG, "📋 Input data: filePath=$filePath, chunkId=$chunkId, requestedMock=$requestedMock, effectiveUseMock=$shouldUseMock")
        
        if (filePath.isNullOrEmpty() || chunkId <= 0) {
            Log.e(TAG, "❌ Invalid input data: filePath=$filePath, chunkId=$chunkId")
            return Result.failure(
                workDataOf("error" to "Invalid input data")
            )
        }
        
        Log.i(TAG, "🎤 Starting transcription for chunk $chunkId, file: $filePath")
        
        // Update chunk status to TRANSCRIBING
        try {
            audioChunkDao.updateStatus(chunkId, ChunkStatus.TRANSCRIBING)
            Log.d(TAG, "✅ Updated chunk status to TRANSCRIBING for chunk $chunkId")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Failed to update chunk status", e)
        }
        
        // Broadcast transcription started
        sendTranscriptionStatusUpdate(chunkId, "Transcribing audio...", false)
        Log.d(TAG, "📣 Sent 'transcription started' broadcast for chunk $chunkId")
        
        // Check if file exists
        val audioFile = File(filePath)
        if (!audioFile.exists()) {
            Log.e(TAG, "❌ Audio file does not exist: $filePath")
            try {
                audioChunkDao.updateError(chunkId, "Audio file not found", ChunkStatus.ERROR)
                Log.d(TAG, "✅ Updated chunk status to ERROR for chunk $chunkId")
            } catch (e: Exception) {
                Log.e(TAG, "❌ Failed to update chunk error status", e)
            }
            
            sendTranscriptionStatusUpdate(chunkId, "Error: Audio file not found", true, true)
            Log.d(TAG, "📣 Sent 'file not found error' broadcast for chunk $chunkId")
            
            // List parent directory contents for debugging
            try {
                val parentDir = File(filePath).parentFile
                if (parentDir != null && parentDir.exists()) {
                    Log.d(TAG, "📂 Parent directory contents for $filePath:")
                    parentDir.listFiles()?.forEach { file ->
                        Log.d(TAG, "📄 ${file.name} - ${file.length()} bytes")
                    }
                } else {
                    Log.e(TAG, "❌ Parent directory does not exist for $filePath")
                }
            } catch (e: Exception) {
                Log.e(TAG, "❌ Failed to list parent directory", e)
            }
            
            return Result.failure(
                workDataOf("error" to "Audio file not found")
            )
        } else {
            Log.d(TAG, "✅ Audio file exists: $filePath, size: ${audioFile.length()} bytes")
        }
        
        return try {
            // Transcribe audio
            Log.i(TAG, "🔊 Starting transcription process for file: ${audioFile.absolutePath}")
            val rawTranscript = if (shouldUseMock) {
                Log.d(TAG, "🔄 Using mock transcription (API key ${if (openAIClient.hasValidApiKey()) "present" else "missing"})")
                openAIClient.mockTranscribeAudio(audioFile)
            } else {
                Log.d(TAG, "🔄 Using OpenAI transcription")
                openAIClient.transcribeAudio(audioFile) ?: throw IllegalStateException("Transcription returned null")
            }

            val transcript = rawTranscript.trim()
            if (transcript.isBlank()) {
                throw IllegalStateException("Received empty transcript")
            }
            
            // Update database with transcript
            Log.d(TAG, "💾 Saving transcript to database for chunk $chunkId")
            try {
                withContext(Dispatchers.IO) {
                    audioChunkDao.updateTranscript(chunkId, transcript, ChunkStatus.DONE)
                }
                Log.d(TAG, "✅ Transcript saved to database")
            } catch (e: Exception) {
                Log.e(TAG, "❌ Failed to save transcript to database", e)
                throw e
            }
            
            // Broadcast transcription completed
            Log.d(TAG, "📣 Broadcasting transcription completed")
            sendTranscriptionStatusUpdate(chunkId, transcript, true, false)
            Log.d(TAG, "✅ Broadcast sent")

            // Optionally remove the audio file now that transcription is complete
            safelyDelete(audioFile)
            
            Log.i(TAG, "🎉 Transcription completed for chunk $chunkId: $transcript")
            Result.success(
                workDataOf(
                    KEY_TRANSCRIPT to transcript,
                    KEY_CHUNK_ID to chunkId
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "❌ Transcription failed", e)
            
            // Update database with error
            try {
                audioChunkDao.updateError(chunkId, e.message ?: "Unknown error", ChunkStatus.ERROR)
                Log.d(TAG, "✅ Error status saved to database")
            } catch (dbError: Exception) {
                Log.e(TAG, "❌ Failed to update error status in database", dbError)
            }
            
            // Broadcast transcription error
            Log.d(TAG, "📣 Broadcasting transcription error")
            sendTranscriptionStatusUpdate(chunkId, "Error: ${e.message}", true, true)
            Log.d(TAG, "✅ Error broadcast sent")
            
            // Return retry to allow for retrying later
            Log.d(TAG, "🔄 Returning Result.retry()")
            Result.retry()
        }
    }

    private fun safelyDelete(file: File) {
        try {
            if (file.exists()) {
                val deleted = file.delete()
                Log.d(TAG, "🗑️ Deleted audio file ${file.name}: $deleted")
            }
        } catch (e: Exception) {
            Log.w(TAG, "⚠️ Failed to delete audio file ${file.absolutePath}", e)
        }
    }
    
    private fun sendTranscriptionStatusUpdate(
        chunkId: Long,
        text: String,
        isComplete: Boolean,
        isError: Boolean = false
    ) {
        try {
            val intent = Intent(ACTION_TRANSCRIPTION_UPDATE)
            intent.putExtra(EXTRA_CHUNK_ID, chunkId)
            intent.putExtra(EXTRA_TRANSCRIPT, text)
            intent.putExtra(EXTRA_IS_COMPLETE, isComplete)
            intent.putExtra(EXTRA_IS_ERROR, isError)
            
            Log.d(TAG, "📣 Preparing broadcast: action=${ACTION_TRANSCRIPTION_UPDATE}, " +
                "chunkId=$chunkId, isComplete=$isComplete, isError=$isError, " +
                "text=${if (text.length > 50) text.substring(0, 50) + "..." else text}")
            
            LocalBroadcastManager.getInstance(applicationContext).sendBroadcast(intent)
            Log.d(TAG, "✅ Broadcast sent successfully")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Failed to send broadcast", e)
        }
    }
    
    companion object {
        private const val TAG = "WhisperTranscriptionWorker"
        
        const val KEY_FILE_PATH = "file_path"
        const val KEY_CHUNK_ID = "chunk_id"
        const val KEY_TRANSCRIPT = "transcript"
        const val KEY_USE_MOCK = "use_mock"
        
        // Broadcast actions and extras
        const val ACTION_TRANSCRIPTION_UPDATE = "com.example.twinmind.action.TRANSCRIPTION_UPDATE"
        const val EXTRA_CHUNK_ID = "chunk_id"
        const val EXTRA_TRANSCRIPT = "transcript"
        const val EXTRA_IS_COMPLETE = "is_complete"
        const val EXTRA_IS_ERROR = "is_error"
    }
}

package com.example.twinmind.work

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.twinmind.data.dao.AudioChunkDao
import com.example.twinmind.data.entity.ChunkStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

@HiltWorker
class TranscribeChunkWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val audioChunkDao: AudioChunkDao
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val chunkId = inputData.getLong(KEY_CHUNK_ID, -1L)
        val filePath = inputData.getString(KEY_FILE_PATH)
        
        if (chunkId <= 0 || filePath.isNullOrEmpty()) {
            Log.e(TAG, "Invalid chunk ID or file path")
            return Result.failure()
        }
        
        val file = File(filePath)
        if (!file.exists()) {
            Log.e(TAG, "File does not exist: $filePath")
            audioChunkDao.updateError(chunkId, "File not found", ChunkStatus.ERROR)
            return Result.failure()
        }
        
        return try {
            // Update status to TRANSCRIBING
            audioChunkDao.updateStatus(chunkId, ChunkStatus.TRANSCRIBING)
            
            // In a real app, this would upload to Whisper API
            // For this demo, we'll simulate a delay and generate mock text
            delay(2000) // Simulate network delay
            
            val transcript = generateMockTranscript(file)
            
            withContext(Dispatchers.IO) {
                audioChunkDao.updateTranscript(chunkId, transcript, ChunkStatus.DONE)
            }
            
            Result.success(workDataOf(KEY_TRANSCRIPT to transcript))
        } catch (e: Exception) {
            Log.e(TAG, "Error transcribing chunk", e)
            audioChunkDao.updateError(chunkId, e.message ?: "Unknown error", ChunkStatus.ERROR)
            Result.retry()
        }
    }
    
    private fun generateMockTranscript(file: File): String {
        // In a real app, this would call Whisper API
        val mockTexts = listOf(
            "Today we're discussing the quarterly results for Q3.",
            "The team has made significant progress on the new feature.",
            "I think we should focus on improving user engagement.",
            "Let's schedule a follow-up meeting next week.",
            "The data shows a 15% increase in user retention.",
            "We need to address the performance issues before launch.",
            "Customer feedback has been mostly positive.",
            "The new marketing campaign will start next month."
        )
        
        return mockTexts.shuffled().take(2).joinToString(" ")
    }
    
    companion object {
        private const val TAG = "TranscribeChunkWorker"
        const val KEY_CHUNK_ID = "chunk_id"
        const val KEY_FILE_PATH = "file_path"
        const val KEY_TRANSCRIPT = "transcript"
    }
}

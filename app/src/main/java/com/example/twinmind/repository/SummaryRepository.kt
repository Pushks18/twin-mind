package com.example.twinmind.repository

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.twinmind.data.dao.AudioChunkDao
import com.example.twinmind.data.dao.SessionDao
import com.example.twinmind.data.dao.SummaryDao
import com.example.twinmind.data.entity.SummaryEntity
import com.example.twinmind.data.entity.SummaryStatus
import com.example.twinmind.work.SummaryWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SummaryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionDao: SessionDao,
    private val audioChunkDao: AudioChunkDao,
    private val summaryDao: SummaryDao,
    private val transcriptionRepository: TranscriptionRepository
) {
    private val scope = CoroutineScope(Dispatchers.IO)
    
    init {
        // Monitor for completed transcriptions and auto-generate summaries
        scope.launch {
            // Implementation would monitor for completed transcriptions
            // and trigger summary generation
        }
    }
    
    fun observeSummary(sessionId: Long): Flow<SummaryEntity?> {
        return summaryDao.observeSummary(sessionId)
    }
    
    suspend fun generateSummary(sessionId: Long) {
        // Check if all chunks are transcribed
        val isComplete = transcriptionRepository.observeTranscriptionStatus(sessionId).first()
        if (!isComplete) {
            Log.d(TAG, "Cannot generate summary - transcription incomplete for session $sessionId")
            return
        }
        
        // Create or update summary entity
        withContext(Dispatchers.IO) {
            val existingSummary = summaryDao.observeSummary(sessionId).first()
            if (existingSummary == null) {
                summaryDao.insert(
                    SummaryEntity(
                        sessionId = sessionId,
                        status = SummaryStatus.PENDING
                    )
                )
            } else {
                summaryDao.updateDraft(
                    sessionId = sessionId,
                    draft = "",
                    status = SummaryStatus.PENDING
                )
            }
            
            // Schedule summary worker
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            
            val workData = workDataOf(
                SummaryWorker.KEY_SESSION_ID to sessionId
            )
            
            val workRequest = OneTimeWorkRequestBuilder<SummaryWorker>()
                .setConstraints(constraints)
                .setInputData(workData)
                .build()
            
            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    "summary_$sessionId",
                    ExistingWorkPolicy.REPLACE,
                    workRequest
                )
        }
    }
    
    suspend fun updateDraft(sessionId: Long, draftText: String) {
        withContext(Dispatchers.IO) {
            summaryDao.updateDraft(
                sessionId = sessionId,
                draft = draftText,
                status = SummaryStatus.GENERATING
            )
        }
    }
    
    suspend fun finalizeSummary(
        sessionId: Long,
        title: String,
        summary: String,
        actionItems: List<String>,
        keyPoints: List<String>
    ) {
        withContext(Dispatchers.IO) {
            summaryDao.updateFull(
                sessionId = sessionId,
                title = title,
                summary = summary,
                actionItems = actionItems,
                keyPoints = keyPoints,
                status = SummaryStatus.DONE
            )
            
            // Also update the session title
            sessionDao.updateTitle(sessionId, title)
        }
    }
    
    suspend fun markError(sessionId: Long, error: String) {
        withContext(Dispatchers.IO) {
            summaryDao.updateError(
                sessionId = sessionId,
                error = error,
                status = SummaryStatus.ERROR
            )
        }
    }
    
    companion object {
        private const val TAG = "SummaryRepository"
    }
}

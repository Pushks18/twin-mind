package com.example.twinmind.work

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.twinmind.api.OpenAIClient
import com.example.twinmind.repository.SummaryRepository
import com.example.twinmind.repository.TranscriptionRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.io.IOException
import com.example.twinmind.tools.parseStructuredSummary

@HiltWorker
class SummaryWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val summaryRepository: SummaryRepository,
    private val transcriptionRepository: TranscriptionRepository,
    private val openAIClient: OpenAIClient
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val sessionId = inputData.getLong(KEY_SESSION_ID, -1L)
        if (sessionId <= 0) {
            Log.e(TAG, "Invalid session ID")
            return Result.failure()
        }

        if (!openAIClient.hasValidApiKey()) {
            val message = "Missing OPENAI_API_KEY. Add it to local.properties and rebuild."
            Log.e(TAG, message)
            summaryRepository.markError(sessionId, message)
            return Result.failure()
        }

        val isComplete = transcriptionRepository.observeTranscriptionStatus(sessionId).first()
        if (!isComplete) {
            Log.d(TAG, "Transcription incomplete for session $sessionId, retrying summary later.")
            return Result.retry()
        }

        val fullTranscript = transcriptionRepository.observeTranscript(sessionId).first()
        if (fullTranscript.isBlank()) {
            val message = "Transcript is empty for session $sessionId"
            Log.e(TAG, message)
            summaryRepository.markError(sessionId, message)
            return Result.failure()
        }

        val transcriptForSummary = truncateTranscript(fullTranscript)

        return try {
            summaryRepository.updateDraft(sessionId, "Starting summary…")

            val finalMarkdown = openAIClient.streamSummaryMarkdown(
                transcript = transcriptForSummary
            ) { partial ->
                summaryRepository.updateDraft(sessionId, partial)
            } ?: run {
                summaryRepository.markError(sessionId, "Unable to contact summary service.")
                return Result.failure()
            }

            val parsed = parseStructuredSummary(finalMarkdown)

            summaryRepository.finalizeSummary(
                sessionId = sessionId,
                title = parsed.title,
                summary = parsed.summaryBullets.joinToString("\n") { "• $it" },
                actionItems = parsed.actionItems,
                keyPoints = parsed.keyPoints
            )

            Result.success()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Error generating summary", e)
            val message = when (e) {
                is IOException -> "Network error while generating summary."
                is java.net.SocketTimeoutException -> "Summary request timed out."
                else -> e.message ?: "Unexpected error while generating summary."
            }
            summaryRepository.markError(sessionId, message)
            Result.retry()
        }
    }

    private fun truncateTranscript(source: String): String {
        if (source.length <= MAX_TRANSCRIPT_CHARS) return source
        val clipped = source.takeLast(MAX_TRANSCRIPT_CHARS)
        Log.w(
            TAG,
            "Transcript length ${source.length} truncated to ${clipped.length} characters for summarization."
        )
        return clipped
    }

    companion object {
        private const val TAG = "SummaryWorker"
        const val KEY_SESSION_ID = "session_id"
        private const val MAX_TRANSCRIPT_CHARS = 15_000
    }
}

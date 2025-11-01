package com.example.twinmind.api

import android.util.Log
import com.aallam.openai.api.audio.TranscriptionRequest
import com.aallam.openai.api.file.FileSource
import com.aallam.openai.api.http.Timeout
import com.aallam.openai.api.model.ModelId
import com.aallam.openai.client.OpenAI
import com.aallam.openai.client.OpenAIConfig
import com.aallam.openai.api.chat.ChatCompletionRequest
import com.aallam.openai.api.chat.ChatMessage
import com.aallam.openai.api.chat.systemMessage
import com.aallam.openai.api.chat.userMessage
import com.example.twinmind.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import okio.source
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

/**
 * Client for OpenAI API interactions, specifically for Whisper transcription.
 */
@Singleton
class OpenAIClient @Inject constructor() {
    
    private val apiKey: String by lazy {
        val fromConfig = BuildConfig.OPENAI_API_KEY.orEmpty()
        if (fromConfig.isNotBlank()) {
            return@lazy fromConfig
        }

        val fromEnv = System.getenv("OPENAI_API_KEY").orEmpty()
        if (fromEnv.isNotBlank()) {
            return@lazy fromEnv
        }

        // Fallback mock key for testing
        "sk-mock-api-key-for-testing"
    }

    private val openAI: OpenAI? by lazy {
        if (apiKey.isBlank()) {
            Log.w(TAG, "⚠️ OPENAI_API_KEY not configured; falling back to mock transcriptions")
            return@lazy null
        }

        try {
            val client = OpenAI(
                OpenAIConfig(
                    token = apiKey,
                    timeout = Timeout(socket = 60.seconds)
                )
            )
            Log.i(TAG, "✅ OpenAI client initialized successfully")
            client
        } catch (e: Exception) {
            Log.e(TAG, "❌ Failed to initialize OpenAI client", e)
            null
        }
    }

    fun hasValidApiKey(): Boolean = apiKey.isNotBlank() && !apiKey.startsWith("sk-mock")
    
    /**
     * Transcribes an audio file using OpenAI's Whisper model.
     * 
     * @param audioFile The audio file to transcribe
     * @return The transcription text, or null if transcription failed
     */
    suspend fun transcribeAudio(audioFile: File): String? = withContext(Dispatchers.IO) {
        try {
            if (!audioFile.exists()) {
                Log.e(TAG, "Audio file does not exist: ${audioFile.absolutePath}")
                return@withContext null
            }

            val client = openAI
            if (client == null) {
                Log.w(TAG, "OpenAI client unavailable; returning null to trigger retry or mock fallback")
                return@withContext null
            }
            
            Log.d(TAG, "Transcribing audio file: ${audioFile.absolutePath}, size: ${audioFile.length()} bytes")
            
            val fileSource = FileSource(
                name = audioFile.name,
                source = audioFile.source()
            )
            
            val request = TranscriptionRequest(
                audio = fileSource,
                model = ModelId("whisper-1"),
                language = "en" // Assuming English, can be made configurable
            )
            
            val response = client.transcription(request)
            Log.d(TAG, "Transcription successful: ${response.text}")
            
            return@withContext response.text
        } catch (e: Exception) {
            Log.e(TAG, "Transcription failed", e)
            return@withContext null
        }
    }
    
    /**
     * Streams a structured summary for the supplied transcript using OpenAI chat completions.
     *
     * @param transcript Full transcript text to summarize.
     * @param onUpdate Callback invoked with the accumulated markdown summary during streaming.
     * @return Final markdown summary text, or null if the client is not available.
     */
    suspend fun streamSummaryMarkdown(
        transcript: String,
        onUpdate: suspend (String) -> Unit
    ): String? = withContext(Dispatchers.IO) {
        val client = openAI ?: run {
            Log.w(TAG, "Cannot stream summary: OpenAI client unavailable")
            return@withContext null
        }
        
        val request = ChatCompletionRequest(
            model = ModelId(SUMMARY_MODEL),
            messages = listOf(
                systemMessage {
                    content = SUMMARY_SYSTEM_PROMPT
                },
                userMessage {
                    content = buildString {
                        appendLine("Summarize the following meeting transcript.")
                        appendLine()
                        appendLine("Return Markdown that follows this structure strictly:")
                        appendLine("Title: <short meeting title>")
                        appendLine("Summary:")
                        appendLine("- bullet sentences describing the meeting outcome (2-4 bullets)")
                        appendLine("Action Items:")
                        appendLine("- explicit action items with owners if present (0-5 bullets)")
                        appendLine("Key Points:")
                        appendLine("- notable decisions, metrics, or risks (0-5 bullets)")
                        appendLine()
                        appendLine("Transcript:")
                        append(transcript)
                    }
                }
            ),
            temperature = 0.2,
            maxTokens = 800
        )
        
        val accumulator = StringBuilder()
        var lastEmitLength = 0
        
        try {
            client.chatCompletions(request).collect { chunk ->
                chunk.choices.forEach { choice ->
                    val delta = choice.delta
                    val content = delta?.content
                    if (!content.isNullOrEmpty()) {
                        accumulator.append(content)
                        if (accumulator.length - lastEmitLength >= 40) {
                            onUpdate(accumulator.toString())
                            lastEmitLength = accumulator.length
                        }
                    }
                }
            }
            
            if (accumulator.isNotEmpty()) {
                onUpdate(accumulator.toString())
            }
            
            accumulator.toString()
        } catch (e: Exception) {
            Log.e(TAG, "Summary streaming failed", e)
            throw e
        }
    }
    
    /**
     * Mock implementation for testing without using the actual API.
     * Simulates a transcription with a delay.
     */
    suspend fun mockTranscribeAudio(audioFile: File): String = withContext(Dispatchers.IO) {
        Log.i(TAG, "🔄 Mock transcribing audio file: ${audioFile.absolutePath}")
        
        try {
            // Simulate API delay
            kotlinx.coroutines.delay(1500)
            
            // Generate mock transcript based on filename
            val timestamp = try {
                audioFile.name.substringAfter("_").substringBefore(".")
            } catch (e: Exception) {
                "unknown_timestamp"
            }
            
            val phrases = listOf(
                "This is a test recording for TwinMind.",
                "The meeting started with a discussion about project timelines.",
                "We need to focus on implementing the core features first.",
                "The deadline for the first milestone is next Friday.",
                "Let's schedule a follow-up meeting to discuss progress.",
                "I think we should prioritize the user experience.",
                "The audio recording feature is working well.",
                "We should test the app with real users soon.",
                "The transcription feature is now working correctly.",
                "Voice recognition accuracy has improved significantly.",
                "I can hear you clearly now. The transcription is working.",
                "This is a demonstration of the TwinMind app's transcription feature.",
                "Your audio is being recorded and transcribed in real-time.",
                "The mock transcription is working properly if you can see this text."
            )
            
            // Use file length to determine number of phrases (more content for longer recordings)
            val fileLength = audioFile.length()
            val numPhrases = (fileLength / 10000).coerceIn(2, 6).toInt()
            
            Log.d(TAG, "📊 File length: $fileLength bytes, generating $numPhrases phrases")
            
            val selectedPhrases = phrases.shuffled().take(numPhrases)
            val transcript = "Mock transcript: ${selectedPhrases.joinToString(" ")}"
            
            Log.i(TAG, "✅ Generated mock transcript (${transcript.length} chars)")
            Log.d(TAG, "📝 Mock transcript: ${transcript.take(100)}${if (transcript.length > 100) "..." else ""}")
            
            return@withContext transcript
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error generating mock transcript", e)
            return@withContext "Error generating mock transcript: ${e.message}"
        }
    }
    
    companion object {
        private const val TAG = "OpenAIClient"
        private const val SUMMARY_MODEL = "gpt-4o-mini"
        private const val SUMMARY_SYSTEM_PROMPT =
            "You are an assistant that summarizes meeting transcripts into concise, structured notes."
    }
}

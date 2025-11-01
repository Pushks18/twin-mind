package com.example.twinmind

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.twinmind.data.db.AppDatabase
import com.example.twinmind.data.entity.AudioChunkEntity
import com.example.twinmind.data.entity.ChunkStatus
import com.example.twinmind.data.entity.RecordingStatus
import com.example.twinmind.data.entity.SessionEntity
import com.example.twinmind.work.WhisperTranscriptionWorker
import com.example.twinmind.tools.Timer
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

private const val LOG_TAG = "SimpleRecordingService"

@AndroidEntryPoint
class SimpleRecordingService : Service(), Timer.OnTimerUpdateListener {

    private var recorder: MediaRecorder? = null
    private lateinit var timer: Timer
    private var fileName: String = ""
    private var filePath: String = ""
    private var dirPath: String = ""
    private var sessionId: Long = -1L
    private var isRecording = false
    private var isPaused = false
    private var amplitudeJob: Job? = null
    
    private val serviceScope = CoroutineScope(Dispatchers.IO)
    
    @Inject
    lateinit var db: AppDatabase
    
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        timer = Timer(this)
        Log.d(LOG_TAG, "SimpleRecordingService created")
    }
    
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(LOG_TAG, "onStartCommand: ${intent?.action}")
        when (intent?.action) {
            ACTION_START -> startRecording()
            ACTION_STOP -> stopRecordingAndSelf()
            ACTION_PAUSE -> pauseRecording()
            ACTION_RESUME -> resumeRecording()
        }
        return START_STICKY
    }
    
    override fun onBind(intent: Intent?): IBinder? = null
    
    private fun startRecording() {
        // If already recording, just update UI and return
        if (isRecording) {
            // Send status update to ensure UI is in sync
            val intent = Intent(ACTION_RECORDING_STATUS_CHANGED)
            intent.putExtra(EXTRA_IS_RECORDING, isRecording)
            intent.putExtra(EXTRA_IS_PAUSED, isPaused)
            LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
            Log.d(LOG_TAG, "Recording already in progress, updated UI")
            return
        }
        
        isRecording = true
        
        // Create directory for recordings
        val baseDir = getExternalFilesDir(null) ?: filesDir
        dirPath = "${baseDir.absolutePath}/recordings/"
        
        val recordingDir = File(dirPath)
        if (!recordingDir.exists()) {
            val created = recordingDir.mkdirs()
            Log.d(LOG_TAG, "Created recording directory: $created")
        }
        
        // Generate filename with timestamp
        val dateFormat = SimpleDateFormat("yyyy_MM_dd_HH_mm_ss", Locale.getDefault())
        val timestamp = dateFormat.format(Date())
        fileName = "recording_$timestamp.m4a"  // Changed to .m4a for better compatibility
        filePath = dirPath + fileName
        
        Log.d(LOG_TAG, "Starting recording to file: $filePath")
        Log.d(LOG_TAG, "Directory exists: ${recordingDir.exists()}, can write: ${recordingDir.canWrite()}")
        
        // Create a new session in the database
        serviceScope.launch {
            sessionId = db.sessionDao().insert(
                SessionEntity(
                    startedAt = System.currentTimeMillis(),
                    status = RecordingStatus.RECORDING
                )
            )
            Log.d(LOG_TAG, "Created new session with ID: $sessionId")
        }
        
        // Initialize MediaRecorder
        try {
            recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            
            recorder?.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                Log.d(LOG_TAG, "Audio source set to MIC")
                
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                Log.d(LOG_TAG, "Output format set to MPEG_4")
                
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                Log.d(LOG_TAG, "Audio encoder set to AAC")
                
                setAudioEncodingBitRate(128000)
                Log.d(LOG_TAG, "Bit rate set to 128kbps")
                
                setAudioSamplingRate(44100)
                Log.d(LOG_TAG, "Sample rate set to 44.1kHz")
                
                setOutputFile(filePath)
                Log.d(LOG_TAG, "Output file set to $filePath")
                
                try {
                    prepare()
                    Log.d(LOG_TAG, "MediaRecorder prepared successfully")
                } catch (e: IOException) {
                    Log.e(LOG_TAG, "prepare() failed", e)
                    stopRecordingAndSelf()
                    return
                }
                
                start()
                Log.d(LOG_TAG, "Recording started successfully")
            }
            
            // Start timer
            timer.reset()
            timer.start()
            Log.d(LOG_TAG, "Timer started")
            startAmplitudeUpdates()
            
            // Start foreground service
            startForeground(NOTIFICATION_ID, buildNotification("Recording..."))
            Log.d(LOG_TAG, "Foreground service started")

        // Notify UI that recording has started
        val intent = Intent(ACTION_RECORDING_STATUS_CHANGED).apply {
            putExtra(EXTRA_IS_RECORDING, true)
            putExtra(EXTRA_IS_PAUSED, false)
        }
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
        Log.d(LOG_TAG, "Broadcasted recording start state")
            
        } catch (e: Exception) {
            Log.e(LOG_TAG, "Error starting recording", e)
            stopRecordingAndSelf()
        }
    }
    
    private fun pauseRecording() {
        // If not recording or already paused, just return
        if (!isRecording || isPaused) {
            Log.d(LOG_TAG, "Cannot pause: not recording or already paused (isRecording=$isRecording, isPaused=$isPaused)")
            return
        }
        
        try {
            // Pause the recorder
            recorder?.pause()
            isPaused = true
            timer.pause()
            amplitudeJob?.cancel()
            
            // Update notification
            val notification = buildNotification("Paused")
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.notify(NOTIFICATION_ID, notification)
            
            // Update session status in database
            serviceScope.launch {
                db.sessionDao().updateStatus(sessionId, RecordingStatus.PAUSED)
            }
            
            // Send broadcast to update UI
            val intent = Intent(ACTION_RECORDING_STATUS_CHANGED)
            intent.putExtra(EXTRA_IS_RECORDING, true)
            intent.putExtra(EXTRA_IS_PAUSED, true)
            LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
            
            Log.d(LOG_TAG, "Recording paused successfully")
        } catch (e: Exception) {
            Log.e(LOG_TAG, "Error pausing recording", e)
            // Try to recover by sending the correct state
            val intent = Intent(ACTION_RECORDING_STATUS_CHANGED)
            intent.putExtra(EXTRA_IS_RECORDING, isRecording)
            intent.putExtra(EXTRA_IS_PAUSED, isPaused)
            LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
        }
    }
    
    private fun resumeRecording() {
        // If not recording or not paused, just return
        if (!isRecording || !isPaused) {
            Log.d(LOG_TAG, "Cannot resume: not recording or not paused (isRecording=$isRecording, isPaused=$isPaused)")
            return
        }
        
        try {
            // Resume the recorder
            recorder?.resume()
            isPaused = false
            timer.start()
            startAmplitudeUpdates()
            
            // Update notification
            val notification = buildNotification("Recording...")
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.notify(NOTIFICATION_ID, notification)
            
            // Update session status in database
            serviceScope.launch {
                db.sessionDao().updateStatus(sessionId, RecordingStatus.RECORDING)
            }
            
            // Send broadcast to update UI
            val intent = Intent(ACTION_RECORDING_STATUS_CHANGED)
            intent.putExtra(EXTRA_IS_RECORDING, true)
            intent.putExtra(EXTRA_IS_PAUSED, false)
            LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
            
            Log.d(LOG_TAG, "Recording resumed successfully")
        } catch (e: Exception) {
            Log.e(LOG_TAG, "Error resuming recording", e)
            // Try to recover by sending the correct state
            val intent = Intent(ACTION_RECORDING_STATUS_CHANGED)
            intent.putExtra(EXTRA_IS_RECORDING, isRecording)
            intent.putExtra(EXTRA_IS_PAUSED, isPaused)
            LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
        }
    }
    
    private fun stopRecordingAndSelf() {
        // If not recording, just return
        if (!isRecording) {
            Log.d(LOG_TAG, "Cannot stop: not recording (isRecording=$isRecording)")
            return
        }
        
        try {
            amplitudeJob?.cancel()
            amplitudeJob = null
            // Stop, reset, and release the recorder
            recorder?.apply {
                try {
                    if (!isPaused) {
                        stop()
                        Log.d(LOG_TAG, "Recording stopped successfully")
                    } else {
                        Log.d(LOG_TAG, "Recording was paused, skipping stop() call")
                    }
                } catch (e: Exception) {
                    Log.e(LOG_TAG, "Error stopping recorder", e)
                }
                
                try {
                    reset()
                    Log.d(LOG_TAG, "Recorder reset successfully")
                } catch (e: Exception) {
                    Log.e(LOG_TAG, "Error resetting recorder", e)
                }
                
                try {
                    release()
                    Log.d(LOG_TAG, "Recorder released successfully")
                } catch (e: Exception) {
                    Log.e(LOG_TAG, "Error releasing recorder", e)
                }
            }
            recorder = null
            isRecording = false
            isPaused = false
            
            // Check if file was created
            val recordingFile = File(filePath)
            if (recordingFile.exists()) {
                Log.d(LOG_TAG, "Recording file exists: ${recordingFile.absolutePath}, size: ${recordingFile.length()} bytes")
            } else {
                Log.e(LOG_TAG, "Recording file does not exist: $filePath")
            }
            
            val completedSessionId = sessionId
            val completedFilePath = filePath
            val recordedDuration = timer.getDuration()

            // Save recording info to database
            if (completedSessionId > 0L) {
                serviceScope.launch {
                    try {
                        // Save audio chunk
                        val chunkId = db.audioChunkDao().insert(
                            AudioChunkEntity(
                                sessionId = completedSessionId,
                                indexInSession = 0,
                                filePath = completedFilePath,
                                durationMs = recordedDuration,
                                status = ChunkStatus.PENDING
                            )
                        )
                        
                        // Close session
                        db.sessionDao().closeSession(
                            completedSessionId, 
                            System.currentTimeMillis(), 
                            RecordingStatus.STOPPED
                        )
                        
                        Log.d(LOG_TAG, "Saved recording with chunk ID: $chunkId")
                        
                        // Enqueue transcription worker
                        try {
                            Log.i(LOG_TAG, "🚀 Preparing to enqueue transcription worker")
                            
                            // Verify file exists before enqueueing
                            val file = File(completedFilePath)
                            if (!file.exists()) {
                                Log.e(LOG_TAG, "❌ Audio file does not exist before enqueueing worker: $completedFilePath")
                                // List directory contents for debugging
                                val parentDir = File(dirPath)
                                if (parentDir.exists()) {
                                    Log.d(LOG_TAG, "📂 Directory contents for $dirPath:")
                                    parentDir.listFiles()?.forEach { f ->
                                        Log.d(LOG_TAG, "📄 ${f.name} - ${f.length()} bytes")
                                    }
                                }
                            } else {
                                Log.d(LOG_TAG, "✅ Audio file exists: $completedFilePath, size: ${file.length()} bytes")
                            }
                            
                            val constraints = Constraints.Builder()
                                .setRequiredNetworkType(NetworkType.CONNECTED)
                                .build()
                            
                            val transcriptionWorkRequest = OneTimeWorkRequestBuilder<WhisperTranscriptionWorker>()
                                .setInputData(
                                    workDataOf(
                                        WhisperTranscriptionWorker.KEY_FILE_PATH to completedFilePath,
                                        WhisperTranscriptionWorker.KEY_CHUNK_ID to chunkId,
                                        WhisperTranscriptionWorker.KEY_USE_MOCK to true
                                    )
                                )
                                .setConstraints(constraints)
                                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
                                .build()
                            
                            WorkManager.getInstance(applicationContext).enqueue(transcriptionWorkRequest)
                            Log.i(LOG_TAG, "✅ Enqueued transcription worker for chunk $chunkId with ID: ${transcriptionWorkRequest.id}")
                            
                            // Send a broadcast to notify that transcription has started
                            val transcriptionIntent = Intent(WhisperTranscriptionWorker.ACTION_TRANSCRIPTION_UPDATE)
                            transcriptionIntent.putExtra(WhisperTranscriptionWorker.EXTRA_CHUNK_ID, chunkId)
                            transcriptionIntent.putExtra(WhisperTranscriptionWorker.EXTRA_TRANSCRIPT, "Starting transcription...")
                            transcriptionIntent.putExtra(WhisperTranscriptionWorker.EXTRA_IS_COMPLETE, false)
                            transcriptionIntent.putExtra(WhisperTranscriptionWorker.EXTRA_IS_ERROR, false)
                            LocalBroadcastManager.getInstance(applicationContext).sendBroadcast(transcriptionIntent)
                            Log.d(LOG_TAG, "📣 Sent initial transcription broadcast")
                            
                            // Also perform direct mock transcription for debugging
                            serviceScope.launch {
                                kotlinx.coroutines.delay(2000) // Simulate processing time
                                val mockTranscript = "This is a direct mock transcript for testing. If you can see this text, the transcription system is working."
                                
                                // Send completion broadcast
                                val completionIntent = Intent(WhisperTranscriptionWorker.ACTION_TRANSCRIPTION_UPDATE)
                                completionIntent.putExtra(WhisperTranscriptionWorker.EXTRA_CHUNK_ID, chunkId)
                                completionIntent.putExtra(WhisperTranscriptionWorker.EXTRA_TRANSCRIPT, mockTranscript)
                                completionIntent.putExtra(WhisperTranscriptionWorker.EXTRA_IS_COMPLETE, true)
                                completionIntent.putExtra(WhisperTranscriptionWorker.EXTRA_IS_ERROR, false)
                                LocalBroadcastManager.getInstance(applicationContext).sendBroadcast(completionIntent)
                                Log.i(LOG_TAG, "📣 Sent direct mock transcription completion broadcast")
                            }
                            
                        } catch (e: Exception) {
                            Log.e(LOG_TAG, "❌ Failed to enqueue transcription worker", e)
                        }
                    } catch (e: Exception) {
                        Log.e(LOG_TAG, "Error saving recording metadata", e)
                    }
                }
            }
            
            // Send broadcast to update UI
            val intent = Intent(ACTION_RECORDING_STATUS_CHANGED)
            intent.putExtra(EXTRA_IS_RECORDING, false)
            intent.putExtra(EXTRA_IS_PAUSED, false)
            LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
            
            // Stop the timer
            timer.stop()
            sessionId = -1L
            fileName = ""
            filePath = ""
            dirPath = ""
            
            Log.d(LOG_TAG, "Recording stopped and cleanup completed")
        } catch (e: Exception) {
            Log.e(LOG_TAG, "Error stopping recording", e)
            // Try to recover by sending the correct state
            val intent = Intent(ACTION_RECORDING_STATUS_CHANGED)
            intent.putExtra(EXTRA_IS_RECORDING, false)
            intent.putExtra(EXTRA_IS_PAUSED, false)
            LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
        } finally {
            // Always stop the foreground service
            stopForeground(true)
            stopSelf()
        }
    }
    
    private fun startAmplitudeUpdates() {
        amplitudeJob?.cancel()
        amplitudeJob = serviceScope.launch {
            while (isRecording && !isPaused) {
                val amplitude = recorder?.maxAmplitude ?: 0
                val intent = Intent(ACTION_AMPLITUDE_UPDATE).apply {
                    putExtra(EXTRA_AMPLITUDE, amplitude)
                }
                LocalBroadcastManager.getInstance(this@SimpleRecordingService).sendBroadcast(intent)
                delay(120)
            }
        }
    }
    
    private fun buildNotification(status: String): Notification {
        val stopIntent = Intent(this, SimpleRecordingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        val pauseResumeIntent = Intent(this, SimpleRecordingService::class.java).apply {
            action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
        }
        val pauseResumePendingIntent = PendingIntent.getService(
            this, 1, pauseResumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        val mainActivityIntent = Intent(this, MainActivity::class.java)
        val contentIntent = PendingIntent.getActivity(
            this, 2, mainActivityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TwinMind Recording")
            .setContentText(status)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .addAction(0, if (isPaused) "Resume" else "Pause", pauseResumePendingIntent)
            .build()
    }
    
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Recording Channel",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }
    
    override fun onTimerUpdate(duration: String) {
        if (isRecording) {
            // Send timer update broadcast
            val intent = Intent(ACTION_TIMER_UPDATE)
            intent.putExtra(EXTRA_TIMER, duration)
            LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
            
            // Update notification
            if (!isPaused) {
                val notification = buildNotification("Recording $duration")
                val notificationManager = getSystemService(NotificationManager::class.java)
                notificationManager.notify(NOTIFICATION_ID, notification)
            }
        }
    }
    
    override fun onDestroy() {
        super.onDestroy()
        Log.d(LOG_TAG, "onDestroy")
        stopRecordingAndSelf()
    }
    
    companion object {
        private const val CHANNEL_ID = "recording_channel"
        private const val NOTIFICATION_ID = 1001
        
        const val ACTION_START = "com.example.twinmind.action.START"
        const val ACTION_STOP = "com.example.twinmind.action.STOP"
        const val ACTION_PAUSE = "com.example.twinmind.action.PAUSE"
        const val ACTION_RESUME = "com.example.twinmind.action.RESUME"
        
        // Broadcast actions
        const val ACTION_TIMER_UPDATE = "com.example.twinmind.action.TIMER_UPDATE"
        const val ACTION_AMPLITUDE_UPDATE = "com.example.twinmind.action.AMPLITUDE_UPDATE"
        const val ACTION_RECORDING_STATUS_CHANGED = "com.example.twinmind.action.RECORDING_STATUS_CHANGED"
        
        // Broadcast extras
        const val EXTRA_TIMER = "timer"
        const val EXTRA_AMPLITUDE = "amplitude"
        const val EXTRA_IS_RECORDING = "is_recording"
        const val EXTRA_IS_PAUSED = "is_paused"
    }
}

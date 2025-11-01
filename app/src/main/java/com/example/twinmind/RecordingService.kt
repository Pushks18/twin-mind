package com.example.twinmind

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.media.MediaRecorder
import android.net.Uri
import android.app.PendingIntent
import android.content.Context
import android.os.Environment
import android.util.Log
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.io.File
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.example.twinmind.work.WhisperTranscriptionWorker
import com.example.twinmind.work.TerminationWorker
import com.example.twinmind.data.db.AppDatabase
import com.example.twinmind.data.entity.SessionEntity
import com.example.twinmind.data.entity.AudioChunkEntity
import com.example.twinmind.data.entity.RecordingStatus
import com.example.twinmind.data.entity.ChunkStatus
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import android.media.AudioManager
import android.media.AudioFocusRequest
import android.media.AudioAttributes
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Context.AUDIO_SERVICE
import android.content.Context.TELEPHONY_SERVICE
import android.media.AudioManager.OnAudioFocusChangeListener
import java.util.concurrent.TimeUnit

@AndroidEntryPoint
class RecordingService : Service() {

    private var mediaRecorder: MediaRecorder? = null
    private var currentFileUri: Uri? = null
    private var serviceScope: CoroutineScope = CoroutineScope(Dispatchers.Default)
    private var rotateJob: Job? = null
    private var startedAt: Long = 0L
    private var currentFilePath: String? = null
    private var currentChunkIndex: Int = 0
    private var sessionId: Long = -1L
    private var telephonyManager: TelephonyManager? = null
    private var audioManager: AudioManager? = null
    private var phoneStateListener: PhoneStateListener? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var headsetReceiver: BroadcastReceiver? = null
    private var isRecordingPaused = false
    
    // MediaRecorder state tracking
    private enum class RecorderState {
        INITIAL,
        INITIALIZED,
        PREPARED,
        RECORDING,
        PAUSED,
        STOPPED,
        RELEASED
    }
    private var recorderState = RecorderState.INITIAL
    private var silenceDetectionJob: Job? = null
    private var lastAmplitude = 0
    private var silenceStartTime = 0L

    @Inject lateinit var db: AppDatabase

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        setupPhoneStateListener()
        setupAudioFocusListener()
        setupHeadsetPlugListener()
        // Foreground will be started when ACTION_START is received
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val sessionIdExtra = intent?.getLongExtra(EXTRA_SESSION_ID, -1L) ?: -1L
            when (intent?.action) {
                ACTION_START -> startRecording(sessionIdExtra)
                ACTION_STOP -> stopRecordingAndSelf()
                ACTION_PAUSE -> pauseRecording(intent.getStringExtra(EXTRA_PAUSE_REASON) ?: "")
                ACTION_RESUME -> resumeRecording()
            }
        } catch (t: Throwable) {
            Log.e("TwinMind", "Service onStartCommand failure", t)
            stopRecordingAndSelf()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildBaseNotification(status: String): Notification {
        val stopIntent = Intent(this, RecordingService::class.java).apply { action = ACTION_STOP }
        val stopPendingIntent = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TwinMind")
            .setContentText(status)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Recording",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }
    }

    private fun startRecording(requestedSessionId: Long) {
        if (mediaRecorder != null) {
            Log.d(TAG, "Recording already in progress, ignoring start request")
            return
        }

        if (requestedSessionId > 0) {
            sessionId = requestedSessionId
        }

        val hasMicPermission = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPermission) {
            Log.e(TAG, "Missing RECORD_AUDIO permission in service")
            stopForeground(true)
            stopSelf()
            return
        }
        
        // Check available storage space
        if (!checkStorage()) {
            Log.e(TAG, "Not enough storage space available")
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildBaseNotification("Recording stopped - Low storage"))
            stopSelf()
            return
        }

        // Create directory for recordings
        val baseDir = getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir
        val recordingsDir = File(baseDir, "recordings")
        
        // Ensure the directory exists
        if (!recordingsDir.exists()) {
            val created = recordingsDir.mkdirs()
            Log.d(TAG, "Created recordings directory: $created, path: ${recordingsDir.absolutePath}")
        } else {
            Log.d(TAG, "Recordings directory exists: ${recordingsDir.absolutePath}, writable: ${recordingsDir.canWrite()}")
        }
        
        // Create session directory
        val timestamp = System.currentTimeMillis()
        val sessionDirectoryName = if (sessionId > 0) {
            "session_$sessionId"
        } else {
            "session_$timestamp"
        }
        val sessionDir = File(recordingsDir, sessionDirectoryName)
        if (!sessionDir.exists()) {
            val created = sessionDir.mkdirs()
            Log.d(TAG, "Created session directory: $created, path: ${sessionDir.absolutePath}")
        }

        // Create output file
        val fileName = "chunk_0_$timestamp.m4a"
        val outputFile = File(sessionDir, fileName)
        val outputPath = outputFile.absolutePath
        
        Log.d(TAG, "File path: $outputPath, exists: ${outputFile.exists()}, parent exists: ${outputFile.parentFile?.exists()}, parent writable: ${outputFile.parentFile?.canWrite()}")
        
        Log.d(TAG, "Starting recording to file: $outputPath")

        try {
            // Open session when first starting
            if (sessionId <= 0L) {
                sessionId = kotlinx.coroutines.runBlocking {
                    val newSessionId = db.sessionDao().insert(SessionEntity(startedAt = System.currentTimeMillis(), status = RecordingStatus.RECORDING))
                    Log.d(TAG, "Created new recording session with ID: $newSessionId")
                    newSessionId
                }
            }
            
            // Initialize MediaRecorder
            recorderState = RecorderState.INITIAL
            Log.d(TAG, "Initializing MediaRecorder, current state: $recorderState")
            
            mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Log.d(TAG, "Creating MediaRecorder with context (API >= 31)")
                MediaRecorder(this)
            } else {
                Log.d(TAG, "Creating MediaRecorder without context (API < 31)")
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            
            recorderState = RecorderState.INITIALIZED
            Log.d(TAG, "MediaRecorder initialized, new state: $recorderState")
            
            // Set error and info listeners
            mediaRecorder?.setOnErrorListener { mr, what, extra ->
                val errorMsg = when (what) {
                    MediaRecorder.MEDIA_ERROR_SERVER_DIED -> "Media server died"
                    else -> "Unknown error: $what, extra: $extra"
                }
                Log.e(TAG, "MediaRecorder error: $errorMsg")
                
                // Handle the error by stopping recording
                if (what == MediaRecorder.MEDIA_ERROR_SERVER_DIED) {
                    // Media server died, we need to recreate the MediaRecorder
                    stopRecordingAndSelf()
                }
            }
            
            mediaRecorder?.setOnInfoListener { mr, what, extra ->
                val infoMsg = when (what) {
                    MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED -> 
                        "Maximum duration reached"
                    MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED -> 
                        "Maximum file size reached"
                    MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING -> 
                        "Maximum file size approaching"
                    MediaRecorder.MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED -> 
                        "Next output file started"
                    else -> "Unknown info: $what, extra: $extra"
                }
                Log.d(TAG, "MediaRecorder info: $infoMsg")
                
                // Handle the info
                when (what) {
                    MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING -> {
                        // We should set the next output file
                        handleMaxFileSizeApproaching()
                    }
                    MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED -> {
                        // File size reached, but we didn't set a next file
                        // This shouldn't happen if we properly handle the approaching event
                        Log.w(TAG, "Max file size reached without setting next file")
                    }
                }
            }
            
            try {
                Log.d(TAG, "Setting up MediaRecorder...")
                mediaRecorder?.apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    Log.d(TAG, "Audio source set to MIC")
                    
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    Log.d(TAG, "Output format set to MPEG_4")
                    
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    Log.d(TAG, "Audio encoder set to AAC")
                    
                    setAudioEncodingBitRate(128_000)
                    Log.d(TAG, "Bit rate set to 128kbps")
                    
                    setAudioSamplingRate(44_100)
                    Log.d(TAG, "Sample rate set to 44.1kHz")
                    
                    setOutputFile(outputPath)
                    Log.d(TAG, "Output file set")
                    
                    // Set max file size (100MB per chunk)
                    setMaxFileSize(MAX_FILE_SIZE)
                    Log.d(TAG, "Max file size set to $MAX_FILE_SIZE bytes")
                    
                    // Set max duration (30 minutes per chunk)
                    setMaxDuration(MAX_DURATION)
                    Log.d(TAG, "Max duration set to $MAX_DURATION ms")
                    
                    prepare()
                    recorderState = RecorderState.PREPARED
                    Log.d(TAG, "MediaRecorder prepared, new state: $recorderState")
                    
                    start()
                    recorderState = RecorderState.RECORDING
                    Log.d(TAG, "Recording started, new state: $recorderState")
                }
                
                startedAt = System.currentTimeMillis()
                currentFilePath = outputPath
                currentChunkIndex = 0
                
                startForeground(NOTIFICATION_ID, buildBaseNotification("Recording..."))
                Log.d(TAG, "Foreground service started")
                
                startTimerUpdates()
                Log.d(TAG, "Timer updates started")
                
                scheduleRotation(sessionDir)
                Log.d(TAG, "Chunk rotation scheduled")
                
                // Start silence detection
                startSilenceDetection()
                Log.d(TAG, "Silence detection started")
                
            } catch (e: Exception) {
                Log.e(TAG, "Error during MediaRecorder setup", e)
                throw e
            }
        } catch (e: Exception) {
            // If anything fails, release and stop safely
            try { 
                mediaRecorder?.reset()
                mediaRecorder?.release() 
                Log.d(TAG, "MediaRecorder released after error")
            } catch (releaseEx: Exception) {
                Log.e(TAG, "Error releasing MediaRecorder", releaseEx)
            }
            
            mediaRecorder = null
            Log.e(TAG, "Failed to start recording", e)
            stopForeground(true)
            stopSelf()
        }
    }

    private fun startTimerUpdates() {
        serviceScope.launch {
            while (mediaRecorder != null) {
                val elapsed = (System.currentTimeMillis() - startedAt) / 1000
                val minutes = (elapsed / 60).toInt()
                val seconds = (elapsed % 60).toInt()
                val text = String.format("%02d:%02d", minutes, seconds)
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(NOTIFICATION_ID, buildBaseNotification("Recording $text"))
                delay(1000)
            }
        }
    }

    private fun scheduleRotation(dir: File) {
        rotateJob?.cancel()
        
        // Get the session directory from the current file path
        val currentPath = currentFilePath
        val sessionDir = if (currentPath != null) {
            File(currentPath).parentFile
        } else {
            // Fallback to base directory if no current path
            dir
        }
        
        Log.d(TAG, "Scheduling chunk rotation using session directory: ${sessionDir?.absolutePath}")
        
        rotateJob = serviceScope.launch {
            while (mediaRecorder != null && (recorderState == RecorderState.RECORDING || recorderState == RecorderState.PAUSED)) {
                // Record for 28 seconds (30 seconds - 2 seconds overlap)
                delay(28_000)
                
                // Check again if we're still in a valid state
                if (recorderState != RecorderState.RECORDING && recorderState != RecorderState.PAUSED) {
                    Log.d(TAG, "Stopping chunk rotation - recorder not in valid state: $recorderState")
                    break
                }
                
                // Start the next recorder 2 seconds before stopping the current one
                // This creates a 2-second overlap between chunks
                val nextChunkIndex = currentChunkIndex + 1
                val timestamp = System.currentTimeMillis()
                val nextFileName = "chunk_${nextChunkIndex}_$timestamp.m4a"
                val nextFile = File(sessionDir, nextFileName)
                val nextPath = nextFile.absolutePath
                
                Log.d(TAG, "Creating next chunk file: $nextPath")
                
                val nextRecorder = try {
                    Log.d(TAG, "Creating next recorder, current state: $recorderState")
                    val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        MediaRecorder(this@RecordingService)
                    } else {
                        @Suppress("DEPRECATION")
                        MediaRecorder()
                    }
                    
                    // Update state for the new recorder
                    val previousState = recorderState
                    recorderState = RecorderState.INITIALIZED
                    Log.d(TAG, "New recorder initialized, state: $recorderState")
                    
                    recorder.apply {
                        setAudioSource(MediaRecorder.AudioSource.MIC)
                        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        setAudioEncodingBitRate(128_000)
                        setAudioSamplingRate(44_100)
                        setOutputFile(nextPath)
                        prepare()
                        recorderState = RecorderState.PREPARED
                        Log.d(TAG, "New recorder prepared, state: $recorderState")
                        
                        start()
                        recorderState = RecorderState.RECORDING
                        Log.d(TAG, "Started recording next chunk: $nextPath, state: $recorderState")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to start next chunk recorder", e)
                    null
                }
                
                // Record the overlap (2 seconds) with both recorders running
                delay(2_000)
                
                // Stop the current recorder
                val lastPath = currentFilePath
                val currentRecorder = mediaRecorder
                mediaRecorder = nextRecorder
                
                try {
                    // Check if recorder is in a valid state before stopping
                    if (currentRecorder != null && (recorderState == RecorderState.RECORDING || recorderState == RecorderState.PAUSED)) {
                        try {
                            Log.d(TAG, "Attempting to stop current recorder (state: $recorderState)")
                            currentRecorder.stop()
                            recorderState = RecorderState.STOPPED
                            Log.d(TAG, "Successfully stopped recorder, new state: $recorderState")
                        } catch (e: IllegalStateException) {
                            Log.e(TAG, "MediaRecorder in invalid state for stop: $recorderState", e)
                            // Continue with reset and release even if stop fails
                        }
                    } else {
                        Log.d(TAG, "Skipping recorder stop - not in valid state (current state: $recorderState) or recorder is null")
                    }
                    
                    // Always reset and release regardless of stop success
                    try {
                        currentRecorder?.reset()
                        Log.d(TAG, "Reset recorder")
                    } catch (e: IllegalStateException) {
                        Log.e(TAG, "Error resetting recorder", e)
                    }
                    
                    try {
                        currentRecorder?.release()
                        recorderState = RecorderState.RELEASED
                        Log.d(TAG, "Released recorder, new state: $recorderState")
                    } catch (e: IllegalStateException) {
                        Log.e(TAG, "Error releasing recorder", e)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error handling current recorder", e)
                }
                
                // Persist chunk and enqueue transcription for the completed chunk
                val chunkDuration = 30_000L // 28s + 2s overlap
                if (!lastPath.isNullOrEmpty()) {
                    try {
                        // Check if the file actually exists before persisting and enqueueing
                        val audioFile = File(lastPath)
                        if (audioFile.exists() && audioFile.length() > 0) {
                            Log.d(TAG, "Audio file exists and is valid: $lastPath, size: ${audioFile.length()} bytes")
                            
                            val chunkId = db.audioChunkDao().insert(
                                AudioChunkEntity(
                                    sessionId = sessionId,
                                    indexInSession = currentChunkIndex,
                                    filePath = lastPath,
                                    durationMs = chunkDuration,
                                    status = ChunkStatus.PENDING
                                )
                            )
                            
                            // Enqueue transcription for this chunk
                            enqueueTranscription(lastPath, chunkId)
                            Log.d(TAG, "Chunk metadata persisted and transcription enqueued for: $lastPath")
                        } else {
                            Log.w(TAG, "Skipping transcription - audio file does not exist or is empty: $lastPath")
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to save chunk", e)
                    }
                }
                
                // Update state for the next chunk
                if (nextRecorder != null) {
                    currentChunkIndex += 1
                    currentFilePath = nextPath
                } else {
                    // If we failed to start the next recorder, stop recording
                    mediaRecorder = null
                    stopRecordingAndSelf()
                    break
                }
            }
        }
    }

    private fun enqueueTranscription(path: String, chunkId: Long) {
        // Double check that the file exists before enqueueing transcription
        val file = File(path)
        if (!file.exists() || file.length() == 0L) {
            Log.w(TAG, "Skipping transcription - file doesn't exist or is empty: $path")
            return
        }
        
        Log.d(TAG, "Enqueueing transcription for file: $path, size: ${file.length()} bytes")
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
        WorkManager.getInstance(this).enqueue(req)
        Log.d(TAG, "Transcription worker enqueued with ID: ${req.id}")
    }
    
    private fun handleMaxFileSizeApproaching() {
        // Create a new file for the next chunk
        try {
            val baseDir = getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir
            val recordingsDir = File(baseDir, "recordings")
            
            // Get the current session directory
            val sessionDir = if (currentFilePath != null) {
                File(currentFilePath!!).parentFile
            } else {
                File(recordingsDir, "session_$sessionId")
            }
            
            if (!sessionDir.exists()) {
                sessionDir.mkdirs()
            }
            
            // Create the next file
            val timestamp = System.currentTimeMillis()
            val nextChunkIndex = currentChunkIndex + 1
            val nextFileName = "chunk_${nextChunkIndex}_$timestamp.m4a"
            val nextFile = File(sessionDir, nextFileName)
            
            // Set the next output file
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mediaRecorder?.setNextOutputFile(nextFile)
                Log.d(TAG, "Set next output file: ${nextFile.absolutePath}")
            } else {
                // For older API levels, we'll rely on our chunk rotation mechanism
                Log.d(TAG, "Next output file not supported on this API level, relying on chunk rotation")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set next output file", e)
        }
    }
    
    private fun enqueueTerminationWorker() {
        if (sessionId <= 0L) return
        
        val data = workDataOf(
            TerminationWorker.KEY_SESSION_ID to sessionId,
            TerminationWorker.KEY_FILE_PATH to currentFilePath
        )
        
        val req = OneTimeWorkRequestBuilder<TerminationWorker>()
            .setInputData(data)
            .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
            
        WorkManager.getInstance(this).enqueue(req)
        Log.d(TAG, "Enqueued termination worker for session $sessionId")
    }

    private fun stopRecordingAndSelf() {
        try {
            mediaRecorder?.apply {
                stop()
                reset()
                release()
            }
        } catch (_: Exception) { }
        
        // Save the final chunk if there is one
        val lastPath = currentFilePath
        if (!lastPath.isNullOrEmpty() && sessionId > 0L) {
            serviceScope.launch {
                try {
                    // Calculate actual duration from start time to now
                    val endTime = System.currentTimeMillis()
                    val chunkDuration = endTime - startedAt
                    
                    // Insert the final chunk
                    val chunkId = db.audioChunkDao().insert(
                        AudioChunkEntity(
                            sessionId = sessionId,
                            indexInSession = currentChunkIndex,
                            filePath = lastPath,
                            durationMs = chunkDuration,
                            status = ChunkStatus.PENDING
                        )
                    )
                    
                    // Enqueue transcription for the final chunk
                    enqueueTranscription(lastPath, chunkId)
                    
                    // Close the session
                    db.sessionDao().closeSession(sessionId, endTime, RecordingStatus.STOPPED)
                } catch (e: Exception) {
                    Log.e("TwinMind", "Failed to save final chunk", e)
                }
            }
        } else if (sessionId > 0L) {
            // Just close the session if no final chunk
            serviceScope.launch {
                try { 
                    db.sessionDao().closeSession(sessionId, System.currentTimeMillis(), RecordingStatus.STOPPED) 
                } catch (_: Exception) {}
            }
        }
        
        mediaRecorder = null
        rotateJob?.cancel()
        stopSilenceDetection()
        stopForeground(true)
        stopSelf()
    }
    
    private fun pauseRecording(reason: String) {
        try {
            if (recorderState == RecorderState.RECORDING) {
                Log.d(TAG, "Pausing recording, current state: $recorderState")
                mediaRecorder?.pause()
                recorderState = RecorderState.PAUSED
                isRecordingPaused = true
                Log.d(TAG, "Recording paused, new state: $recorderState")
            } else {
                Log.w(TAG, "Cannot pause recording - recorder not in RECORDING state (current state: $recorderState)")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pause recording", e)
        }
        
        val pauseReason = if (reason.isNotEmpty()) "Paused - $reason" else "Paused"
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildBaseNotification(pauseReason))
        
        rotateJob?.cancel()
        stopSilenceDetection()
        
        if (sessionId > 0L) {
            serviceScope.launch {
                try { db.sessionDao().updateStatus(sessionId, RecordingStatus.PAUSED) } catch (_: Exception) {}
            }
        }
    }
    
    private fun resumeRecording() {
        try {
            if (recorderState == RecorderState.PAUSED) {
                Log.d(TAG, "Resuming recording, current state: $recorderState")
                mediaRecorder?.resume()
                recorderState = RecorderState.RECORDING
                isRecordingPaused = false
                Log.d(TAG, "Recording resumed, new state: $recorderState")
            } else {
                Log.w(TAG, "Cannot resume recording - recorder not in PAUSED state (current state: $recorderState)")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to resume recording", e)
        }
        
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildBaseNotification("Recording..."))
        
        // Get the session directory from the current file path
        val currentPath = currentFilePath
        val sessionDir = if (currentPath != null) {
            File(currentPath).parentFile
        } else {
            // Fallback to base directory if no current path
            getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir
        }
        
        scheduleRotation(sessionDir ?: (getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir))
        startSilenceDetection()
        
        if (sessionId > 0L) {
            serviceScope.launch {
                try { db.sessionDao().updateStatus(sessionId, RecordingStatus.RECORDING) } catch (_: Exception) {}
            }
        }
    }

    // Phone state listener setup
    private fun setupPhoneStateListener() {
        telephonyManager = getSystemService(TELEPHONY_SERVICE) as? TelephonyManager
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // For Android 12+, we need runtime permission to read phone state
            val hasPermission = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
            if (!hasPermission) {
                Log.w(TAG, "Missing READ_PHONE_STATE permission, can't monitor calls")
                return
            }
        }
        
        phoneStateListener = object : PhoneStateListener() {
            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                when (state) {
                    TelephonyManager.CALL_STATE_RINGING, TelephonyManager.CALL_STATE_OFFHOOK -> {
                        if (mediaRecorder != null && !isRecordingPaused) {
                            Log.d(TAG, "Phone call detected, pausing recording")
                            pauseRecording("Phone call")
                            isRecordingPaused = true
                        }
                    }
                    TelephonyManager.CALL_STATE_IDLE -> {
                        if (isRecordingPaused) {
                            Log.d(TAG, "Phone call ended, resuming recording")
                            resumeRecording()
                            isRecordingPaused = false
                        }
                    }
                }
            }
        }
        
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                telephonyManager?.registerTelephonyCallback(
                    mainExecutor,
                    object : android.telephony.TelephonyCallback(), android.telephony.TelephonyCallback.CallStateListener {
                        override fun onCallStateChanged(state: Int) {
                            when (state) {
                                TelephonyManager.CALL_STATE_RINGING, TelephonyManager.CALL_STATE_OFFHOOK -> {
                                    if (mediaRecorder != null && !isRecordingPaused) {
                                        Log.d(TAG, "Phone call detected, pausing recording")
                                        pauseRecording("Phone call")
                                        isRecordingPaused = true
                                    }
                                }
                                TelephonyManager.CALL_STATE_IDLE -> {
                                    if (isRecordingPaused) {
                                        Log.d(TAG, "Phone call ended, resuming recording")
                                        resumeRecording()
                                        isRecordingPaused = false
                                    }
                                }
                            }
                        }
                    }
                )
            } else {
                @Suppress("DEPRECATION")
                telephonyManager?.listen(phoneStateListener, PhoneStateListener.LISTEN_CALL_STATE)
            }
            Log.d(TAG, "Phone state listener registered")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register phone state listener", e)
        }
    }
    
    private fun unregisterPhoneStateListener() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Modern way to unregister callback
                // No explicit unregister needed as it's bound to the executor lifecycle
            } else {
                @Suppress("DEPRECATION")
                telephonyManager?.listen(phoneStateListener, PhoneStateListener.LISTEN_NONE)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to unregister phone state listener", e)
        }
    }
    
    // Audio focus listener setup
    private fun setupAudioFocusListener() {
        audioManager = getSystemService(AUDIO_SERVICE) as? AudioManager
        
        val afChangeListener = OnAudioFocusChangeListener { focusChange ->
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    if (mediaRecorder != null && !isRecordingPaused) {
                        Log.d(TAG, "Audio focus lost, pausing recording")
                        pauseRecording("Audio focus lost")
                        isRecordingPaused = true
                    }
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (isRecordingPaused) {
                        Log.d(TAG, "Audio focus regained, resuming recording")
                        resumeRecording()
                        isRecordingPaused = false
                    }
                }
            }
        }
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val playbackAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
                
            audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(playbackAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(afChangeListener)
                .build()
                
            audioManager?.requestAudioFocus(audioFocusRequest!!);
        } else {
            @Suppress("DEPRECATION")
            audioManager?.requestAudioFocus(afChangeListener, 
                AudioManager.STREAM_MUSIC, 
                AudioManager.AUDIOFOCUS_GAIN)
        }
    }
    
    private fun unregisterAudioFocusListener() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager?.abandonAudioFocus(null)
        }
    }
    
    // Headset plug listener setup
    private fun setupHeadsetPlugListener() {
        headsetReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_HEADSET_PLUG) {
                    val state = intent.getIntExtra("state", -1)
                    val name = intent.getStringExtra("name") ?: "headset"
                    
                    when (state) {
                        0 -> {
                            // Headset unplugged
                            Log.d(TAG, "$name unplugged, continuing recording")
                            val nm = getSystemService(NotificationManager::class.java)
                            nm.notify(NOTIFICATION_ID, buildBaseNotification("$name unplugged, continuing recording"))
                        }
                        1 -> {
                            // Headset plugged in
                            Log.d(TAG, "$name plugged in, continuing recording")
                            val nm = getSystemService(NotificationManager::class.java)
                            nm.notify(NOTIFICATION_ID, buildBaseNotification("$name plugged in, continuing recording"))
                        }
                    }
                } else if (intent.action == AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) {
                    val state = intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1)
                    
                    when (state) {
                        AudioManager.SCO_AUDIO_STATE_CONNECTED -> {
                            Log.d(TAG, "Bluetooth headset connected, continuing recording")
                            val nm = getSystemService(NotificationManager::class.java)
                            nm.notify(NOTIFICATION_ID, buildBaseNotification("Bluetooth headset connected"))
                        }
                        AudioManager.SCO_AUDIO_STATE_DISCONNECTED -> {
                            Log.d(TAG, "Bluetooth headset disconnected, continuing recording")
                            val nm = getSystemService(NotificationManager::class.java)
                            nm.notify(NOTIFICATION_ID, buildBaseNotification("Bluetooth headset disconnected"))
                        }
                    }
                }
            }
        }
        
        // Register for headset plug/unplug events
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_HEADSET_PLUG)
            addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
        }
        registerReceiver(headsetReceiver, filter)
    }
    
    private fun unregisterHeadsetPlugListener() {
        try {
            headsetReceiver?.let { unregisterReceiver(it) }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to unregister headset receiver", e)
        }
    }
    
    // Start silent audio detection
    private fun startSilenceDetection() {
        silenceDetectionJob?.cancel()
        silenceStartTime = 0L
        
        silenceDetectionJob = serviceScope.launch {
            while (mediaRecorder != null && !isRecordingPaused) {
                try {
                    // Get max amplitude (only works on some devices)
                    val amplitude = mediaRecorder?.maxAmplitude ?: 0
                    
                    // Check if audio is silent (very low amplitude)
                    if (amplitude < SILENCE_AMPLITUDE_THRESHOLD) {
                        if (silenceStartTime == 0L) {
                            silenceStartTime = System.currentTimeMillis()
                        } else if (System.currentTimeMillis() - silenceStartTime > SILENCE_DURATION_THRESHOLD) {
                            // Silent for too long, show warning
                            Log.d(TAG, "No audio detected for 10+ seconds")
                            val nm = getSystemService(NotificationManager::class.java)
                            nm.notify(NOTIFICATION_ID, buildBaseNotification("No audio detected - Check microphone"))
                            
                            // Reset so we don't spam notifications
                            silenceStartTime = System.currentTimeMillis()
                        }
                    } else {
                        // Reset silence timer if we detect sound
                        silenceStartTime = 0L
                    }
                    
                    lastAmplitude = amplitude
                } catch (e: Exception) {
                    Log.e(TAG, "Error in silence detection", e)
                }
                
                delay(1000) // Check every second
            }
        }
    }
    
    private fun stopSilenceDetection() {
        silenceDetectionJob?.cancel()
        silenceDetectionJob = null
    }
    
    // Check available storage before recording
    private fun checkStorage(): Boolean {
        val baseDir = getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir
        val stat = android.os.StatFs(baseDir.path)
        val availableBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) {
            stat.availableBytes
        } else {
            @Suppress("DEPRECATION")
            stat.availableBlocks.toLong() * stat.blockSize.toLong()
        }
        
        // Require at least 50MB free space
        val minimumRequiredBytes = 50L * 1024L * 1024L
        val hasEnoughSpace = availableBytes > minimumRequiredBytes
        
        if (!hasEnoughSpace) {
            Log.e(TAG, "Low storage: only ${availableBytes / (1024 * 1024)}MB available")
        }
        
        return hasEnoughSpace
    }
    
    override fun onDestroy() {
        super.onDestroy()
        unregisterPhoneStateListener()
        unregisterAudioFocusListener()
        unregisterHeadsetPlugListener()
        stopSilenceDetection()
    }
    
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        
        Log.d(TAG, "Task removed, handling process death recovery")
        
        // If we're recording, enqueue a worker to handle termination
        if (mediaRecorder != null && sessionId > 0L) {
            Log.d(TAG, "Recording in progress during task removal, enqueueing termination worker")
            enqueueTerminationWorker()
        }
    }
    
    companion object {
        private const val TAG = "RecordingService"
        private const val CHANNEL_ID = "recording_channel"
        private const val NOTIFICATION_ID = 1001
        private const val SILENCE_AMPLITUDE_THRESHOLD = 100 // Threshold for silent audio
        private const val SILENCE_DURATION_THRESHOLD = 10000L // 10 seconds
        private const val MAX_FILE_SIZE = 100 * 1024 * 1024L // 100MB per chunk
        private const val MAX_DURATION = 30 * 60 * 1000 // 30 minutes per chunk
        
        const val ACTION_START = "com.example.twinmind.action.START"
        const val ACTION_STOP = "com.example.twinmind.action.STOP"
        const val ACTION_PAUSE = "com.example.twinmind.action.PAUSE"
        const val ACTION_RESUME = "com.example.twinmind.action.RESUME"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_PAUSE_REASON = "pause_reason"
    }
}

package com.example.twinmind.repository

import android.content.Context
import android.media.MediaPlayer
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class PlaybackState {
    IDLE,
    PLAYING,
    PAUSED,
    COMPLETED,
    ERROR
}

@Singleton
class PlaybackRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val mediaPlayer = MediaPlayer()
    private val scope = CoroutineScope(Dispatchers.Main)
    
    private val _playbackState = MutableStateFlow(PlaybackState.IDLE)
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()
    
    private val _currentPosition = MutableStateFlow(0)
    val currentPosition: StateFlow<Int> = _currentPosition.asStateFlow()
    
    private val _duration = MutableStateFlow(0)
    val duration: StateFlow<Int> = _duration.asStateFlow()
    
    private val _currentChunkIndex = MutableStateFlow(0)
    val currentChunkIndex: StateFlow<Int> = _currentChunkIndex.asStateFlow()
    
    private var filePaths = listOf<String>()
    private var positionUpdateJob: kotlinx.coroutines.Job? = null
    
    init {
        mediaPlayer.setOnCompletionListener {
            _playbackState.value = PlaybackState.COMPLETED
            stopPositionUpdates()
            
            // Auto-play next chunk if available
            if (_currentChunkIndex.value < filePaths.size - 1) {
                scope.launch {
                    playChunk(_currentChunkIndex.value + 1)
                }
            }
        }
        
        mediaPlayer.setOnErrorListener { _, what, extra ->
            Log.e(TAG, "MediaPlayer error: what=$what, extra=$extra")
            _playbackState.value = PlaybackState.ERROR
            stopPositionUpdates()
            true
        }
        
        mediaPlayer.setOnPreparedListener {
            _duration.value = mediaPlayer.duration
        }
    }
    
    fun setChunks(paths: List<String>) {
        Log.d(TAG, "Setting chunks: ${paths.size} files")
        
        // Verify all paths exist
        paths.forEachIndexed { index, path ->
            val file = File(path)
            if (file.exists()) {
                Log.d(TAG, "File $index exists: $path, size: ${file.length()} bytes")
            } else {
                Log.e(TAG, "File $index does not exist: $path")
            }
        }
        
        filePaths = paths
        _currentChunkIndex.value = 0
        resetPlayer()
        
        if (paths.isNotEmpty()) {
            Log.d(TAG, "Ready to play ${paths.size} chunks")
        } else {
            Log.w(TAG, "No chunks to play")
        }
    }
    
    fun playChunk(index: Int) {
        if (index < 0 || index >= filePaths.size) {
            Log.e(TAG, "Invalid chunk index: $index, filePaths.size=${filePaths.size}")
            return
        }
        
        try {
            resetPlayer()
            
            val path = filePaths[index]
            Log.d(TAG, "Attempting to play chunk at path: $path")
            
            val file = File(path)
            
            if (!file.exists()) {
                Log.e(TAG, "File does not exist: $path")
                _playbackState.value = PlaybackState.ERROR
                return
            }
            
            Log.d(TAG, "File exists, size: ${file.length()} bytes")
            
            try {
                mediaPlayer.setDataSource(path)
                Log.d(TAG, "setDataSource successful")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to set data source", e)
                _playbackState.value = PlaybackState.ERROR
                return
            }
            
            try {
                mediaPlayer.prepare()
                Log.d(TAG, "prepare successful")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to prepare media player", e)
                _playbackState.value = PlaybackState.ERROR
                return
            }
            
            try {
                mediaPlayer.start()
                Log.d(TAG, "start successful")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start media player", e)
                _playbackState.value = PlaybackState.ERROR
                return
            }
            
            _currentChunkIndex.value = index
            _playbackState.value = PlaybackState.PLAYING
            
            startPositionUpdates()
        } catch (e: Exception) {
            Log.e(TAG, "Error playing chunk", e)
            _playbackState.value = PlaybackState.ERROR
        }
    }
    
    fun play() {
        if (_playbackState.value == PlaybackState.PAUSED) {
            mediaPlayer.start()
            _playbackState.value = PlaybackState.PLAYING
            startPositionUpdates()
        } else if (_playbackState.value == PlaybackState.IDLE || _playbackState.value == PlaybackState.COMPLETED) {
            playChunk(_currentChunkIndex.value)
        }
    }
    
    fun pause() {
        if (_playbackState.value == PlaybackState.PLAYING) {
            mediaPlayer.pause()
            _playbackState.value = PlaybackState.PAUSED
            stopPositionUpdates()
        }
    }
    
    fun stop() {
        resetPlayer()
    }
    
    fun seekTo(position: Int) {
        mediaPlayer.seekTo(position)
        _currentPosition.value = position
    }
    
    private fun resetPlayer() {
        mediaPlayer.reset()
        _playbackState.value = PlaybackState.IDLE
        _currentPosition.value = 0
        _duration.value = 0
        stopPositionUpdates()
    }
    
    private fun startPositionUpdates() {
        positionUpdateJob?.cancel()
        positionUpdateJob = scope.launch {
            while (_playbackState.value == PlaybackState.PLAYING) {
                try {
                    _currentPosition.value = mediaPlayer.currentPosition
                } catch (e: Exception) {
                    Log.e(TAG, "Error getting current position", e)
                }
                kotlinx.coroutines.delay(100)
            }
        }
    }
    
    private fun stopPositionUpdates() {
        positionUpdateJob?.cancel()
        positionUpdateJob = null
    }
    
    fun release() {
        mediaPlayer.release()
        stopPositionUpdates()
    }
    
    companion object {
        private const val TAG = "PlaybackRepository"
    }
}

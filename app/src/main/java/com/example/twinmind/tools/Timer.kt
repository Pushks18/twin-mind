package com.example.twinmind.tools

import android.os.Handler
import android.os.Looper

/**
 * A simple timer class that tracks recording duration and notifies a listener
 * at regular intervals.
 */
class Timer(private val listener: OnTimerUpdateListener) {
    
    interface OnTimerUpdateListener {
        fun onTimerUpdate(duration: String)
    }
    
    private var duration: Long = 0
    private val delay: Long = 100 // Update every 100ms
    private var handler: Handler = Handler(Looper.getMainLooper())
    private lateinit var runnable: Runnable
    
    init {
        runnable = Runnable {
            duration += delay
            handler.postDelayed(runnable, delay)
            listener.onTimerUpdate(format())
        }
    }
    
    fun start() {
        handler.postDelayed(runnable, delay)
    }
    
    fun pause() {
        handler.removeCallbacks(runnable)
    }
    
    fun stop() {
        handler.removeCallbacks(runnable)
        duration = 0
        listener.onTimerUpdate("00:00.00")
    }
    
    fun reset() {
        duration = 0
        listener.onTimerUpdate("00:00.00")
    }
    
    fun getDuration(): Long = duration
    
    fun format(): String {
        val milli = duration % 1000
        val seconds = (duration / 1000) % 60
        val minutes = (duration / (1000 * 60)) % 60
        val hours = (duration / (1000 * 60 * 60)) % 24
        
        return if (hours > 0) {
            "%02d:%02d:%02d.%02d".format(hours, minutes, seconds, milli / 10)
        } else {
            "%02d:%02d.%02d".format(minutes, seconds, milli / 10)
        }
    }
}

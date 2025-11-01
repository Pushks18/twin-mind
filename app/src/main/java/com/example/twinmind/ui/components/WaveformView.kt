package com.example.twinmind.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun WaveformView(
    modifier: Modifier = Modifier,
    isRecording: Boolean = false,
    amplitude: Int = 0,
    waveColor: Color = Color(0xFFF4511E) // Orange color similar to the example project
) {
    var amplitudes by remember { mutableStateOf(List(100) { 0f }) }
    
    // Use LaunchedEffect to update amplitudes when recording is active
    androidx.compose.runtime.LaunchedEffect(isRecording, amplitude) {
        if (isRecording) {
            // Generate a new amplitude value based on the provided amplitude
            val normalizedAmplitude = if (amplitude > 0) {
                // Scale the amplitude to a reasonable range (0.1 to 0.8)
                (amplitude.toFloat().coerceIn(0f, 3000f) / 3000f) * 0.7f + 0.1f
            } else {
                // If no amplitude provided, use random values for visual feedback
                Random.nextFloat() * 0.5f + 0.1f // Random amplitude between 0.1 and 0.6
            }
            
            // Update amplitudes list by shifting left and adding new value
            amplitudes = amplitudes.drop(1) + normalizedAmplitude
        }
    }
    
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(120.dp)
    ) {
        val width = size.width
        val height = size.height
        val centerY = height / 2
        
        // Draw the waveform
        val path = Path()
        val pointWidth = width / (amplitudes.size - 1)
        
        amplitudes.forEachIndexed { index, amp ->
            val x = index * pointWidth
            val y = centerY - (amp * centerY)
            
            if (index == 0) {
                path.moveTo(x, y)
            } else {
                path.lineTo(x, y)
            }
        }
        
        // Draw mirrored path for the bottom half
        for (i in amplitudes.size - 1 downTo 0) {
            val x = i * pointWidth
            val y = centerY + (amplitudes[i] * centerY)
            path.lineTo(x, y)
        }
        
        path.close()
        
        // Draw filled waveform
        drawPath(
            path = path,
            color = waveColor.copy(alpha = 0.2f),
        )
        
        // Draw outline
        drawPath(
            path = path,
            color = waveColor,
            style = Stroke(width = 2f)
        )
    }
}

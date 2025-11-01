package com.example.twinmind.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.twinmind.data.db.AppDatabase
import com.example.twinmind.data.entity.SessionEntity
import com.example.twinmind.repository.RecordingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class SessionListItem(
    val id: Long,
    val title: String,
    val startTime: String,
    val duration: String,
    val status: String
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val recordingRepository: RecordingRepository,
    db: AppDatabase
) : ViewModel() {
    
    val sessions: Flow<List<SessionEntity>> = recordingRepository.observeSessions()
    
    val sessionItems: StateFlow<List<SessionListItem>> = sessions.map { sessions ->
        sessions.map { session ->
            val startTime = java.text.SimpleDateFormat("MMM dd, yyyy HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(session.startedAt))
            
            val duration = if (session.endedAt != null) {
                val durationMs = session.endedAt - session.startedAt
                val minutes = durationMs / 60000
                val seconds = (durationMs / 1000) % 60
                String.format("%d:%02d", minutes, seconds)
            } else {
                "In progress"
            }
            
            SessionListItem(
                id = session.id,
                title = session.title,
                startTime = startTime,
                duration = duration,
                status = session.status.toString()
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )
}
package com.example.twinmind.ui.screens

import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.twinmind.data.entity.RecordingStatus
import com.example.twinmind.viewmodel.DashboardViewModel
import com.example.twinmind.viewmodel.RecordingViewModel
import com.example.twinmind.viewmodel.SessionListItem
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    onOpenSession: (Long) -> Unit,
    onOpenRecording: () -> Unit,
    dashboardViewModel: DashboardViewModel = hiltViewModel(),
    recordingViewModel: RecordingViewModel = hiltViewModel()
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    
    var hasMic by remember { mutableStateOf(false) }
    var hasNotif by remember { mutableStateOf(Build.VERSION.SDK_INT < 33) }
    
    val sessionItems by dashboardViewModel.sessionItems.collectAsState()
    val recordingState by recordingViewModel.uiState.collectAsState()
    
    val requestAudio = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMic = granted
        if (!granted) scope.launch { snackbarHostState.showSnackbar("Microphone permission required") }
    }
    
    val requestNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasNotif = granted || Build.VERSION.SDK_INT < 33
        if (!hasNotif && Build.VERSION.SDK_INT >= 33) scope.launch { 
            snackbarHostState.showSnackbar("Notification permission required") 
        }
    }
    
    // Check permissions
    DisposableEffect(Unit) {
        hasMic = ContextCompat.checkSelfPermission(
            context, 
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        
        hasNotif = if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else true
        
        if (!hasMic) requestAudio.launch(android.Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && !hasNotif) {
            requestNotif.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        
        onDispose { }
    }
    
    Scaffold(
        topBar = { TopAppBar(title = { Text("TwinMind") }) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (!hasMic || !hasNotif) {
                        scope.launch { 
                            snackbarHostState.showSnackbar("Permissions required for recording")
                        }
                        return@FloatingActionButton
                    }
                    
                    if (recordingState.isRecording) {
                        onOpenRecording()
                    } else {
                        recordingViewModel.startRecording()
                        onOpenRecording()
                    }
                }
            ) {
                Icon(
                    if (recordingState.isRecording) Icons.Default.Mic else Icons.Default.Add,
                    contentDescription = if (recordingState.isRecording) "View Recording" else "New Recording"
                )
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { padding ->
        if (sessionItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text("No recordings yet. Tap + to start recording.")
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 16.dp)
            ) {
                items(sessionItems) { session ->
                    SessionCard(
                        session = session,
                        onClick = { onOpenSession(session.id) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionCard(
    session: SessionListItem,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = session.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            
            Spacer(modifier = Modifier.height(4.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = session.startTime,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
                
                Text(
                    text = session.duration,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
            }
            
            Spacer(modifier = Modifier.height(4.dp))
            
            val statusColor = when (session.status) {
                RecordingStatus.RECORDING.toString() -> MaterialTheme.colorScheme.primary
                RecordingStatus.PAUSED.toString() -> MaterialTheme.colorScheme.error
                RecordingStatus.ERROR.toString() -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            }
            
            Text(
                text = session.status,
                style = MaterialTheme.typography.bodySmall,
                color = statusColor
            )
        }
    }
}
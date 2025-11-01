package com.example.twinmind.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.twinmind.viewmodel.MainViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.collectAsState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionScreen(onBack: () -> Unit, onOpenQuestion: (String) -> Unit, viewModel: MainViewModel = viewModel()) {
    var selectedTab by remember { mutableStateOf(0) }
    val tabs = listOf("Searches", "Notes", "Transcript")
    val questions by viewModel.questions.collectAsState()
    // TODO: show live transcript list bound to Room

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Untitled") })
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = selectedTab) {
                tabs.forEachIndexed { index, title ->
                    Tab(selected = selectedTab == index, onClick = { selectedTab = index }, text = { Text(title) })
                }
            }
            when (selectedTab) {
                0 -> SearchesTab(questions = questions, onOpenQuestion)
                1 -> NotesTab()
                2 -> TranscriptTab()
            }
        }
    }
}

@Composable
private fun SearchesTab(questions: List<com.example.twinmind.viewmodel.Question>, onOpenQuestion: (String) -> Unit) {
    if (questions.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Ask something, then pull to refresh")
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            questions.forEach { q ->
                ElevatedCard(onClick = { onOpenQuestion(q.id) }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(q.text, modifier = Modifier.padding(16.dp))
                }
            }
        }
    }
}

@Composable
private fun NotesTab() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Notes coming soon") }
}

@Composable
private fun TranscriptTab() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Transcript streaming placeholder") }
}



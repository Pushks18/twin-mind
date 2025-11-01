package com.example.twinmind.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuestionDetailScreen(questionId: String, onBack: () -> Unit) {
    var text by remember { mutableStateOf("") }
    // Placeholder streaming effect
    LaunchedEffect(questionId) {
        val response = "TwinMind is thinking about question $questionId...".chunked(5)
        text = ""
        response.forEach {
            text += it
            kotlinx.coroutines.delay(80)
        }
    }
    Scaffold(topBar = { TopAppBar(title = { Text("Answer") }) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            Text(text.ifEmpty { "Generating answer..." }, modifier = Modifier.padding(16.dp))
        }
    }
}



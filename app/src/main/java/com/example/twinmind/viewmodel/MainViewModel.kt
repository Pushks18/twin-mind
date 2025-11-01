package com.example.twinmind.viewmodel

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Question(val id: String, val text: String)

class MainViewModel : ViewModel() {
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _questions = MutableStateFlow<List<Question>>(emptyList())
    val questions: StateFlow<List<Question>> = _questions.asStateFlow()

    fun setRecording(isOn: Boolean) { _isRecording.value = isOn }

    fun addQuestion(text: String) {
        val q = Question(System.currentTimeMillis().toString(), text)
        _questions.value = listOf(q) + _questions.value
    }
}



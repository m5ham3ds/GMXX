package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.ChatMessage
import com.example.data.ChatRepository
import com.example.data.ChatSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getDatabase(application)
    private val repository = ChatRepository(database.chatDao)

    val sessions: StateFlow<List<ChatSession>> = repository.allSessions
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _currentSessionId = MutableStateFlow<String?>(null)
    val currentSessionId: StateFlow<String?> = _currentSessionId.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<ChatMessage>> = _currentSessionId
        .flatMapLatest { sessionId ->
            if (sessionId == null) {
                flowOf(emptyList())
            } else {
                repository.getMessagesForSession(sessionId)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Configuration Settings
    private val _systemInstruction = MutableStateFlow("You are Nova, an advanced, highly intellectual, and empathetic AI Companion. Seek to give insightful, beautifully structured responses.")
    val systemInstruction: StateFlow<String> = _systemInstruction.asStateFlow()

    private val _temperature = MutableStateFlow(0.7f)
    val temperature: StateFlow<Float> = _temperature.asStateFlow()

    private val _selectedModel = MutableStateFlow("gemini-3.5-flash")
    val selectedModel: StateFlow<String> = _selectedModel.asStateFlow()

    private val _isSidebarOpen = MutableStateFlow(false)
    val isSidebarOpen: StateFlow<Boolean> = _isSidebarOpen.asStateFlow()

    init {
        // Auto-select the first session if it exists on startup
        viewModelScope.launch {
            repository.allSessions.collect { list ->
                if (_currentSessionId.value == null && list.isNotEmpty()) {
                    _currentSessionId.value = list.first().id
                }
            }
        }
    }

    fun selectSession(sessionId: String) {
        _currentSessionId.value = sessionId
        _isSidebarOpen.value = false
    }

    fun toggleSidebar() {
        _isSidebarOpen.value = !_isSidebarOpen.value
    }

    fun setSidebarOpen(open: Boolean) {
        _isSidebarOpen.value = open
    }

    fun createNewSession(title: String = "New Conversation") {
        viewModelScope.launch {
            val newSession = repository.createNewSession(title)
            _currentSessionId.value = newSession.id
            _isSidebarOpen.value = false
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            repository.deleteSession(sessionId)
            if (_currentSessionId.value == sessionId) {
                _currentSessionId.value = null
            }
        }
    }

    fun clearActiveChat() {
        val sessionId = _currentSessionId.value ?: return
        viewModelScope.launch {
            repository.clearSessionChat(sessionId)
        }
    }

    fun setSystemInstruction(instruction: String) {
        _systemInstruction.value = instruction
    }

    fun setTemperature(temp: Float) {
        _temperature.value = temp
    }

    fun setSelectedModel(model: String) {
        _selectedModel.value = model
    }

    fun sendMessage(text: String) {
        val sessionId = _currentSessionId.value
        viewModelScope.launch {
            val activeSessionId = if (sessionId == null) {
                // If there's no active session, create one automatically
                val title = if (text.length > 25) text.take(22) + "..." else text
                val newSession = repository.createNewSession(title)
                _currentSessionId.value = newSession.id
                newSession.id
            } else {
                sessionId
            }

            // Trigger the outbound request in the background
            repository.sendMessage(
                sessionId = activeSessionId,
                userText = text,
                systemInstructionText = _systemInstruction.value,
                temperature = _temperature.value,
                modelName = _selectedModel.value
            )
        }
    }
}

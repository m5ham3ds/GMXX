package com.example.data

import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class ChatRepository(private val chatDao: ChatDao) {

    val allSessions: Flow<List<ChatSession>> = chatDao.getAllSessionsFlow()

    fun getMessagesForSession(sessionId: String): Flow<List<ChatMessage>> {
        return chatDao.getMessagesForSessionFlow(sessionId)
    }

    suspend fun createNewSession(title: String): ChatSession {
        val session = ChatSession(
            id = UUID.randomUUID().toString(),
            title = title,
            createdAt = System.currentTimeMillis()
        )
        chatDao.insertSession(session)
        return session
    }

    suspend fun deleteSession(sessionId: String) {
        chatDao.deleteSessionById(sessionId)
    }

    suspend fun clearSessionChat(sessionId: String) {
        chatDao.clearMessagesForSession(sessionId)
    }

    suspend fun sendMessage(
        sessionId: String,
        userText: String,
        systemInstructionText: String? = null,
        temperature: Float = 0.7f,
        modelName: String = "gemini-3.5-flash"
    ) {
        // 1. Store the user's message locally
        val userMessageId = UUID.randomUUID().toString()
        val userMessage = ChatMessage(
            id = userMessageId,
            sessionId = sessionId,
            role = "user",
            text = userText,
            createdAt = System.currentTimeMillis()
        )
        chatDao.insertMessage(userMessage)

        // 2. Insert a temporary pending model response message to show typing/thinking UI state
        val pendingMessageId = UUID.randomUUID().toString()
        val pendingMessage = ChatMessage(
            id = pendingMessageId,
            sessionId = sessionId,
            role = "model",
            text = "Thinking...",
            createdAt = System.currentTimeMillis() + 10, // Ensure it sits after the user message
            isPending = true
        )
        chatDao.insertMessage(pendingMessage)

        // 3. Select existing messages (filtered and ordered chronologically) to build the request context
        val previousDbMessages = chatDao.getMessagesForSession(sessionId)
            .filter { !it.isPending && !it.isError }

        val contents = previousDbMessages.map { msg ->
            GeminiContent(
                role = if (msg.role == "model") "model" else "user",
                parts = listOf(GeminiPart(text = msg.text))
            )
        }

        // 4. Set up system instruction context if provided
        val systemInstruction = if (!systemInstructionText.isNullOrBlank()) {
            GeminiContent(parts = listOf(GeminiPart(text = systemInstructionText)))
        } else {
            null
        }

        val request = GeminiRequest(
            contents = contents,
            systemInstruction = systemInstruction,
            generationConfig = GeminiGenerationConfig(
                temperature = temperature,
                maxOutputTokens = 2048
            )
        )

        val apiKey = BuildConfig.GEMINI_API_KEY

        if (apiKey.isBlank() || apiKey == "MY_GEMINI_API_KEY") {
            // Decouple immediately with API missing error
            val errorMsg = ChatMessage(
                id = pendingMessageId,
                sessionId = sessionId,
                role = "model",
                text = "API Key is missing or unresolved. Please configure GEMINI_API_KEY in AI Studio's Secrets Manager.",
                createdAt = System.currentTimeMillis() + 20,
                isPending = false,
                isError = true
            )
            chatDao.insertMessage(errorMsg)
            return
        }

        try {
            val response = RetrofitClient.service.generateContent(modelName, apiKey, request)
            val responseText = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text

            if (responseText != null) {
                // Success: replace the temporary pending message with the generated text
                val finalMessage = ChatMessage(
                    id = pendingMessageId,
                    sessionId = sessionId,
                    role = "model",
                    text = responseText,
                    createdAt = System.currentTimeMillis() + 30,
                    isPending = false,
                    isError = false
                )
                chatDao.insertMessage(finalMessage)
            } else {
                val errorMessage = response.error?.message ?: "Got an empty response from Gemini."
                val errorMsg = ChatMessage(
                    id = pendingMessageId,
                    sessionId = sessionId,
                    role = "model",
                    text = "API Error: $errorMessage",
                    createdAt = System.currentTimeMillis() + 30,
                    isPending = false,
                    isError = true
                )
                chatDao.insertMessage(errorMsg)
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Failed to call Gemini API", e)
            val errorMsg = ChatMessage(
                id = pendingMessageId,
                sessionId = sessionId,
                role = "model",
                text = "Connection Error: ${e.localizedMessage ?: "Please check your network connection."}",
                createdAt = System.currentTimeMillis() + 30,
                isPending = false,
                isError = true
            )
            chatDao.insertMessage(errorMsg)
        }
    }
}

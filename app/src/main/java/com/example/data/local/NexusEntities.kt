package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class ProviderProtocol {
    GEMINI_API,
    OPENAI_COMPATIBLE,
    ANTHROPIC_MESSAGES
}

@Entity(tableName = "ai_providers")
data class AiProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val badge: String,
    val baseUrl: String,
    val defaultModel: String,
    val availableModelsCsv: String,
    val protocol: String, // ProviderProtocol.name
    val apiKey: String = "",
    val isCustom: Boolean = false,
    val isBuiltInGemini: Boolean = false,
    val supportsVision: Boolean = true,
    val supportsThinking: Boolean = true,
    val latencyHintMs: Int = 280,
    val requestCount: Int = 0
)

@Entity(tableName = "chat_sessions")
data class ChatSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val workspaceName: String,
    val lastPreview: String = "",
    val messageCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long = 1L,
    val workspaceName: String,
    val role: String, // "user" | "assistant" | "system"
    val content: String,
    val thinkingTrace: String = "",
    val providerName: String = "",
    val modelName: String = "",
    val toolLogsJson: String = "",
    val webSourcesJson: String = "",
    val attachmentSummary: String = "",
    val isSamplePlaceholder: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "connectors")
data class ConnectorEntity(
    @PrimaryKey val id: String,
    val name: String,
    val category: String, // "GITHUB" | "MCP_SERVER" | "APP_CONNECTOR"
    val description: String,
    val endpointUrl: String = "",
    val authToken: String = "",
    val configJson: String = "{}",
    val isConnected: Boolean = false,
    val statusText: String = "Not connected",
    val toolsSummary: String = "",
    val lastSyncedAt: Long = 0L
)

@Entity(tableName = "activity_metrics")
data class ActivityMetricEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val eventType: String,
    val title: String,
    val detail: String,
    val providerId: String = "",
    val durationMs: Long = 0L,
    val isSuccess: Boolean = true,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "terminal_history")
data class TerminalHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val distroId: String,
    val command: String,
    val output: String,
    val exitCode: Int,
    val cwd: String,
    val timestamp: Long = System.currentTimeMillis()
)

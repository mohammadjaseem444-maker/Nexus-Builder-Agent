package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface NexusDao {
    // Providers
    @Query("SELECT * FROM ai_providers ORDER BY isBuiltInGemini DESC, isCustom ASC, name ASC")
    fun observeProviders(): Flow<List<AiProviderEntity>>

    @Query("SELECT * FROM ai_providers WHERE id = :id LIMIT 1")
    suspend fun getProviderById(id: String): AiProviderEntity?

    @Query("SELECT COUNT(*) FROM ai_providers")
    suspend fun getProviderCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProvider(provider: AiProviderEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertProvidersIgnore(providers: List<AiProviderEntity>)

    @Query("UPDATE ai_providers SET requestCount = requestCount + 1 WHERE id = :id")
    suspend fun incrementProviderRequests(id: String)

    @Query("DELETE FROM ai_providers WHERE id = :id AND isCustom = 1")
    suspend fun deleteCustomProvider(id: String)

    // Chat Sessions
    @Query("SELECT * FROM chat_sessions ORDER BY updatedAt DESC, id DESC")
    fun observeChatSessions(): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getChatSession(sessionId: Long): ChatSessionEntity?

    @Query("SELECT * FROM chat_sessions ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getLatestChatSession(): ChatSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChatSession(session: ChatSessionEntity): Long

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteChatSession(sessionId: Long)

    // Chat Messages (per session)
    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, id ASC")
    fun observeChatMessagesBySession(sessionId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp DESC, id DESC LIMIT :limit")
    suspend fun getRecentMessagesBySession(sessionId: Long, limit: Int): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChatMessage(message: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId")
    suspend fun clearChatForSession(sessionId: Long)

    // Connectors & MCP Servers
    @Query("SELECT * FROM connectors ORDER BY isConnected DESC, category ASC, name ASC")
    fun observeConnectors(): Flow<List<ConnectorEntity>>

    @Query("SELECT * FROM connectors WHERE id = :id LIMIT 1")
    suspend fun getConnectorById(id: String): ConnectorEntity?

    @Query("SELECT COUNT(*) FROM connectors")
    suspend fun getConnectorCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConnector(connector: ConnectorEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertConnectorsIgnore(connectors: List<ConnectorEntity>)

    @Query("DELETE FROM connectors WHERE id = :id")
    suspend fun deleteConnector(id: String)

    // Activity Metrics
    @Query("SELECT * FROM activity_metrics ORDER BY timestamp DESC LIMIT 120")
    fun observeRecentActivity(): Flow<List<ActivityMetricEntity>>

    @Query("SELECT COUNT(*) FROM activity_metrics WHERE eventType = :eventType")
    fun observeEventCount(eventType: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertActivity(metric: ActivityMetricEntity)

    @Query("DELETE FROM activity_metrics")
    suspend fun clearActivities()

    // Terminal History
    @Query("SELECT * FROM terminal_history ORDER BY id DESC LIMIT 120")
    fun observeTerminalHistory(): Flow<List<TerminalHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTerminalEntry(entry: TerminalHistoryEntity)

    @Query("DELETE FROM terminal_history")
    suspend fun clearTerminalHistory()
}

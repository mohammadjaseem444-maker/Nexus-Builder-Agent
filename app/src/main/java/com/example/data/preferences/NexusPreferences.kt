package com.example.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.nexusDataStore by preferencesDataStore(name = "nexus_settings")

data class NexusSettings(
    val activeWorkspace: String = "my-app",
    val activeProviderId: String = "gemini",
    val activeModel: String = "gemini-2.5-flash",
    val activeDistroId: String = "alpine",
    val thinkingModeEnabled: Boolean = true,
    val webSearchEnabled: Boolean = false,
    val alwaysToolsEnabled: Boolean = true,
    val planModeEnabled: Boolean = false,
    val lowRamModeEnabled: Boolean = true,
    val darkThemeEnabled: Boolean = true,
    val buildTargetPreset: String = "Full-Stack SaaS",
    val activeSessionId: Long = 1L,
    val githubAutoSyncEnabled: Boolean = false,
    val githubOAuthClientId: String = "",
    val oauthClientIdsJson: String = "{}"
)

class NexusPreferences(private val context: Context) {
    private object Keys {
        val ACTIVE_WORKSPACE = stringPreferencesKey("active_workspace")
        val ACTIVE_PROVIDER_ID = stringPreferencesKey("active_provider_id")
        val ACTIVE_MODEL = stringPreferencesKey("active_model")
        val ACTIVE_DISTRO_ID = stringPreferencesKey("active_distro_id")
        val THINKING_MODE = booleanPreferencesKey("thinking_mode")
        val WEB_SEARCH = booleanPreferencesKey("web_search")
        val ALWAYS_TOOLS = booleanPreferencesKey("always_tools")
        val PLAN_MODE = booleanPreferencesKey("plan_mode")
        val LOW_RAM_MODE = booleanPreferencesKey("low_ram_mode")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val BUILD_TARGET = stringPreferencesKey("build_target")
        val ACTIVE_SESSION_ID = androidx.datastore.preferences.core.longPreferencesKey("active_session_id")
        val GITHUB_AUTO_SYNC = booleanPreferencesKey("github_auto_sync")
        val GITHUB_OAUTH_CLIENT_ID = stringPreferencesKey("github_oauth_client_id")
        val OAUTH_CLIENT_IDS_JSON = stringPreferencesKey("oauth_client_ids_json")
    }

    val settingsFlow: Flow<NexusSettings> = context.nexusDataStore.data.map { prefs ->
        NexusSettings(
            activeWorkspace = prefs[Keys.ACTIVE_WORKSPACE] ?: "my-app",
            activeProviderId = prefs[Keys.ACTIVE_PROVIDER_ID] ?: "gemini",
            activeModel = prefs[Keys.ACTIVE_MODEL] ?: "gemini-2.5-flash",
            activeDistroId = prefs[Keys.ACTIVE_DISTRO_ID] ?: "alpine",
            thinkingModeEnabled = prefs[Keys.THINKING_MODE] ?: true,
            webSearchEnabled = prefs[Keys.WEB_SEARCH] ?: false,
            alwaysToolsEnabled = prefs[Keys.ALWAYS_TOOLS] ?: true,
            planModeEnabled = prefs[Keys.PLAN_MODE] ?: false,
            lowRamModeEnabled = prefs[Keys.LOW_RAM_MODE] ?: true,
            darkThemeEnabled = prefs[Keys.DARK_THEME] ?: true,
            buildTargetPreset = prefs[Keys.BUILD_TARGET] ?: "Full-Stack SaaS",
            activeSessionId = prefs[Keys.ACTIVE_SESSION_ID] ?: 1L,
            githubAutoSyncEnabled = prefs[Keys.GITHUB_AUTO_SYNC] ?: false,
            githubOAuthClientId = prefs[Keys.GITHUB_OAUTH_CLIENT_ID] ?: "",
            oauthClientIdsJson = prefs[Keys.OAUTH_CLIENT_IDS_JSON] ?: "{}"
        )
    }

    suspend fun setActiveWorkspace(name: String) {
        context.nexusDataStore.edit { it[Keys.ACTIVE_WORKSPACE] = name }
    }

    suspend fun setActiveProvider(providerId: String, model: String) {
        context.nexusDataStore.edit {
            it[Keys.ACTIVE_PROVIDER_ID] = providerId
            it[Keys.ACTIVE_MODEL] = model
        }
    }

    suspend fun setActiveDistro(distroId: String) {
        context.nexusDataStore.edit { it[Keys.ACTIVE_DISTRO_ID] = distroId }
    }

    suspend fun setThinkingMode(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.THINKING_MODE] = enabled }
    }

    suspend fun setWebSearch(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.WEB_SEARCH] = enabled }
    }

    suspend fun setAlwaysTools(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.ALWAYS_TOOLS] = enabled }
    }

    suspend fun setPlanMode(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.PLAN_MODE] = enabled }
    }

    suspend fun setLowRamMode(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.LOW_RAM_MODE] = enabled }
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setBuildTarget(preset: String) {
        context.nexusDataStore.edit { it[Keys.BUILD_TARGET] = preset }
    }

    suspend fun setActiveSessionId(sessionId: Long) {
        context.nexusDataStore.edit { it[Keys.ACTIVE_SESSION_ID] = sessionId }
    }

    suspend fun setGithubAutoSync(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.GITHUB_AUTO_SYNC] = enabled }
    }

    suspend fun setGithubOAuthClientId(clientId: String) {
        context.nexusDataStore.edit { it[Keys.GITHUB_OAUTH_CLIENT_ID] = clientId.trim() }
    }

    suspend fun saveOAuthClientId(connectorId: String, clientId: String) {
        context.nexusDataStore.edit { prefs ->
            val obj = runCatching { org.json.JSONObject(prefs[Keys.OAUTH_CLIENT_IDS_JSON] ?: "{}") }
                .getOrDefault(org.json.JSONObject())
            obj.put(connectorId, clientId.trim())
            prefs[Keys.OAUTH_CLIENT_IDS_JSON] = obj.toString()
        }
    }
}

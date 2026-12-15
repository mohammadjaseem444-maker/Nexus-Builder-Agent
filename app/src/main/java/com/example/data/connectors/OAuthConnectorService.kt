package com.example.data.connectors

import android.util.Base64
import com.example.data.local.ConnectorEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

data class GitHubDeviceCodeInfo(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSec: Int,
    val intervalSec: Int
)

data class OAuthProviderSpec(
    val connectorId: String,
    val displayName: String,
    val authUrl: String,
    val tokenUrl: String,
    val scopes: String,
    val extraParams: Map<String, String> = emptyMap(),
    val clientIdHint: String
)

data class PendingPkceSession(
    val connectorId: String,
    val clientId: String,
    val codeVerifier: String,
    val state: String,
    val redirectUri: String,
    val spec: OAuthProviderSpec
)

class OAuthConnectorService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun startGitHubDeviceFlow(clientId: String): GitHubDeviceCodeInfo = withContext(Dispatchers.IO) {
        val cleanId = clientId.trim()
        require(cleanId.isNotBlank()) { "Enter your GitHub OAuth App Client ID first." }
        val body = FormBody.Builder()
            .add("client_id", cleanId)
            .add("scope", "repo workflow read:user")
            .build()
        val req = Request.Builder()
            .url("https://github.com/login/device/code")
            .header("Accept", "application/json")
            .post(body)
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("GitHub Device Flow error (${resp.code}): ${raw.take(180)}")
            }
            val obj = JSONObject(raw)
            val err = obj.optString("error_description").ifBlank { obj.optString("error") }
            if (err.isNotBlank()) throw IllegalStateException("GitHub OAuth: $err")
            GitHubDeviceCodeInfo(
                deviceCode = obj.getString("device_code"),
                userCode = obj.getString("user_code"),
                verificationUri = obj.optString("verification_uri", "https://github.com/login/device"),
                expiresInSec = obj.optInt("expires_in", 900),
                intervalSec = obj.optInt("interval", 5).coerceAtLeast(5)
            )
        }
    }

    suspend fun pollGitHubDeviceToken(
        clientId: String,
        deviceCode: String,
        intervalSec: Int,
        expiresInSec: Int
    ): String = withContext(Dispatchers.IO) {
        var waitSec = intervalSec.coerceAtLeast(5)
        val deadlineMs = System.currentTimeMillis() + (expiresInSec.coerceAtMost(300) * 1000L)
        while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadlineMs) {
            delay(waitSec * 1000L)
            val body = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("device_code", deviceCode)
                .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                .build()
            val req = Request.Builder()
                .url("https://github.com/login/oauth/access_token")
                .header("Accept", "application/json")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val obj = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
                val token = obj.optString("access_token")
                if (token.isNotBlank()) return@withContext token
                when (obj.optString("error")) {
                    "authorization_pending" -> Unit
                    "slow_down" -> waitSec += 5
                    "expired_token", "access_denied" -> {
                        throw IllegalStateException(obj.optString("error_description", obj.optString("error")))
                    }
                }
            }
        }
        throw IllegalStateException("GitHub authorization timed out. Try again.")
    }

    fun createPkceRequest(connectorId: String, clientId: String): Pair<PendingPkceSession, String> {
        val spec = oauthSpecs[connectorId]
            ?: throw IllegalArgumentException("OAuth PKCE is not configured for $connectorId")
        val cleanClientId = clientId.trim()
        require(cleanClientId.isNotBlank()) { "Enter OAuth Client ID for ${spec.displayName}" }

        val randomBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.encodeToString(randomBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val state = Base64.encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) }, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val redirectUri = REDIRECT_URI

        val params = linkedMapOf(
            "client_id" to cleanClientId,
            "redirect_uri" to redirectUri,
            "response_type" to "code",
            "scope" to spec.scopes,
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
            "state" to state
        ) + spec.extraParams

        val query = params.entries.joinToString("&") { (k, v) ->
            "${java.net.URLEncoder.encode(k, "UTF-8")}=${java.net.URLEncoder.encode(v, "UTF-8")}"
        }
        val session = PendingPkceSession(
            connectorId = connectorId,
            clientId = cleanClientId,
            codeVerifier = verifier,
            state = state,
            redirectUri = redirectUri,
            spec = spec
        )
        return session to "${spec.authUrl}?$query"
    }

    suspend fun exchangePkceCode(session: PendingPkceSession, code: String): String = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", session.clientId)
            .add("code", code)
            .add("redirect_uri", session.redirectUri)
            .add("code_verifier", session.codeVerifier)
            .build()
        val req = Request.Builder()
            .url(session.spec.tokenUrl)
            .header("Accept", "application/json")
            .post(form)
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
            if (!resp.isSuccessful) {
                val msg = obj.optString("error_description").ifBlank { obj.optString("error", raw.take(180)) }
                throw IllegalStateException("${session.spec.displayName} token error: $msg")
            }
            val token = obj.optString("access_token")
            require(token.isNotBlank()) { "No access_token returned by ${session.spec.displayName}" }
            token
        }
    }

    suspend fun executeAppAction(
        connector: ConnectorEntity,
        toolName: String,
        argumentsJson: String
    ): String = withContext(Dispatchers.IO) {
        val token = connector.authToken.trim()
        require(token.isNotBlank() || connector.id == "app_webhook") {
            "${connector.name} is missing an access token. Connect it in Providers -> GitHub & MCP."
        }
        val args = runCatching { JSONObject(argumentsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        val action = toolName.lowercase().ifBlank { "status" }

        when (connector.id) {
            "app_gmail" -> when (action) {
                "list_messages", "list_emails", "status" -> {
                    val q = args.optString("q", "")
                    val url = "https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=8" +
                        if (q.isNotBlank()) "&q=${java.net.URLEncoder.encode(q, "UTF-8")}" else ""
                    getJson(url, token)
                }
                "read_message" -> {
                    val id = args.optString("id")
                    require(id.isNotBlank()) { "Provide message 'id'" }
                    getJson("https://gmail.googleapis.com/gmail/v1/users/me/messages/$id?format=metadata", token)
                }
                else -> getJson("https://gmail.googleapis.com/gmail/v1/users/me/profile", token)
            }

            "app_gdrive" -> when (action) {
                "list_files", "status" -> {
                    getJson("https://www.googleapis.com/drive/v3/files?pageSize=12&fields=files(id,name,mimeType,modifiedTime)", token)
                }
                "create_note", "create_file" -> {
                    val title = args.optString("name", "Nexus Note.txt")
                    val content = args.optString("content", "")
                    val meta = JSONObject().apply {
                        put("name", title)
                        put("mimeType", "text/plain")
                    }
                    val boundary = "nexus_${System.currentTimeMillis()}"
                    val bodyStr = buildString {
                        append("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
                        append(meta.toString())
                        append("\r\n--$boundary\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\n")
                        append(content)
                        append("\r\n--$boundary--")
                    }
                    postRaw(
                        "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart",
                        token,
                        bodyStr,
                        "multipart/related; boundary=$boundary"
                    )
                }
                else -> getJson("https://www.googleapis.com/drive/v3/about?fields=user", token)
            }

            "app_gtasks" -> when (action) {
                "list_tasks", "list_notes", "status" -> {
                    getJson("https://tasks.googleapis.com/tasks/v1/lists/@default/tasks?maxResults=20", token)
                }
                "create_task", "create_note" -> {
                    val payload = JSONObject().apply {
                        put("title", args.optString("title", "Nexus Note"))
                        put("notes", args.optString("notes", args.optString("content", "")))
                    }
                    postJson("https://tasks.googleapis.com/tasks/v1/lists/@default/tasks", token, payload)
                }
                else -> getJson("https://tasks.googleapis.com/tasks/v1/users/@me/lists", token)
            }

            "app_gcalendar" -> when (action) {
                "list_events", "status" -> {
                    getJson("https://www.googleapis.com/calendar/v3/calendars/primary/events?maxResults=10&singleEvents=true", token)
                }
                else -> getJson("https://www.googleapis.com/calendar/v3/users/me/calendarList", token)
            }

            "app_canva" -> when (action) {
                "list_designs", "status" -> getJson("https://api.canva.com/rest/v1/designs", token)
                "get_design" -> {
                    val id = args.optString("id")
                    require(id.isNotBlank()) { "Provide design 'id'" }
                    getJson("https://api.canva.com/rest/v1/designs/$id", token)
                }
                "create_design" -> {
                    val payload = JSONObject().apply {
                        put("design_type", JSONObject().apply {
                            put("type", "preset")
                            put("name", args.optString("preset", "presentation"))
                        })
                        put("title", args.optString("title", "Nexus Design"))
                    }
                    postJson("https://api.canva.com/rest/v1/designs", token, payload)
                }
                else -> getJson("https://api.canva.com/rest/v1/users/me", token)
            }

            else -> {
                if (args.length() > 0 && action != "get" && action != "status") {
                    postJson(connector.endpointUrl, token, args)
                } else {
                    getJson(connector.endpointUrl, token)
                }
            }
        }
    }

    private fun getJson(url: String, token: String): String {
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        client.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: ${raw.take(200)}")
            return raw.take(3500)
        }
    }

    private fun postJson(url: String, token: String, payload: JSONObject): String =
        postRaw(url, token, payload.toString(), "application/json; charset=utf-8")

    private fun postRaw(url: String, token: String, rawBody: String, mediaType: String): String {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(rawBody.toRequestBody(mediaType.toMediaType()))
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        client.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: ${raw.take(200)}")
            return raw.take(3500)
        }
    }

    companion object {
        const val REDIRECT_URI = "nexusbuilder://oauth"

        val oauthSpecs: Map<String, OAuthProviderSpec> = mapOf(
            "app_gmail" to OAuthProviderSpec(
                connectorId = "app_gmail",
                displayName = "Gmail",
                authUrl = "https://accounts.google.com/o/oauth2/v2/auth",
                tokenUrl = "https://oauth2.googleapis.com/token",
                scopes = "https://www.googleapis.com/auth/gmail.readonly",
                extraParams = mapOf("access_type" to "offline", "prompt" to "consent"),
                clientIdHint = "Google Android OAuth Client ID (package: com.aistudio.nexusbuilder.kxmzqr)"
            ),
            "app_gdrive" to OAuthProviderSpec(
                connectorId = "app_gdrive",
                displayName = "Google Drive",
                authUrl = "https://accounts.google.com/o/oauth2/v2/auth",
                tokenUrl = "https://oauth2.googleapis.com/token",
                scopes = "https://www.googleapis.com/auth/drive.file https://www.googleapis.com/auth/drive.readonly",
                extraParams = mapOf("access_type" to "offline", "prompt" to "consent"),
                clientIdHint = "Google Android OAuth Client ID"
            ),
            "app_gtasks" to OAuthProviderSpec(
                connectorId = "app_gtasks",
                displayName = "Google Tasks & Notes",
                authUrl = "https://accounts.google.com/o/oauth2/v2/auth",
                tokenUrl = "https://oauth2.googleapis.com/token",
                scopes = "https://www.googleapis.com/auth/tasks",
                extraParams = mapOf("access_type" to "offline", "prompt" to "consent"),
                clientIdHint = "Google Android OAuth Client ID"
            ),
            "app_gcalendar" to OAuthProviderSpec(
                connectorId = "app_gcalendar",
                displayName = "Google Calendar",
                authUrl = "https://accounts.google.com/o/oauth2/v2/auth",
                tokenUrl = "https://oauth2.googleapis.com/token",
                scopes = "https://www.googleapis.com/auth/calendar.readonly",
                extraParams = mapOf("access_type" to "offline", "prompt" to "consent"),
                clientIdHint = "Google Android OAuth Client ID"
            ),
            "app_canva" to OAuthProviderSpec(
                connectorId = "app_canva",
                displayName = "Canva Connect",
                authUrl = "https://www.canva.com/api/oauth/authorize",
                tokenUrl = "https://api.canva.com/rest/v1/oauth/token",
                scopes = "design:meta:read design:content:read design:content:write profile:read",
                clientIdHint = "Canva Connect OAuth Client ID (redirect: nexusbuilder://oauth)"
            )
        )
    }
}

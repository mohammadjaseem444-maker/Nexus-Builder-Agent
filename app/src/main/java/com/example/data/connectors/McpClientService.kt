package com.example.data.connectors

import com.example.data.local.ConnectorEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class McpToolDescriptor(
    val name: String,
    val description: String
)

data class McpProbeResult(
    val serverName: String,
    val tools: List<McpToolDescriptor>
)

class McpClientService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun probeServer(endpointUrl: String, authToken: String): McpProbeResult =
        withContext(Dispatchers.IO) {
            val url = endpointUrl.trim()
            require(url.startsWith("http://") || url.startsWith("https://")) {
                "Enter a valid http:// or https:// endpoint URL."
            }

            // 1. Initialize MCP session (best effort)
            val initPayload = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", 1)
                put("method", "initialize")
                put("params", JSONObject().apply {
                    put("protocolVersion", "2024-11-05")
                    put("capabilities", JSONObject())
                    put("clientInfo", JSONObject().apply {
                        put("name", "NexusBuilder")
                        put("version", "1.2")
                    })
                })
            }

            var serverName = url.substringAfter("://").substringBefore("/")
            runCatching {
                val initResp = postJsonRpc(url, authToken, initPayload)
                val info = initResp.optJSONObject("result")?.optJSONObject("serverInfo")
                if (info != null && info.optString("name").isNotBlank()) {
                    serverName = info.optString("name")
                }
            }

            // 2. Request tools/list
            val listPayload = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", 2)
                put("method", "tools/list")
                put("params", JSONObject())
            }
            val listResp = postJsonRpc(url, authToken, listPayload)
            val errObj = listResp.optJSONObject("error")
            if (errObj != null) {
                throw IllegalStateException("MCP error: ${errObj.optString("message", "Unknown")}")
            }

            val toolsArr = listResp.optJSONObject("result")?.optJSONArray("tools") ?: JSONArray()
            val tools = (0 until toolsArr.length()).mapNotNull { i ->
                val t = toolsArr.optJSONObject(i) ?: return@mapNotNull null
                McpToolDescriptor(
                    name = t.optString("name"),
                    description = t.optString("description")
                )
            }
            McpProbeResult(serverName = serverName, tools = tools)
        }

    suspend fun callTool(
        endpointUrl: String,
        authToken: String,
        toolName: String,
        argumentsJson: String
    ): String = withContext(Dispatchers.IO) {
        val argsObj = runCatching { JSONObject(argumentsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        val payload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", System.currentTimeMillis() % 100000)
            put("method", "tools/call")
            put("params", JSONObject().apply {
                put("name", toolName)
                put("arguments", argsObj)
            })
        }
        val resp = postJsonRpc(endpointUrl.trim(), authToken, payload)
        val err = resp.optJSONObject("error")
        if (err != null) {
            throw IllegalStateException(err.optString("message", "MCP tool call failed"))
        }
        val result = resp.optJSONObject("result") ?: return@withContext resp.toString()
        val contentArr = result.optJSONArray("content")
        if (contentArr != null && contentArr.length() > 0) {
            return@withContext (0 until contentArr.length())
                .mapNotNull { i -> contentArr.optJSONObject(i)?.optString("text") }
                .joinToString("\n")
                .ifBlank { result.toString() }
        }
        result.toString()
    }

    suspend fun pingAppConnector(endpointUrl: String, authToken: String): String =
        withContext(Dispatchers.IO) {
            val url = endpointUrl.trim()
            require(url.startsWith("http://") || url.startsWith("https://")) {
                "Enter a valid http:// or https:// URL."
            }
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "NexusBuilder-Connector/1.2")
            if (authToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${authToken.trim()}")
            }
            client.newCall(reqBuilder.get().build()).execute().use { resp ->
                "HTTP ${resp.code} (${if (resp.isSuccessful) "Reachable" else "Response"})"
            }
        }

    private fun postJsonRpc(url: String, authToken: String, payload: JSONObject): JSONObject {
        val builder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("User-Agent", "NexusBuilder-MCP/1.2")
            .post(payload.toString().toRequestBody(jsonType))
        if (authToken.isNotBlank()) {
            builder.header("Authorization", "Bearer ${authToken.trim()}")
        }
        client.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}: ${raw.take(180)}")
            }
            return extractJsonFromSseOrBody(raw)
        }
    }

    private fun extractJsonFromSseOrBody(raw: String): JSONObject {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) return JSONObject(trimmed)
        // Parse SSE lines ("data: {...}")
        val dataLine = trimmed.lines()
            .lastOrNull { it.startsWith("data:") && it.contains("{") }
            ?.removePrefix("data:")
            ?.trim()
        if (!dataLine.isNullOrBlank()) return JSONObject(dataLine)
        return JSONObject().apply { put("raw", trimmed.take(500)) }
    }

    companion object {
        fun defaultConnectors(): List<ConnectorEntity> = listOf(
            ConnectorEntity(
                id = "github",
                name = "GitHub Connect",
                category = "GITHUB",
                description = "Push projects to GitHub, create repos & track automatic APK builds",
                endpointUrl = "https://api.github.com",
                statusText = "Add GitHub PAT to connect"
            ),
            ConnectorEntity(
                id = "mcp_github",
                name = "GitHub MCP Server",
                category = "MCP_SERVER",
                description = "Remote Model Context Protocol server for GitHub issues, PRs & code search",
                endpointUrl = "https://api.githubcopilot.com/mcp/",
                statusText = "Ready to test & discover tools"
            ),
            ConnectorEntity(
                id = "mcp_context7",
                name = "Context7 Docs MCP",
                category = "MCP_SERVER",
                description = "Up-to-date framework & library docs via MCP JSON-RPC",
                endpointUrl = "https://mcp.context7.com/mcp",
                statusText = "Ready to test & discover tools"
            ),
            ConnectorEntity(
                id = "app_supabase",
                name = "Supabase App Connector",
                category = "APP_CONNECTOR",
                description = "Connect Supabase REST & Auth endpoint for full-stack apps",
                endpointUrl = "https://your-project.supabase.co/rest/v1/",
                statusText = "Configure URL & anon/service key"
            ),
            ConnectorEntity(
                id = "app_webhook",
                name = "Custom Webhook / API App",
                category = "APP_CONNECTOR",
                description = "Connect Vercel, Discord, Slack, n8n or any REST webhook",
                endpointUrl = "https://httpbin.org/get",
                statusText = "Ready to ping & connect"
            )
        )
    }
}

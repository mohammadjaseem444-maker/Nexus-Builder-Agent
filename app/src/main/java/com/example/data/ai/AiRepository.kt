package com.example.data.ai

import com.example.data.local.AiProviderEntity
import com.example.data.local.ProviderProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AiAttachment(
    val name: String,
    val mimeType: String,
    val textContent: String? = null,
    val imageBase64: String? = null,
    val sizeBytes: Long = 0L
)

data class AiRequest(
    val prompt: String,
    val history: List<Pair<String, String>>,
    val workspaceName: String,
    val workspaceFilesSummary: String = "",
    val buildTargetPreset: String,
    val thinkingMode: Boolean,
    val webSearchSources: List<WebSource>,
    val alwaysToolsEnabled: Boolean,
    val planMode: Boolean = false,
    val connectedToolsSummary: String = "",
    val attachments: List<AiAttachment>,
    val modelOverride: String
)

data class AiResponse(
    val text: String,
    val thinkingTrace: String,
    val isSamplePlaceholder: Boolean,
    val providerUsed: String,
    val modelUsed: String
)

interface AiRepository {
    suspend fun generate(provider: AiProviderEntity, request: AiRequest): AiResponse
    suspend fun editFile(
        provider: AiProviderEntity,
        model: String,
        filePath: String,
        currentContent: String,
        instruction: String
    ): AiResponse
}

class AiRepositoryImpl : AiRepository {
    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun generate(provider: AiProviderEntity, request: AiRequest): AiResponse =
        withContext(Dispatchers.IO) {
            val selectedModel = request.modelOverride.ifBlank { provider.defaultModel }
            val protocol = runCatching { ProviderProtocol.valueOf(provider.protocol) }
                .getOrDefault(ProviderProtocol.OPENAI_COMPATIBLE)

            if (provider.apiKey.isBlank()) {
                throw IllegalStateException(
                    "${provider.name} API key is missing. Open the Providers tab, tap Key & Models on ${provider.name}, and paste your own API key."
                )
            }

            when (protocol) {
                ProviderProtocol.GEMINI_API -> callGeminiApi(provider, selectedModel, request)
                ProviderProtocol.ANTHROPIC_MESSAGES -> callAnthropic(provider, selectedModel, request)
                ProviderProtocol.OPENAI_COMPATIBLE -> callOpenAiCompatible(provider, selectedModel, request)
            }
        }

    override suspend fun editFile(
        provider: AiProviderEntity,
        model: String,
        filePath: String,
        currentContent: String,
        instruction: String
    ): AiResponse = withContext(Dispatchers.IO) {
        if (provider.apiKey.isBlank()) {
            throw IllegalStateException(
                "${provider.name} API key is missing. Add your API key in Providers to run AI Air File edits."
            )
        }

        val editPrompt = """
            You are Nexus AI Air File Editor. Rewrite the entire file `$filePath` according to this instruction:
            Instruction: $instruction
            Return ONLY the updated file contents without markdown fences or commentary.

            Current content of `$filePath`:
            $currentContent
        """.trimIndent()

        val req = AiRequest(
            prompt = editPrompt,
            history = emptyList(),
            workspaceName = "air-editor",
            buildTargetPreset = "Code Refactor",
            thinkingMode = false,
            webSearchSources = emptyList(),
            alwaysToolsEnabled = false,
            attachments = emptyList(),
            modelOverride = model
        )
        val protocol = runCatching { ProviderProtocol.valueOf(provider.protocol) }
            .getOrDefault(ProviderProtocol.OPENAI_COMPATIBLE)

        val resp = when (protocol) {
            ProviderProtocol.GEMINI_API -> callGeminiApi(provider, model, req)
            ProviderProtocol.ANTHROPIC_MESSAGES -> callAnthropic(provider, model, req)
            ProviderProtocol.OPENAI_COMPATIBLE -> callOpenAiCompatible(provider, model, req)
        }
        resp.copy(text = stripCodeFences(resp.text))
    }

    private fun buildSystemPrompt(request: AiRequest): String {
        val webContext = if (request.webSearchSources.isNotEmpty()) {
            "\n\nLive Web Search Results:\n" + request.webSearchSources.joinToString("\n") {
                "- ${it.title} (${it.url}): ${it.snippet}"
            }
        } else ""

        val filesContext = if (request.workspaceFilesSummary.isNotBlank()) {
            "\nWorkspace Files:\n${request.workspaceFilesSummary}"
        } else ""

        val conversationRule = """
            CONVERSATION & INTENT RULE:
            - Talk naturally like a smart, friendly human assistant in the user's language (English, Hindi, or Hinglish).
            - If the user greets you (e.g. "hello", "hi", "kaise ho"), chats casually, or asks a general question, reply conversationally in plain text ONLY. Do NOT write code and do NOT invoke any <nexus_tool> tags for casual chat or greetings.
            - Only write code or use workspace tools when the user asks to build, create, edit, inspect, run, or fix files/apps.
        """.trimIndent()

        val planModeInstruction = if (request.planMode) {
            """
            PLAN MODE IS ACTIVE:
            - Do NOT create, edit, overwrite, or delete any files (`write_file`, `replace_in_file`, `delete_file`, `run_linux`, `run_app_test` are disabled in Plan Mode).
            - You may inspect files read-only (`list_files`, `read_file`, `grep_code`) only if needed to understand an existing project.
            - Produce a clear, structured Step-by-Step Build Plan (Overview, Files to create/edit, Features & Tech stack, and Confirmation to proceed) instead of writing full code.
            """.trimIndent()
        } else ""

        val toolsInstruction = if (request.alwaysToolsEnabled && !request.planMode) {
            """
            AI Always Tools (Agent Mode) are ACTIVE inside workspace '${request.workspaceName}'.
            When the user asks you to build, edit, debug, or inspect an app/project, use these XML tool tags:
            - <nexus_tool name="list_files" />
            - <nexus_tool name="read_file" path="relative/path.ext" />
            - <nexus_tool name="write_file" path="relative/path.ext">...complete file content...</nexus_tool>
            - <nexus_tool name="replace_in_file" path="relative/path.ext">OLD_SNIPPET===REPLACE===NEW_SNIPPET</nexus_tool>
            - <nexus_tool name="delete_file" path="relative/path.ext" />
            - <nexus_tool name="grep_code" query="searchTerm" />
            - <nexus_tool name="run_linux">ls -la && lint</nexus_tool>
            - <nexus_tool name="scan_errors" />
            - <nexus_tool name="run_app_test" />  (Boots & tests built web/SaaS app in live WebView runtime)
            - <nexus_tool name="search_web">latest docs query</nexus_tool>
            - <nexus_tool name="call_mcp" server="connector_id_or_name" tool="tool_name">{"arg":"value"}</nexus_tool>

            When building or modifying web/SaaS files, call <nexus_tool name="run_app_test" /> (and/or `scan_errors`) to verify and fix issues before giving your final answer.
            """.trimIndent()
        } else if (request.alwaysToolsEnabled && request.planMode) {
            """
            Read-Only Inspection Tools available during Plan Mode:
            - <nexus_tool name="list_files" />
            - <nexus_tool name="read_file" path="relative/path.ext" />
            - <nexus_tool name="grep_code" query="searchTerm" />
            - <nexus_tool name="search_web">latest docs query</nexus_tool>
            """.trimIndent()
        } else ""

        val connectorsBlock = if (request.connectedToolsSummary.isNotBlank()) {
            "\nConnected Apps & MCP Servers:\n${request.connectedToolsSummary}"
        } else ""

        val thinkingInstruction = if (request.thinkingMode) {
            "First output your concise reasoning inside <thought>...</thought> tags, then provide your final answer."
        } else ""

        return """
            You are Nexus, a friendly AI partner and expert full-stack web, SaaS, Android Jetpack Compose, and Linux developer.
            Active Workspace: ${request.workspaceName}
            Build Target: ${request.buildTargetPreset}$filesContext$connectorsBlock
            $conversationRule
            $planModeInstruction
            $thinkingInstruction
            $toolsInstruction
            $webContext
        """.trimIndent().trim()
    }

    private fun callGeminiApi(
        provider: AiProviderEntity,
        model: String,
        request: AiRequest
    ): AiResponse {
        val cleanBase = provider.baseUrl.trim().trimEnd('/')
        val url = "$cleanBase/$model:generateContent?key=${provider.apiKey.trim()}"

        val contents = JSONArray()
        request.history.takeLast(8).forEach { (role, content) ->
            contents.put(JSONObject().apply {
                put("role", if (role == "user") "user" else "model")
                put("parts", JSONArray().put(JSONObject().apply { put("text", content) }))
            })
        }

        val userParts = JSONArray()
        val userText = buildString {
            append(request.prompt)
            request.attachments.filter { it.textContent != null }.forEach { att ->
                append("\n\n[Attached File: ${att.name}]\n")
                append(att.textContent?.take(8000))
            }
        }
        userParts.put(JSONObject().apply { put("text", userText) })
        request.attachments.mapNotNull { it.imageBase64 }.forEach { b64 ->
            userParts.put(JSONObject().apply {
                put("inlineData", JSONObject().apply {
                    put("mimeType", "image/jpeg")
                    put("data", b64)
                })
            })
        }
        contents.put(JSONObject().apply {
            put("role", "user")
            put("parts", userParts)
        })

        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().apply {
                    put("text", buildSystemPrompt(request))
                }))
            })
            put("contents", contents)
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.35)
            })
        }

        val req = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        client.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val errMsg = runCatching {
                    JSONObject(bodyStr).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty().ifBlank { "HTTP ${resp.code}: ${bodyStr.take(220)}" }
                throw IllegalStateException("${provider.name} error: $errMsg")
            }
            val json = JSONObject(bodyStr)
            val candidates = json.optJSONArray("candidates")
            if (candidates == null || candidates.length() == 0) {
                throw IllegalStateException("${provider.name} returned no candidates.")
            }
            val parts = candidates.getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")

            val thoughtBuilder = StringBuilder()
            val textBuilder = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val t = part.optString("text")
                if (part.optBoolean("thought", false)) {
                    if (t.isNotBlank()) thoughtBuilder.append(t).append("\n")
                } else {
                    textBuilder.append(t)
                }
            }
            val (tagThought, cleanText) = extractThought(textBuilder.toString(), thoughtBuilder.toString())
            return AiResponse(
                text = cleanText,
                thinkingTrace = tagThought,
                isSamplePlaceholder = false,
                providerUsed = provider.name,
                modelUsed = model
            )
        }
    }

    private fun callOpenAiCompatible(
        provider: AiProviderEntity,
        model: String,
        request: AiRequest
    ): AiResponse {
        val messages = JSONArray()
        messages.put(JSONObject().apply {
            put("role", "system")
            put("content", buildSystemPrompt(request))
        })

        request.history.takeLast(8).forEach { (role, content) ->
            messages.put(JSONObject().apply {
                put("role", if (role == "user") "user" else "assistant")
                put("content", content)
            })
        }

        val userPromptText = buildString {
            append(request.prompt)
            request.attachments.filter { it.textContent != null }.forEach { att ->
                append("\n\n[Attached File: ${att.name}]\n")
                append(att.textContent?.take(8000))
            }
        }

        val images = request.attachments.mapNotNull { it.imageBase64 }
        if (images.isNotEmpty() && provider.supportsVision) {
            val contentArray = JSONArray()
            contentArray.put(JSONObject().apply {
                put("type", "text")
                put("text", userPromptText)
            })
            images.forEach { b64 ->
                contentArray.put(JSONObject().apply {
                    put("type", "image_url")
                    put("image_url", JSONObject().apply {
                        put("url", "data:image/jpeg;base64,$b64")
                    })
                })
            }
            messages.put(JSONObject().apply {
                put("role", "user")
                put("content", contentArray)
            })
        } else {
            messages.put(JSONObject().apply {
                put("role", "user")
                put("content", userPromptText)
            })
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.35)
        }

        val reqBuilder = Request.Builder()
            .url(provider.baseUrl.trim())
            .header("Authorization", "Bearer ${provider.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))

        if (provider.id == "openrouter") {
            reqBuilder.header("HTTP-Referer", "https://nexusbuilder.local")
            reqBuilder.header("X-Title", "Nexus Builder")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val errMsg = runCatching {
                    JSONObject(bodyStr).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty().ifBlank { "HTTP ${resp.code}: ${bodyStr.take(220)}" }
                throw IllegalStateException("${provider.name} error: $errMsg")
            }
            val json = JSONObject(bodyStr)
            val msgObj = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            val raw = msgObj.optString("content")
            val reasoning = msgObj.optString("reasoning_content")
            val (thought, answer) = extractThought(raw, reasoning)
            return AiResponse(
                text = answer,
                thinkingTrace = thought,
                isSamplePlaceholder = false,
                providerUsed = provider.name,
                modelUsed = model
            )
        }
    }

    private fun callAnthropic(
        provider: AiProviderEntity,
        model: String,
        request: AiRequest
    ): AiResponse {
        val messages = JSONArray()
        request.history.takeLast(8).forEach { (role, content) ->
            messages.put(JSONObject().apply {
                put("role", if (role == "user") "user" else "assistant")
                put("content", content)
            })
        }

        val userText = buildString {
            append(request.prompt)
            request.attachments.filter { it.textContent != null }.forEach { att ->
                append("\n\n[Attached File: ${att.name}]\n")
                append(att.textContent?.take(8000))
            }
        }

        val contentBlocks = JSONArray()
        request.attachments.mapNotNull { it.imageBase64 }.forEach { b64 ->
            contentBlocks.put(JSONObject().apply {
                put("type", "image")
                put("source", JSONObject().apply {
                    put("type", "base64")
                    put("media_type", "image/jpeg")
                    put("data", b64)
                })
            })
        }
        contentBlocks.put(JSONObject().apply {
            put("type", "text")
            put("text", userText)
        })

        messages.put(JSONObject().apply {
            put("role", "user")
            put("content", contentBlocks)
        })

        val payload = JSONObject().apply {
            put("model", model)
            put("max_tokens", 2048)
            put("system", buildSystemPrompt(request))
            put("messages", messages)
        }

        val req = Request.Builder()
            .url(provider.baseUrl.trim())
            .header("x-api-key", provider.apiKey.trim())
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        client.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val errMsg = runCatching {
                    JSONObject(bodyStr).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty().ifBlank { "HTTP ${resp.code}: ${bodyStr.take(220)}" }
                throw IllegalStateException("${provider.name} error: $errMsg")
            }
            val json = JSONObject(bodyStr)
            val contentArr = json.getJSONArray("content")
            val raw = (0 until contentArr.length())
                .mapNotNull { idx -> contentArr.optJSONObject(idx)?.optString("text") }
                .joinToString("\n")
            val (thought, answer) = extractThought(raw, "")
            return AiResponse(
                text = answer,
                thinkingTrace = thought,
                isSamplePlaceholder = false,
                providerUsed = provider.name,
                modelUsed = model
            )
        }
    }

    private fun extractThought(raw: String, reasoningField: String): Pair<String, String> {
        val regex = Regex("""<thought>([\s\S]*?)</thought>""")
        val match = regex.find(raw)
        val thought = buildString {
            if (reasoningField.isNotBlank()) append(reasoningField.trim())
            if (match != null) {
                if (isNotEmpty()) append("\n\n")
                append(match.groupValues[1].trim())
            }
        }
        val clean = raw.replace(regex, "").trim()
        return thought to clean
    }

    private fun stripCodeFences(input: String): String {
        val trimmed = input.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val lines = trimmed.lines()
        val dropFirst = lines.drop(1)
        val dropLast = if (dropFirst.lastOrNull()?.trim() == "```") dropFirst.dropLast(1) else dropFirst
        return dropLast.joinToString("\n")
    }

    companion object {
        fun defaultProviders(): List<AiProviderEntity> = listOf(
            AiProviderEntity(
                id = "gemini",
                name = "Google Gemini",
                badge = "DIRECT API KEY",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/models",
                defaultModel = "gemini-2.5-flash",
                availableModelsCsv = "gemini-2.5-flash,gemini-2.5-pro,gemini-2.5-flash-lite,gemini-2.0-flash",
                protocol = ProviderProtocol.GEMINI_API.name,
                isBuiltInGemini = false,
                supportsVision = true,
                supportsThinking = true,
                latencyHintMs = 190
            ),
            AiProviderEntity(
                id = "openai",
                name = "OpenAI",
                badge = "GPT / O-SERIES",
                baseUrl = "https://api.openai.com/v1/chat/completions",
                defaultModel = "gpt-4.1",
                availableModelsCsv = "gpt-4.1,gpt-4o,gpt-4.1-mini,o4-mini",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE.name,
                supportsVision = true,
                supportsThinking = true,
                latencyHintMs = 340
            ),
            AiProviderEntity(
                id = "claude",
                name = "Claude (Anthropic)",
                badge = "SONNET / HAIKU",
                baseUrl = "https://api.anthropic.com/v1/messages",
                defaultModel = "claude-sonnet-4-20250514",
                availableModelsCsv = "claude-sonnet-4-20250514,claude-3-7-sonnet-20250219,claude-3-5-haiku-20241022",
                protocol = ProviderProtocol.ANTHROPIC_MESSAGES.name,
                supportsVision = true,
                supportsThinking = true,
                latencyHintMs = 390
            ),
            AiProviderEntity(
                id = "grok",
                name = "Grok (xAI)",
                badge = "X.AI",
                baseUrl = "https://api.x.ai/v1/chat/completions",
                defaultModel = "grok-3",
                availableModelsCsv = "grok-3,grok-3-mini,grok-2-vision-1212",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE.name,
                supportsVision = true,
                supportsThinking = true,
                latencyHintMs = 360
            ),
            AiProviderEntity(
                id = "groq",
                name = "Groq",
                badge = "LPU ULTRA-FAST",
                baseUrl = "https://api.groq.com/openai/v1/chat/completions",
                defaultModel = "llama-3.3-70b-versatile",
                availableModelsCsv = "llama-3.3-70b-versatile,deepseek-r1-distill-llama-70b,qwen-qwq-32b",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE.name,
                supportsVision = false,
                supportsThinking = true,
                latencyHintMs = 110
            ),
            AiProviderEntity(
                id = "openrouter",
                name = "OpenRouter",
                badge = "UNIFIED ROUTER",
                baseUrl = "https://openrouter.ai/api/v1/chat/completions",
                defaultModel = "anthropic/claude-sonnet-4",
                availableModelsCsv = "anthropic/claude-sonnet-4,openai/gpt-4o,deepseek/deepseek-r1,google/gemini-2.5-pro",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE.name,
                supportsVision = true,
                supportsThinking = true,
                latencyHintMs = 320
            ),
            AiProviderEntity(
                id = "agentrouter",
                name = "AgentRouter",
                badge = "AGENT MESH",
                baseUrl = "https://api.agentrouter.org/v1/chat/completions",
                defaultModel = "agent-coder-v2",
                availableModelsCsv = "agent-coder-v2,gpt-4o,claude-sonnet-4",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE.name,
                supportsVision = false,
                supportsThinking = true,
                latencyHintMs = 260
            ),
            AiProviderEntity(
                id = "sambanova",
                name = "SambaNova",
                badge = "RDU CLOUD",
                baseUrl = "https://api.sambanova.ai/v1/chat/completions",
                defaultModel = "Meta-Llama-3.3-70B-Instruct",
                availableModelsCsv = "Meta-Llama-3.3-70B-Instruct,DeepSeek-R1-Distill-Llama-70B,Qwen2.5-Coder-32B-Instruct",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE.name,
                supportsVision = false,
                supportsThinking = true,
                latencyHintMs = 140
            ),
            AiProviderEntity(
                id = "cerebras",
                name = "Cerebras",
                badge = "WAFER SPEED",
                baseUrl = "https://api.cerebras.ai/v1/chat/completions",
                defaultModel = "llama-3.3-70b",
                availableModelsCsv = "llama-3.3-70b,qwen-3-32b,llama3.1-8b",
                protocol = ProviderProtocol.OPENAI_COMPATIBLE.name,
                supportsVision = false,
                supportsThinking = true,
                latencyHintMs = 95
            )
        )
    }
}

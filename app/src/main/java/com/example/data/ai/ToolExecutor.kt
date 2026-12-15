package com.example.data.ai

import com.example.data.connectors.McpClientService
import com.example.data.connectors.OAuthConnectorService
import com.example.data.linux.LinuxEngine
import com.example.data.local.ActivityMetricEntity
import com.example.data.local.NexusDao
import com.example.data.local.WorkspaceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ToolExecutionLog(
    val toolName: String,
    val target: String,
    val status: String, // "RUNNING" | "SUCCESS" | "ERROR"
    val summary: String,
    val rawOutput: String = ""
)

data class ChatTimelineSegment(
    val kind: String, // "text" | "tool"
    val text: String = "",
    val log: ToolExecutionLog? = null
)

data class ToolBatchResult(
    val cleanedResponse: String,
    val logs: List<ToolExecutionLog>,
    val timelineSegments: List<ChatTimelineSegment>,
    val webSources: List<WebSource>,
    val toolResultPromptBlock: String,
    val needsFollowUpTurn: Boolean,
    val modifiedFiles: Boolean
)

class ToolExecutor(
    private val workspaceManager: WorkspaceManager,
    private val linuxEngine: LinuxEngine,
    private val webSearchService: WebSearchService,
    private val dao: NexusDao,
    private val appRuntimeTester: AppRuntimeTester? = null,
    private val mcpClientService: McpClientService? = null,
    private val oauthConnectorService: OAuthConnectorService? = null
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    // Matches both <nexus_tool name="...">...</nexus_tool> and self-closing <nexus_tool name="..." />
    private val toolRegex = Regex(
        """<nexus_tool\s+([^>]*?)(?:/>|>([\s\S]*?)</nexus_tool>)"""
    )
    private val attrRegex = Regex("""(\w+)\s*=\s*"([^"]*)"""")

    fun hasToolCalls(text: String): Boolean = toolRegex.containsMatchIn(text)

    /**
     * Strips complete or partially-streamed <nexus_tool ...> tags for live UI narration display.
     */
    fun stripToolTagsForDisplay(raw: String): Pair<String, String?> {
        var cleaned = raw.replace(toolRegex, "")
        var activePartialTarget: String? = null
        val openIdx = cleaned.lastIndexOf("<nexus_tool")
        if (openIdx >= 0) {
            val partial = cleaned.substring(openIdx)
            val attrs = attrRegex.findAll(partial).associate { it.groupValues[1] to it.groupValues[2] }
            val name = attrs["name"].orEmpty()
            val path = attrs["path"].orEmpty()
            activePartialTarget = when {
                name.isNotBlank() && path.isNotBlank() -> "$name($path)"
                name.isNotBlank() -> name
                else -> "Preparing tool..."
            }
            cleaned = cleaned.substring(0, openIdx)
        }
        return cleaned.trim() to activePartialTarget
    }

    suspend fun parseAndExecuteTools(
        aiRawResponse: String,
        workspace: String,
        distroId: String,
        readOnlyMode: Boolean = false,
        onToolEvent: suspend (index: Int, total: Int, log: ToolExecutionLog) -> Unit = { _, _, _ -> },
        onWorkspaceModified: suspend (changedPath: String) -> Unit = {}
    ): ToolBatchResult {
        val logs = mutableListOf<ToolExecutionLog>()
        val timeline = mutableListOf<ChatTimelineSegment>()
        val discoveredSources = mutableListOf<WebSource>()
        val resultFeed = StringBuilder()
        var needsFollowUp = false
        var modifiedFiles = false

        val matches = toolRegex.findAll(aiRawResponse).toList()
        var cursor = 0

        for ((index, match) in matches.withIndex()) {
            val narrationBefore = aiRawResponse.substring(cursor, match.range.first).trim()
            if (narrationBefore.isNotBlank()) {
                timeline.add(ChatTimelineSegment(kind = "text", text = narrationBefore))
            }
            cursor = match.range.last + 1

            val attrsRaw = match.groupValues[1]
            val body = match.groupValues[2].trim()
            val attrs = attrRegex.findAll(attrsRaw).associate { it.groupValues[1] to it.groupValues[2] }

            val toolName = attrs["name"].orEmpty().trim()
            val pathArg = attrs["path"].orEmpty().trim()
            val queryArg = attrs["query"].orEmpty().trim()
            val targetArg = attrs["target"].orEmpty().trim()
            val replacementArg = attrs["replacement"].orEmpty()
            val selectorArg = attrs["selector"].orEmpty().trim()
            val serverArg = attrs["server"].orEmpty().trim()
            val mcpToolArg = attrs["tool"].orEmpty().trim()
            val urlArg = attrs["url"].orEmpty().trim()

            val targetPreview = pathArg.ifBlank { queryArg.ifBlank { urlArg.ifBlank { serverArg.ifBlank { workspace } } } }
            onToolEvent(
                index,
                matches.size,
                ToolExecutionLog(toolName = toolName, target = targetPreview, status = "RUNNING", summary = "Running...")
            )

            var executedLog: ToolExecutionLog? = null

            when (toolName) {
                "list_files" -> {
                    val files = workspaceManager.listFiles(workspace)
                    val listing = if (files.isEmpty()) "(empty workspace)" else files.joinToString("\n") {
                        if (it.isDirectory) "${it.relativePath}/" else "${it.relativePath} (${it.sizeBytes} bytes)"
                    }
                    executedLog = ToolExecutionLog(
                        toolName = "list_files",
                        target = workspace,
                        status = "SUCCESS",
                        summary = "Listed ${files.size} item(s)",
                        rawOutput = listing
                    )
                    resultFeed.append("<tool_result name=\"list_files\">\n$listing\n</tool_result>\n")
                    needsFollowUp = true
                }

                "create_folder" -> {
                    if (readOnlyMode) {
                        executedLog = ToolExecutionLog("create_folder", pathArg, "ERROR", "Blocked in Plan Mode")
                        resultFeed.append("<tool_result name=\"create_folder\">BLOCKED_IN_PLAN_MODE</tool_result>\n")
                    } else if (pathArg.isNotBlank()) {
                        val ok = workspaceManager.createFolder(workspace, pathArg)
                        executedLog = ToolExecutionLog(
                            toolName = "create_folder",
                            target = pathArg,
                            status = if (ok) "SUCCESS" else "ERROR",
                            summary = if (ok) "Created folder $pathArg/" else "Could not create $pathArg"
                        )
                        if (ok) {
                            modifiedFiles = true
                            onWorkspaceModified("")
                        }
                        resultFeed.append("<tool_result name=\"create_folder\" path=\"$pathArg\">${if (ok) "OK" else "FAILED"}</tool_result>\n")
                        needsFollowUp = true
                    }
                }

                "read_file" -> {
                    if (pathArg.isNotBlank()) {
                        val content = workspaceManager.readFile(workspace, pathArg)
                        val exists = content.isNotEmpty() || workspaceManager.listFiles(workspace).any { it.relativePath == pathArg }
                        val out = if (exists) content.take(8000) else "ERROR: File '$pathArg' not found in $workspace"
                        executedLog = ToolExecutionLog(
                            toolName = "read_file",
                            target = pathArg,
                            status = if (exists) "SUCCESS" else "ERROR",
                            summary = if (exists) "Read ${content.length} chars" else "File not found",
                            rawOutput = out
                        )
                        resultFeed.append("<tool_result name=\"read_file\" path=\"$pathArg\">\n$out\n</tool_result>\n")
                        needsFollowUp = true
                    }
                }

                "write_file", "edit_file" -> {
                    if (readOnlyMode) {
                        executedLog = ToolExecutionLog(toolName, pathArg, "ERROR", "Blocked in Plan Mode")
                        resultFeed.append("<tool_result name=\"$toolName\">BLOCKED_IN_PLAN_MODE</tool_result>\n")
                    } else if (pathArg.isNotBlank()) {
                        val ok = workspaceManager.writeFile(workspace, pathArg, body)
                        val lineCount = body.lines().size
                        executedLog = ToolExecutionLog(
                            toolName = toolName,
                            target = pathArg,
                            status = if (ok) "SUCCESS" else "ERROR",
                            summary = if (ok) "Wrote $lineCount lines (${body.length} chars) to $pathArg" else "Failed to write $pathArg"
                        )
                        dao.insertActivity(
                            ActivityMetricEntity(
                                eventType = "TOOL_RUN",
                                title = "AI Tool: $toolName",
                                detail = pathArg,
                                isSuccess = ok
                            )
                        )
                        if (ok) {
                            modifiedFiles = true
                            onWorkspaceModified(pathArg)
                        }
                        resultFeed.append("<tool_result name=\"$toolName\" path=\"$pathArg\">${if (ok) "OK" else "FAILED"}</tool_result>\n")
                        needsFollowUp = true
                    }
                }

                "replace_in_file" -> {
                    if (readOnlyMode) {
                        executedLog = ToolExecutionLog("replace_in_file", pathArg, "ERROR", "Blocked in Plan Mode")
                        resultFeed.append("<tool_result name=\"replace_in_file\">BLOCKED_IN_PLAN_MODE</tool_result>\n")
                    } else if (pathArg.isNotBlank()) {
                        val current = workspaceManager.readFile(workspace, pathArg)
                        val findText = attrs["target"].orEmpty().ifBlank { body.substringBefore("===REPLACE===").trim() }
                        val replaceText = if (replacementArg.isNotEmpty()) replacementArg else body.substringAfter("===REPLACE===", "").trim()
                        val updated = if (findText.isNotEmpty() && current.contains(findText)) {
                            val newContent = current.replaceFirst(findText, replaceText)
                            workspaceManager.writeFile(workspace, pathArg, newContent)
                            true
                        } else false
                        executedLog = ToolExecutionLog(
                            toolName = "replace_in_file",
                            target = pathArg,
                            status = if (updated) "SUCCESS" else "ERROR",
                            summary = if (updated) "Patched $pathArg" else "Target snippet not found in $pathArg"
                        )
                        dao.insertActivity(
                            ActivityMetricEntity(
                                eventType = "TOOL_RUN",
                                title = "AI Tool: replace_in_file",
                                detail = pathArg,
                                isSuccess = updated
                            )
                        )
                        if (updated) {
                            modifiedFiles = true
                            onWorkspaceModified(pathArg)
                        }
                        resultFeed.append("<tool_result name=\"replace_in_file\" path=\"$pathArg\">${if (updated) "OK" else "TARGET_NOT_FOUND"}</tool_result>\n")
                        needsFollowUp = true
                    }
                }

                "rename_move_file" -> {
                    if (readOnlyMode) {
                        executedLog = ToolExecutionLog("rename_move_file", "$pathArg -> $targetArg", "ERROR", "Blocked in Plan Mode")
                        resultFeed.append("<tool_result name=\"rename_move_file\">BLOCKED_IN_PLAN_MODE</tool_result>\n")
                    } else if (pathArg.isNotBlank() && targetArg.isNotBlank()) {
                        val ok = workspaceManager.moveFile(workspace, pathArg, targetArg)
                        executedLog = ToolExecutionLog(
                            toolName = "rename_move_file",
                            target = "$pathArg -> $targetArg",
                            status = if (ok) "SUCCESS" else "ERROR",
                            summary = if (ok) "Moved $pathArg to $targetArg" else "Could not move $pathArg"
                        )
                        if (ok) {
                            modifiedFiles = true
                            onWorkspaceModified(targetArg)
                        }
                        resultFeed.append("<tool_result name=\"rename_move_file\">${if (ok) "OK" else "FAILED"}</tool_result>\n")
                        needsFollowUp = true
                    }
                }

                "delete_file" -> {
                    if (readOnlyMode) {
                        executedLog = ToolExecutionLog("delete_file", pathArg, "ERROR", "Blocked in Plan Mode")
                        resultFeed.append("<tool_result name=\"delete_file\">BLOCKED_IN_PLAN_MODE</tool_result>\n")
                    } else if (pathArg.isNotBlank()) {
                        val ok = workspaceManager.deleteFileOrFolder(workspace, pathArg)
                        executedLog = ToolExecutionLog(
                            toolName = "delete_file",
                            target = pathArg,
                            status = if (ok) "SUCCESS" else "ERROR",
                            summary = if (ok) "Deleted $pathArg" else "Could not delete $pathArg"
                        )
                        if (ok) {
                            modifiedFiles = true
                            onWorkspaceModified("")
                        }
                        resultFeed.append("<tool_result name=\"delete_file\" path=\"$pathArg\">${if (ok) "OK" else "FAILED"}</tool_result>\n")
                        needsFollowUp = true
                    }
                }

                "grep_code" -> {
                    val q = queryArg.ifBlank { body }
                    val res = linuxEngine.execute(workspace, distroId, "grep -in \"$q\"")
                    executedLog = ToolExecutionLog(
                        toolName = "grep_code",
                        target = q,
                        status = "SUCCESS",
                        summary = if (res.output.isBlank()) "No matches" else "${res.output.lines().size} match(es)",
                        rawOutput = res.output.take(4000)
                    )
                    resultFeed.append("<tool_result name=\"grep_code\" query=\"$q\">\n${res.output.ifBlank { "(no matches)" }}\n</tool_result>\n")
                    needsFollowUp = true
                }

                "run_linux" -> {
                    if (readOnlyMode) {
                        executedLog = ToolExecutionLog("run_linux", body, "ERROR", "Blocked in Plan Mode")
                        resultFeed.append("<tool_result name=\"run_linux\">BLOCKED_IN_PLAN_MODE</tool_result>\n")
                    } else {
                        val cmd = body.ifBlank { queryArg }
                        val res = linuxEngine.execute(workspace, distroId, cmd)
                        val ok = res.exitCode == 0
                        executedLog = ToolExecutionLog(
                            toolName = "run_linux",
                            target = cmd,
                            status = if (ok) "SUCCESS" else "ERROR",
                            summary = res.output.take(180).ifBlank { "Exit ${res.exitCode}" },
                            rawOutput = res.output.take(4000)
                        )
                        dao.insertActivity(
                            ActivityMetricEntity(
                                eventType = "LINUX_CMD",
                                title = "AI Tool Shell",
                                detail = cmd,
                                durationMs = res.durationMs,
                                isSuccess = ok
                            )
                        )
                        onWorkspaceModified("")
                        resultFeed.append("<tool_result name=\"run_linux\" exit=\"${res.exitCode}\">\n${res.output.take(3000)}\n</tool_result>\n")
                        needsFollowUp = true
                    }
                }

                "scan_errors" -> {
                    val errors = workspaceManager.scanWorkspaceErrors(workspace)
                    val summaryText = if (errors.isEmpty()) "0 errors, 0 warnings"
                    else errors.joinToString("\n") { "[${it.severity}] ${it.filePath}:${it.line} — ${it.message}" }
                    executedLog = ToolExecutionLog(
                        toolName = "scan_errors",
                        target = workspace,
                        status = if (errors.none { it.severity == "ERROR" }) "SUCCESS" else "ERROR",
                        summary = "${errors.size} diagnostic(s) found",
                        rawOutput = summaryText
                    )
                    resultFeed.append("<tool_result name=\"scan_errors\">\n$summaryText\n</tool_result>\n")
                    needsFollowUp = true
                }

                "search_web" -> {
                    val q = queryArg.ifBlank { body }
                    val sources = webSearchService.search(q)
                    discoveredSources.addAll(sources)
                    val formatted = if (sources.isEmpty()) "No web results."
                    else sources.joinToString("\n") { "- ${it.title} (${it.url}): ${it.snippet}" }
                    executedLog = ToolExecutionLog(
                        toolName = "search_web",
                        target = q,
                        status = "SUCCESS",
                        summary = "Fetched ${sources.size} live web source(s)",
                        rawOutput = formatted
                    )
                    dao.insertActivity(
                        ActivityMetricEntity(
                            eventType = "WEB_SEARCH",
                            title = "AI Tool Web Search",
                            detail = "${sources.size} sources for '${q.take(36)}'"
                        )
                    )
                    resultFeed.append("<tool_result name=\"search_web\">\n$formatted\n</tool_result>\n")
                    needsFollowUp = true
                }

                "fetch_url" -> {
                    val targetUrl = urlArg.ifBlank { body }.trim()
                    val fetchRes = withContext(Dispatchers.IO) {
                        runCatching {
                            require(targetUrl.startsWith("http://") || targetUrl.startsWith("https://")) {
                                "Invalid URL: $targetUrl"
                            }
                            val req = Request.Builder().url(targetUrl).header("User-Agent", "NexusBuilder/1.4").build()
                            httpClient.newCall(req).execute().use { resp ->
                                val raw = resp.body?.string().orEmpty().take(4000)
                                "HTTP ${resp.code}\n$raw"
                            }
                        }
                    }
                    val ok = fetchRes.isSuccess
                    val text = fetchRes.getOrElse { it.message ?: "Fetch failed" }
                    executedLog = ToolExecutionLog(
                        toolName = "fetch_url",
                        target = targetUrl,
                        status = if (ok) "SUCCESS" else "ERROR",
                        summary = if (ok) "Fetched ${text.length} chars from URL" else text.take(120),
                        rawOutput = text
                    )
                    resultFeed.append("<tool_result name=\"fetch_url\">\n$text\n</tool_result>\n")
                    needsFollowUp = true
                }

                "run_app_test" -> {
                    val tester = appRuntimeTester
                    if (tester == null) {
                        executedLog = ToolExecutionLog("run_app_test", workspace, "ERROR", "Runtime tester unavailable")
                    } else {
                        val selector = selectorArg.ifBlank { body }
                        val report = tester.runWorkspaceTest(workspace, selector)
                        val toolReportText = report.toToolReport()
                        executedLog = ToolExecutionLog(
                            toolName = "run_app_test",
                            target = "$workspace (${report.projectType})",
                            status = if (report.passed) "SUCCESS" else "ERROR",
                            summary = if (report.passed) {
                                "App ran cleanly (${report.durationMs}ms): ${report.interactionReport}"
                            } else {
                                "${report.consoleErrors.size} runtime error(s) — ${report.consoleErrors.firstOrNull().orEmpty().take(90)}"
                            },
                            rawOutput = toolReportText
                        )
                        dao.insertActivity(
                            ActivityMetricEntity(
                                eventType = "TOOL_RUN",
                                title = "App Self-Test (${report.projectType})",
                                detail = if (report.passed) "PASSED (${report.durationMs}ms)" else "${report.consoleErrors.size} error(s)",
                                durationMs = report.durationMs,
                                isSuccess = report.passed
                            )
                        )
                        resultFeed.append("<tool_result name=\"run_app_test\">\n$toolReportText\n</tool_result>\n")
                        needsFollowUp = true
                    }
                }

                "call_mcp" -> {
                    val connectors = dao.observeConnectors().first()
                    val matched = connectors.firstOrNull {
                        it.isConnected && (it.id.equals(serverArg, ignoreCase = true) ||
                            it.name.contains(serverArg, ignoreCase = true) ||
                            it.id.equals("app_$serverArg", ignoreCase = true) ||
                            it.id.equals("mcp_$serverArg", ignoreCase = true))
                    } ?: connectors.firstOrNull { it.isConnected && it.category == "MCP_SERVER" }

                    val oauthSvc = oauthConnectorService
                    val mcpSvc = mcpClientService
                    if (matched == null) {
                        val err = "No connected app/MCP matching '$serverArg'. Connect it in Providers -> GitHub & MCP."
                        executedLog = ToolExecutionLog("call_mcp", "$serverArg/$mcpToolArg", "ERROR", err)
                        resultFeed.append("<tool_result name=\"call_mcp\">$err</tool_result>\n")
                        needsFollowUp = true
                    } else if (matched.category == "APP_CONNECTOR" && oauthSvc != null) {
                        val callOut = runCatching {
                            oauthSvc.executeAppAction(matched, mcpToolArg, body.ifBlank { "{}" })
                        }
                        val ok = callOut.isSuccess
                        val text = callOut.getOrElse { "Connector error: ${it.message}" }
                        executedLog = ToolExecutionLog(
                            toolName = "call_mcp",
                            target = "${matched.name}:$mcpToolArg",
                            status = if (ok) "SUCCESS" else "ERROR",
                            summary = text.take(150),
                            rawOutput = text.take(3000)
                        )
                        resultFeed.append("<tool_result name=\"call_mcp\" tool=\"$mcpToolArg\">\n${text.take(3000)}\n</tool_result>\n")
                        needsFollowUp = true
                    } else if (mcpSvc != null) {
                        val callOut = runCatching {
                            mcpSvc.callTool(matched.endpointUrl, matched.authToken, mcpToolArg, body.ifBlank { "{}" })
                        }
                        val ok = callOut.isSuccess
                        val text = callOut.getOrElse { "MCP error: ${it.message}" }
                        executedLog = ToolExecutionLog(
                            toolName = "call_mcp",
                            target = "${matched.name}:$mcpToolArg",
                            status = if (ok) "SUCCESS" else "ERROR",
                            summary = text.take(150),
                            rawOutput = text.take(3000)
                        )
                        resultFeed.append("<tool_result name=\"call_mcp\" tool=\"$mcpToolArg\">\n${text.take(3000)}\n</tool_result>\n")
                        needsFollowUp = true
                    }
                }
            }

            if (executedLog != null) {
                logs.add(executedLog)
                timeline.add(ChatTimelineSegment(kind = "tool", log = executedLog))
                onToolEvent(index, matches.size, executedLog)
            }
        }

        if (cursor < aiRawResponse.length) {
            val tail = aiRawResponse.substring(cursor).trim()
            if (tail.isNotBlank()) {
                timeline.add(ChatTimelineSegment(kind = "text", text = tail))
            }
        }

        val cleanedText = aiRawResponse.replace(toolRegex, "").trim()
        return ToolBatchResult(
            cleanedResponse = cleanedText,
            logs = logs,
            timelineSegments = timeline,
            webSources = discoveredSources,
            toolResultPromptBlock = resultFeed.toString().trim(),
            needsFollowUpTurn = needsFollowUp && logs.isNotEmpty(),
            modifiedFiles = modifiedFiles
        )
    }

    companion object {
        fun serializeLogsAndTimeline(
            logs: List<ToolExecutionLog>,
            timeline: List<ChatTimelineSegment>
        ): String {
            val logsArr = JSONArray()
            logs.forEach { log ->
                logsArr.put(
                    JSONObject().apply {
                        put("toolName", log.toolName)
                        put("target", log.target)
                        put("status", log.status)
                        put("summary", log.summary)
                    }
                )
            }
            val timelineArr = JSONArray()
            timeline.forEach { seg ->
                val obj = JSONObject().apply { put("kind", seg.kind) }
                if (seg.kind == "text") {
                    obj.put("text", seg.text)
                } else if (seg.log != null) {
                    obj.put("toolName", seg.log.toolName)
                    obj.put("target", seg.log.target)
                    obj.put("status", seg.log.status)
                    obj.put("summary", seg.log.summary)
                }
                timelineArr.put(obj)
            }
            return JSONObject().apply {
                put("logs", logsArr)
                put("timeline", timelineArr)
            }.toString()
        }

        fun serializeLogs(logs: List<ToolExecutionLog>): String =
            serializeLogsAndTimeline(logs, emptyList())

        fun deserializeLogs(json: String): List<ToolExecutionLog> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val trimmed = json.trim()
                val arr = if (trimmed.startsWith("{")) {
                    JSONObject(trimmed).optJSONArray("logs") ?: JSONArray()
                } else {
                    JSONArray(trimmed)
                }
                (0 until arr.length()).map { i ->
                    val obj = arr.getJSONObject(i)
                    ToolExecutionLog(
                        toolName = obj.optString("toolName"),
                        target = obj.optString("target"),
                        status = obj.optString("status"),
                        summary = obj.optString("summary")
                    )
                }
            }.getOrDefault(emptyList())
        }

        fun deserializeTimeline(json: String): List<ChatTimelineSegment> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val trimmed = json.trim()
                if (!trimmed.startsWith("{")) return@runCatching emptyList()
                val arr = JSONObject(trimmed).optJSONArray("timeline") ?: return@runCatching emptyList()
                (0 until arr.length()).mapNotNull { i ->
                    val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                    val kind = obj.optString("kind")
                    if (kind == "text") {
                        ChatTimelineSegment(kind = "text", text = obj.optString("text"))
                    } else if (kind == "tool") {
                        ChatTimelineSegment(
                            kind = "tool",
                            log = ToolExecutionLog(
                                toolName = obj.optString("toolName"),
                                target = obj.optString("target"),
                                status = obj.optString("status"),
                                summary = obj.optString("summary")
                            )
                        )
                    } else null
                }
            }.getOrDefault(emptyList())
        }

        fun serializeSources(sources: List<WebSource>): String {
            val arr = JSONArray()
            sources.forEach { src ->
                arr.put(
                    JSONObject().apply {
                        put("title", src.title)
                        put("snippet", src.snippet)
                        put("url", src.url)
                    }
                )
            }
            return arr.toString()
        }

        fun deserializeSources(json: String): List<WebSource> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
                (0 until arr.length()).map { i ->
                    val obj = arr.getJSONObject(i)
                    WebSource(
                        title = obj.optString("title"),
                        snippet = obj.optString("snippet"),
                        url = obj.optString("url")
                    )
                }
            }.getOrDefault(emptyList())
        }
    }
}

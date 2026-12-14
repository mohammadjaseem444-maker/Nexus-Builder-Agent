package com.example.data.ai

import com.example.data.connectors.McpClientService
import com.example.data.linux.LinuxEngine
import com.example.data.local.ActivityMetricEntity
import com.example.data.local.NexusDao
import com.example.data.local.WorkspaceManager
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

data class ToolExecutionLog(
    val toolName: String,
    val target: String,
    val status: String, // "SUCCESS" | "ERROR"
    val summary: String,
    val rawOutput: String = ""
)

data class ToolBatchResult(
    val cleanedResponse: String,
    val logs: List<ToolExecutionLog>,
    val webSources: List<WebSource>,
    val toolResultPromptBlock: String,
    val needsFollowUpTurn: Boolean
)

class ToolExecutor(
    private val workspaceManager: WorkspaceManager,
    private val linuxEngine: LinuxEngine,
    private val webSearchService: WebSearchService,
    private val dao: NexusDao,
    private val appRuntimeTester: AppRuntimeTester? = null,
    private val mcpClientService: McpClientService? = null
) {
    // Matches both <nexus_tool name="...">...</nexus_tool> and self-closing <nexus_tool name="..." />
    private val toolRegex = Regex(
        """<nexus_tool\s+([^>]*?)(?:/>|>([\s\S]*?)</nexus_tool>)"""
    )
    private val attrRegex = Regex("""(\w+)\s*=\s*"([^"]*)"""")

    fun hasToolCalls(text: String): Boolean = toolRegex.containsMatchIn(text)

    suspend fun parseAndExecuteTools(
        aiRawResponse: String,
        workspace: String,
        distroId: String,
        readOnlyMode: Boolean = false
    ): ToolBatchResult {
        val logs = mutableListOf<ToolExecutionLog>()
        val discoveredSources = mutableListOf<WebSource>()
        val resultFeed = StringBuilder()
        var needsFollowUp = false

        val matches = toolRegex.findAll(aiRawResponse).toList()

        for (match in matches) {
            val attrsRaw = match.groupValues[1]
            val body = match.groupValues[2].trim()
            val attrs = attrRegex.findAll(attrsRaw).associate { it.groupValues[1] to it.groupValues[2] }

            val toolName = attrs["name"].orEmpty().trim()
            val pathArg = attrs["path"].orEmpty().trim()
            val queryArg = attrs["query"].orEmpty().trim()
            val targetArg = attrs["target"].orEmpty()
            val replacementArg = attrs["replacement"].orEmpty()
            val selectorArg = attrs["selector"].orEmpty().trim()
            val serverArg = attrs["server"].orEmpty().trim()
            val mcpToolArg = attrs["tool"].orEmpty().trim()

            when (toolName) {
                "list_files" -> {
                    val files = workspaceManager.listFiles(workspace)
                    val listing = if (files.isEmpty()) "(empty workspace)" else files.joinToString("\n") {
                        if (it.isDirectory) "${it.relativePath}/" else "${it.relativePath} (${it.sizeBytes} bytes)"
                    }
                    logs.add(
                        ToolExecutionLog(
                            toolName = "list_files",
                            target = workspace,
                            status = "SUCCESS",
                            summary = "Listed ${files.size} item(s)",
                            rawOutput = listing
                        )
                    )
                    resultFeed.append("<tool_result name=\"list_files\">\n$listing\n</tool_result>\n")
                    needsFollowUp = true
                }

                "read_file" -> {
                    if (pathArg.isNotBlank()) {
                        val content = workspaceManager.readFile(workspace, pathArg)
                        val exists = content.isNotEmpty() || workspaceManager.listFiles(workspace).any { it.relativePath == pathArg }
                        val out = if (exists) content.take(8000) else "ERROR: File '$pathArg' not found in $workspace"
                        logs.add(
                            ToolExecutionLog(
                                toolName = "read_file",
                                target = pathArg,
                                status = if (exists) "SUCCESS" else "ERROR",
                                summary = if (exists) "Read ${content.length} chars" else "File not found",
                                rawOutput = out
                            )
                        )
                        resultFeed.append("<tool_result name=\"read_file\" path=\"$pathArg\">\n$out\n</tool_result>\n")
                        needsFollowUp = true
                    }
                }

                "write_file", "edit_file" -> {
                    if (readOnlyMode) {
                        resultFeed.append("<tool_result name=\"$toolName\">BLOCKED_IN_PLAN_MODE</tool_result>\n")
                        continue
                    }
                    if (pathArg.isNotBlank()) {
                        val ok = workspaceManager.writeFile(workspace, pathArg, body)
                        logs.add(
                            ToolExecutionLog(
                                toolName = toolName,
                                target = "$workspace/$pathArg",
                                status = if (ok) "SUCCESS" else "ERROR",
                                summary = if (ok) "Wrote ${body.length} chars to $pathArg" else "Failed to write $pathArg"
                            )
                        )
                        dao.insertActivity(
                            ActivityMetricEntity(
                                eventType = "TOOL_RUN",
                                title = "AI Tool: $toolName",
                                detail = pathArg,
                                isSuccess = ok
                            )
                        )
                        resultFeed.append("<tool_result name=\"$toolName\" path=\"$pathArg\">${if (ok) "OK" else "FAILED"}</tool_result>\n")
                    }
                }

                "replace_in_file" -> {
                    if (readOnlyMode) {
                        resultFeed.append("<tool_result name=\"replace_in_file\">BLOCKED_IN_PLAN_MODE</tool_result>\n")
                        continue
                    }
                    if (pathArg.isNotBlank()) {
                        val current = workspaceManager.readFile(workspace, pathArg)
                        val findText = targetArg.ifBlank { body.substringBefore("===REPLACE===").trim() }
                        val replaceText = if (replacementArg.isNotEmpty()) replacementArg else body.substringAfter("===REPLACE===", "").trim()
                        val updated = if (findText.isNotEmpty() && current.contains(findText)) {
                            val newContent = current.replaceFirst(findText, replaceText)
                            workspaceManager.writeFile(workspace, pathArg, newContent)
                            true
                        } else false
                        logs.add(
                            ToolExecutionLog(
                                toolName = "replace_in_file",
                                target = pathArg,
                                status = if (updated) "SUCCESS" else "ERROR",
                                summary = if (updated) "Patched $pathArg" else "Target snippet not found in $pathArg"
                            )
                        )
                        dao.insertActivity(
                            ActivityMetricEntity(
                                eventType = "TOOL_RUN",
                                title = "AI Tool: replace_in_file",
                                detail = pathArg,
                                isSuccess = updated
                            )
                        )
                        resultFeed.append("<tool_result name=\"replace_in_file\" path=\"$pathArg\">${if (updated) "OK" else "TARGET_NOT_FOUND"}</tool_result>\n")
                        if (!updated) needsFollowUp = true
                    }
                }

                "delete_file" -> {
                    if (readOnlyMode) {
                        resultFeed.append("<tool_result name=\"delete_file\">BLOCKED_IN_PLAN_MODE</tool_result>\n")
                        continue
                    }
                    if (pathArg.isNotBlank()) {
                        val ok = workspaceManager.deleteFileOrFolder(workspace, pathArg)
                        logs.add(
                            ToolExecutionLog(
                                toolName = "delete_file",
                                target = pathArg,
                                status = if (ok) "SUCCESS" else "ERROR",
                                summary = if (ok) "Deleted $pathArg" else "Could not delete $pathArg"
                            )
                        )
                        resultFeed.append("<tool_result name=\"delete_file\" path=\"$pathArg\">${if (ok) "OK" else "FAILED"}</tool_result>\n")
                    }
                }

                "grep_code" -> {
                    val q = queryArg.ifBlank { body }
                    val res = linuxEngine.execute(workspace, distroId, "grep -in \"$q\"")
                    logs.add(
                        ToolExecutionLog(
                            toolName = "grep_code",
                            target = q,
                            status = "SUCCESS",
                            summary = if (res.output.isBlank()) "No matches" else "${res.output.lines().size} match(es)",
                            rawOutput = res.output.take(4000)
                        )
                    )
                    resultFeed.append("<tool_result name=\"grep_code\" query=\"$q\">\n${res.output.ifBlank { "(no matches)" }}\n</tool_result>\n")
                    needsFollowUp = true
                }

                "run_linux" -> {
                    if (readOnlyMode) {
                        resultFeed.append("<tool_result name=\"run_linux\">BLOCKED_IN_PLAN_MODE</tool_result>\n")
                        continue
                    }
                    val cmd = body.ifBlank { queryArg }
                    val res = linuxEngine.execute(workspace, distroId, cmd)
                    val ok = res.exitCode == 0
                    logs.add(
                        ToolExecutionLog(
                            toolName = "run_linux",
                            target = cmd,
                            status = if (ok) "SUCCESS" else "ERROR",
                            summary = res.output.take(180).ifBlank { "Exit ${res.exitCode}" },
                            rawOutput = res.output.take(4000)
                        )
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
                    resultFeed.append("<tool_result name=\"run_linux\" exit=\"${res.exitCode}\">\n${res.output.take(3000)}\n</tool_result>\n")
                    if (!ok) needsFollowUp = true
                }

                "scan_errors" -> {
                    val errors = workspaceManager.scanWorkspaceErrors(workspace)
                    val summaryText = if (errors.isEmpty()) "0 errors, 0 warnings"
                    else errors.joinToString("\n") { "[${it.severity}] ${it.filePath}:${it.line} — ${it.message}" }
                    logs.add(
                        ToolExecutionLog(
                            toolName = "scan_errors",
                            target = workspace,
                            status = if (errors.none { it.severity == "ERROR" }) "SUCCESS" else "ERROR",
                            summary = "${errors.size} diagnostic(s) found",
                            rawOutput = summaryText
                        )
                    )
                    resultFeed.append("<tool_result name=\"scan_errors\">\n$summaryText\n</tool_result>\n")
                    if (errors.isNotEmpty()) needsFollowUp = true
                }

                "search_web" -> {
                    val q = queryArg.ifBlank { body }
                    val sources = webSearchService.search(q)
                    discoveredSources.addAll(sources)
                    val formatted = if (sources.isEmpty()) "No web results."
                    else sources.joinToString("\n") { "- ${it.title} (${it.url}): ${it.snippet}" }
                    logs.add(
                        ToolExecutionLog(
                            toolName = "search_web",
                            target = q,
                            status = "SUCCESS",
                            summary = "Fetched ${sources.size} live web source(s)",
                            rawOutput = formatted
                        )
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

                "run_app_test" -> {
                    val tester = appRuntimeTester
                    if (tester == null) {
                        logs.add(
                            ToolExecutionLog(
                                toolName = "run_app_test",
                                target = workspace,
                                status = "ERROR",
                                summary = "Runtime tester unavailable"
                            )
                        )
                    } else {
                        val selector = selectorArg.ifBlank { body }
                        val report = tester.runWorkspaceTest(workspace, selector)
                        val toolReportText = report.toToolReport()
                        logs.add(
                            ToolExecutionLog(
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
                    val mcp = mcpClientService
                    val connectors = dao.observeConnectors().first()
                    val matched = connectors.firstOrNull {
                        it.isConnected && (it.id.equals(serverArg, ignoreCase = true) ||
                            it.name.contains(serverArg, ignoreCase = true))
                    } ?: connectors.firstOrNull { it.isConnected && it.category == "MCP_SERVER" }

                    if (mcp == null || matched == null) {
                        val err = "No connected MCP server matching '$serverArg'. Connect an MCP server in Providers -> GitHub & MCP."
                        logs.add(ToolExecutionLog("call_mcp", "$serverArg/$mcpToolArg", "ERROR", err))
                        resultFeed.append("<tool_result name=\"call_mcp\">$err</tool_result>\n")
                        needsFollowUp = true
                    } else {
                        val callOut = runCatching {
                            mcp.callTool(matched.endpointUrl, matched.authToken, mcpToolArg, body.ifBlank { "{}" })
                        }
                        val ok = callOut.isSuccess
                        val text = callOut.getOrElse { "MCP error: ${it.message}" }
                        logs.add(
                            ToolExecutionLog(
                                toolName = "call_mcp",
                                target = "${matched.name}:$mcpToolArg",
                                status = if (ok) "SUCCESS" else "ERROR",
                                summary = text.take(150),
                                rawOutput = text.take(3000)
                            )
                        )
                        resultFeed.append("<tool_result name=\"call_mcp\" tool=\"$mcpToolArg\">\n${text.take(3000)}\n</tool_result>\n")
                        needsFollowUp = true
                    }
                }
            }
        }

        val cleanedText = aiRawResponse.replace(toolRegex, "").trim()
        return ToolBatchResult(
            cleanedResponse = cleanedText,
            logs = logs,
            webSources = discoveredSources,
            toolResultPromptBlock = resultFeed.toString().trim(),
            needsFollowUpTurn = needsFollowUp && logs.isNotEmpty()
        )
    }

    companion object {
        fun serializeLogs(logs: List<ToolExecutionLog>): String {
            val arr = JSONArray()
            logs.forEach { log ->
                arr.put(
                    JSONObject().apply {
                        put("toolName", log.toolName)
                        put("target", log.target)
                        put("status", log.status)
                        put("summary", log.summary)
                    }
                )
            }
            return arr.toString()
        }

        fun deserializeLogs(json: String): List<ToolExecutionLog> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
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

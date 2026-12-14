package com.example

import com.example.data.ai.AiRepositoryImpl
import com.example.data.ai.AiRequest
import com.example.data.local.ProviderProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun default_providers_include_all_engines_and_require_user_api_key() = runBlocking {
        val providers = AiRepositoryImpl.defaultProviders()
        val ids = providers.map { it.id }
        assertTrue(
            ids.containsAll(
                listOf(
                    "gemini",
                    "openai",
                    "claude",
                    "grok",
                    "groq",
                    "openrouter",
                    "agentrouter",
                    "sambanova",
                    "cerebras"
                )
            )
        )

        val gemini = providers.first { it.id == "gemini" }
        assertEquals(ProviderProtocol.GEMINI_API.name, gemini.protocol)
        assertTrue(gemini.availableModelsCsv.contains("gemini-2.5-flash"))

        val repo = AiRepositoryImpl()
        var missingKeyError = false
        try {
            repo.generate(
                gemini,
                AiRequest(
                    prompt = "Build a SaaS dashboard",
                    history = emptyList(),
                    workspaceName = "saas-starter",
                    buildTargetPreset = "Full-Stack SaaS",
                    thinkingMode = true,
                    webSearchSources = emptyList(),
                    alwaysToolsEnabled = true,
                    attachments = emptyList(),
                    modelOverride = "gemini-2.5-flash"
                )
            )
        } catch (e: IllegalStateException) {
            missingKeyError = e.message?.contains("API key is missing") == true
        }
        assertTrue(missingKeyError)
    }

    @Test
    fun ai_request_supports_workspace_summary_and_always_tools() {
        val req = AiRequest(
            prompt = "Inspect and fix index.html",
            history = emptyList(),
            workspaceName = "saas-starter",
            buildTargetPreset = "Full-Stack SaaS",
            thinkingMode = true,
            webSearchSources = emptyList(),
            alwaysToolsEnabled = true,
            attachments = emptyList(),
            modelOverride = "gemini-2.5-flash",
            workspaceFilesSummary = "index.html (120 bytes)"
        )
        assertTrue(req.alwaysToolsEnabled)
        assertEquals("index.html (120 bytes)", req.workspaceFilesSummary)

        val providers = AiRepositoryImpl.defaultProviders()
        val claude = providers.first { it.id == "claude" }
        assertEquals(ProviderProtocol.ANTHROPIC_MESSAGES.name, claude.protocol)
        val openrouter = providers.first { it.id == "openrouter" }
        assertEquals(ProviderProtocol.OPENAI_COMPATIBLE.name, openrouter.protocol)
    }

    @Test
    fun runtime_test_result_formats_tool_report() {
        val result = com.example.data.ai.RuntimeTestResult(
            workspaceName = "saas-starter",
            projectType = "WEB_APP",
            passed = false,
            consoleErrors = listOf("Uncaught ReferenceError: foo is not defined (line 12)"),
            warnings = listOf("Mobile layout horizontal overflow detected (+24px)"),
            domSummary = "Title='NexusFlow', renderedChars=420, buttons=2",
            interactionReport = "Clicked \"Deploy\" -> OK",
            durationMs = 310L
        )
        val report = result.toToolReport()
        assertTrue(report.contains("FAILED"))
        assertTrue(report.contains("Uncaught ReferenceError"))
        assertTrue(report.contains("overflow"))
    }

    @Test
    fun default_connectors_include_github_and_mcp_servers() {
        val defaults = com.example.data.connectors.McpClientService.defaultConnectors()
        val ids = defaults.map { it.id }
        assertTrue(ids.containsAll(listOf("github", "mcp_github", "mcp_context7", "app_supabase", "app_webhook")))
        val gh = defaults.first { it.id == "github" }
        assertEquals("GITHUB", gh.category)
        val mcp = defaults.first { it.id == "mcp_context7" }
        assertEquals("MCP_SERVER", mcp.category)
    }
}

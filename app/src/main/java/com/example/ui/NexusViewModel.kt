package com.example.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiAttachment
import com.example.data.ai.AiRepository
import com.example.data.ai.AiRepositoryImpl
import com.example.data.ai.AiRequest
import com.example.data.ai.AppRuntimeTester
import com.example.data.ai.ChatTimelineSegment
import com.example.data.ai.RuntimeTestResult
import com.example.data.ai.ToolExecutionLog
import com.example.data.ai.ToolExecutor
import com.example.data.ai.WebSearchService
import com.example.data.ai.WebSource
import com.example.data.connectors.GitHubConnectorService
import com.example.data.connectors.GitHubDeviceCodeInfo
import com.example.data.connectors.GitHubRepoItem
import com.example.data.connectors.GitHubWorkflowStatus
import com.example.data.connectors.McpClientService
import com.example.data.connectors.OAuthConnectorService
import com.example.data.connectors.PendingPkceSession
import com.example.data.linux.LinuxDistroProfile
import com.example.data.linux.LinuxEngine
import com.example.data.local.ActivityMetricEntity
import com.example.data.local.AiProviderEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.CodeErrorItem
import com.example.data.local.ConnectorEntity
import com.example.data.local.NexusDatabase
import com.example.data.local.ProviderProtocol
import com.example.data.local.TerminalHistoryEntity
import com.example.data.local.WorkspaceFileItem
import com.example.data.local.WorkspaceManager
import com.example.data.preferences.NexusPreferences
import com.example.data.preferences.NexusSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.max

enum class NexusSection {
    DASHBOARD,
    STUDIO,
    LINUX,
    FILES,
    PROVIDERS
}

data class RamTelemetry(
    val totalRamMb: Long = 2048L,
    val availableRamMb: Long = 1024L,
    val appHeapUsedMb: Long = 36L,
    val appHeapMaxMb: Long = 256L,
    val isLowRamDevice: Boolean = false
)

data class StreamingTurnState(
    val providerName: String,
    val modelName: String,
    val thinkingText: String = "",
    val isThinkingActive: Boolean = false,
    val thinkingStartedAtMs: Long = System.currentTimeMillis(),
    val thinkingDurationMs: Long = 0L,
    val completedSegments: List<ChatTimelineSegment> = emptyList(),
    val currentNarrationText: String = "",
    val pendingToolPreview: String? = null,
    val activeRunningTool: ToolExecutionLog? = null,
    val statusLabel: String = ""
)

class NexusViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val dao = NexusDatabase.getInstance(context).nexusDao()
    private val prefs = NexusPreferences(context)
    val workspaceManager = WorkspaceManager(context)
    val linuxEngine = LinuxEngine(context, workspaceManager)
    private val webSearchService = WebSearchService()
    private val appRuntimeTester = AppRuntimeTester(context, workspaceManager)
    private val mcpClientService = McpClientService()
    private val oauthConnectorService = OAuthConnectorService()
    private val gitHubService = GitHubConnectorService(workspaceManager)
    private val toolExecutor = ToolExecutor(
        workspaceManager = workspaceManager,
        linuxEngine = linuxEngine,
        webSearchService = webSearchService,
        dao = dao,
        appRuntimeTester = appRuntimeTester,
        mcpClientService = mcpClientService,
        oauthConnectorService = oauthConnectorService
    )
    private val aiRepository: AiRepository = AiRepositoryImpl()
    private var githubDevicePollJob: Job? = null
    private var pendingPkceSession: PendingPkceSession? = null

    val settings: StateFlow<NexusSettings> = prefs.settingsFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        NexusSettings()
    )

    val providers: StateFlow<List<AiProviderEntity>> = dao.observeProviders().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val connectors: StateFlow<List<ConnectorEntity>> = dao.observeConnectors().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val chatSessions: StateFlow<List<ChatSessionEntity>> = dao.observeChatSessions().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    @Suppress("OPT_IN_USAGE")
    val chatMessages: StateFlow<List<ChatMessageEntity>> = settings
        .flatMapLatest { s -> dao.observeChatMessagesBySession(s.activeSessionId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentActivity: StateFlow<List<ActivityMetricEntity>> = dao.observeRecentActivity().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val terminalHistory: StateFlow<List<TerminalHistoryEntity>> = dao.observeTerminalHistory().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    private val _selectedSection = MutableStateFlow(NexusSection.DASHBOARD)
    val selectedSection: StateFlow<NexusSection> = _selectedSection.asStateFlow()

    private val _workspaces = MutableStateFlow<List<String>>(listOf("saas-starter"))
    val workspaces: StateFlow<List<String>> = _workspaces.asStateFlow()

    private val _workspaceFiles = MutableStateFlow<List<WorkspaceFileItem>>(emptyList())
    val workspaceFiles: StateFlow<List<WorkspaceFileItem>> = _workspaceFiles.asStateFlow()

    private val _codeErrors = MutableStateFlow<List<CodeErrorItem>>(emptyList())
    val codeErrors: StateFlow<List<CodeErrorItem>> = _codeErrors.asStateFlow()

    private val _selectedFilePath = MutableStateFlow("index.html")
    val selectedFilePath: StateFlow<String> = _selectedFilePath.asStateFlow()

    private val _editorContent = MutableStateFlow("")
    val editorContent: StateFlow<String> = _editorContent.asStateFlow()

    private val _previewHtml = MutableStateFlow("")
    val previewHtml: StateFlow<String> = _previewHtml.asStateFlow()

    private val _pendingAttachments = MutableStateFlow<List<AiAttachment>>(emptyList())
    val pendingAttachments: StateFlow<List<AiAttachment>> = _pendingAttachments.asStateFlow()

    private val _isAiGenerating = MutableStateFlow(false)
    val isAiGenerating: StateFlow<Boolean> = _isAiGenerating.asStateFlow()

    private val _liveAgentStatus = MutableStateFlow<String?>(null)
    val liveAgentStatus: StateFlow<String?> = _liveAgentStatus.asStateFlow()

    private val _isAiEditingFile = MutableStateFlow(false)
    val isAiEditingFile: StateFlow<Boolean> = _isAiEditingFile.asStateFlow()

    private val _isRunningAppTest = MutableStateFlow(false)
    val isRunningAppTest: StateFlow<Boolean> = _isRunningAppTest.asStateFlow()

    private val _runtimeTestResult = MutableStateFlow<RuntimeTestResult?>(null)
    val runtimeTestResult: StateFlow<RuntimeTestResult?> = _runtimeTestResult.asStateFlow()

    private val _isRunningLinux = MutableStateFlow(false)
    val isRunningLinux: StateFlow<Boolean> = _isRunningLinux.asStateFlow()

    private val _terminalCwd = MutableStateFlow("~/saas-starter")
    val terminalCwd: StateFlow<String> = _terminalCwd.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _ramTelemetry = MutableStateFlow(RamTelemetry())
    val ramTelemetry: StateFlow<RamTelemetry> = _ramTelemetry.asStateFlow()

    private val _githubRepos = MutableStateFlow<List<GitHubRepoItem>>(emptyList())
    val githubRepos: StateFlow<List<GitHubRepoItem>> = _githubRepos.asStateFlow()

    private val _selectedGithubRepo = MutableStateFlow("")
    val selectedGithubRepo: StateFlow<String> = _selectedGithubRepo.asStateFlow()

    private val _githubWorkflowStatus = MutableStateFlow<GitHubWorkflowStatus?>(null)
    val githubWorkflowStatus: StateFlow<GitHubWorkflowStatus?> = _githubWorkflowStatus.asStateFlow()

    private val _isSyncingConnector = MutableStateFlow(false)
    val isSyncingConnector: StateFlow<Boolean> = _isSyncingConnector.asStateFlow()

    private val _streamingTurn = MutableStateFlow<StreamingTurnState?>(null)
    val streamingTurn: StateFlow<StreamingTurnState?> = _streamingTurn.asStateFlow()

    private val _githubDevicePrompt = MutableStateFlow<GitHubDeviceCodeInfo?>(null)
    val githubDevicePrompt: StateFlow<GitHubDeviceCodeInfo?> = _githubDevicePrompt.asStateFlow()

    val distros: List<LinuxDistroProfile> = linuxEngine.distros
    val isTermuxInstalled: Boolean get() = linuxEngine.isTermuxInstalled()

    init {
        viewModelScope.launch {
            if (dao.getProviderCount() == 0 || dao.getProviderById("gemini") == null) {
                dao.insertProvidersIgnore(AiRepositoryImpl.defaultProviders())
            }
            dao.insertConnectorsIgnore(McpClientService.defaultConnectors())
            val savedGithubRepo = runCatching {
                val gh = dao.getConnectorById("github")
                if (gh != null) JSONObject(gh.configJson).optString("selectedRepo") else ""
            }.getOrDefault("")
            if (savedGithubRepo.isNotBlank()) _selectedGithubRepo.value = savedGithubRepo

            val latestSession = dao.getLatestChatSession()
            if (latestSession == null) {
                val id = dao.upsertChatSession(
                    ChatSessionEntity(
                        title = "New Chat",
                        workspaceName = settings.value.activeWorkspace
                    )
                )
                prefs.setActiveSessionId(id)
            } else {
                val cur = dao.getChatSession(settings.value.activeSessionId)
                if (cur == null) prefs.setActiveSessionId(latestSession.id)
            }

            if (settings.value.activeProviderId == "gemini_builtin") {
                prefs.setActiveProvider("gemini", "gemini-2.5-flash")
            }
            workspaceManager.ensureStarterWorkspaces()
            refreshWorkspacesAndFiles()
            openFile("index.html")
        }
        viewModelScope.launch {
            while (true) {
                updateRamTelemetry()
                delay(3500L)
            }
        }
    }

    fun selectSection(section: NexusSection) {
        _selectedSection.value = section
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun showStatus(msg: String) {
        _statusBanner.value = msg
    }

    private fun updateRamTelemetry() {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val totalMb = info.totalMem / (1024 * 1024)
        val availMb = info.availMem / (1024 * 1024)
        val rt = Runtime.getRuntime()
        val heapUsed = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val heapMax = rt.maxMemory() / (1024 * 1024)
        _ramTelemetry.value = RamTelemetry(
            totalRamMb = totalMb,
            availableRamMb = availMb,
            appHeapUsedMb = heapUsed,
            appHeapMaxMb = heapMax,
            isLowRamDevice = totalMb <= 2400L || am.isLowRamDevice
        )
    }

    fun refreshWorkspacesAndFiles() {
        viewModelScope.launch {
            val wsList = workspaceManager.listWorkspaces()
            _workspaces.value = wsList
            val currentWs = settings.value.activeWorkspace
            val targetWs = if (wsList.contains(currentWs)) currentWs else wsList.firstOrNull() ?: "my-app"
            if (targetWs != currentWs) {
                prefs.setActiveWorkspace(targetWs)
            }
            val files = workspaceManager.listFiles(targetWs)
            _workspaceFiles.value = files
            _codeErrors.value = workspaceManager.scanWorkspaceErrors(targetWs)
            _previewHtml.value = workspaceManager.buildWebPreviewHtml(targetWs)
            _terminalCwd.value = linuxEngine.getDisplayCwd(targetWs)
        }
    }

    fun switchWorkspace(name: String) {
        viewModelScope.launch {
            prefs.setActiveWorkspace(name)
            linuxEngine.resetCwd()
            _runtimeTestResult.value = null
            val files = workspaceManager.listFiles(name)
            _workspaceFiles.value = files
            _codeErrors.value = workspaceManager.scanWorkspaceErrors(name)
            _previewHtml.value = workspaceManager.buildWebPreviewHtml(name)
            _terminalCwd.value = linuxEngine.getDisplayCwd(name)
            val firstFile = files.firstOrNull { !it.isDirectory }?.relativePath.orEmpty()
            if (firstFile.isNotBlank()) {
                openFile(firstFile)
            } else {
                _selectedFilePath.value = ""
                _editorContent.value = ""
            }
        }
    }

    fun runWorkspaceSelfTest() {
        if (_isRunningAppTest.value) return
        viewModelScope.launch {
            _isRunningAppTest.value = true
            try {
                val ws = settings.value.activeWorkspace
                val report = appRuntimeTester.runWorkspaceTest(ws)
                _runtimeTestResult.value = report
                dao.insertActivity(
                    ActivityMetricEntity(
                        eventType = "TOOL_RUN",
                        title = "App Self-Test (${report.projectType})",
                        detail = if (report.passed) "PASSED in ${report.durationMs}ms" else "${report.consoleErrors.size} runtime error(s)",
                        durationMs = report.durationMs,
                        isSuccess = report.passed
                    )
                )
                _statusBanner.value = if (report.passed) {
                    "App Self-Test Passed (${report.durationMs}ms)"
                } else {
                    "Self-Test found ${report.consoleErrors.size} runtime issue(s)"
                }
            } catch (e: Exception) {
                _statusBanner.value = "Self-test error: ${e.message}"
            } finally {
                _isRunningAppTest.value = false
            }
        }
    }

    fun fixRuntimeReportWithAi(report: RuntimeTestResult) {
        _selectedSection.value = NexusSection.STUDIO
        sendChatMessage(
            "Fix these runtime test failures in workspace '${report.workspaceName}' and re-run `run_app_test` to verify:\n" +
                report.toToolReport()
        )
    }

    fun createNewWorkspace(name: String, template: String) {
        viewModelScope.launch {
            val created = workspaceManager.createWorkspace(name, template)
            dao.insertActivity(
                ActivityMetricEntity(
                    eventType = "FILE_EDIT",
                    title = "Workspace Created",
                    detail = "$created ($template)"
                )
            )
            switchWorkspace(created)
            _workspaces.value = workspaceManager.listWorkspaces()
            _statusBanner.value = "Workspace '$created' ready."
        }
    }

    fun openFile(relativePath: String) {
        viewModelScope.launch {
            val ws = settings.value.activeWorkspace
            val content = workspaceManager.readFile(ws, relativePath)
            _selectedFilePath.value = relativePath
            _editorContent.value = content
        }
    }

    fun updateEditorContent(newContent: String) {
        _editorContent.value = newContent
    }

    fun saveCurrentFile() {
        val path = _selectedFilePath.value
        if (path.isBlank()) return
        viewModelScope.launch {
            val ws = settings.value.activeWorkspace
            workspaceManager.writeFile(ws, path, _editorContent.value)
            dao.insertActivity(
                ActivityMetricEntity(
                    eventType = "FILE_EDIT",
                    title = "Saved File",
                    detail = "$ws/$path"
                )
            )
            refreshWorkspacesAndFiles()
            if (settings.value.githubAutoSyncEnabled) {
                autoSyncWorkspaceToGitHubQuietly(ws, "Update $path from Nexus Builder")
            } else {
                _statusBanner.value = "Saved $path"
            }
        }
    }

    fun createNewFile(relativePath: String) {
        viewModelScope.launch {
            val ws = settings.value.activeWorkspace
            workspaceManager.writeFile(ws, relativePath, "// Created in Nexus Files\n")
            refreshWorkspacesAndFiles()
            openFile(relativePath)
        }
    }

    fun createNewFolder(relativePath: String) {
        viewModelScope.launch {
            val ws = settings.value.activeWorkspace
            workspaceManager.createFolder(ws, relativePath)
            refreshWorkspacesAndFiles()
        }
    }

    fun deleteWorkspaceFile(relativePath: String) {
        viewModelScope.launch {
            val ws = settings.value.activeWorkspace
            workspaceManager.deleteFileOrFolder(ws, relativePath)
            if (_selectedFilePath.value == relativePath) {
                _selectedFilePath.value = ""
                _editorContent.value = ""
            }
            refreshWorkspacesAndFiles()
        }
    }

    fun importFileToWorkspace(uri: Uri) {
        viewModelScope.launch {
            val name = resolveFileName(uri) ?: "imported_${System.currentTimeMillis() % 10000}.txt"
            val ws = settings.value.activeWorkspace
            val ok = workspaceManager.importFromUri(ws, uri, name)
            if (ok) {
                refreshWorkspacesAndFiles()
                openFile(name)
                _statusBanner.value = "Imported $name into $ws"
            }
        }
    }

    fun exportProjectZip(destUri: Uri) {
        viewModelScope.launch {
            val ws = settings.value.activeWorkspace
            val count = workspaceManager.exportProjectZipToUri(ws, destUri)
            dao.insertActivity(
                ActivityMetricEntity(
                    eventType = "ZIP_EXPORT",
                    title = "ZIP Exported",
                    detail = "$ws.zip ($count files)"
                )
            )
            _statusBanner.value = "Exported $ws.zip ($count files)"
        }
    }

    fun exportCurrentFile(destUri: Uri) {
        val path = _selectedFilePath.value
        if (path.isBlank()) return
        viewModelScope.launch {
            val ws = settings.value.activeWorkspace
            val ok = workspaceManager.exportSingleFileToUri(ws, path, destUri)
            if (ok) _statusBanner.value = "Downloaded $path"
        }
    }

    fun editCurrentFileWithAi(instruction: String) {
        val path = _selectedFilePath.value
        if (path.isBlank() || instruction.isBlank()) return
        viewModelScope.launch {
            _isAiEditingFile.value = true
            val start = System.currentTimeMillis()
            try {
                val s = settings.value
                val provider = dao.getProviderById(s.activeProviderId)
                    ?: AiRepositoryImpl.defaultProviders().first()
                val response = aiRepository.editFile(
                    provider = provider,
                    model = s.activeModel,
                    filePath = path,
                    currentContent = _editorContent.value,
                    instruction = instruction
                )
                val ws = s.activeWorkspace
                workspaceManager.writeFile(ws, path, response.text)
                _editorContent.value = response.text
                dao.incrementProviderRequests(provider.id)
                dao.insertActivity(
                    ActivityMetricEntity(
                        eventType = "TOOL_RUN",
                        title = "AI Air Edit",
                        detail = "$path — ${instruction.take(40)}",
                        providerId = provider.id,
                        durationMs = System.currentTimeMillis() - start
                    )
                )
                refreshWorkspacesAndFiles()
                _statusBanner.value = "AI updated $path"
            } catch (e: Exception) {
                _statusBanner.value = e.message ?: "AI Air Edit failed"
            } finally {
                _isAiEditingFile.value = false
            }
        }
    }

    fun runLinuxCommand(command: String) {
        if (command.isBlank()) return
        if (command.trim() == "clear") {
            viewModelScope.launch { dao.clearTerminalHistory() }
            return
        }
        viewModelScope.launch {
            _isRunningLinux.value = true
            val s = settings.value
            val result = linuxEngine.execute(s.activeWorkspace, s.activeDistroId, command)
            _terminalCwd.value = result.cwdRelative
            dao.insertTerminalEntry(
                TerminalHistoryEntity(
                    distroId = s.activeDistroId,
                    command = result.command,
                    output = result.output,
                    exitCode = result.exitCode,
                    cwd = result.cwdRelative
                )
            )
            dao.insertActivity(
                ActivityMetricEntity(
                    eventType = "LINUX_CMD",
                    title = "Terminal (${s.activeDistroId})",
                    detail = result.command.take(50),
                    durationMs = result.durationMs,
                    isSuccess = result.exitCode == 0
                )
            )
            refreshWorkspacesAndFiles()
            _isRunningLinux.value = false
        }
    }

    fun selectDistro(distroId: String) {
        viewModelScope.launch { prefs.setActiveDistro(distroId) }
    }

    fun openNativeTermux() {
        val ok = linuxEngine.launchTermuxIntent()
        if (!ok) {
            _statusBanner.value = "Termux app not installed — using built-in Termux POSIX Shell."
        }
    }

    fun askAiToFixCommandError(command: String, errorOutput: String) {
        _selectedSection.value = NexusSection.STUDIO
        sendChatMessage("Fix this Linux/build error in workspace '${settings.value.activeWorkspace}':\nCommand: `$command`\nOutput:\n$errorOutput")
    }

    fun attachPhotoUri(uri: Uri) {
        viewModelScope.launch {
            val attachment = withContext(Dispatchers.IO) {
                val name = resolveFileName(uri) ?: "photo.jpg"
                val maxDim = if (settings.value.lowRamModeEnabled) 640 else 1024
                val b64 = decodeDownsampledBase64(uri, maxDim)
                AiAttachment(
                    name = name,
                    mimeType = "image/jpeg",
                    imageBase64 = b64,
                    sizeBytes = (b64?.length?.toLong() ?: 0L) * 3 / 4
                )
            }
            if (attachment.imageBase64 != null) {
                _pendingAttachments.value = _pendingAttachments.value + attachment
            } else {
                _statusBanner.value = "Could not read selected photo."
            }
        }
    }

    fun attachFileUri(uri: Uri) {
        viewModelScope.launch {
            val attachment = withContext(Dispatchers.IO) {
                val name = resolveFileName(uri) ?: "attachment.txt"
                val text = context.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.bufferedReader().readText().take(12_000)
                }
                AiAttachment(
                    name = name,
                    mimeType = context.contentResolver.getType(uri) ?: "text/plain",
                    textContent = text,
                    sizeBytes = text?.length?.toLong() ?: 0L
                )
            }
            _pendingAttachments.value = _pendingAttachments.value + attachment
        }
    }

    fun removePendingAttachment(name: String) {
        _pendingAttachments.value = _pendingAttachments.value.filterNot { it.name == name }
    }

    fun sendChatMessage(promptText: String) {
        val clean = promptText.trim()
        if (clean.isBlank() || _isAiGenerating.value) return
        viewModelScope.launch {
            _isAiGenerating.value = true
            _liveAgentStatus.value = "Connecting to AI..."
            val start = System.currentTimeMillis()
            val s = settings.value
            val sessionId = ensureActiveChatSession(s.activeWorkspace)
            val currentAttachments = _pendingAttachments.value
            _pendingAttachments.value = emptyList()

            val attachSummary = currentAttachments.joinToString(", ") { it.name }
            dao.insertChatMessage(
                ChatMessageEntity(
                    sessionId = sessionId,
                    workspaceName = s.activeWorkspace,
                    role = "user",
                    content = clean,
                    attachmentSummary = attachSummary
                )
            )
            updateSessionMetadata(sessionId, s.activeWorkspace, clean, incrementBy = 1, isUserFirst = true)

            try {
                val provider = dao.getProviderById(s.activeProviderId)
                    ?: AiRepositoryImpl.defaultProviders().first()

                _streamingTurn.value = StreamingTurnState(
                    providerName = provider.name,
                    modelName = s.activeModel,
                    isThinkingActive = s.thinkingModeEnabled,
                    thinkingStartedAtMs = System.currentTimeMillis(),
                    statusLabel = if (s.webSearchEnabled) "Searching live web..." else "Streaming response..."
                )

                val allWebSources = mutableListOf<WebSource>()
                if (s.webSearchEnabled) {
                    _liveAgentStatus.value = "Searching live web..."
                    val found = webSearchService.search(clean)
                    dao.insertActivity(
                        ActivityMetricEntity(
                            eventType = "WEB_SEARCH",
                            title = "Web Search",
                            detail = "${found.size} sources for '${clean.take(36)}'"
                        )
                    )
                    allWebSources.addAll(found)
                }

                var filesSummary = workspaceManager.listFiles(s.activeWorkspace)
                    .take(35)
                    .joinToString("\n") { if (it.isDirectory) "- ${it.relativePath}/" else "- ${it.relativePath} (${it.sizeBytes}B)" }

                val connectedSummary = dao.observeConnectors().first()
                    .filter { it.isConnected }
                    .joinToString("\n") { "- ${it.name} (id=${it.id}, ${it.category}): ${it.toolsSummary.ifBlank { it.statusText }}" }

                val baseHistory = dao.getRecentMessagesBySession(sessionId, 10)
                    .reversed()
                    .map { it.role to it.content }
                    .toMutableList()

                val allToolLogs = mutableListOf<ToolExecutionLog>()
                val timelineSegments = mutableListOf<ChatTimelineSegment>()
                val thoughtParts = mutableListOf<String>()
                val responseParts = mutableListOf<String>()
                var currentTurnPrompt = clean
                var currentTurnAttachments = currentAttachments
                var lastUsedProvider = provider.name
                var lastUsedModel = s.activeModel
                var lastIsSample = false
                var anyWorkspaceFilesModified = false

                val maxAgentSteps = if (s.alwaysToolsEnabled) 6 else 1
                for (step in 1..maxAgentSteps) {
                    val stepStatus = if (s.alwaysToolsEnabled) {
                        "Step $step • ${provider.name}..."
                    } else {
                        "Streaming ${provider.name}..."
                    }
                    _liveAgentStatus.value = stepStatus
                    _streamingTurn.value = _streamingTurn.value?.copy(
                        currentNarrationText = "",
                        pendingToolPreview = null,
                        activeRunningTool = null,
                        statusLabel = stepStatus
                    )

                    val stepThoughtBuf = StringBuilder()
                    val stepRawTextBuf = StringBuilder()
                    var lastUiEmitMs = 0L

                    val aiResp = aiRepository.streamGenerate(
                        provider = provider,
                        request = AiRequest(
                            prompt = currentTurnPrompt,
                            history = baseHistory,
                            workspaceName = s.activeWorkspace,
                            workspaceFilesSummary = filesSummary,
                            buildTargetPreset = s.buildTargetPreset,
                            thinkingMode = s.thinkingModeEnabled,
                            webSearchSources = allWebSources.distinctBy { it.url },
                            alwaysToolsEnabled = s.alwaysToolsEnabled,
                            planMode = s.planModeEnabled,
                            connectedToolsSummary = connectedSummary,
                            attachments = currentTurnAttachments,
                            modelOverride = s.activeModel
                        )
                    ) { thoughtDelta, textDelta ->
                        if (thoughtDelta.isNotEmpty()) stepThoughtBuf.append(thoughtDelta)
                        if (textDelta.isNotEmpty()) stepRawTextBuf.append(textDelta)
                        val now = System.currentTimeMillis()
                        if (now - lastUiEmitMs >= 32L || textDelta.contains('\n') || thoughtDelta.contains('\n')) {
                            lastUiEmitMs = now
                            val prev = _streamingTurn.value
                            val combinedThought = buildString {
                                if (thoughtParts.isNotEmpty()) {
                                    append(thoughtParts.joinToString("\n\n"))
                                    if (stepThoughtBuf.isNotEmpty()) append("\n\n")
                                }
                                append(stepThoughtBuf)
                            }
                            val (displayNarration, partialTool) = toolExecutor.stripToolTagsForDisplay(stepRawTextBuf.toString())
                            val stillThinking = stepRawTextBuf.isEmpty() && stepThoughtBuf.isNotEmpty()
                            val thinkDur = if (!stillThinking && prev != null && prev.thinkingDurationMs == 0L && combinedThought.isNotBlank()) {
                                (now - prev.thinkingStartedAtMs).coerceAtLeast(100L)
                            } else prev?.thinkingDurationMs ?: 0L

                            _streamingTurn.value = prev?.copy(
                                thinkingText = combinedThought,
                                isThinkingActive = stillThinking,
                                thinkingDurationMs = thinkDur,
                                currentNarrationText = displayNarration,
                                pendingToolPreview = partialTool
                            )
                        }
                    }

                    lastUsedProvider = aiResp.providerUsed
                    lastUsedModel = aiResp.modelUsed
                    lastIsSample = aiResp.isSamplePlaceholder
                    if (aiResp.thinkingTrace.isNotBlank()) {
                        thoughtParts.add(if (step > 1) "Step $step:\n${aiResp.thinkingTrace}" else aiResp.thinkingTrace)
                    }

                    val fullThought = thoughtParts.joinToString("\n\n")
                    val curThinkDur = _streamingTurn.value?.let { st ->
                        if (st.thinkingDurationMs > 0L) st.thinkingDurationMs
                        else if (fullThought.isNotBlank()) (System.currentTimeMillis() - st.thinkingStartedAtMs).coerceAtLeast(100L)
                        else 0L
                    } ?: 0L
                    _streamingTurn.value = _streamingTurn.value?.copy(
                        thinkingText = fullThought,
                        isThinkingActive = false,
                        thinkingDurationMs = curThinkDur,
                        pendingToolPreview = null
                    )

                    if (s.alwaysToolsEnabled && toolExecutor.hasToolCalls(aiResp.text)) {
                        val batch = toolExecutor.parseAndExecuteTools(
                            aiRawResponse = aiResp.text,
                            workspace = s.activeWorkspace,
                            distroId = s.activeDistroId,
                            readOnlyMode = s.planModeEnabled,
                            onToolEvent = { _, _, log ->
                                if (log.status == "RUNNING") {
                                    _liveAgentStatus.value = "Running ${log.toolName}(${log.target})..."
                                    _streamingTurn.value = _streamingTurn.value?.copy(
                                        activeRunningTool = log,
                                        statusLabel = "Running ${log.toolName}..."
                                    )
                                } else {
                                    _streamingTurn.value = _streamingTurn.value?.copy(
                                        activeRunningTool = null
                                    )
                                }
                            },
                            onWorkspaceModified = { changedPath ->
                                refreshWorkspacesAndFiles()
                                if (changedPath.isNotBlank() && changedPath == _selectedFilePath.value) {
                                    openFile(changedPath)
                                }
                            }
                        )
                        allToolLogs.addAll(batch.logs)
                        timelineSegments.addAll(batch.timelineSegments)
                        allWebSources.addAll(batch.webSources)
                        if (batch.modifiedFiles) anyWorkspaceFilesModified = true
                        if (batch.cleanedResponse.isNotBlank()) {
                            responseParts.add(batch.cleanedResponse)
                        }

                        _streamingTurn.value = _streamingTurn.value?.copy(
                            completedSegments = timelineSegments.toList(),
                            currentNarrationText = "",
                            activeRunningTool = null
                        )

                        filesSummary = workspaceManager.listFiles(s.activeWorkspace)
                            .take(35)
                            .joinToString("\n") { if (it.isDirectory) "- ${it.relativePath}/" else "- ${it.relativePath} (${it.sizeBytes}B)" }

                        if (batch.needsFollowUpTurn && step < maxAgentSteps && batch.toolResultPromptBlock.isNotBlank()) {
                            baseHistory.add("user" to currentTurnPrompt)
                            baseHistory.add("assistant" to aiResp.text)
                            currentTurnPrompt = "Tool execution results:\n${batch.toolResultPromptBlock}\n\nBriefly tell the user what changed/resulted, run the next step or `run_app_test`/`scan_errors` if needed, or conclude with a clean final Summary."
                            currentTurnAttachments = emptyList()
                            continue
                        } else {
                            break
                        }
                    } else {
                        if (aiResp.text.isNotBlank()) {
                            responseParts.add(aiResp.text)
                            timelineSegments.add(ChatTimelineSegment(kind = "text", text = aiResp.text))
                        }
                        break
                    }
                }

                val finalContent = responseParts.joinToString("\n\n").ifBlank {
                    "Completed ${allToolLogs.size} action(s) in '${s.activeWorkspace}'."
                }
                val distinctSources = allWebSources.distinctBy { it.url }

                dao.insertChatMessage(
                    ChatMessageEntity(
                        sessionId = sessionId,
                        workspaceName = s.activeWorkspace,
                        role = "assistant",
                        content = finalContent,
                        thinkingTrace = thoughtParts.joinToString("\n\n"),
                        providerName = lastUsedProvider,
                        modelName = lastUsedModel,
                        toolLogsJson = ToolExecutor.serializeLogsAndTimeline(allToolLogs, timelineSegments),
                        webSourcesJson = ToolExecutor.serializeSources(distinctSources),
                        isSamplePlaceholder = lastIsSample
                    )
                )
                updateSessionMetadata(sessionId, s.activeWorkspace, finalContent, incrementBy = 1, isUserFirst = false)

                dao.incrementProviderRequests(provider.id)
                dao.insertActivity(
                    ActivityMetricEntity(
                        eventType = "AI_PROMPT",
                        title = "$lastUsedProvider ($lastUsedModel)",
                        detail = clean.take(48),
                        providerId = provider.id,
                        durationMs = System.currentTimeMillis() - start,
                        isSuccess = true
                    )
                )
                refreshWorkspacesAndFiles()
                if (anyWorkspaceFilesModified && s.githubAutoSyncEnabled) {
                    autoSyncWorkspaceToGitHubQuietly(s.activeWorkspace, "Nexus AI: ${clean.take(48)}")
                }
            } catch (e: Exception) {
                dao.insertChatMessage(
                    ChatMessageEntity(
                        sessionId = sessionId,
                        workspaceName = s.activeWorkspace,
                        role = "assistant",
                        content = "Error: ${e.message ?: "Request failed."}",
                        providerName = settings.value.activeProviderId,
                        modelName = settings.value.activeModel
                    )
                )
                dao.insertActivity(
                    ActivityMetricEntity(
                        eventType = "AI_PROMPT",
                        title = "AI Error",
                        detail = (e.message ?: "Unknown").take(60),
                        providerId = settings.value.activeProviderId,
                        durationMs = System.currentTimeMillis() - start,
                        isSuccess = false
                    )
                )
            } finally {
                _streamingTurn.value = null
                _liveAgentStatus.value = null
                _isAiGenerating.value = false
            }
        }
    }

    private suspend fun ensureActiveChatSession(workspace: String): Long {
        val currentId = settings.value.activeSessionId
        val existing = dao.getChatSession(currentId)
        if (existing != null) return existing.id
        val newId = dao.upsertChatSession(ChatSessionEntity(title = "New Chat", workspaceName = workspace))
        prefs.setActiveSessionId(newId)
        return newId
    }

    private suspend fun updateSessionMetadata(
        sessionId: Long,
        workspace: String,
        latestText: String,
        incrementBy: Int,
        isUserFirst: Boolean
    ) {
        val existing = dao.getChatSession(sessionId) ?: return
        val newTitle = if (isUserFirst && (existing.title == "New Chat" || existing.messageCount == 0)) {
            latestText.lineSequence().firstOrNull().orEmpty().take(36).ifBlank { "New Chat" }
        } else existing.title
        dao.upsertChatSession(
            existing.copy(
                title = newTitle,
                workspaceName = workspace,
                lastPreview = latestText.replace("\n", " ").take(80),
                messageCount = existing.messageCount + incrementBy,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    fun createNewChatSession() {
        viewModelScope.launch {
            val id = dao.upsertChatSession(
                ChatSessionEntity(
                    title = "New Chat",
                    workspaceName = settings.value.activeWorkspace
                )
            )
            prefs.setActiveSessionId(id)
        }
    }

    fun selectChatSession(sessionId: Long) {
        viewModelScope.launch {
            prefs.setActiveSessionId(sessionId)
        }
    }

    fun deleteChatSession(sessionId: Long) {
        viewModelScope.launch {
            dao.clearChatForSession(sessionId)
            dao.deleteChatSession(sessionId)
            if (settings.value.activeSessionId == sessionId) {
                val next = dao.getLatestChatSession()
                if (next != null) {
                    prefs.setActiveSessionId(next.id)
                } else {
                    val created = dao.upsertChatSession(
                        ChatSessionEntity(title = "New Chat", workspaceName = settings.value.activeWorkspace)
                    )
                    prefs.setActiveSessionId(created)
                }
            }
        }
    }

    fun clearWorkspaceChat() {
        viewModelScope.launch {
            val sid = settings.value.activeSessionId
            dao.clearChatForSession(sid)
            dao.getChatSession(sid)?.let {
                dao.upsertChatSession(it.copy(title = "New Chat", lastPreview = "", messageCount = 0, updatedAt = System.currentTimeMillis()))
            }
        }
    }

    fun connectGitHub(token: String) {
        if (_isSyncingConnector.value) return
        viewModelScope.launch {
            _isSyncingConnector.value = true
            try {
                val account = gitHubService.verifyAndFetchRepos(token)
                _githubRepos.value = account.repos
                val chosen = _selectedGithubRepo.value.ifBlank { account.repos.firstOrNull()?.fullName.orEmpty() }
                _selectedGithubRepo.value = chosen
                val existing = dao.getConnectorById("github") ?: McpClientService.defaultConnectors().first()
                val cfg = JSONObject().apply {
                    put("username", account.username)
                    put("selectedRepo", chosen)
                }.toString()
                dao.upsertConnector(
                    existing.copy(
                        authToken = token.trim(),
                        configJson = cfg,
                        isConnected = true,
                        statusText = "Connected as @${account.username} (${account.repos.size} repos)",
                        toolsSummary = "Repo: ${chosen.ifBlank { "select repo" }}",
                        lastSyncedAt = System.currentTimeMillis()
                    )
                )
                _statusBanner.value = "GitHub connected as @${account.username}"
            } catch (e: Exception) {
                _statusBanner.value = e.message ?: "GitHub connection failed"
            } finally {
                _isSyncingConnector.value = false
            }
        }
    }

    fun selectGitHubRepo(ownerRepo: String) {
        _selectedGithubRepo.value = ownerRepo
        viewModelScope.launch {
            val gh = dao.getConnectorById("github") ?: return@launch
            val obj = runCatching { JSONObject(gh.configJson) }.getOrDefault(JSONObject())
            obj.put("selectedRepo", ownerRepo)
            dao.upsertConnector(
                gh.copy(
                    configJson = obj.toString(),
                    toolsSummary = "Repo: $ownerRepo"
                )
            )
        }
    }

    fun createAndSelectGitHubRepo(name: String, isPrivate: Boolean) {
        if (_isSyncingConnector.value || name.isBlank()) return
        viewModelScope.launch {
            _isSyncingConnector.value = true
            try {
                val gh = dao.getConnectorById("github")
                val token = gh?.authToken.orEmpty()
                val created = gitHubService.createRepo(token, name, isPrivate)
                _githubRepos.value = listOf(created) + _githubRepos.value
                selectGitHubRepo(created.fullName)
                _statusBanner.value = "Created repo ${created.fullName}"
            } catch (e: Exception) {
                _statusBanner.value = e.message ?: "Repo creation failed"
            } finally {
                _isSyncingConnector.value = false
            }
        }
    }

    fun pushWorkspaceToGitHub(includeApkWorkflow: Boolean = true) {
        if (_isSyncingConnector.value) return
        viewModelScope.launch {
            _isSyncingConnector.value = true
            try {
                val gh = dao.getConnectorById("github")
                val token = gh?.authToken.orEmpty()
                val repo = _selectedGithubRepo.value
                require(token.isNotBlank() && repo.isNotBlank()) { "Connect GitHub and select a repo first." }
                val ws = settings.value.activeWorkspace
                if (includeApkWorkflow && workspaceManager.readFile(ws, ".github/workflows/build-apk.yml").isBlank()) {
                    workspaceManager.writeFile(ws, ".github/workflows/build-apk.yml", DEFAULT_APK_WORKFLOW_YAML)
                }
                val count = gitHubService.pushWorkspaceFiles(token, repo, ws)
                dao.insertActivity(
                    ActivityMetricEntity(
                        eventType = "TOOL_RUN",
                        title = "GitHub Push",
                        detail = "$count files -> $repo",
                        isSuccess = true
                    )
                )
                _statusBanner.value = "Pushed $count file(s) to $repo!"
                val wf = gitHubService.fetchActionsAndRelease(token, repo)
                _githubWorkflowStatus.value = wf
            } catch (e: Exception) {
                _statusBanner.value = e.message ?: "Push failed"
            } finally {
                _isSyncingConnector.value = false
            }
        }
    }

    fun refreshGitHubBuildStatus() {
        viewModelScope.launch {
            val gh = dao.getConnectorById("github") ?: return@launch
            val repo = _selectedGithubRepo.value
            if (gh.authToken.isBlank() || repo.isBlank()) return@launch
            runCatching {
                _githubWorkflowStatus.value = gitHubService.fetchActionsAndRelease(gh.authToken, repo)
            }.onFailure {
                _statusBanner.value = it.message ?: "Could not fetch workflow status"
            }
        }
    }

    fun testAndConnectConnector(connector: ConnectorEntity, endpointUrl: String, token: String) {
        if (_isSyncingConnector.value) return
        viewModelScope.launch {
            _isSyncingConnector.value = true
            try {
                if (connector.category == "MCP_SERVER") {
                    val probe = mcpClientService.probeServer(endpointUrl, token)
                    val summary = if (probe.tools.isEmpty()) {
                        "Connected to ${probe.serverName} (0 tools listed)"
                    } else {
                        "${probe.tools.size} tools: " + probe.tools.take(5).joinToString(", ") { it.name }
                    }
                    dao.upsertConnector(
                        connector.copy(
                            endpointUrl = endpointUrl.trim(),
                            authToken = token.trim(),
                            isConnected = true,
                            statusText = "MCP Active • ${probe.serverName}",
                            toolsSummary = summary,
                            lastSyncedAt = System.currentTimeMillis()
                        )
                    )
                    _statusBanner.value = "${connector.name}: ${probe.tools.size} MCP tool(s) discovered!"
                } else {
                    val status = mcpClientService.pingAppConnector(endpointUrl, token)
                    dao.upsertConnector(
                        connector.copy(
                            endpointUrl = endpointUrl.trim(),
                            authToken = token.trim(),
                            isConnected = true,
                            statusText = "Connected • $status",
                            lastSyncedAt = System.currentTimeMillis()
                        )
                    )
                    _statusBanner.value = "${connector.name} connected ($status)"
                }
            } catch (e: Exception) {
                dao.upsertConnector(
                    connector.copy(
                        endpointUrl = endpointUrl.trim(),
                        authToken = token.trim(),
                        isConnected = false,
                        statusText = "Error: ${(e.message ?: "Failed").take(60)}"
                    )
                )
                _statusBanner.value = e.message ?: "Connector check failed"
            } finally {
                _isSyncingConnector.value = false
            }
        }
    }

    fun addCustomConnector(
        name: String,
        category: String,
        description: String,
        endpointUrl: String,
        authToken: String
    ) {
        viewModelScope.launch {
            val entity = ConnectorEntity(
                id = "conn_${System.currentTimeMillis()}",
                name = name.trim().ifBlank { "Custom Connector" },
                category = category,
                description = description.trim().ifBlank { "Custom $category integration" },
                endpointUrl = endpointUrl.trim(),
                authToken = authToken.trim(),
                statusText = "Saved — tap Connect & Test"
            )
            dao.upsertConnector(entity)
            testAndConnectConnector(entity, endpointUrl, authToken)
        }
    }

    fun deleteConnector(id: String) {
        viewModelScope.launch {
            if (id != "github") dao.deleteConnector(id)
        }
    }

    fun toggleGithubAutoSync(enabled: Boolean) {
        viewModelScope.launch { prefs.setGithubAutoSync(enabled) }
    }

    fun startGitHubOneTapLogin(clientId: String, onOpenUrl: (String) -> Unit) {
        if (_isSyncingConnector.value) return
        githubDevicePollJob?.cancel()
        viewModelScope.launch {
            _isSyncingConnector.value = true
            try {
                prefs.setGithubOAuthClientId(clientId)
                val info = oauthConnectorService.startGitHubDeviceFlow(clientId)
                _githubDevicePrompt.value = info
                onOpenUrl(info.verificationUri)
                githubDevicePollJob = viewModelScope.launch {
                    try {
                        val token = oauthConnectorService.pollGitHubDeviceToken(
                            clientId = clientId,
                            deviceCode = info.deviceCode,
                            intervalSec = info.intervalSec,
                            expiresInSec = info.expiresInSec
                        )
                        _githubDevicePrompt.value = null
                        connectGitHub(token)
                    } catch (e: Exception) {
                        _githubDevicePrompt.value = null
                        _statusBanner.value = e.message ?: "GitHub 1-tap login cancelled"
                    }
                }
            } catch (e: Exception) {
                _statusBanner.value = e.message ?: "Could not start GitHub Device Flow"
            } finally {
                _isSyncingConnector.value = false
            }
        }
    }

    fun cancelGitHubDeviceLogin() {
        githubDevicePollJob?.cancel()
        _githubDevicePrompt.value = null
    }

    fun startConnectorPkceOAuth(connectorId: String, clientId: String, onOpenUrl: (String) -> Unit) {
        viewModelScope.launch {
            try {
                prefs.saveOAuthClientId(connectorId, clientId)
                val (session, url) = oauthConnectorService.createPkceRequest(connectorId, clientId)
                pendingPkceSession = session
                onOpenUrl(url)
            } catch (e: Exception) {
                _statusBanner.value = e.message ?: "Could not start OAuth sign-in"
            }
        }
    }

    fun handleOAuthRedirectUri(uri: Uri?) {
        if (uri == null || uri.scheme != "nexusbuilder" || uri.host != "oauth") return
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            _statusBanner.value = "OAuth cancelled: $error"
            pendingPkceSession = null
            return
        }
        val code = uri.getQueryParameter("code") ?: return
        val state = uri.getQueryParameter("state")
        val session = pendingPkceSession ?: return
        if (state != session.state) {
            _statusBanner.value = "OAuth state mismatch"
            return
        }
        pendingPkceSession = null
        viewModelScope.launch {
            _isSyncingConnector.value = true
            try {
                val accessToken = oauthConnectorService.exchangePkceCode(session, code)
                val connector = dao.getConnectorById(session.connectorId) ?: return@launch
                testAndConnectConnector(connector, connector.endpointUrl, accessToken)
            } catch (e: Exception) {
                _statusBanner.value = e.message ?: "OAuth token exchange failed"
            } finally {
                _isSyncingConnector.value = false
            }
        }
    }

    private suspend fun autoSyncWorkspaceToGitHubQuietly(workspaceName: String, message: String) {
        val gh = dao.getConnectorById("github") ?: return
        val repo = _selectedGithubRepo.value
        if (!gh.isConnected || gh.authToken.isBlank() || repo.isBlank()) return
        runCatching {
            val count = gitHubService.pushWorkspaceFiles(gh.authToken, repo, workspaceName, message)
            _githubWorkflowStatus.value = gitHubService.fetchActionsAndRelease(gh.authToken, repo)
            _statusBanner.value = "Synced $count file(s) -> $repo"
        }.onFailure {
            _statusBanner.value = "Auto-sync skipped: ${it.message}"
        }
    }

    fun selectProvider(provider: AiProviderEntity, model: String = provider.defaultModel) {
        viewModelScope.launch {
            prefs.setActiveProvider(provider.id, model)
        }
    }

    fun selectModelInChat(model: String) {
        val clean = model.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            val activeId = settings.value.activeProviderId
            val current = dao.getProviderById(activeId)
            if (current != null) {
                val models = current.availableModelsCsv
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .toMutableList()
                if (!models.contains(clean)) {
                    models.add(clean)
                    dao.upsertProvider(
                        current.copy(
                            defaultModel = clean,
                            availableModelsCsv = models.joinToString(",")
                        )
                    )
                }
            }
            prefs.setActiveProvider(activeId, clean)
        }
    }

    fun updateProviderConfig(
        provider: AiProviderEntity,
        apiKey: String,
        selectedDefaultModel: String,
        modelsList: List<String>
    ) {
        viewModelScope.launch {
            val cleanedModels = modelsList.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            val finalDefault = selectedDefaultModel.trim().ifBlank {
                cleanedModels.firstOrNull() ?: provider.defaultModel
            }
            val finalList = (cleanedModels + finalDefault).distinct()
            dao.upsertProvider(
                provider.copy(
                    apiKey = apiKey.trim(),
                    defaultModel = finalDefault,
                    availableModelsCsv = finalList.joinToString(",")
                )
            )
            if (settings.value.activeProviderId == provider.id) {
                prefs.setActiveProvider(provider.id, finalDefault)
            }
            _statusBanner.value = "Saved ${provider.name} (${finalList.size} model(s))."
        }
    }

    fun addCustomProvider(
        name: String,
        baseUrl: String,
        modelsCsv: String,
        apiKey: String,
        protocol: ProviderProtocol
    ) {
        viewModelScope.launch {
            val id = "custom_${System.currentTimeMillis()}"
            val models = modelsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
            val defaultModel = models.firstOrNull() ?: "custom-model"
            val finalModels = (models + defaultModel).distinct()
            val entity = AiProviderEntity(
                id = id,
                name = name.trim().ifBlank { "Custom AI" },
                badge = "CUSTOM",
                baseUrl = baseUrl.trim(),
                defaultModel = defaultModel,
                availableModelsCsv = finalModels.joinToString(","),
                protocol = protocol.name,
                apiKey = apiKey.trim(),
                isCustom = true,
                supportsVision = true,
                supportsThinking = true
            )
            dao.upsertProvider(entity)
            prefs.setActiveProvider(id, entity.defaultModel)
            _statusBanner.value = "Added ${entity.name} with ${finalModels.size} model(s)."
        }
    }

    fun deleteCustomProvider(id: String) {
        viewModelScope.launch {
            dao.deleteCustomProvider(id)
            if (settings.value.activeProviderId == id) {
                prefs.setActiveProvider("gemini", "gemini-2.5-flash")
            }
        }
    }

    fun toggleThinkingMode(enabled: Boolean) = viewModelScope.launch { prefs.setThinkingMode(enabled) }
    fun toggleWebSearch(enabled: Boolean) = viewModelScope.launch { prefs.setWebSearch(enabled) }
    fun toggleAlwaysTools(enabled: Boolean) = viewModelScope.launch { prefs.setAlwaysTools(enabled) }
    fun togglePlanMode(enabled: Boolean) = viewModelScope.launch { prefs.setPlanMode(enabled) }
    fun approveAndBuildPlan() {
        viewModelScope.launch {
            prefs.setPlanMode(false)
            sendChatMessage("Plan approved! Build it step-by-step in workspace '${settings.value.activeWorkspace}' and test the app.")
        }
    }
    fun toggleLowRamMode(enabled: Boolean) = viewModelScope.launch { prefs.setLowRamMode(enabled) }
    fun toggleDarkTheme(enabled: Boolean) = viewModelScope.launch { prefs.setDarkTheme(enabled) }
    fun setBuildTargetPreset(preset: String) = viewModelScope.launch { prefs.setBuildTarget(preset) }

    private fun resolveFileName(uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun decodeDownsampledBase64(uri: Uri, maxDim: Int): String? {
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            val maxActual = max(opts.outWidth, opts.outHeight)
            var sample = 1
            while (maxActual / sample > maxDim) sample *= 2

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null

            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 78, baos)
            bmp.recycle()
            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        }.getOrNull()
    }

    companion object {
        private val DEFAULT_APK_WORKFLOW_YAML = """
name: Build Android APK
on:
  push:
    branches: [ main, master ]
  workflow_dispatch:
permissions:
  contents: write
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v5
      - uses: actions/setup-java@v5
        with:
          distribution: 'temurin'
          java-version: '21'
      - name: Configure Android SDK & Keystore
        shell: bash
        run: |
          SDK_ROOT="${'$'}{ANDROID_HOME:-${'$'}{ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
          echo "ANDROID_HOME=${'$'}SDK_ROOT" >> "${'$'}GITHUB_ENV"
          echo "ANDROID_SDK_ROOT=${'$'}SDK_ROOT" >> "${'$'}GITHUB_ENV"
          SDKMANAGER="${'$'}(command -v sdkmanager || find "${'$'}SDK_ROOT" -name sdkmanager -type f 2>/dev/null | head -n 1 || true)"
          if [ -n "${'$'}SDKMANAGER" ]; then
            yes | "${'$'}SDKMANAGER" --sdk_root="${'$'}SDK_ROOT" --licenses > /dev/null 2>&1 || true
            "${'$'}SDKMANAGER" --sdk_root="${'$'}SDK_ROOT" "platform-tools" "platforms;android-36" "build-tools;36.0.0" || true
          fi
          [ -f debug.keystore ] || keytool -genkeypair -v -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Debug,O=Nexus,C=US"
          [ -f .env ] || cp -n .env.example .env 2>/dev/null || touch .env
          chmod +x gradlew
      - uses: gradle/actions/setup-gradle@v6
        with:
          cache-provider: 'basic'
      - run: ./gradlew :app:assembleDebug --no-daemon
      - uses: actions/upload-artifact@v6
        with:
          name: app-debug-apk
          path: app/build/outputs/apk/debug/*.apk
        """.trimIndent()
    }
}

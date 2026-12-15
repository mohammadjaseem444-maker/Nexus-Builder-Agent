package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.NexusSection
import com.example.ui.NexusViewModel
import com.example.ui.screens.AiStudioScreen
import com.example.ui.screens.AirFilesScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.LinuxScreen
import com.example.ui.screens.ProvidersScreen
import com.example.ui.theme.NexusBuilderTheme

private data class NavTabItem(
    val section: NexusSection,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    private var pendingOAuthUri by mutableStateOf<Uri?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.data?.scheme == "nexusbuilder") {
            pendingOAuthUri = intent.data
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.data?.scheme == "nexusbuilder") {
            pendingOAuthUri = intent?.data
        }
        enableEdgeToEdge()
        setContent {
            val vm: NexusViewModel = viewModel()
            val settings by vm.settings.collectAsStateWithLifecycle()
            val providers by vm.providers.collectAsStateWithLifecycle()
            val selectedSection by vm.selectedSection.collectAsStateWithLifecycle()
            val chatMessages by vm.chatMessages.collectAsStateWithLifecycle()
            val pendingAttachments by vm.pendingAttachments.collectAsStateWithLifecycle()
            val isAiGenerating by vm.isAiGenerating.collectAsStateWithLifecycle()
            val liveAgentStatus by vm.liveAgentStatus.collectAsStateWithLifecycle()
            val streamingTurn by vm.streamingTurn.collectAsStateWithLifecycle()
            val isAiEditingFile by vm.isAiEditingFile.collectAsStateWithLifecycle()
            val runtimeTestResult by vm.runtimeTestResult.collectAsStateWithLifecycle()
            val isRunningAppTest by vm.isRunningAppTest.collectAsStateWithLifecycle()
            val isRunningLinux by vm.isRunningLinux.collectAsStateWithLifecycle()
            val terminalHistory by vm.terminalHistory.collectAsStateWithLifecycle()
            val terminalCwd by vm.terminalCwd.collectAsStateWithLifecycle()
            val recentActivity by vm.recentActivity.collectAsStateWithLifecycle()
            val workspaces by vm.workspaces.collectAsStateWithLifecycle()
            val workspaceFiles by vm.workspaceFiles.collectAsStateWithLifecycle()
            val codeErrors by vm.codeErrors.collectAsStateWithLifecycle()
            val selectedFilePath by vm.selectedFilePath.collectAsStateWithLifecycle()
            val editorContent by vm.editorContent.collectAsStateWithLifecycle()
            val previewHtml by vm.previewHtml.collectAsStateWithLifecycle()
            val ramTelemetry by vm.ramTelemetry.collectAsStateWithLifecycle()
            val statusBanner by vm.statusBanner.collectAsStateWithLifecycle()
            val chatSessions by vm.chatSessions.collectAsStateWithLifecycle()
            val connectors by vm.connectors.collectAsStateWithLifecycle()
            val githubRepos by vm.githubRepos.collectAsStateWithLifecycle()
            val selectedGithubRepo by vm.selectedGithubRepo.collectAsStateWithLifecycle()
            val githubWorkflowStatus by vm.githubWorkflowStatus.collectAsStateWithLifecycle()
            val githubDevicePrompt by vm.githubDevicePrompt.collectAsStateWithLifecycle()
            val isSyncingConnector by vm.isSyncingConnector.collectAsStateWithLifecycle()

            val uriHandler = LocalUriHandler.current
            val snackbarHostState = remember { SnackbarHostState() }

            LaunchedEffect(pendingOAuthUri) {
                val uri = pendingOAuthUri ?: return@LaunchedEffect
                vm.handleOAuthRedirectUri(uri)
                pendingOAuthUri = null
            }

            LaunchedEffect(statusBanner) {
                statusBanner?.let { msg ->
                    snackbarHostState.showSnackbar(msg)
                    vm.clearStatusBanner()
                }
            }

            BackHandler(enabled = selectedSection != NexusSection.DASHBOARD) {
                vm.selectSection(NexusSection.DASHBOARD)
            }

            val photoPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.PickVisualMedia()
            ) { uri ->
                if (uri != null) vm.attachPhotoUri(uri)
            }

            val chatFilePicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) vm.attachFileUri(uri)
            }

            val workspaceFileImporter = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) vm.importFileToWorkspace(uri)
            }

            val zipExporter = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/zip")
            ) { uri ->
                if (uri != null) vm.exportProjectZip(uri)
            }

            val singleFileExporter = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("*/*")
            ) { uri ->
                if (uri != null) vm.exportCurrentFile(uri)
            }

            val navItems = remember {
                listOf(
                    NavTabItem(NexusSection.DASHBOARD, R.string.nav_dashboard, Icons.Rounded.Dashboard, Icons.Outlined.Dashboard, "nav_dashboard"),
                    NavTabItem(NexusSection.STUDIO, R.string.nav_studio, Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_studio"),
                    NavTabItem(NexusSection.LINUX, R.string.nav_linux, Icons.Rounded.Terminal, Icons.Outlined.Terminal, "nav_linux"),
                    NavTabItem(NexusSection.FILES, R.string.nav_files, Icons.Rounded.FolderOpen, Icons.Outlined.FolderOpen, "nav_files"),
                    NavTabItem(NexusSection.PROVIDERS, R.string.nav_providers, Icons.Rounded.Hub, Icons.Outlined.Hub, "nav_providers")
                )
            }

            NexusBuilderTheme(darkTheme = settings.darkThemeEnabled) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val useRail = maxWidth >= 600.dp

                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        contentWindowInsets = WindowInsets.safeDrawing,
                        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                        bottomBar = {
                            if (!useRail) {
                                NavigationBar(
                                    windowInsets = WindowInsets.navigationBars,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                                ) {
                                    navItems.forEach { item ->
                                        val selected = selectedSection == item.section
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { vm.selectSection(item.section) },
                                            icon = {
                                                Icon(
                                                    if (selected) item.selectedIcon else item.unselectedIcon,
                                                    contentDescription = stringResource(item.labelRes)
                                                )
                                            },
                                            label = {
                                                Text(
                                                    text = stringResource(item.labelRes),
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.labelSmall
                                                )
                                            },
                                            modifier = Modifier.testTag(item.testTag)
                                        )
                                    }
                                }
                            }
                        }
                    ) { innerPadding ->
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            if (useRail) {
                                NavigationRail(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                                ) {
                                    Spacer(Modifier.height(12.dp))
                                    navItems.forEach { item ->
                                        val selected = selectedSection == item.section
                                        NavigationRailItem(
                                            selected = selected,
                                            onClick = { vm.selectSection(item.section) },
                                            icon = {
                                                Icon(
                                                    if (selected) item.selectedIcon else item.unselectedIcon,
                                                    contentDescription = stringResource(item.labelRes)
                                                )
                                            },
                                            label = { Text(stringResource(item.labelRes)) },
                                            modifier = Modifier.testTag(item.testTag)
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            ) {
                                when (selectedSection) {
                                    NexusSection.DASHBOARD -> DashboardScreen(
                                        settings = settings,
                                        providers = providers,
                                        activities = recentActivity,
                                        files = workspaceFiles,
                                        errors = codeErrors,
                                        ram = ramTelemetry,
                                        onNavigate = vm::selectSection,
                                        onExportZipClick = { zipExporter.launch("${settings.activeWorkspace}.zip") }
                                    )

                                    NexusSection.STUDIO -> AiStudioScreen(
                                        settings = settings,
                                        providers = providers,
                                        chatSessions = chatSessions,
                                        messages = chatMessages,
                                        attachments = pendingAttachments,
                                        isGenerating = isAiGenerating,
                                        liveAgentStatus = liveAgentStatus,
                                        streamingTurn = streamingTurn,
                                        onSelectProvider = vm::selectProvider,
                                        onSelectModelInChat = vm::selectModelInChat,
                                        onOpenProvidersTab = { vm.selectSection(NexusSection.PROVIDERS) },
                                        onToggleThinking = vm::toggleThinkingMode,
                                        onToggleWebSearch = vm::toggleWebSearch,
                                        onToggleAlwaysTools = vm::toggleAlwaysTools,
                                        onTogglePlanMode = vm::togglePlanMode,
                                        onSelectBuildTarget = vm::setBuildTargetPreset,
                                        onAttachPhoto = {
                                            photoPicker.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        },
                                        onAttachFile = { chatFilePicker.launch(arrayOf("*/*")) },
                                        onRemoveAttachment = vm::removePendingAttachment,
                                        onSendPrompt = vm::sendChatMessage,
                                        onApprovePlan = vm::approveAndBuildPlan,
                                        onSelectSession = vm::selectChatSession,
                                        onNewChatSession = vm::createNewChatSession,
                                        onDeleteSession = vm::deleteChatSession,
                                        onClearChat = vm::clearWorkspaceChat,
                                        onOpenAirFiles = { vm.selectSection(NexusSection.FILES) },
                                        onExportZip = { zipExporter.launch("${settings.activeWorkspace}.zip") }
                                    )

                                    NexusSection.LINUX -> LinuxScreen(
                                        settings = settings,
                                        distros = vm.distros,
                                        cwdDisplay = terminalCwd,
                                        history = terminalHistory,
                                        isRunning = isRunningLinux,
                                        isTermuxInstalled = vm.isTermuxInstalled,
                                        onSelectDistro = vm::selectDistro,
                                        onRunCommand = vm::runLinuxCommand,
                                        onLaunchNativeTermux = vm::openNativeTermux,
                                        onAskAiToFix = vm::askAiToFixCommandError
                                    )

                                    NexusSection.FILES -> AirFilesScreen(
                                        settings = settings,
                                        workspaces = workspaces,
                                        files = workspaceFiles,
                                        errors = codeErrors,
                                        selectedFilePath = selectedFilePath,
                                        editorContent = editorContent,
                                        previewHtml = previewHtml,
                                        isAiEditing = isAiEditingFile,
                                        runtimeTestResult = runtimeTestResult,
                                        isRunningAppTest = isRunningAppTest,
                                        onSwitchWorkspace = vm::switchWorkspace,
                                        onCreateWorkspace = vm::createNewWorkspace,
                                        onOpenFile = vm::openFile,
                                        onEditorContentChange = vm::updateEditorContent,
                                        onSaveFile = vm::saveCurrentFile,
                                        onCreateFile = vm::createNewFile,
                                        onCreateFolder = vm::createNewFolder,
                                        onDeleteFile = vm::deleteWorkspaceFile,
                                        onImportFile = { workspaceFileImporter.launch(arrayOf("*/*")) },
                                        onExportZip = { zipExporter.launch("${settings.activeWorkspace}.zip") },
                                        onDownloadCurrentFile = {
                                            val fileName = selectedFilePath.substringAfterLast('/').ifBlank { "code.txt" }
                                            singleFileExporter.launch(fileName)
                                        },
                                        onAiQuickEdit = vm::editCurrentFileWithAi,
                                        onFixErrorWithAi = { err ->
                                            vm.selectSection(NexusSection.STUDIO)
                                            vm.sendChatMessage("Fix ${err.severity} in ${err.filePath} line ${err.line}: ${err.message}")
                                        },
                                        onRunSelfTest = vm::runWorkspaceSelfTest,
                                        onFixRuntimeReportWithAi = vm::fixRuntimeReportWithAi
                                    )

                                    NexusSection.PROVIDERS -> ProvidersScreen(
                                        settings = settings,
                                        providers = providers,
                                        connectors = connectors,
                                        githubRepos = githubRepos,
                                        selectedGithubRepo = selectedGithubRepo,
                                        githubWorkflowStatus = githubWorkflowStatus,
                                        githubDevicePrompt = githubDevicePrompt,
                                        isSyncingConnector = isSyncingConnector,
                                        ram = ramTelemetry,
                                        onSelectProvider = vm::selectProvider,
                                        onUpdateProviderConfig = vm::updateProviderConfig,
                                        onAddCustomProvider = vm::addCustomProvider,
                                        onDeleteCustomProvider = vm::deleteCustomProvider,
                                        onToggleLowRam = vm::toggleLowRamMode,
                                        onToggleDarkTheme = vm::toggleDarkTheme,
                                        onConnectGitHub = vm::connectGitHub,
                                        onStartGitHubOneTap = { clientId ->
                                            vm.startGitHubOneTapLogin(clientId) { url ->
                                                runCatching { uriHandler.openUri(url) }
                                            }
                                        },
                                        onCancelGitHubDeviceLogin = vm::cancelGitHubDeviceLogin,
                                        onToggleGithubAutoSync = vm::toggleGithubAutoSync,
                                        onSelectGitHubRepo = vm::selectGitHubRepo,
                                        onCreateGitHubRepo = vm::createAndSelectGitHubRepo,
                                        onPushWorkspaceToGitHub = vm::pushWorkspaceToGitHub,
                                        onRefreshGitHubBuildStatus = vm::refreshGitHubBuildStatus,
                                        onTestConnectConnector = vm::testAndConnectConnector,
                                        onStartPkceOAuth = { connectorId, clientId ->
                                            vm.startConnectorPkceOAuth(connectorId, clientId) { url ->
                                                runCatching { uriHandler.openUri(url) }
                                            }
                                        },
                                        onAddCustomConnector = vm::addCustomConnector,
                                        onDeleteConnector = vm::deleteConnector
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

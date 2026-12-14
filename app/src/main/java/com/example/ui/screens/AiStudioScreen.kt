package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ai.AiAttachment
import com.example.data.ai.ToolExecutor
import com.example.data.local.AiProviderEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.preferences.NexusSettings
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NexusSemanticColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiStudioScreen(
    settings: NexusSettings,
    providers: List<AiProviderEntity>,
    chatSessions: List<ChatSessionEntity>,
    messages: List<ChatMessageEntity>,
    attachments: List<AiAttachment>,
    isGenerating: Boolean,
    liveAgentStatus: String?,
    onSelectProvider: (AiProviderEntity, String) -> Unit,
    onSelectModelInChat: (String) -> Unit,
    onOpenProvidersTab: () -> Unit,
    onToggleThinking: (Boolean) -> Unit,
    onToggleWebSearch: (Boolean) -> Unit,
    onToggleAlwaysTools: (Boolean) -> Unit,
    onTogglePlanMode: (Boolean) -> Unit,
    onSelectBuildTarget: (String) -> Unit,
    onAttachPhoto: () -> Unit,
    onAttachFile: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSendPrompt: (String) -> Unit,
    onApprovePlan: () -> Unit,
    onSelectSession: (Long) -> Unit,
    onNewChatSession: () -> Unit,
    onDeleteSession: (Long) -> Unit,
    onClearChat: () -> Unit,
    onOpenAirFiles: () -> Unit,
    onExportZip: () -> Unit,
    modifier: Modifier = Modifier
) {
    var inputText by remember { mutableStateOf("") }
    var showTargetMenu by remember { mutableStateOf(false) }
    var showModelMenu by remember { mutableStateOf(false) }
    var showAddModelDialog by remember { mutableStateOf(false) }
    var showToolsInfoDialog by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    val activeProvider = providers.find { it.id == settings.activeProviderId }
    val providerModels = remember(activeProvider?.availableModelsCsv) {
        activeProvider?.availableModelsCsv
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?: listOf(settings.activeModel)
    }

    val buildPresets = listOf(
        "Full-Stack SaaS",
        "Full-Stack Website",
        "Android Compose App",
        "Python FastAPI",
        "General Chat"
    )

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Top Provider, In-Chat Model Switcher & Capability Bar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 2.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Provider horizontal chips
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(providers, key = { it.id }) { p ->
                        val selected = p.id == settings.activeProviderId
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectProvider(p, p.defaultModel) },
                            label = {
                                Text(
                                    p.name.substringBefore(" ("),
                                    style = MaterialTheme.typography.labelLarge
                                )
                            },
                            leadingIcon = if (selected) {
                                { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null,
                            modifier = Modifier.testTag("studio_provider_${p.id}")
                        )
                    }
                }

                // Direct In-Chat Model Switcher + Target + Thinking + Web Search + Tools
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        Box {
                            FilledTonalButton(
                                onClick = { showModelMenu = true },
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("in_chat_model_switcher"),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Rounded.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = settings.activeModel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                                providerModels.forEach { m ->
                                    DropdownMenuItem(
                                        text = { Text(m, style = MaterialTheme.typography.bodyMedium) },
                                        leadingIcon = if (m == settings.activeModel) {
                                            { Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                                        } else null,
                                        onClick = {
                                            onSelectModelInChat(m)
                                            showModelMenu = false
                                        }
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("+ Add New Model ID") },
                                    leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                                    onClick = {
                                        showModelMenu = false
                                        showAddModelDialog = true
                                    }
                                )
                            }
                        }
                    }

                    item {
                        Box {
                            AssistChip(
                                onClick = { showTargetMenu = true },
                                label = { Text(settings.buildTargetPreset, maxLines = 1) },
                                leadingIcon = { Icon(Icons.Rounded.Layers, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            )
                            DropdownMenu(expanded = showTargetMenu, onDismissRequest = { showTargetMenu = false }) {
                                buildPresets.forEach { preset ->
                                    DropdownMenuItem(
                                        text = { Text(preset) },
                                        onClick = {
                                            onSelectBuildTarget(preset)
                                            showTargetMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    item {
                        FilterChip(
                            selected = settings.planModeEnabled,
                            onClick = { onTogglePlanMode(!settings.planModeEnabled) },
                            label = { Text("Plan") },
                            leadingIcon = { Icon(Icons.Rounded.Assignment, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("toggle_plan_mode")
                        )
                    }
                    item {
                        FilterChip(
                            selected = settings.thinkingModeEnabled,
                            onClick = { onToggleThinking(!settings.thinkingModeEnabled) },
                            label = { Text("Thinking") },
                            leadingIcon = { Icon(Icons.Rounded.Psychology, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("toggle_thinking")
                        )
                    }
                    item {
                        FilterChip(
                            selected = settings.webSearchEnabled,
                            onClick = { onToggleWebSearch(!settings.webSearchEnabled) },
                            label = { Text("Web Search") },
                            leadingIcon = { Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("toggle_web_search")
                        )
                    }
                    item {
                        FilterChip(
                            selected = settings.alwaysToolsEnabled,
                            onClick = { onToggleAlwaysTools(!settings.alwaysToolsEnabled) },
                            label = { Text("11 AI Tools") },
                            leadingIcon = { Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("toggle_always_tools")
                        )
                    }
                    item {
                        IconButton(
                            onClick = { showHistorySheet = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chat_history_button")
                        ) {
                            Icon(Icons.Rounded.History, contentDescription = "Chat history", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    item {
                        IconButton(
                            onClick = onNewChatSession,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("new_chat_button")
                        ) {
                            Icon(Icons.Rounded.AddComment, contentDescription = "New chat", tint = MaterialTheme.colorScheme.secondary)
                        }
                    }
                    item {
                        IconButton(
                            onClick = { showToolsInfoDialog = true },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Info, contentDescription = "Inspect AI tools", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    item {
                        IconButton(
                            onClick = onClearChat,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear chat", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                // Helpful API key prompt if current provider key isn't entered yet
                if (activeProvider != null && activeProvider.apiKey.isBlank()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenProvidersTab),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "Enter your ${activeProvider.name} API key in Providers to start chatting live",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                "Set Key",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        // Chat Feed
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (messages.isEmpty()) {
                item(key = "studio_empty") {
                    StudioWelcomeStarter(
                        onQuickPrompt = { prompt -> onSendPrompt(prompt) }
                    )
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    val isLatestAssistant = msg.role != "user" && msg.id == messages.lastOrNull()?.id
                    ChatMessageCard(
                        msg = msg,
                        showApprovePlan = isLatestAssistant && settings.planModeEnabled,
                        onApprovePlan = onApprovePlan,
                        onCopy = { clipboard.setText(AnnotatedString(msg.content)) },
                        onOpenFiles = onOpenAirFiles,
                        onExportZip = onExportZip
                    )
                }
            }

            if (isGenerating) {
                item(key = "generating_indicator") {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = liveAgentStatus ?: "${activeProvider?.name ?: "AI"} (${settings.activeModel}) is generating...",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }

        // Pending Attachments Bar
        AnimatedVisibility(visible = attachments.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(attachments, key = { it.name }) { att ->
                    InputChip(
                        selected = true,
                        onClick = { onRemoveAttachment(att.name) },
                        label = { Text(att.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = {
                            Icon(
                                if (att.imageBase64 != null) Icons.Rounded.Image else Icons.Rounded.Description,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        trailingIcon = {
                            Icon(Icons.Rounded.Close, contentDescription = "Remove attachment", modifier = Modifier.size(16.dp))
                        }
                    )
                }
            }
        }

        // Composer Bar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 4.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = onAttachPhoto,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("attach_photo_button")
                ) {
                    Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = "Attach photo", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(
                    onClick = onAttachFile,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("attach_file_button")
                ) {
                    Icon(Icons.Rounded.AttachFile, contentDescription = "Attach file", tint = MaterialTheme.colorScheme.secondary)
                }
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            if (settings.planModeEnabled) "Describe what to plan..."
                            else "Ask with Nexus or build..."
                        )
                    },
                    maxLines = 4,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_prompt_input"),
                    shape = RoundedCornerShape(16.dp)
                )
                FilledIconButton(
                    onClick = {
                        val toSend = inputText
                        inputText = ""
                        onSendPrompt(toSend)
                    },
                    enabled = inputText.isNotBlank() && !isGenerating,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("send_prompt_button")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send prompt")
                }
            }
        }
    }

    if (showAddModelDialog) {
        var newModelText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddModelDialog = false },
            title = { Text("Add Model to ${activeProvider?.name ?: "Provider"}") },
            text = {
                OutlinedTextField(
                    value = newModelText,
                    onValueChange = { newModelText = it },
                    label = { Text("Model ID (e.g. gemini-2.5-pro)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSelectModelInChat(newModelText)
                        showAddModelDialog = false
                    },
                    enabled = newModelText.isNotBlank(),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) { Text("Add & Use") }
            },
            dismissButton = {
                TextButton(onClick = { showAddModelDialog = false }, modifier = Modifier.heightIn(min = 44.dp)) { Text("Cancel") }
            }
        )
    }

    if (showToolsInfoDialog) {
        AlertDialog(
            onDismissRequest = { showToolsInfoDialog = false },
            title = { Text("AI Studio Autonomous Tools (11)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val toolSpecs = listOf(
                        "list_files" to "Inspect workspace directory tree",
                        "read_file" to "Read code files before editing",
                        "write_file" to "Create or rewrite full files",
                        "replace_in_file" to "Patch targeted code blocks",
                        "delete_file" to "Remove obsolete files",
                        "grep_code" to "Search symbols across workspace",
                        "run_linux" to "Execute shell/POSIX commands",
                        "scan_errors" to "Run live syntax & security checks",
                        "run_app_test" to "Launch & test app in live WebView",
                        "search_web" to "Fetch live web documentation",
                        "call_mcp" to "Invoke connected GitHub/MCP server tools"
                    )
                    toolSpecs.forEach { (name, desc) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(name, fontFamily = JetBrainsMonoFamily, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text("— $desc", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showToolsInfoDialog = false }, modifier = Modifier.heightIn(min = 44.dp)) {
                    Text("Got it")
                }
            }
        )
    }

    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Chat History (${chatSessions.size})",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Button(
                        onClick = {
                            onNewChatSession()
                            showHistorySheet = false
                        },
                        modifier = Modifier.heightIn(min = 44.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New Chat")
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(chatSessions, key = { it.id }) { session ->
                        val isActive = session.id == settings.activeSessionId
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    onSelectSession(session.id)
                                    showHistorySheet = false
                                },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isActive) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                width = if (isActive) 1.5.dp else 1.dp,
                                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = session.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (isActive) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.primary,
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    "Active",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (session.lastPreview.isNotBlank()) {
                                        Text(
                                            text = session.lastPreview,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = "${session.workspaceName} • ${session.messageCount} msg(s)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteSession(session.id) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete chat session",
                                        tint = MaterialTheme.colorScheme.error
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

@Composable
private fun StudioWelcomeStarter(
    onQuickPrompt: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 56.dp, bottom = 24.dp, start = 12.dp, end = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(34.dp)
        )
        Text(
            text = "Ask with Nexus or build",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 4.dp),
            modifier = Modifier.padding(top = 4.dp)
        ) {
            items(
                listOf(
                    "Build a SaaS landing page",
                    "Create a todo web app",
                    "Help me plan an app"
                )
            ) { chipPrompt ->
                SuggestionChip(
                    onClick = { onQuickPrompt(chipPrompt) },
                    label = {
                        Text(
                            chipPrompt,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun ChatMessageCard(
    msg: ChatMessageEntity,
    showApprovePlan: Boolean,
    onApprovePlan: () -> Unit,
    onCopy: () -> Unit,
    onOpenFiles: () -> Unit,
    onExportZip: () -> Unit
) {
    val isUser = msg.role == "user"
    var showThought by remember(msg.id) { mutableStateOf(false) }
    val toolLogs = remember(msg.toolLogsJson) { ToolExecutor.deserializeLogs(msg.toolLogsJson) }
    val webSources = remember(msg.webSourcesJson) { ToolExecutor.deserializeSources(msg.webSourcesJson) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 560.dp),
            shape = RoundedCornerShape(16.dp),
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(
                1.dp,
                if (isUser) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
            )
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isUser) {
                    Text(
                        text = "${msg.providerName} • ${msg.modelName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (msg.attachmentSummary.isNotBlank()) {
                    Text(
                        text = "Attachments: ${msg.attachmentSummary}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                if (msg.thinkingTrace.isNotBlank()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showThought = !showThought },
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Rounded.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                                    Text("Thinking Process", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                                }
                                Icon(
                                    if (showThought) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = "Toggle thinking trace",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            AnimatedVisibility(visible = showThought) {
                                Text(
                                    text = msg.thinkingTrace,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = JetBrainsMonoFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                        }
                    }
                }

                Text(
                    text = msg.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (toolLogs.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("AI Always Tools Executed:", style = MaterialTheme.typography.labelSmall, color = NexusSemanticColors.Success)
                        toolLogs.forEach { log ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        if (log.status == "SUCCESS") Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                                        contentDescription = null,
                                        tint = if (log.status == "SUCCESS") NexusSemanticColors.Success else MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "${log.toolName}(${log.target}): ${log.summary}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFamily,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                if (webSources.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Web Search Sources:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        webSources.forEach { src ->
                            Text(
                                text = "• ${src.title} — ${src.url}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (!isUser) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        if (showApprovePlan) {
                            Button(
                                onClick = onApprovePlan,
                                modifier = Modifier.heightIn(min = 38.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Approve & Build", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        OutlinedButton(
                            onClick = onCopy,
                            modifier = Modifier.heightIn(min = 38.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy", style = MaterialTheme.typography.labelSmall)
                        }
                        if (toolLogs.isNotEmpty()) {
                            OutlinedButton(
                                onClick = onOpenFiles,
                                modifier = Modifier.heightIn(min = 38.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Air Files", style = MaterialTheme.typography.labelSmall)
                            }
                            FilledTonalButton(
                                onClick = onExportZip,
                                modifier = Modifier.heightIn(min = 38.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("ZIP", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

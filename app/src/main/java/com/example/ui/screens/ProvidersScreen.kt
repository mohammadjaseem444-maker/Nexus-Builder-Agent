package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.connectors.GitHubDeviceCodeInfo
import com.example.data.connectors.GitHubRepoItem
import com.example.data.connectors.GitHubWorkflowStatus
import com.example.data.local.AiProviderEntity
import com.example.data.local.ConnectorEntity
import com.example.data.local.ProviderProtocol
import com.example.data.preferences.NexusSettings
import com.example.ui.RamTelemetry

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProvidersScreen(
    settings: NexusSettings,
    providers: List<AiProviderEntity>,
    connectors: List<ConnectorEntity>,
    githubRepos: List<GitHubRepoItem>,
    selectedGithubRepo: String,
    githubWorkflowStatus: GitHubWorkflowStatus?,
    githubDevicePrompt: GitHubDeviceCodeInfo?,
    isSyncingConnector: Boolean,
    ram: RamTelemetry,
    onSelectProvider: (AiProviderEntity, String) -> Unit,
    onUpdateProviderConfig: (AiProviderEntity, String, String, List<String>) -> Unit,
    onAddCustomProvider: (String, String, String, String, ProviderProtocol) -> Unit,
    onDeleteCustomProvider: (String) -> Unit,
    onToggleLowRam: (Boolean) -> Unit,
    onToggleDarkTheme: (Boolean) -> Unit,
    onConnectGitHub: (String) -> Unit,
    onStartGitHubOneTap: (String) -> Unit,
    onCancelGitHubDeviceLogin: () -> Unit,
    onToggleGithubAutoSync: (Boolean) -> Unit,
    onSelectGitHubRepo: (String) -> Unit,
    onCreateGitHubRepo: (String, Boolean) -> Unit,
    onPushWorkspaceToGitHub: (Boolean) -> Unit,
    onRefreshGitHubBuildStatus: () -> Unit,
    onTestConnectConnector: (ConnectorEntity, String, String) -> Unit,
    onStartPkceOAuth: (String, String) -> Unit,
    onAddCustomConnector: (String, String, String, String, String) -> Unit,
    onDeleteConnector: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var editingProvider by remember { mutableStateOf<AiProviderEntity?>(null) }
    var showAddCustomDialog by remember { mutableStateOf(false) }
    val connectedCount = remember(connectors) { connectors.count { it.isConnected } }

    Column(modifier = modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("AI Models") },
                modifier = Modifier.testTag("providers_tab_models")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = {
                    Text(if (connectedCount > 0) "GitHub & MCP ($connectedCount)" else "GitHub & MCP")
                },
                modifier = Modifier.testTag("providers_tab_connectors")
            )
        }

        if (selectedTab == 1) {
            ConnectorsPane(
                settings = settings,
                activeWorkspace = settings.activeWorkspace,
                connectors = connectors,
                githubRepos = githubRepos,
                selectedGithubRepo = selectedGithubRepo,
                githubWorkflowStatus = githubWorkflowStatus,
                githubDevicePrompt = githubDevicePrompt,
                isSyncingConnector = isSyncingConnector,
                onConnectGitHub = onConnectGitHub,
                onStartGitHubOneTap = onStartGitHubOneTap,
                onCancelGitHubDeviceLogin = onCancelGitHubDeviceLogin,
                onToggleGithubAutoSync = onToggleGithubAutoSync,
                onSelectGitHubRepo = onSelectGitHubRepo,
                onCreateGitHubRepo = onCreateGitHubRepo,
                onPushWorkspaceToGitHub = onPushWorkspaceToGitHub,
                onRefreshGitHubBuildStatus = onRefreshGitHubBuildStatus,
                onTestConnectConnector = onTestConnectConnector,
                onStartPkceOAuth = onStartPkceOAuth,
                onAddCustomConnector = onAddCustomConnector,
                onDeleteConnector = onDeleteConnector,
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("AI Providers & Models", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Add your API keys & multiple models for Gemini, OpenAI, Claude, Grok, Groq, OpenRouter, AgentRouter, SambaNova, Cerebras & Custom",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = { showAddCustomDialog = true },
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .testTag("add_custom_provider_button"),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Custom")
                }
            }
        }

        // Performance & Theme Controls for 1-2 GB RAM phones
        item(key = "device_tuning") {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Device & Memory Optimization", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("1-2 GB RAM Smooth Mode", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Downsamples photos (RGB_565), caps buffers & keeps UI fluid (${ram.availableRamMb} MB free)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.lowRamModeEnabled,
                            onCheckedChange = onToggleLowRam,
                            modifier = Modifier.testTag("low_ram_switch")
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Obsidian Dark Theme", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "High-contrast developer theme for OLED screens",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.darkThemeEnabled,
                            onCheckedChange = onToggleDarkTheme,
                            modifier = Modifier.testTag("dark_theme_switch")
                        )
                    }
                }
            }
        }

        items(providers, key = { it.id }) { provider ->
            val isActive = settings.activeProviderId == provider.id
            val isConfigured = provider.apiKey.isNotBlank()
            val models = remember(provider.availableModelsCsv) {
                provider.availableModelsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
            }
            val currentModel = if (isActive) settings.activeModel else provider.defaultModel

            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isActive) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    }
                ),
                border = BorderStroke(
                    width = if (isActive) 1.5.dp else 1.dp,
                    color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                )
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(provider.name, style = MaterialTheme.typography.titleMedium)
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        provider.badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (isConfigured) "Key Saved (••••${provider.apiKey.takeLast(4)}) • ${models.size} model(s)"
                                else "API Key not set • ${models.size} model(s)",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isConfigured) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (isActive) {
                            FilledTonalButton(
                                onClick = {},
                                modifier = Modifier.heightIn(min = 42.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Active")
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onSelectProvider(provider, provider.defaultModel) },
                                modifier = Modifier
                                    .heightIn(min = 42.dp)
                                    .testTag("activate_provider_${provider.id}"),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Text("Select")
                            }
                        }
                    }

                    // Multi-Model quick selector strip inside each provider card
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(models, key = { "${provider.id}_$it" }) { m ->
                            FilterChip(
                                selected = currentModel == m,
                                onClick = { onSelectProvider(provider, m) },
                                label = { Text(m, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (provider.isCustom) {
                            OutlinedButton(
                                onClick = { onDeleteCustomProvider(provider.id) },
                                modifier = Modifier.heightIn(min = 40.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Delete")
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        FilledTonalButton(
                            onClick = { editingProvider = provider },
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .testTag("config_provider_${provider.id}"),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Key & Models")
                        }
                    }
                }
            }
        }
        }
        }
    }

    editingProvider?.let { target ->
        ConfigureProviderDialog(
            provider = target,
            onDismiss = { editingProvider = null },
            onSave = { key, defaultModel, modelsList ->
                onUpdateProviderConfig(target, key, defaultModel, modelsList)
                editingProvider = null
            }
        )
    }

    if (showAddCustomDialog) {
        AddCustomProviderDialog(
            onDismiss = { showAddCustomDialog = false },
            onAdd = { name, url, modelsCsv, key, protocol ->
                onAddCustomProvider(name, url, modelsCsv, key, protocol)
                showAddCustomDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfigureProviderDialog(
    provider: AiProviderEntity,
    onDismiss: () -> Unit,
    onSave: (String, String, List<String>) -> Unit
) {
    var apiKey by remember(provider.id) { mutableStateOf(provider.apiKey) }
    var selectedDefault by remember(provider.id) { mutableStateOf(provider.defaultModel) }
    var modelsList by remember(provider.id) {
        mutableStateOf(
            provider.availableModelsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
        )
    }
    var newModelInput by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configure ${provider.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Endpoint: ${provider.baseUrl}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key (saved locally)") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Toggle key visibility"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("provider_key_input")
                )

                Text("Models (tap to set default, × to remove):", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    modelsList.forEach { m ->
                        InputChip(
                            selected = selectedDefault == m,
                            onClick = { selectedDefault = m },
                            label = { Text(m, style = MaterialTheme.typography.labelSmall) },
                            trailingIcon = if (modelsList.size > 1) {
                                {
                                    IconButton(
                                        onClick = {
                                            val updated = modelsList.filterNot { it == m }
                                            modelsList = updated
                                            if (selectedDefault == m) {
                                                selectedDefault = updated.firstOrNull().orEmpty()
                                            }
                                        },
                                        modifier = Modifier.size(18.dp)
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Remove model", modifier = Modifier.size(14.dp))
                                    }
                                }
                            } else null
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newModelInput,
                        onValueChange = { newModelInput = it },
                        label = { Text("Add custom model ID") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("add_model_input")
                    )
                    FilledTonalButton(
                        onClick = {
                            val clean = newModelInput.trim()
                            if (clean.isNotBlank()) {
                                if (!modelsList.contains(clean)) {
                                    modelsList = modelsList + clean
                                }
                                selectedDefault = clean
                                newModelInput = ""
                            }
                        },
                        enabled = newModelInput.isNotBlank(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("add_model_button")
                    ) {
                        Text("+ Add")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(apiKey, selectedDefault, modelsList) },
                modifier = Modifier.heightIn(min = 44.dp).testTag("save_provider_config_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 44.dp)) { Text("Cancel") }
        }
    )
}

@Composable
private fun AddCustomProviderDialog(
    onDismiss: () -> Unit,
    onAdd: (String, String, String, String, ProviderProtocol) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("https://api.example.com/v1/chat/completions") }
    var modelsCsv by remember { mutableStateOf("custom-coder-v1, custom-fast-v1") }
    var apiKey by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(ProviderProtocol.OPENAI_COMPATIBLE) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Custom AI Provider") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Provider Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("custom_provider_name")
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base API URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = modelsCsv,
                    onValueChange = { modelsCsv = it },
                    label = { Text("Models (comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = protocol == ProviderProtocol.OPENAI_COMPATIBLE,
                        onClick = { protocol = ProviderProtocol.OPENAI_COMPATIBLE },
                        label = { Text("OpenAI", style = MaterialTheme.typography.labelSmall) }
                    )
                    FilterChip(
                        selected = protocol == ProviderProtocol.ANTHROPIC_MESSAGES,
                        onClick = { protocol = ProviderProtocol.ANTHROPIC_MESSAGES },
                        label = { Text("Claude", style = MaterialTheme.typography.labelSmall) }
                    )
                    FilterChip(
                        selected = protocol == ProviderProtocol.GEMINI_API,
                        onClick = { protocol = ProviderProtocol.GEMINI_API },
                        label = { Text("Gemini", style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(name, baseUrl, modelsCsv, apiKey, protocol) },
                enabled = name.isNotBlank() && baseUrl.isNotBlank(),
                modifier = Modifier.heightIn(min = 44.dp).testTag("confirm_add_custom_provider")
            ) {
                Text("Add Provider")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 44.dp)) { Text("Cancel") }
        }
    )
}

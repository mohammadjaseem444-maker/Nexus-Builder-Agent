package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.connectors.GitHubRepoItem
import com.example.data.connectors.GitHubWorkflowStatus
import com.example.data.local.ConnectorEntity
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NexusSemanticColors

@Composable
fun ConnectorsPane(
    activeWorkspace: String,
    connectors: List<ConnectorEntity>,
    githubRepos: List<GitHubRepoItem>,
    selectedGithubRepo: String,
    githubWorkflowStatus: GitHubWorkflowStatus?,
    isSyncingConnector: Boolean,
    onConnectGitHub: (String) -> Unit,
    onSelectGitHubRepo: (String) -> Unit,
    onCreateGitHubRepo: (String, Boolean) -> Unit,
    onPushWorkspaceToGitHub: (Boolean) -> Unit,
    onRefreshGitHubBuildStatus: () -> Unit,
    onTestConnectConnector: (ConnectorEntity, String, String) -> Unit,
    onAddCustomConnector: (String, String, String, String, String) -> Unit,
    onDeleteConnector: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val githubConnector = remember(connectors) { connectors.find { it.id == "github" } }
    val otherConnectors = remember(connectors) { connectors.filter { it.id != "github" } }

    var githubTokenInput by remember(githubConnector?.authToken) {
        mutableStateOf(githubConnector?.authToken.orEmpty())
    }
    var showToken by remember { mutableStateOf(false) }
    var showRepoMenu by remember { mutableStateOf(false) }
    var showCreateRepoDialog by remember { mutableStateOf(false) }
    var includeApkWorkflow by remember { mutableStateOf(true) }
    var editingConnector by remember { mutableStateOf<ConnectorEntity?>(null) }
    var showAddConnectorDialog by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // GitHub Connect & Auto APK Build Hero Card
        item(key = "github_connect_card") {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (githubConnector?.isConnected == true) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    }
                ),
                border = BorderStroke(
                    width = if (githubConnector?.isConnected == true) 1.5.dp else 1.dp,
                    color = if (githubConnector?.isConnected == true) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                    }
                )
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Code,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                            Column {
                                Text("GitHub Connect & Auto APK", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = githubConnector?.statusText ?: "Add GitHub PAT to connect",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (githubConnector?.isConnected == true) {
                                        NexusSemanticColors.Success
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (isSyncingConnector) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }

                    OutlinedTextField(
                        value = githubTokenInput,
                        onValueChange = { githubTokenInput = it },
                        label = { Text("GitHub Personal Access Token (repo + workflow)") },
                        singleLine = true,
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(
                                onClick = { showToken = !showToken },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Toggle GitHub token visibility"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("github_pat_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onConnectGitHub(githubTokenInput) },
                            enabled = githubTokenInput.isNotBlank() && !isSyncingConnector,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .testTag("connect_github_button")
                        ) {
                            Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (githubConnector?.isConnected == true) "Reconnect" else "Connect GitHub")
                        }
                        if (githubConnector?.isConnected == true) {
                            OutlinedButton(
                                onClick = { showCreateRepoDialog = true },
                                enabled = !isSyncingConnector,
                                modifier = Modifier
                                    .heightIn(min = 44.dp)
                                    .testTag("create_github_repo_button")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("New Repo")
                            }
                        }
                    }

                    if (githubConnector?.isConnected == true) {
                        Box {
                            OutlinedButton(
                                onClick = { showRepoMenu = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .testTag("github_repo_picker")
                            ) {
                                Icon(Icons.Rounded.FolderSpecial, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = selectedGithubRepo.ifBlank { "Select GitHub Repository" },
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
                            }
                            DropdownMenu(
                                expanded = showRepoMenu,
                                onDismissRequest = { showRepoMenu = false }
                            ) {
                                if (githubRepos.isEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text("Tap Reconnect or + New Repo") },
                                        onClick = { showRepoMenu = false }
                                    )
                                } else {
                                    githubRepos.forEach { repo ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    "${repo.fullName}${if (repo.isPrivate) " (private)" else ""}",
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            leadingIcon = if (repo.fullName == selectedGithubRepo) {
                                                { Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                                            } else null,
                                            onClick = {
                                                onSelectGitHubRepo(repo.fullName)
                                                showRepoMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Include Auto APK Workflow (.github/workflows/build-apk.yml)",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Checkbox(
                                checked = includeApkWorkflow,
                                onCheckedChange = { includeApkWorkflow = it }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = { onPushWorkspaceToGitHub(includeApkWorkflow) },
                                enabled = selectedGithubRepo.isNotBlank() && !isSyncingConnector,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                                    .testTag("push_github_workspace_button")
                            ) {
                                Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Push '$activeWorkspace'", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = onRefreshGitHubBuildStatus,
                                enabled = selectedGithubRepo.isNotBlank() && !isSyncingConnector,
                                modifier = Modifier
                                    .heightIn(min = 44.dp)
                                    .testTag("check_github_build_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Build Status")
                            }
                        }
                    }

                    if (githubWorkflowStatus != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val badge = buildString {
                                    append("Actions: ${githubWorkflowStatus.latestStatus}")
                                    if (githubWorkflowStatus.latestConclusion.isNotBlank()) {
                                        append(" (${githubWorkflowStatus.latestConclusion})")
                                    }
                                }
                                Text(badge, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        onClick = { runCatching { uriHandler.openUri(githubWorkflowStatus.runUrl) } },
                                        modifier = Modifier.heightIn(min = 40.dp)
                                    ) {
                                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Open Actions")
                                    }
                                    if (githubWorkflowStatus.latestReleaseApkUrl.isNotBlank()) {
                                        Button(
                                            onClick = { runCatching { uriHandler.openUri(githubWorkflowStatus.latestReleaseApkUrl) } },
                                            modifier = Modifier.heightIn(min = 40.dp)
                                        ) {
                                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Download APK")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
                    ) {
                        Text(
                            text = "CI Auto-Fix Ready: Repo includes .github/workflows/build-apk.yml with JDK 21, Android SDK 36, auto debug.keystore generation, .env fallback & automatic GitHub Release APK upload.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }

        // MCP Servers & App Connectors Header
        item(key = "mcp_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("MCP Servers & App Connectors", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Connect MCP JSON-RPC servers or REST/Webhook apps — AI can call them via call_mcp",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = { showAddConnectorDialog = true },
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .testTag("add_connector_button"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add MCP / App")
                }
            }
        }

        items(otherConnectors, key = { it.id }) { connector ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (connector.isConnected) {
                        MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.2f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    }
                ),
                border = BorderStroke(
                    1.dp,
                    if (connector.isConnected) NexusSemanticColors.Success.copy(alpha = 0.6f)
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                )
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                Text(connector.name, style = MaterialTheme.typography.titleMedium)
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = if (connector.category == "MCP_SERVER") "MCP" else "APP",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = connector.statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (connector.isConnected) NexusSemanticColors.Success else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (connector.isConnected) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = "Connected", tint = NexusSemanticColors.Success)
                        }
                    }

                    Text(
                        text = connector.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (connector.endpointUrl.isNotBlank()) {
                        Text(
                            text = connector.endpointUrl,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFamily,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (connector.toolsSummary.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = connector.toolsSummary,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFamily,
                                modifier = Modifier.fillMaxWidth().padding(8.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (connector.id.startsWith("conn_")) {
                            OutlinedButton(
                                onClick = { onDeleteConnector(connector.id) },
                                modifier = Modifier.heightIn(min = 40.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Delete")
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        FilledTonalButton(
                            onClick = { editingConnector = connector },
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .testTag("config_connector_${connector.id}")
                        ) {
                            Icon(Icons.Rounded.Cable, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (connector.isConnected) "Configure / Retest" else "Connect & Test")
                        }
                    }
                }
            }
        }
    }

    if (showCreateRepoDialog) {
        var repoName by remember { mutableStateOf(activeWorkspace.replace(" ", "-")) }
        var isPrivate by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showCreateRepoDialog = false },
            title = { Text("Create GitHub Repository") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = repoName,
                        onValueChange = { repoName = it },
                        label = { Text("Repository Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Private Repository", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateGitHubRepo(repoName, isPrivate)
                        showCreateRepoDialog = false
                    },
                    enabled = repoName.isNotBlank(),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) { Text("Create Repo") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateRepoDialog = false }, modifier = Modifier.heightIn(min = 44.dp)) { Text("Cancel") }
            }
        )
    }

    editingConnector?.let { target ->
        var endpoint by remember(target.id) { mutableStateOf(target.endpointUrl) }
        var token by remember(target.id) { mutableStateOf(target.authToken) }
        AlertDialog(
            onDismissRequest = { editingConnector = null },
            title = { Text("Connect ${target.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = endpoint,
                        onValueChange = { endpoint = it },
                        label = { Text("Endpoint URL (https://...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text("Bearer Token / API Key (optional)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onTestConnectConnector(target, endpoint, token)
                        editingConnector = null
                    },
                    enabled = endpoint.isNotBlank(),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) { Text("Test & Connect") }
            },
            dismissButton = {
                TextButton(onClick = { editingConnector = null }, modifier = Modifier.heightIn(min = 44.dp)) { Text("Cancel") }
            }
        )
    }

    if (showAddConnectorDialog) {
        var name by remember { mutableStateOf("") }
        var category by remember { mutableStateOf("MCP_SERVER") }
        var description by remember { mutableStateOf("") }
        var endpoint by remember { mutableStateOf("https://") }
        var token by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAddConnectorDialog = false },
            title = { Text("Add MCP Server or App") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = category == "MCP_SERVER",
                            onClick = { category = "MCP_SERVER" },
                            label = { Text("MCP Server") }
                        )
                        FilterChip(
                            selected = category == "APP_CONNECTOR",
                            onClick = { category = "APP_CONNECTOR" },
                            label = { Text("App / Webhook") }
                        )
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name (e.g. Linear MCP, Slack)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = endpoint,
                        onValueChange = { endpoint = it },
                        label = { Text("Endpoint URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Description (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text("Auth Token / API Key (optional)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddCustomConnector(name, category, description, endpoint, token)
                        showAddConnectorDialog = false
                    },
                    enabled = name.isNotBlank() && endpoint.startsWith("http"),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) { Text("Add & Connect") }
            },
            dismissButton = {
                TextButton(onClick = { showAddConnectorDialog = false }, modifier = Modifier.heightIn(min = 44.dp)) { Text("Cancel") }
            }
        )
    }
}

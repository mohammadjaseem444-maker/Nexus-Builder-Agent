package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.ai.RuntimeTestResult
import com.example.data.local.CodeErrorItem
import com.example.data.local.WorkspaceFileItem
import com.example.data.preferences.NexusSettings
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NexusSemanticColors

@Composable
fun AirFilesScreen(
    settings: NexusSettings,
    workspaces: List<String>,
    files: List<WorkspaceFileItem>,
    errors: List<CodeErrorItem>,
    selectedFilePath: String,
    editorContent: String,
    previewHtml: String,
    isAiEditing: Boolean,
    runtimeTestResult: RuntimeTestResult?,
    isRunningAppTest: Boolean,
    onSwitchWorkspace: (String) -> Unit,
    onCreateWorkspace: (String, String) -> Unit,
    onOpenFile: (String) -> Unit,
    onEditorContentChange: (String) -> Unit,
    onSaveFile: () -> Unit,
    onCreateFile: (String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onDeleteFile: (String) -> Unit,
    onImportFile: () -> Unit,
    onExportZip: () -> Unit,
    onDownloadCurrentFile: () -> Unit,
    onAiQuickEdit: (String) -> Unit,
    onFixErrorWithAi: (CodeErrorItem) -> Unit,
    onRunSelfTest: () -> Unit,
    onFixRuntimeReportWithAi: (RuntimeTestResult) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeTab by remember { mutableIntStateOf(0) } // 0=Files, 1=Editor, 2=Live Preview & Errors
    var showWsMenu by remember { mutableStateOf(false) }
    var showNewWsDialog by remember { mutableStateOf(false) }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var aiEditInstruction by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

    Column(modifier = modifier.fillMaxSize()) {
        // Workspace Toolbar
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 2.dp) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        FilledTonalButton(
                            onClick = { showWsMenu = true },
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .testTag("workspace_switcher"),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Rounded.Workspaces, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(settings.activeWorkspace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = showWsMenu, onDismissRequest = { showWsMenu = false }) {
                            workspaces.forEach { ws ->
                                DropdownMenuItem(
                                    text = { Text(ws) },
                                    onClick = {
                                        onSwitchWorkspace(ws)
                                        showWsMenu = false
                                    }
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("+ New Project Workspace") },
                                onClick = {
                                    showWsMenu = false
                                    showNewWsDialog = true
                                }
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { showNewFileDialog = true }, modifier = Modifier.size(48.dp).testTag("new_file_button")) {
                            Icon(Icons.Rounded.NoteAdd, contentDescription = "New file or folder")
                        }
                        IconButton(onClick = onImportFile, modifier = Modifier.size(48.dp).testTag("import_file_button")) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = "Upload file")
                        }
                        FilledTonalButton(
                            onClick = onExportZip,
                            modifier = Modifier
                                .heightIn(min = 44.dp)
                                .testTag("download_zip_button"),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("ZIP")
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                TabRow(selectedTabIndex = activeTab, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    Tab(
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        text = { Text("Files (${files.count { !it.isDirectory }})", maxLines = 1, softWrap = false) },
                        modifier = Modifier.testTag("tab_air_files")
                    )
                    Tab(
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        text = { Text("Editor") },
                        modifier = Modifier.testTag("tab_code_editor")
                    )
                    Tab(
                        selected = activeTab == 2,
                        onClick = { activeTab = 2 },
                        text = { Text("Preview (${errors.size})") },
                        modifier = Modifier.testTag("tab_live_preview")
                    )
                }
            }
        }

        when (activeTab) {
            0 -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (files.isEmpty()) {
                        item {
                            Text(
                                "Workspace is empty. Create a file or ask AI Studio to scaffold an app.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    } else {
                        items(files, key = { it.relativePath }) { file ->
                            val isSelected = file.relativePath == selectedFilePath
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        if (!file.isDirectory) {
                                            onOpenFile(file.relativePath)
                                            activeTab = 1
                                        }
                                    },
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                else MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        if (file.isDirectory) Icons.Rounded.Folder else Icons.Rounded.Code,
                                        contentDescription = null,
                                        tint = if (file.isDirectory) NexusSemanticColors.Warning else MaterialTheme.colorScheme.primary
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = file.relativePath,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontFamily = JetBrainsMonoFamily,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!file.isDirectory) {
                                            Text("${file.sizeBytes} bytes", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    IconButton(
                                        onClick = { onDeleteFile(file.relativePath) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete file", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Editor Header & Download/Copy/Save Actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = selectedFilePath.ifBlank { "No file selected" },
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 6.dp)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(
                                onClick = { clipboard.setText(AnnotatedString(editorContent)) },
                                enabled = editorContent.isNotEmpty()
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy code")
                            }
                            IconButton(
                                onClick = onDownloadCurrentFile,
                                enabled = selectedFilePath.isNotBlank()
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = "Download file")
                            }
                            Button(
                                onClick = onSaveFile,
                                enabled = selectedFilePath.isNotBlank(),
                                modifier = Modifier
                                    .heightIn(min = 44.dp)
                                    .testTag("save_file_button"),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Save")
                            }
                        }
                    }

                    // AI Quick Edit ("Edit Wagerra" / AI Air Edit) Bar
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f))
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(listOf("Add Error Handling", "Mobile Responsive", "Optimize Performance", "Add Comments")) { preset ->
                                    SuggestionChip(
                                        onClick = { onAiQuickEdit(preset) },
                                        enabled = !isAiEditing && selectedFilePath.isNotBlank(),
                                        label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = aiEditInstruction,
                                    onValueChange = { aiEditInstruction = it },
                                    placeholder = { Text("AI Air Edit instruction...") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("ai_air_edit_input"),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                FilledTonalButton(
                                    onClick = {
                                        val instr = aiEditInstruction
                                        aiEditInstruction = ""
                                        onAiQuickEdit(instr)
                                    },
                                    enabled = aiEditInstruction.isNotBlank() && !isAiEditing && selectedFilePath.isNotBlank(),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("ai_air_edit_button"),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    if (isAiEditing) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text("AI Edit")
                                }
                            }
                        }
                    }

                    // Code Editor TextArea
                    OutlinedTextField(
                        value = editorContent,
                        onValueChange = onEditorContentChange,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("code_editor_field"),
                        shape = RoundedCornerShape(14.dp)
                    )
                }
            }

            else -> {
                LivePreviewAndErrorsPane(
                    errors = errors,
                    previewHtml = previewHtml,
                    runtimeTestResult = runtimeTestResult,
                    isRunningAppTest = isRunningAppTest,
                    onRunSelfTest = onRunSelfTest,
                    onFixRuntimeReportWithAi = onFixRuntimeReportWithAi,
                    onFixErrorWithAi = onFixErrorWithAi
                )
            }
        }
    }

    if (showNewFileDialog) {
        NewFileOrFolderDialog(
            onDismiss = { showNewFileDialog = false },
            onCreateFile = {
                onCreateFile(it)
                showNewFileDialog = false
            },
            onCreateFolder = {
                onCreateFolder(it)
                showNewFileDialog = false
            }
        )
    }

    if (showNewWsDialog) {
        NewWorkspaceDialog(
            onDismiss = { showNewWsDialog = false },
            onCreate = { name, template ->
                onCreateWorkspace(name, template)
                showNewWsDialog = false
            }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LivePreviewAndErrorsPane(
    errors: List<CodeErrorItem>,
    previewHtml: String,
    runtimeTestResult: RuntimeTestResult?,
    isRunningAppTest: Boolean,
    onRunSelfTest: () -> Unit,
    onFixRuntimeReportWithAi: (RuntimeTestResult) -> Unit,
    onFixErrorWithAi: (CodeErrorItem) -> Unit
) {
    val liveConsoleLogs = remember { mutableStateListOf<String>() }
    LaunchedEffect(previewHtml) { liveConsoleLogs.clear() }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Autonomous App Runner & Self-Test Card
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(
                1.dp,
                when {
                    runtimeTestResult?.passed == true && errors.isEmpty() -> NexusSemanticColors.Success.copy(alpha = 0.5f)
                    runtimeTestResult?.passed == false || errors.isNotEmpty() -> MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                    else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                }
            )
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            when {
                                runtimeTestResult?.passed == true -> Icons.Rounded.Verified
                                runtimeTestResult?.passed == false || errors.isNotEmpty() -> Icons.Rounded.WarningAmber
                                else -> Icons.Rounded.PlayCircle
                            },
                            contentDescription = null,
                            tint = when {
                                runtimeTestResult?.passed == true -> NexusSemanticColors.Success
                                runtimeTestResult?.passed == false || errors.isNotEmpty() -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.primary
                            }
                        )
                        Column {
                            Text(
                                text = when {
                                    runtimeTestResult != null -> if (runtimeTestResult.passed) {
                                        "App Self-Test PASSED (${runtimeTestResult.durationMs}ms)"
                                    } else {
                                        "App Self-Test FAILED (${runtimeTestResult.consoleErrors.size} issue)"
                                    }
                                    errors.isEmpty() -> "App Runtime & Scanner Ready"
                                    else -> "Scanner: ${errors.size} issue(s)"
                                },
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = runtimeTestResult?.domSummary ?: "Boots app in live WebView & tests clicks/JS",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    FilledTonalButton(
                        onClick = onRunSelfTest,
                        enabled = !isRunningAppTest,
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .testTag("run_app_self_test_button"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        if (isRunningAppTest) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(if (isRunningAppTest) "Testing..." else "Run Self-Test")
                    }
                }

                if (runtimeTestResult != null) {
                    if (runtimeTestResult.interactionReport.isNotBlank()) {
                        Text(
                            text = "Interaction: ${runtimeTestResult.interactionReport}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFamily,
                            color = NexusSemanticColors.Success
                        )
                    }
                    if (!runtimeTestResult.passed && runtimeTestResult.consoleErrors.isNotEmpty()) {
                        runtimeTestResult.consoleErrors.take(3).forEach { errLine ->
                            Text(
                                text = "• $errLine",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFamily,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = { onFixRuntimeReportWithAi(runtimeTestResult) },
                            modifier = Modifier.heightIn(min = 40.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Auto-Fix Runtime Errors with AI")
                        }
                    }
                }

                errors.take(3).forEach { err ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "[${err.severity}] ${err.filePath}:${err.line} — ${err.message}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFamily,
                            color = if (err.severity == "ERROR") MaterialTheme.colorScheme.error else NexusSemanticColors.Warning,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        TextButton(onClick = { onFixErrorWithAi(err) }) {
                            Text("AI Fix", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                if (liveConsoleLogs.isNotEmpty()) {
                    Text(
                        text = "Live WebView Console: ${liveConsoleLogs.last()}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFamily,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Interactive HTML/CSS/JS Web Preview with Live Console Interceptor
        Card(
            modifier = Modifier.fillMaxWidth().weight(1f),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
        ) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                                if (cm?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                    liveConsoleLogs.add("${cm.message()} (line ${cm.lineNumber()})")
                                    if (liveConsoleLogs.size > 8) liveConsoleLogs.removeAt(0)
                                }
                                return true
                            }
                        }
                        webViewClient = WebViewClient()
                        tag = previewHtml.hashCode()
                        loadDataWithBaseURL("https://nexus.local/", previewHtml, "text/html", "UTF-8", null)
                    }
                },
                update = { webView ->
                    val nextHash = previewHtml.hashCode()
                    if (webView.tag != nextHash) {
                        webView.tag = nextHash
                        webView.loadDataWithBaseURL("https://nexus.local/", previewHtml, "text/html", "UTF-8", null)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun NewFileOrFolderDialog(
    onDismiss: () -> Unit,
    onCreateFile: (String) -> Unit,
    onCreateFolder: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var isFolder by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create in Workspace") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !isFolder, onClick = { isFolder = false }, label = { Text("File") })
                    FilterChip(selected = isFolder, onClick = { isFolder = true }, label = { Text("Folder") })
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(if (isFolder) "Folder path (e.g. src/api)" else "File path (e.g. app.js)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (isFolder) onCreateFolder(name) else onCreateFile(name) },
                enabled = name.isNotBlank()
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun NewWorkspaceDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var template by remember { mutableStateOf("Full-Stack Web") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Project Workspace") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Project Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Full-Stack Web", "Android Compose", "Python FastAPI").forEach { tpl ->
                        FilterChip(
                            selected = template == tpl,
                            onClick = { template = tpl },
                            label = { Text(tpl.substringBefore(" "), style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name, template) },
                enabled = name.isNotBlank()
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

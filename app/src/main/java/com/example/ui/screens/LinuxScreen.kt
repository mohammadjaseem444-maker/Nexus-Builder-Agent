package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.linux.LinuxDistroProfile
import com.example.data.local.TerminalHistoryEntity
import com.example.data.preferences.NexusSettings
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NexusSemanticColors

@Composable
fun LinuxScreen(
    settings: NexusSettings,
    distros: List<LinuxDistroProfile>,
    cwdDisplay: String,
    history: List<TerminalHistoryEntity>,
    isRunning: Boolean,
    isTermuxInstalled: Boolean,
    onSelectDistro: (String) -> Unit,
    onRunCommand: (String) -> Unit,
    onLaunchNativeTermux: () -> Unit,
    onAskAiToFix: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var commandInput by remember { mutableStateOf("") }
    var historyCursor by remember { mutableIntStateOf(-1) }
    val clipboard = LocalClipboardManager.current
    val activeDistro = distros.find { it.id == settings.activeDistroId } ?: distros.first()

    val quickCommands = listOf(
        "ls -la",
        "tree",
        "cat /etc/os-release",
        "free -m",
        "df -h",
        "git status",
        "lint",
        "uname -a",
        "help",
        "clear"
    )

    val extraKeys = listOf("|", "&&", ">", ">>", "/", "~", "-", "=")

    Column(modifier = modifier.fillMaxSize()) {
        // Terminal Header & Distro Switcher
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 2.dp) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Linux Terminal", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "${activeDistro.name} • $cwdDisplay",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFamily,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onRunCommand("clear") },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(Icons.Rounded.CleaningServices, contentDescription = "Clear terminal")
                        }
                        FilledTonalButton(
                            onClick = onLaunchNativeTermux,
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .testTag("launch_termux_button"),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isTermuxInstalled) "Termux App" else "Termux")
                        }
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(distros, key = { it.id }) { d ->
                        FilterChip(
                            selected = d.id == settings.activeDistroId,
                            onClick = { onSelectDistro(d.id) },
                            label = { Text(d.name) },
                            leadingIcon = {
                                Icon(
                                    if (d.id == "termux") Icons.Rounded.Smartphone else Icons.Rounded.Terminal,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier.testTag("distro_chip_${d.id}")
                        )
                    }
                }
            }
        }

        // Terminal Output Buffer
        SelectionContainer(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(NexusSemanticColors.TerminalBg)
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                reverseLayout = true,
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isRunning) {
                    item(key = "running_cmd") {
                        Text(
                            "Running...",
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.bodySmall,
                            color = NexusSemanticColors.TerminalInfo
                        )
                    }
                }

                if (history.isEmpty()) {
                    item(key = "welcome_terminal") {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "${activeDistro.name} — ${activeDistro.kernelTag}",
                                    fontFamily = JetBrainsMonoFamily,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = NexusSemanticColors.TerminalPrompt
                                )
                                Text(
                                    "Full Linux Rootfs + Termux Shell mounted at $cwdDisplay\n" +
                                        "Supports pipes (|), redirects (> / >>), curl, wget, zip/unzip, git, grep, sed, pkg/apt, and /system/bin/sh.\n" +
                                        "Type `help` for full command manual.",
                                    fontFamily = JetBrainsMonoFamily,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NexusSemanticColors.TerminalOutput
                                )
                            }
                        }
                    }
                } else {
                    items(history, key = { it.id }) { entry ->
                        TerminalBlock(
                            promptPrefix = "${activeDistro.shellPrompt}:${entry.cwd}$",
                            entry = entry,
                            onCopyOutput = { clipboard.setText(AnnotatedString(entry.output)) },
                            onAskAiToFix = { onAskAiToFix(entry.command, entry.output) }
                        )
                    }
                }
            }
        }

        // Quick Commands Row
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(quickCommands) { cmd ->
                SuggestionChip(
                    onClick = { onRunCommand(cmd) },
                    label = {
                        Text(cmd, fontFamily = JetBrainsMonoFamily, style = MaterialTheme.typography.labelSmall)
                    }
                )
            }
        }

        // Termux-Style Extra Keys Bar (Symbols + History Up/Down)
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                FilledTonalIconButton(
                    onClick = {
                        if (history.isNotEmpty()) {
                            historyCursor = (historyCursor + 1).coerceAtMost(history.lastIndex)
                            commandInput = history[historyCursor].command
                        }
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Previous command", modifier = Modifier.size(18.dp))
                }
            }
            item {
                FilledTonalIconButton(
                    onClick = {
                        if (historyCursor > 0) {
                            historyCursor--
                            commandInput = history[historyCursor].command
                        } else {
                            historyCursor = -1
                            commandInput = ""
                        }
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Next command", modifier = Modifier.size(18.dp))
                }
            }
            items(extraKeys) { keyChar ->
                OutlinedButton(
                    onClick = { commandInput += keyChar },
                    modifier = Modifier.heightIn(min = 36.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(keyChar, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Terminal Input Bar
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 4.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "$",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    color = NexusSemanticColors.TerminalPrompt,
                    style = MaterialTheme.typography.titleLarge
                )
                OutlinedTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it },
                    placeholder = {
                        Text(
                            "Enter Linux command...",
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            val cmd = commandInput
                            commandInput = ""
                            historyCursor = -1
                            onRunCommand(cmd)
                        }
                    ),
                    modifier = Modifier.weight(1f).testTag("linux_command_input"),
                    shape = RoundedCornerShape(14.dp)
                )
                FilledIconButton(
                    onClick = {
                        val cmd = commandInput
                        commandInput = ""
                        historyCursor = -1
                        onRunCommand(cmd)
                    },
                    enabled = commandInput.isNotBlank() && !isRunning,
                    modifier = Modifier.size(48.dp).testTag("run_linux_button")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Execute command")
                }
            }
        }
    }
}

@Composable
private fun TerminalBlock(
    promptPrefix: String,
    entry: TerminalHistoryEntity,
    onCopyOutput: () -> Unit,
    onAskAiToFix: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = promptPrefix,
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.labelMedium,
                    color = NexusSemanticColors.TerminalPrompt
                )
                Text(
                    text = entry.command,
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.labelMedium,
                    color = NexusSemanticColors.TerminalCommand,
                    fontWeight = FontWeight.Bold
                )
            }
            if (entry.output.isNotBlank()) {
                IconButton(onClick = onCopyOutput, modifier = Modifier.size(28.dp)) {
                    Icon(
                        Icons.Rounded.ContentCopy,
                        contentDescription = "Copy output",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
        if (entry.output.isNotBlank()) {
            Text(
                text = entry.output,
                fontFamily = JetBrainsMonoFamily,
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.exitCode == 0) NexusSemanticColors.TerminalOutput else NexusSemanticColors.TerminalError
            )
        }
        if (entry.exitCode != 0) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Exit ${entry.exitCode}",
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = NexusSemanticColors.TerminalError
                )
                FilledTonalButton(
                    onClick = onAskAiToFix,
                    modifier = Modifier.heightIn(min = 34.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Ask AI to Fix", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

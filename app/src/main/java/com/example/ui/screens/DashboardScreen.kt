package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.ActivityMetricEntity
import com.example.data.local.AiProviderEntity
import com.example.data.local.CodeErrorItem
import com.example.data.local.WorkspaceFileItem
import com.example.data.preferences.NexusSettings
import com.example.ui.NexusSection
import com.example.ui.RamTelemetry
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NexusSemanticColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    settings: NexusSettings,
    providers: List<AiProviderEntity>,
    activities: List<ActivityMetricEntity>,
    files: List<WorkspaceFileItem>,
    errors: List<CodeErrorItem>,
    ram: RamTelemetry,
    onNavigate: (NexusSection) -> Unit,
    onExportZipClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeProvider = providers.find { it.id == settings.activeProviderId }
    val aiCount = remember(activities) { activities.count { it.eventType == "AI_PROMPT" } }
    val toolCount = remember(activities) { activities.count { it.eventType == "TOOL_RUN" } }
    val linuxCount = remember(activities) { activities.count { it.eventType == "LINUX_CMD" } }
    val successRate = remember(activities) {
        if (activities.isEmpty()) 100
        else (activities.count { it.isSuccess } * 100 / activities.size)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero Banner
        item(key = "hero") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Box(modifier = Modifier.fillMaxWidth().heightIn(min = 178.dp)) {
                    Image(
                        painter = painterResource(id = R.drawable.img_nexus_hero),
                        contentDescription = "Nexus Builder studio hero",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.94f),
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(99.dp)
                            ) {
                                Text(
                                    text = if (settings.lowRamModeEnabled) "LOW-RAM OPTIMIZED" else "NEXUS STUDIO",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = RoundedCornerShape(99.dp)
                            ) {
                                Text(
                                    text = settings.activeDistroId.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Text(
                            text = "Nexus Builder",
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Workspace: ${settings.activeWorkspace} • ${activeProvider?.name ?: "Gemini"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { onNavigate(NexusSection.STUDIO) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("hero_open_studio"),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Build with AI")
                            }
                            OutlinedButton(
                                onClick = { onNavigate(NexusSection.LINUX) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("hero_open_linux"),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                            ) {
                                Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Terminal")
                            }
                        }
                    }
                }
            }
        }

        // Quick Actions Strip
        item(key = "quick_actions") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    QuickActionPill(
                        icon = Icons.Rounded.FolderOpen,
                        label = "Air Files (${files.count { !it.isDirectory }})",
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = { onNavigate(NexusSection.FILES) }
                    )
                }
                item {
                    QuickActionPill(
                        icon = Icons.Rounded.Archive,
                        label = "Export ZIP",
                        accent = MaterialTheme.colorScheme.tertiary,
                        onClick = onExportZipClick
                    )
                }
                item {
                    QuickActionPill(
                        icon = Icons.Rounded.BugReport,
                        label = "${errors.size} Diagnostics",
                        accent = if (errors.isEmpty()) MaterialTheme.colorScheme.tertiary else NexusSemanticColors.Warning,
                        onClick = { onNavigate(NexusSection.FILES) }
                    )
                }
                item {
                    QuickActionPill(
                        icon = Icons.Rounded.Hub,
                        label = "${providers.size} AI Providers",
                        accent = MaterialTheme.colorScheme.secondary,
                        onClick = { onNavigate(NexusSection.PROVIDERS) }
                    )
                }
            }
        }

        // Real-Time KPI Cards (2x2 Grid)
        item(key = "kpi_grid") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricKpiCard(
                        title = "AI Prompts",
                        value = aiCount.toString(),
                        subtitle = "${providers.sumOf { it.requestCount }} total calls",
                        icon = Icons.Rounded.Psychology,
                        accent = NexusSemanticColors.ChartCyan,
                        modifier = Modifier.weight(1f)
                    )
                    MetricKpiCard(
                        title = "Tools & Edits",
                        value = toolCount.toString(),
                        subtitle = "${files.count { !it.isDirectory }} files active",
                        icon = Icons.Rounded.Build,
                        accent = NexusSemanticColors.ChartViolet,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricKpiCard(
                        title = "Linux Commands",
                        value = linuxCount.toString(),
                        subtitle = settings.activeDistroId.uppercase(),
                        icon = Icons.Rounded.Terminal,
                        accent = NexusSemanticColors.ChartEmerald,
                        modifier = Modifier.weight(1f)
                    )
                    MetricKpiCard(
                        title = "Success Rate",
                        value = "$successRate%",
                        subtitle = "${activities.size} logged events",
                        icon = Icons.Rounded.Verified,
                        accent = NexusSemanticColors.ChartAmber,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Live Device RAM & Performance Monitor (1-2 GB RAM visibility)
        item(key = "ram_telemetry") {
            val usedRam = (ram.totalRamMb - ram.availableRamMb).coerceAtLeast(0L)
            val ramProgress = if (ram.totalRamMb > 0) (usedRam.toFloat() / ram.totalRamMb).coerceIn(0f, 1f) else 0.5f
            val heapProgress = if (ram.appHeapMaxMb > 0) (ram.appHeapUsedMb.toFloat() / ram.appHeapMaxMb).coerceIn(0f, 1f) else 0.2f

            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Real-Time Memory Telemetry", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            text = "${ram.availableRamMb} MB Free",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    LinearProgressIndicator(
                        progress = { ramProgress },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(99.dp)),
                        color = if (ramProgress > 0.85f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Device RAM: ${usedRam}/${ram.totalRamMb} MB",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "App Heap: ${ram.appHeapUsedMb}/${ram.appHeapMaxMb} MB (${(heapProgress * 100).toInt()}%)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Custom Canvas Real-Time Activity Chart
        item(key = "activity_chart") {
            ActivityPulseChartCard(activities = activities)
        }

        // Real-Time User Activity Feed
        item(key = "activity_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Live User Activity", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "${activities.size} events",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (activities.isEmpty()) {
            item(key = "empty_activity") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Timeline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp)
                        )
                        Column {
                            Text("Ready to track your workspace", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Send an AI prompt, run a Linux command, or edit a file to watch real-time analytics populate here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        } else {
            items(activities.take(15), key = { it.id }) { act ->
                ActivityRowItem(act)
            }
        }
    }
}

@Composable
private fun QuickActionPill(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun MetricKpiCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                }
            }
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ActivityPulseChartCard(activities: List<ActivityMetricEntity>) {
    val categories = listOf("AI_PROMPT", "TOOL_RUN", "LINUX_CMD", "FILE_EDIT", "WEB_SEARCH", "ZIP_EXPORT")
    val labels = listOf("AI", "Tools", "Linux", "Files", "Web", "ZIP")
    val counts = remember(activities) {
        categories.map { type -> activities.count { it.eventType == type } }
    }
    val maxCount = remember(counts) { (counts.maxOrNull() ?: 1).coerceAtLeast(1) }

    val primaryColor = NexusSemanticColors.ChartCyan
    val secondaryColor = NexusSemanticColors.ChartViolet
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Activity Distribution", style = MaterialTheme.typography.titleMedium)
                Text("Real-Time", style = MaterialTheme.typography.labelSmall, color = primaryColor)
            }

            Canvas(modifier = Modifier.fillMaxWidth().height(110.dp)) {
                val barCount = counts.size
                val slotWidth = size.width / barCount
                val barWidth = slotWidth * 0.46f
                val maxBarHeight = size.height - 16.dp.toPx()

                val linePath = Path()
                counts.forEachIndexed { idx, count ->
                    val xCenter = slotWidth * idx + slotWidth / 2f
                    val ratio = (count.toFloat() / maxCount).coerceIn(0.06f, 1f)
                    val barH = maxBarHeight * ratio
                    val topY = size.height - barH

                    drawRoundRect(
                        color = trackColor,
                        topLeft = Offset(xCenter - barWidth / 2f, 8.dp.toPx()),
                        size = Size(barWidth, maxBarHeight),
                        cornerRadius = CornerRadius(10f, 10f)
                    )
                    drawRoundRect(
                        brush = Brush.verticalGradient(listOf(primaryColor, secondaryColor)),
                        topLeft = Offset(xCenter - barWidth / 2f, topY),
                        size = Size(barWidth, barH),
                        cornerRadius = CornerRadius(10f, 10f)
                    )
                    if (idx == 0) linePath.moveTo(xCenter, topY) else linePath.lineTo(xCenter, topY)
                }
                drawPath(
                    path = linePath,
                    color = NexusSemanticColors.ChartEmerald.copy(alpha = 0.7f),
                    style = Stroke(width = 3f, cap = StrokeCap.Round)
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                labels.forEachIndexed { idx, label ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(counts[idx].toString(), style = MaterialTheme.typography.labelMedium)
                        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityRowItem(act: ActivityMetricEntity) {
    val timeStr = remember(act.timestamp) {
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(act.timestamp))
    }
    val tint = when (act.eventType) {
        "AI_PROMPT" -> NexusSemanticColors.ChartCyan
        "TOOL_RUN" -> NexusSemanticColors.ChartViolet
        "LINUX_CMD" -> NexusSemanticColors.ChartEmerald
        "ZIP_EXPORT" -> NexusSemanticColors.ChartAmber
        else -> MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier.size(10.dp).clip(CircleShape)
                    .background(if (act.isSuccess) tint else MaterialTheme.colorScheme.error)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(act.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    act.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(timeStr, style = MaterialTheme.typography.labelSmall, fontFamily = JetBrainsMonoFamily)
                if (act.durationMs > 0) {
                    Text("${act.durationMs}ms", style = MaterialTheme.typography.labelSmall, color = tint)
                }
            }
        }
    }
}

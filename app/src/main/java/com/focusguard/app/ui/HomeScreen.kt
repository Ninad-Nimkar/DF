package com.focusguard.app.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.focusguard.app.R
import com.focusguard.app.data.BlockStats
import com.focusguard.app.data.BlockStatsSummary
import com.focusguard.app.data.DailyBlockCount
import com.focusguard.app.data.FocusPreferences
import com.focusguard.app.data.FocusSettings
import com.focusguard.app.data.MAX_ESTIMATED_SECONDS_PER_SHORT
import com.focusguard.app.data.MIN_ESTIMATED_SECONDS_PER_SHORT
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun FocusHomeScreen(serviceEnabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by FocusPreferences.settings(context).collectAsState(initial = FocusSettings())

    val nowMs = rememberNowWhilePaused(settings.pauseUntilEpochMs)
    val pauseRemainingMs = (settings.pauseUntilEpochMs - nowMs).coerceAtLeast(0L)
    val isPaused = pauseRemainingMs > 0L

    val today = rememberToday()
    val summary = remember(settings.dailyCounts, today, settings.estimatedSecondsPerShort) {
        BlockStats.summarize(
            counts = settings.dailyCounts,
            today = today,
            estimatedSecondsPerShort = settings.estimatedSecondsPerShort,
        )
    }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.app_tagline),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            ServiceStatusCard(
                enabled = serviceEnabled,
                onOpenSettings = {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                },
            )

            SettingsCard(
                settings = settings,
                isPaused = isPaused,
                pauseRemainingMs = pauseRemainingMs,
                onBlockShortsChanged = { enabled ->
                    scope.launch { FocusPreferences.setBlockYoutubeShorts(context, enabled) }
                },
                onCoverShelfChanged = { enabled ->
                    scope.launch { FocusPreferences.setCoverShortsShelf(context, enabled) }
                },
                onPauseChanged = { paused ->
                    scope.launch {
                        if (paused) {
                            FocusPreferences.pauseBlockingFor15Minutes(context)
                        } else {
                            FocusPreferences.clearPause(context)
                        }
                    }
                },
                onDebugModeChanged = { enabled ->
                    scope.launch { FocusPreferences.setDebugMode(context, enabled) }
                },
            )

            StatsCard(
                summary = summary,
                estimatedSecondsPerShort = settings.estimatedSecondsPerShort,
                onEstimatedSecondsChanged = { seconds ->
                    scope.launch {
                        FocusPreferences.setEstimatedSecondsPerShort(context, seconds)
                    }
                },
                onResetStats = {
                    scope.launch { FocusPreferences.resetStats(context) }
                },
            )

            InfoCard(
                title = stringResource(R.string.restricted_settings_title),
                body = stringResource(R.string.restricted_settings_body),
            )

            Text(
                text = stringResource(R.string.privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun rememberNowWhilePaused(pauseUntilEpochMs: Long): Long {
    val now by produceState(
        initialValue = System.currentTimeMillis(),
        key1 = pauseUntilEpochMs,
    ) {
        while (true) {
            value = System.currentTimeMillis()
            if (pauseUntilEpochMs <= value) break
            delay(1_000L)
        }
    }
    return now
}

@Composable
private fun rememberToday(): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            today = LocalDate.now()
        }
    }
    return today
}

@Composable
private fun ServiceStatusCard(enabled: Boolean, onOpenSettings: () -> Unit) {
    val containerColor = if (enabled) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (enabled) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (enabled) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outline,
                        ),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (enabled) R.string.service_on else R.string.service_off,
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(
                            if (enabled) R.string.service_on_detail else R.string.service_off_detail,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text(text = stringResource(R.string.open_accessibility_settings))
            }
        }
    }
}

@Composable
private fun SettingsCard(
    settings: FocusSettings,
    isPaused: Boolean,
    pauseRemainingMs: Long,
    onBlockShortsChanged: (Boolean) -> Unit,
    onCoverShelfChanged: (Boolean) -> Unit,
    onPauseChanged: (Boolean) -> Unit,
    onDebugModeChanged: (Boolean) -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            ToggleRow(
                title = stringResource(R.string.block_shorts_title),
                description = stringResource(R.string.block_shorts_description),
                checked = settings.blockYoutubeShorts,
                onCheckedChange = onBlockShortsChanged,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ToggleRow(
                title = stringResource(R.string.cover_shorts_shelf_title),
                description = stringResource(R.string.cover_shorts_shelf_description),
                checked = settings.coverShortsShelf,
                onCheckedChange = onCoverShelfChanged,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ToggleRow(
                title = stringResource(R.string.pause_blocking_title),
                description = if (isPaused) {
                    stringResource(R.string.pause_remaining, formatCountdown(pauseRemainingMs))
                } else {
                    stringResource(R.string.pause_blocking_description)
                },
                checked = isPaused,
                onCheckedChange = onPauseChanged,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ToggleRow(
                title = stringResource(R.string.debug_mode_title),
                description = stringResource(R.string.debug_mode_description),
                checked = settings.debugMode,
                onCheckedChange = onDebugModeChanged,
            )
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun StatsCard(
    summary: BlockStatsSummary,
    estimatedSecondsPerShort: Int,
    onEstimatedSecondsChanged: (Int) -> Unit,
    onResetStats: () -> Unit,
) {
    var estimatedText by rememberSaveable { mutableStateOf(estimatedSecondsPerShort.toString()) }
    var showResetDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(estimatedSecondsPerShort) {
        if (estimatedText.toIntOrNull() != estimatedSecondsPerShort) {
            estimatedText = estimatedSecondsPerShort.toString()
        }
    }

    val parsedEstimate = estimatedText.toIntOrNull()
    val estimateIsValid = parsedEstimate != null &&
        parsedEstimate in MIN_ESTIMATED_SECONDS_PER_SHORT..MAX_ESTIMATED_SECONDS_PER_SHORT

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.stats_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatTile(
                    label = stringResource(R.string.blocked_today),
                    value = summary.blockedToday.toString(),
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = stringResource(R.string.blocked_this_week),
                    value = summary.blockedThisWeek.toString(),
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatTile(
                    label = stringResource(R.string.time_saved_today),
                    value = formatSavedTime(summary.secondsSavedToday),
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = stringResource(R.string.time_saved_this_week),
                    value = formatSavedTime(summary.secondsSavedThisWeek),
                    modifier = Modifier.weight(1f),
                )
            }

            WeeklyChart(days = summary.lastSevenDays)

            Text(
                text = stringResource(R.string.stats_week_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            OutlinedTextField(
                value = estimatedText,
                onValueChange = { raw ->
                    val digits = raw.filter { it.isDigit() }.take(4)
                    estimatedText = digits
                    val seconds = digits.toIntOrNull()
                    if (seconds != null &&
                        seconds in MIN_ESTIMATED_SECONDS_PER_SHORT..MAX_ESTIMATED_SECONDS_PER_SHORT &&
                        seconds != estimatedSecondsPerShort
                    ) {
                        onEstimatedSecondsChanged(seconds)
                    }
                },
                label = { Text(text = stringResource(R.string.estimated_seconds_title)) },
                suffix = { Text(text = stringResource(R.string.estimated_seconds_suffix)) },
                supportingText = {
                    if (!estimateIsValid) {
                        Text(text = stringResource(R.string.estimated_seconds_invalid))
                    }
                },
                isError = !estimateIsValid,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedButton(
                onClick = { showResetDialog = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(R.string.reset_stats))
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(text = stringResource(R.string.reset_stats_title)) },
            text = { Text(text = stringResource(R.string.reset_stats_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        onResetStats()
                    },
                ) {
                    Text(text = stringResource(R.string.reset_stats_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(text = stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun WeeklyChart(days: List<DailyBlockCount>) {
    val maxCount = (days.maxOfOrNull { it.count } ?: 0).coerceAtLeast(1)
    val today = days.lastOrNull()?.date

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (day in days) {
            val isToday = day.date == today
            val barHeight = 96.dp * (day.count.toFloat() / maxCount)
            val label = day.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = day.count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier.height(96.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    if (day.count > 0) {
                        Box(
                            modifier = Modifier
                                .width(18.dp)
                                .height(barHeight)
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                .background(
                                    if (isToday) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                    },
                                ),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isToday) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun formatSavedTime(seconds: Long): String {
    val safeSeconds = seconds.coerceAtLeast(0L)
    val hours = safeSeconds / 3_600L
    val minutes = (safeSeconds % 3_600L) / 60L
    val remainingSeconds = safeSeconds % 60L
    return when {
        hours > 0L -> stringResource(R.string.duration_hours_minutes, hours, minutes)
        minutes > 0L && remainingSeconds > 0L -> stringResource(
            R.string.duration_minutes_seconds,
            minutes,
            remainingSeconds,
        )
        minutes > 0L -> stringResource(R.string.duration_minutes, minutes)
        else -> stringResource(R.string.duration_seconds, remainingSeconds)
    }
}

private fun formatCountdown(remainingMs: Long): String {
    val totalSeconds = ((remainingMs + 999L) / 1_000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
}

@Composable
private fun InfoCard(title: String, body: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

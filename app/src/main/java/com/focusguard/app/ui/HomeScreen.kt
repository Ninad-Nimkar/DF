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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.focusguard.app.R
import com.focusguard.app.data.FocusPreferences
import com.focusguard.app.data.FocusSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun FocusHomeScreen(serviceEnabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by FocusPreferences.settings(context).collectAsState(initial = FocusSettings())

    val nowMs = rememberNowWhilePaused(settings.pauseUntilEpochMs)
    val pauseRemainingMs = (settings.pauseUntilEpochMs - nowMs).coerceAtLeast(0L)
    val isPaused = pauseRemainingMs > 0L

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

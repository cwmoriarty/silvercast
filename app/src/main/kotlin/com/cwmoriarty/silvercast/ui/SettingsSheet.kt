package com.cwmoriarty.silvercast.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cwmoriarty.silvercast.settings.SilvercastSettings

@Composable
fun SettingsSheet(
    settings: SilvercastSettings,
    hasOverlayPermission: Boolean,
    onUpdateSettings: ((SilvercastSettings) -> SilvercastSettings) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onOpenYouTubeTv: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onDismiss)
    var nameDraft by remember(settings.deviceName) { mutableStateOf(settings.deviceName) }
    val normalizedDraft = nameDraft.trim().ifBlank { "Silvercast" }
    val hasPendingNameChange = normalizedDraft != settings.deviceName

    Surface(
        modifier = modifier
            .fillMaxHeight()
            .widthIn(min = 420.dp, max = 520.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp
    ) {
        Column(
            modifier = Modifier
                .padding(28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Silvercast Settings",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(onClick = onDismiss) {
                    Icon(imageVector = Icons.Default.Close, contentDescription = "Close settings")
                }
            }

            if (!hasOverlayPermission) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Allow cast takeover",
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Let Silvercast wake the screen and appear over other apps when a cast starts.",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Button(onClick = onRequestOverlayPermission) {
                        Text("Grant permission")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    label = { Text("Device cast name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (hasPendingNameChange) {
                                onUpdateSettings { current -> current.copy(deviceName = normalizedDraft) }
                            }
                        }
                    ),
                    modifier = Modifier.weight(1f)
                )
                if (hasPendingNameChange) {
                    Button(
                        onClick = {
                            onUpdateSettings { current -> current.copy(deviceName = normalizedDraft) }
                        }
                    ) {
                        Text("Save")
                    }
                }
            }

            HorizontalDivider()

            Text(
                text = "Receivers",
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )

            SettingToggleRow(
                title = "DLNA / UPnP",
                subtitle = "Audio and video from BubbleUPnP, VLC, Plex, and Jellyfin",
                checked = settings.dlnaEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(dlnaEnabled = enabled) }
                }
            )

            SettingToggleRow(
                title = "YouTube TV",
                subtitle = "Cast from the YouTube app or link with a TV code",
                checked = settings.youtubeEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(youtubeEnabled = enabled) }
                }
            )

            if (settings.youtubeEnabled) {
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenYouTubeTv()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Open YouTube TV (TV code / sign-in)")
                }
            }

            SettingToggleRow(
                title = "AirPlay / AirPlay 2",
                subtitle = "Audio, cover art, video casting, and screen mirroring",
                checked = settings.airplayEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(airplayEnabled = enabled) }
                }
            )

            SettingToggleRow(
                title = "Spotify Connect",
                subtitle = "Coming in Phase 3",
                checked = false,
                enabled = false,
                onCheckedChange = {}
            )

            HorizontalDivider()

            Text(
                text = "Display",
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )

            SettingToggleRow(
                title = "Start on boot",
                subtitle = "Ready for casts after device restarts",
                checked = settings.startOnBoot,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(startOnBoot = enabled) }
                }
            )

            SettingToggleRow(
                title = "Keep screen on",
                subtitle = "Stay awake as a countertop display",
                checked = settings.keepScreenOn,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(keepScreenOn = enabled) }
                }
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = subtitle,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}

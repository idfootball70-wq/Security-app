package com.example.ui.admin

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.CommandType
import com.example.data.model.ManagedDevice
import com.example.data.model.RemoteCommand
import com.example.data.model.UiState
import com.example.data.model.displayName
import com.example.data.model.sanitizeDeviceName
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatTimestampShort

@Composable
fun AdminActionsScreen(
    localDeviceId: String,
    devicesState: UiState<List<ManagedDevice>>,
    commandsState: UiState<List<RemoteCommand>>,
    onDispatchCommand: (ManagedDevice, CommandType, String, Boolean) -> Unit
) {
    val devices = (devicesState as? UiState.Success)?.data.orEmpty()
    val commands = (commandsState as? UiState.Success)?.data.orEmpty()

    var selectedDeviceId by remember { mutableStateOf("") }
    val remoteDefault = devices.firstOrNull { it.id != localDeviceId }
    val targetDevice = devices.firstOrNull { it.id == selectedDeviceId } ?: remoteDefault ?: devices.firstOrNull()
    val isTargetingSelf = targetDevice != null && targetDevice.id == localDeviceId

    var messageText by remember { mutableStateOf("") }
    var encryptPayload by remember { mutableStateOf(true) }
    var selectedSettingsTarget by remember { mutableStateOf("WIFI") }

    val settingsTargets = listOf("WIFI", "BATTERY", "SECURITY", "ACCESSIBILITY", "LOCATION", "BLUETOOTH", "APP_DETAILS")

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            SectionHeader(
                title = "Remote Actions",
                subtitle = "Consent-gated controls with AES-256-GCM command encryption"
            )
        }

        // Device Selector
        item {
            if (devices.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Register or pair a device first from the Devices tab to send remote commands.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(devices, key = { it.id }) { dev ->
                        val chipLabel = if (dev.id == localDeviceId) "${dev.displayName()} (This Device)" else dev.displayName()
                        FilterChip(
                            selected = dev.id == targetDevice?.id,
                            onClick = { selectedDeviceId = dev.id },
                            label = { Text(chipLabel) }
                        )
                    }
                }
            }
        }

        if (isTargetingSelf) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "You selected this Admin device. To trigger alerts, camera, or screen actions remotely, install DevicePulse on a second phone, sign in with the same Gmail, and choose Managed Device Mode.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        if (targetDevice != null) {
            // Encrypted Payload Composer
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.EnhancedEncryption,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "AES-256-GCM Encryption",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Switch(
                                checked = encryptPayload,
                                onCheckedChange = { encryptPayload = it },
                                modifier = Modifier.testTag("encrypt_payload_switch")
                            )
                        }

                        OutlinedTextField(
                            value = messageText,
                            onValueChange = { if (it.length <= 500) messageText = it },
                            label = { Text("Message, notification, or clipboard text") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("command_payload_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    onDispatchCommand(
                                        targetDevice,
                                        CommandType.NOTIFICATION,
                                        messageText.ifBlank { "Check your DevicePulse Admin alert" },
                                        encryptPayload
                                    )
                                    messageText = ""
                                },
                                modifier = Modifier.weight(1f).testTag("send_notification_cmd_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Send, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Notify")
                            }
                            OutlinedButton(
                                onClick = {
                                    onDispatchCommand(
                                        targetDevice,
                                        CommandType.TEXT_TRANSFER,
                                        messageText.ifBlank { "Secure text transfer test" },
                                        encryptPayload
                                    )
                                    messageText = ""
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Send Text")
                            }
                        }
                    }
                }
            }

            // Quick Action Grid
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionTileButton(
                            icon = Icons.Rounded.VolumeUp,
                            label = "Ring Alert",
                            subtitle = "Play device sound",
                            onClick = { onDispatchCommand(targetDevice, CommandType.ALERT_SOUND, "Locate device alert", encryptPayload) },
                            modifier = Modifier.weight(1f).testTag("cmd_ring_alert")
                        )
                        ActionTileButton(
                            icon = Icons.Rounded.ContentPaste,
                            label = "Clipboard",
                            subtitle = "Consent required",
                            onClick = { onDispatchCommand(targetDevice, CommandType.CLIPBOARD_SHARE, messageText, encryptPayload) },
                            modifier = Modifier.weight(1f).testTag("cmd_clipboard")
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionTileButton(
                            icon = Icons.Rounded.CameraAlt,
                            label = "Camera (Back)",
                            subtitle = "Live preview request",
                            onClick = { onDispatchCommand(targetDevice, CommandType.CAMERA_REQUEST, "BACK", encryptPayload) },
                            modifier = Modifier.weight(1f).testTag("cmd_camera_back")
                        )
                        ActionTileButton(
                            icon = Icons.Rounded.CameraAlt,
                            label = "Camera (Front)",
                            subtitle = "Live preview request",
                            onClick = { onDispatchCommand(targetDevice, CommandType.CAMERA_REQUEST, "FRONT", encryptPayload) },
                            modifier = Modifier.weight(1f).testTag("cmd_camera_front")
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionTileButton(
                            icon = Icons.Rounded.ScreenShare,
                            label = "Screen Share",
                            subtitle = "MediaProjection",
                            onClick = { onDispatchCommand(targetDevice, CommandType.SCREEN_SHARE_REQUEST, "Request live screen share", encryptPayload) },
                            modifier = Modifier.weight(1f).testTag("cmd_screen_share")
                        )
                        ActionTileButton(
                            icon = Icons.Rounded.Lock,
                            label = "Lock Screen",
                            subtitle = "DevicePolicyManager",
                            onClick = { onDispatchCommand(targetDevice, CommandType.LOCK_GUIDE, "Owner-approved lock", encryptPayload) },
                            modifier = Modifier.weight(1f).testTag("cmd_lock_screen")
                        )
                    }
                }
            }

            // Open Specific Device Settings
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Settings, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Text("Open Remote Device Settings", style = MaterialTheme.typography.titleSmall)
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(settingsTargets) { key ->
                                FilterChip(
                                    selected = selectedSettingsTarget == key,
                                    onClick = { selectedSettingsTarget = key },
                                    label = { Text(key) }
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    onDispatchCommand(targetDevice, CommandType.OPEN_SETTINGS, selectedSettingsTarget, false)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Open $selectedSettingsTarget")
                            }
                            OutlinedButton(
                                onClick = {
                                    onDispatchCommand(targetDevice, CommandType.REFRESH_TELEMETRY, "Sync", false)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Refresh")
                            }
                        }
                    }
                }
            }
        }

        // Command History
        item {
            SectionHeader(
                title = "Command History",
                subtitle = "${commands.size} recent command${if (commands.size == 1) "" else "s"}"
            )
        }

        if (commands.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No remote commands sent yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(commands, key = { it.id }) { cmd ->
                CommandHistoryRow(command = cmd)
            }
        }
    }
}

@Composable
private fun ActionTileButton(
    icon: ImageVector,
    label: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CommandHistoryRow(command: RemoteCommand) {
    val type = CommandType.fromRaw(command.type)
    val badgeColor = when (command.status) {
        "EXECUTED" -> MaterialTheme.colorScheme.secondary
        "AWAITING_CONSENT", "PENDING" -> MaterialTheme.colorScheme.tertiary
        "DECLINED", "FAILED" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.NotificationsActive, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Text(type.label, style = MaterialTheme.typography.titleSmall)
                }
                StatusBadge(label = command.status, color = badgeColor, showDot = false)
            }
            Text(
                text = "Target: ${sanitizeDeviceName(command.targetDeviceName, command.targetDeviceId)} • ${formatTimestampShort(command.createdAt)}${if (command.encrypted) " • E2EE" else ""}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (command.responseMessage.isNotBlank()) {
                Text(
                    text = command.responseMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

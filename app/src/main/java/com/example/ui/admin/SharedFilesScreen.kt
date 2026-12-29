package com.example.ui.admin

import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.FileCategory
import com.example.data.model.ManagedDevice
import com.example.data.model.RemoteSession
import com.example.data.model.SharedFile
import com.example.data.model.UiState
import com.example.data.model.displayName
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatBytes
import com.example.ui.components.formatTimestampShort

@Composable
fun SharedFilesScreen(
    ownerUid: String,
    localDeviceId: String,
    devicesState: UiState<List<ManagedDevice>>,
    filesState: UiState<List<SharedFile>>,
    sessionsState: UiState<List<RemoteSession>>,
    onRequestFolderList: (ManagedDevice, String) -> Unit,
    onReadRemoteFile: (ManagedDevice, SharedFile) -> Unit,
    onSaveRemoteTextEdit: (ManagedDevice, SharedFile, String) -> Unit,
    onRenameRemoteFile: (ManagedDevice, SharedFile, String) -> Unit,
    onDeleteRemoteFile: (ManagedDevice, SharedFile) -> Unit,
    onShareFile: (name: String, mimeType: String, sizeBytes: Long, folderPath: String, localUri: String) -> Unit,
    onRenameFile: (SharedFile, String) -> Unit,
    onMoveFile: (SharedFile, String) -> Unit,
    onCopyFile: (SharedFile) -> Unit,
    onDeleteFile: (SharedFile) -> Unit
) {
    val context = LocalContext.current
    val devices = (devicesState as? UiState.Success)?.data.orEmpty()
    val files = (filesState as? UiState.Success)?.data.orEmpty()

    var activeTab by remember { mutableStateOf("TARGET") } // TARGET or SHARED
    var selectedCategory by remember { mutableStateOf("ALL") }
    var renameTarget by remember { mutableStateOf<SharedFile?>(null) }
    var moveTarget by remember { mutableStateOf<SharedFile?>(null) }
    var deleteTarget by remember { mutableStateOf<SharedFile?>(null) }
    var viewingRemoteFile by remember { mutableStateOf<Pair<ManagedDevice, SharedFile>?>(null) }
    var viewingPrevSeq by remember { mutableStateOf(-1L) }

    val allSessions = (sessionsState as? UiState.Success)?.data.orEmpty()

    val defaultDeviceId = remember(devices, localDeviceId) {
        devices.firstOrNull { it.id != localDeviceId }?.id ?: devices.firstOrNull()?.id.orEmpty()
    }
    var selectedDeviceId by remember(defaultDeviceId) {
        mutableStateOf(defaultDeviceId)
    }
    val selectedDevice = devices.firstOrNull { it.id == selectedDeviceId } ?: devices.firstOrNull()

    fun handlePickedUri(uri: android.net.Uri, defaultFolder: String) {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        var name = uri.lastPathSegment ?: "shared_file"
        var size = 0L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0) cursor.getString(nIdx)?.let { name = it }
                if (sIdx >= 0) size = cursor.getLong(sIdx).coerceAtLeast(0L)
            }
        }
        onShareFile(name, mime, size, defaultFolder, uri.toString())
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) handlePickedUri(uri, "/Shared/Media")
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) handlePickedUri(uri, "/Shared/Docs")
    }

    val indexedFiles = if (selectedDevice != null) {
        files.filter { it.status == "INDEXED" && it.deviceId == selectedDevice.id }
            .sortedWith(compareByDescending<SharedFile> { isDirectoryRecord(it) }.thenBy { it.name.lowercase() })
    } else emptyList()

    val currentIndexedPath = indexedFiles.firstOrNull()?.folderPath.orEmpty()
    val sharedOnlyFiles = files.filter { it.status != "INDEXED" }
    val filteredShared = if (selectedCategory == "ALL") sharedOnlyFiles else sharedOnlyFiles.filter { it.category == selectedCategory }
    val categories = listOf("ALL", "IMAGE", "VIDEO", "AUDIO", "DOCUMENT", "OTHER")

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "File Manager",
                subtitle = "Browse target device's one-time allowed folder or shared files"
            )
        }

        // Mode Switcher Chips
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = activeTab == "TARGET",
                    onClick = { activeTab = "TARGET" },
                    label = { Text("Target Device", maxLines = 1) },
                    modifier = Modifier.testTag("files_tab_target")
                )
                FilterChip(
                    selected = activeTab == "SHARED",
                    onClick = { activeTab = "SHARED" },
                    label = { Text("Shared Files", maxLines = 1) },
                    modifier = Modifier.testTag("files_tab_shared")
                )
            }
        }

        if (activeTab == "TARGET") {
            if (devices.isNotEmpty()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(devices, key = { it.id }) { dev ->
                            val isSelf = dev.id == localDeviceId
                            FilterChip(
                                selected = selectedDevice?.id == dev.id,
                                onClick = { selectedDeviceId = dev.id },
                                label = {
                                    Text(
                                        text = if (isSelf) "${dev.displayName()} (This)" else dev.displayName(),
                                        maxLines = 1
                                    )
                                }
                            )
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (selectedDevice != null) {
                                onRequestFolderList(selectedDevice, "")
                            }
                        },
                        enabled = selectedDevice != null,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f).testTag("browse_target_files_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Load / Refresh", maxLines = 1, softWrap = false)
                    }
                    if (currentIndexedPath.count { it == '/' } > 1 && selectedDevice != null) {
                        OutlinedButton(
                            onClick = { onRequestFolderList(selectedDevice, "") },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier.testTag("target_files_root_button")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Root", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            if (currentIndexedPath.isNotBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.FolderOpen, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Text(
                                text = currentIndexedPath,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (indexedFiles.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.FolderOpen, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                            Text("No Target Folder Loaded Yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "On the target device, tap \"Allow\" once beside Remote File Manager Folder. After that, tap \"Load / Refresh\" anytime without asking again.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(indexedFiles, key = { it.id }) { item ->
                    val isFolder = isDirectoryRecord(item)
                    IndexedFileRow(
                        file = item,
                        isFolder = isFolder,
                        onOpenFolder = {
                            if (isFolder && selectedDevice != null && item.localUri.isNotBlank()) {
                                val nextPath = if (item.folderPath == "/All Allowed Folders") {
                                    "/${item.name}"
                                } else {
                                    "${item.folderPath.trimEnd('/')}/${item.name}"
                                }
                                onRequestFolderList(selectedDevice, "SUB|$nextPath|${item.localUri}")
                            }
                        },
                        onOpenFile = {
                            if (!isFolder && selectedDevice != null && item.localUri.isNotBlank()) {
                                val existingSession = allSessions.firstOrNull { it.id == "file_${selectedDevice.id}" }
                                viewingPrevSeq = existingSession?.liveFrameSeq ?: -1L
                                viewingRemoteFile = selectedDevice to item
                                onReadRemoteFile(selectedDevice, item)
                            }
                        }
                    )
                }
            }
        } else {
            // Upload / Share Actions
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        modifier = Modifier.weight(1f).testTag("pick_media_button")
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share Media", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = { documentPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f).testTag("pick_document_button")
                    ) {
                        Icon(Icons.Rounded.UploadFile, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share File", maxLines = 1, softWrap = false)
                    }
                }
            }

            // Category Filter Chips
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(categories) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) }
                        )
                    }
                }
            }

            if (filteredShared.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.FolderOpen, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                            Text("No Shared Files Yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Use Share Media or Share File to authorize photos, videos, audio, or documents securely without broad storage permissions.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(filteredShared, key = { it.id }) { file ->
                    SharedFileCard(
                        file = file,
                        onRename = { renameTarget = file },
                        onMove = { moveTarget = file },
                        onCopy = { onCopyFile(file) },
                        onDelete = { deleteTarget = file }
                    )
                }
            }
        }
    }

    renameTarget?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename File") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 180) text = it },
                    singleLine = true,
                    label = { Text("New file name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (text.isNotBlank()) onRenameFile(target, text)
                        renameTarget = null
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }

    moveTarget?.let { target ->
        var folder by remember(target.id) { mutableStateOf(target.folderPath) }
        AlertDialog(
            onDismissRequest = { moveTarget = null },
            title = { Text("Move to Folder") },
            text = {
                OutlinedTextField(
                    value = folder,
                    onValueChange = { if (it.length <= 200) folder = it },
                    singleLine = true,
                    label = { Text("Target folder path") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (folder.isNotBlank()) onMoveFile(target, folder)
                        moveTarget = null
                    }
                ) { Text("Move") }
            },
            dismissButton = { TextButton(onClick = { moveTarget = null }) { Text("Cancel") } }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete File Record?") },
            text = {
                Text("Remove \"${target.name}\" from DevicePulse shared files? This action is recorded in the Audit Log.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteFile(target)
                        deleteTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
        )
    }

    viewingRemoteFile?.let { (targetDev, targetFile) ->
        val fileSession = allSessions.firstOrNull { it.id == "file_${targetDev.id}" }
        RemoteFileViewerDialog(
            targetDevice = targetDev,
            file = targetFile,
            ownerUid = ownerUid,
            previousSeq = viewingPrevSeq,
            session = fileSession,
            onRetryRead = {
                viewingPrevSeq = fileSession?.liveFrameSeq ?: -1L
                onReadRemoteFile(targetDev, targetFile)
            },
            onSaveTextEdit = { newText ->
                onSaveRemoteTextEdit(targetDev, targetFile, newText)
            },
            onRename = { newName ->
                onRenameRemoteFile(targetDev, targetFile, newName)
            },
            onDelete = {
                onDeleteRemoteFile(targetDev, targetFile)
            },
            onDismiss = { viewingRemoteFile = null }
        )
    }
}

private fun isDirectoryRecord(file: SharedFile): Boolean {
    return file.notes == "FOLDER" || file.mimeType == DocumentsContract.Document.MIME_TYPE_DIR
}

@Composable
private fun IndexedFileRow(
    file: SharedFile,
    isFolder: Boolean,
    onOpenFolder: () -> Unit,
    onOpenFile: () -> Unit
) {
    val icon = if (isFolder) {
        Icons.Rounded.Folder
    } else when (FileCategory.fromRaw(file.category)) {
        FileCategory.IMAGE -> Icons.Rounded.Image
        FileCategory.VIDEO -> Icons.Rounded.VideoFile
        FileCategory.AUDIO -> Icons.Rounded.AudioFile
        FileCategory.DOCUMENT -> Icons.Rounded.Description
        FileCategory.OTHER -> Icons.Rounded.InsertDriveFile
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = if (isFolder) onOpenFolder else onOpenFile),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = if (isFolder) "Folder" else "File",
                tint = if (isFolder) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isFolder) "Tap to open folder" else "${formatBytes(file.sizeBytes)} • Tap to read / edit / download",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = if (isFolder) "Open folder" else "Open file",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SharedFileCard(
    file: SharedFile,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit
) {
    val icon = when (FileCategory.fromRaw(file.category)) {
        FileCategory.IMAGE -> Icons.Rounded.Image
        FileCategory.VIDEO -> Icons.Rounded.VideoFile
        FileCategory.AUDIO -> Icons.Rounded.AudioFile
        FileCategory.DOCUMENT -> Icons.Rounded.Description
        FileCategory.OTHER -> Icons.Rounded.InsertDriveFile
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${file.folderPath} • ${formatBytes(file.sizeBytes)} • ${formatTimestampShort(file.createdAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                StatusBadge(label = file.status, color = MaterialTheme.colorScheme.secondary, showDot = false)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "SHA-256: ${file.sha256.take(12)}…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row {
                    IconButton(onClick = onRename) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Rename file", modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onMove) {
                        Icon(Icons.Rounded.DriveFileMove, contentDescription = "Move file", modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onCopy) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy file", modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete file", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

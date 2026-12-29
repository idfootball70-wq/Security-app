package com.example.ui.admin

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.ManagedDevice
import com.example.data.model.RemoteSession
import com.example.data.model.SharedFile
import com.example.security.CryptoManager
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private data class DecodedTransferMeta(
    val ok: Boolean,
    val fileName: String,
    val mimeType: String,
    val originalSizeBytes: Long,
    val isPreviewOnly: Boolean,
    val note: String
)

private fun parseTransferMeta(sdpOffer: String, fallback: SharedFile): DecodedTransferMeta? {
    if (sdpOffer.isBlank()) return null
    val parts = sdpOffer.split("|", limit = 6)
    val status = parts.getOrNull(0)?.uppercase() ?: return null
    if (status != "OK" && status != "ERROR") return null
    return DecodedTransferMeta(
        ok = status == "OK",
        fileName = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: fallback.name,
        mimeType = parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: fallback.mimeType,
        originalSizeBytes = parts.getOrNull(3)?.toLongOrNull() ?: fallback.sizeBytes,
        isPreviewOnly = parts.getOrNull(4)?.equals("true", ignoreCase = true) == true,
        note = parts.getOrNull(5).orEmpty()
    )
}

private fun isEditableTextFile(fileName: String, mimeType: String): Boolean {
    val m = mimeType.lowercase()
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return m.startsWith("text/") ||
        m.contains("json") ||
        m.contains("xml") ||
        m.contains("javascript") ||
        m.contains("csv") ||
        ext in setOf("txt", "md", "json", "xml", "csv", "log", "html", "htm", "css", "js", "kt", "java", "py", "ini", "cfg", "yaml", "yml", "properties")
}

@Composable
fun RemoteFileViewerDialog(
    targetDevice: ManagedDevice,
    file: SharedFile,
    ownerUid: String,
    previousSeq: Long,
    session: RemoteSession?,
    onRetryRead: () -> Unit,
    onSaveTextEdit: (newText: String) -> Unit,
    onRename: (newName: String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var currentDisplayName by remember(file.id) { mutableStateOf(file.name) }
    var decryptedBytes by remember(file.id, previousSeq) { mutableStateOf<ByteArray?>(null) }
    var decodedBitmap by remember(file.id, previousSeq) { mutableStateOf<Bitmap?>(null) }
    var editableText by remember(file.id, previousSeq) { mutableStateOf("") }
    var originalText by remember(file.id, previousSeq) { mutableStateOf("") }
    var transferError by remember(file.id, previousSeq) { mutableStateOf<String?>(null) }
    var isDecoding by remember(file.id, previousSeq) { mutableStateOf(false) }
    var downloadStatus by remember(file.id) { mutableStateOf<String?>(null) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val matchingSession = session?.takeIf { it.liveFrameSeq != previousSeq && it.sdpOffer.isNotBlank() }
    val meta = remember(matchingSession?.sdpOffer, matchingSession?.liveFrameSeq, file.id) {
        matchingSession?.let { parseTransferMeta(it.sdpOffer, file) }
    }

    LaunchedEffect(matchingSession?.liveFrameSeq, matchingSession?.liveFrame, matchingSession?.sdpOffer) {
        val currentSession = matchingSession ?: return@LaunchedEffect
        val parsed = parseTransferMeta(currentSession.sdpOffer, file) ?: return@LaunchedEffect
        if (!parsed.ok) {
            decryptedBytes = null
            decodedBitmap = null
            transferError = parsed.note.ifBlank { "Unable to read file from target device" }
            isDecoding = false
            return@LaunchedEffect
        }
        val packed = currentSession.liveFrame
        if (packed.isBlank()) {
            transferError = "Empty file response received"
            isDecoding = false
            return@LaunchedEffect
        }
        isDecoding = true
        transferError = null
        val bytes = withContext(Dispatchers.Default) {
            CryptoManager.decryptPackedToBytes(packed, ownerUid)
        }
        if (bytes == null) {
            transferError = "Failed to decrypt transferred file"
            isDecoding = false
            return@LaunchedEffect
        }
        decryptedBytes = bytes
        val effMime = parsed.mimeType.lowercase()
        if (effMime.startsWith("image/")) {
            val bmp = withContext(Dispatchers.Default) {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
            decodedBitmap = bmp
        } else if (isEditableTextFile(parsed.fileName, effMime) && !parsed.isPreviewOnly) {
            val text = try {
                bytes.toString(Charsets.UTF_8)
            } catch (_: Exception) {
                ""
            }
            editableText = text
            originalText = text
        }
        isDecoding = false
    }

    val isTextEditable = meta != null &&
        meta.ok &&
        !meta.isPreviewOnly &&
        isEditableTextFile(meta.fileName, meta.mimeType) &&
        decryptedBytes != null

    val isVideoPreview = file.mimeType.lowercase().startsWith("video/") &&
        (meta?.isPreviewOnly == true)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        val headerIcon = when {
                            file.mimeType.startsWith("image/") -> Icons.Rounded.Image
                            file.mimeType.startsWith("video/") -> Icons.Rounded.VideoFile
                            else -> Icons.Rounded.Description
                        }
                        Icon(headerIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentDisplayName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${formatBytes(file.sizeBytes)} • E2EE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("remote_file_close_button")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close viewer")
                    }
                }

                // Meta Note Badge
                if (meta != null && meta.ok && meta.note.isNotBlank()) {
                    StatusBadge(
                        label = meta.note,
                        color = if (meta.isPreviewOnly) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
                        showDot = false
                    )
                }

                // Body
                when {
                    matchingSession == null || isDecoding -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp))
                                Text(
                                    text = "Fetching encrypted file from ${targetDevice.deviceName.ifBlank { "target" }}…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    transferError != null -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = transferError.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                OutlinedButton(onClick = onRetryRead) {
                                    Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Retry", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                    decodedBitmap != null -> {
                        val bmp = decodedBitmap!!
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = currentDisplayName,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 180.dp, max = 380.dp)
                            )
                        }
                        if (isVideoPreview) {
                            Text(
                                text = "This video exceeds the 450 KB direct relay limit, so a crisp frame preview is shown above. Full download of small clips (≤ 450 KB) works directly.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    isTextEditable -> {
                        OutlinedTextField(
                            value = editableText,
                            onValueChange = { if (it.length <= 200_000) editableText = it },
                            label = { Text("Edit Document Content") },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            minLines = 8,
                            maxLines = 14,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remote_file_text_editor")
                        )
                        Button(
                            onClick = {
                                onSaveTextEdit(editableText)
                                originalText = editableText
                                downloadStatus = "Saving changes to target device…"
                            },
                            enabled = editableText != originalText,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remote_file_save_button")
                        ) {
                            Icon(Icons.Rounded.Save, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save Changes to Device", maxLines = 1, softWrap = false)
                        }
                    }
                    decryptedBytes != null -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Description, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(38.dp))
                                Text(
                                    text = "Ready to Download (${formatBytes((decryptedBytes?.size ?: 0).toLong())})",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "MIME: ${meta?.mimeType ?: file.mimeType}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Download feedback banner
                downloadStatus?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                // Download Button (available for any decrypted image, video clip/preview, or document)
                if (decryptedBytes != null && meta != null && meta.ok) {
                    Button(
                        onClick = {
                            val bytesToSave = decryptedBytes ?: return@Button
                            scope.launch {
                                val res = saveBytesToAdminDownloads(
                                    context = context,
                                    fileName = meta.fileName.ifBlank { currentDisplayName },
                                    mimeType = meta.mimeType.ifBlank { "application/octet-stream" },
                                    bytes = bytesToSave
                                )
                                downloadStatus = res.fold(
                                    onSuccess = { path -> "Downloaded to $path" },
                                    onFailure = { err -> err.localizedMessage ?: "Download failed" }
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("remote_file_download_button")
                    ) {
                        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isVideoPreview) "Download Preview" else "Download to Phone",
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                // Secondary Actions: Refresh, Rename, Delete
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            downloadStatus = null
                            onRetryRead()
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).testTag("remote_file_refresh_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reload", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = { showRenameDialog = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).testTag("remote_file_rename_button")
                    ) {
                        Icon(Icons.Rounded.Edit, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Rename", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = { showDeleteConfirm = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                        modifier = Modifier.weight(1f).testTag("remote_file_delete_button")
                    ) {
                        Icon(Icons.Rounded.Delete, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Delete", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }

    if (showRenameDialog) {
        var newName by remember(currentDisplayName) { mutableStateOf(currentDisplayName) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename File on Device") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { if (it.length <= 180) newName = it },
                    singleLine = true,
                    label = { Text("New file name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = newName.trim()
                        if (trimmed.isNotBlank()) {
                            onRename(trimmed)
                            currentDisplayName = trimmed
                            downloadStatus = "Rename command sent to target device"
                        }
                        showRenameDialog = false
                    }
                ) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") } }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete File on Device?") },
            text = { Text("Permanently delete \"$currentDisplayName\" from the target device folder? This requires write permission.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }
}

private suspend fun saveBytesToAdminDownloads(
    context: Context,
    fileName: String,
    mimeType: String,
    bytes: ByteArray
): Result<String> = withContext(Dispatchers.IO) {
    val safeName = fileName.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").ifBlank { "devicepulse_file" }
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/DevicePulse")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext Result.failure(IllegalStateException("Could not create download entry"))
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return@withContext Result.failure(IllegalStateException("Could not write downloaded file"))
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            Result.success("Downloads/DevicePulse/$safeName")
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "DevicePulse")
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, safeName)
            FileOutputStream(outFile).use { it.write(bytes); it.flush() }
            Result.success(outFile.absolutePath)
        }
    } catch (e: Exception) {
        Result.failure(e)
    }
}

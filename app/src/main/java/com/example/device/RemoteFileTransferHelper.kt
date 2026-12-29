package com.example.device

import android.content.Context
import com.example.data.local.AppPreferences
import com.example.data.repository.GuardLinkRepository
import com.example.security.CryptoManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object RemoteFileTransferHelper {

    suspend fun handleCommand(
        context: Context,
        prefs: AppPreferences,
        repository: GuardLinkRepository,
        ownerUid: String,
        deviceId: String,
        payload: String
    ): String {
        val op = payload.substringBefore("|", payload).uppercase()
        val seq = System.currentTimeMillis()

        return when (op) {
            "READ" -> {
                // READ|<fileName>|<mimeType>|<treeUri>||<docId>
                val parts = payload.split("|", limit = 4)
                val fileName = parts.getOrNull(1).orEmpty().ifBlank { "file" }
                val mimeType = parts.getOrNull(2).orEmpty().ifBlank { "application/octet-stream" }
                val packedRef = parts.getOrNull(3).orEmpty()
                val readRes = SafFolderSyncHelper.readFileForTransfer(context, packedRef, fileName, mimeType)
                readRes.fold(
                    onSuccess = { data ->
                        val packed = withContext(Dispatchers.Default) {
                            CryptoManager.encryptBytesToPacked(data.bytes, ownerUid)
                        }
                        if (packed.length > 690_000) {
                            val errMeta = "ERROR|${data.fileName}|${data.effectiveMimeType}|${data.originalSizeBytes}|false|File exceeds 450 KB encrypted relay limit"
                            repository.upsertFileTransferSession("file_$deviceId", deviceId, errMeta, "", seq, "STOPPED")
                            "File too large for direct relay (${data.originalSizeBytes / 1024} KB)"
                        } else {
                            val safeName = data.fileName.replace("|", "_")
                            val safeNote = data.note.replace("|", " ")
                            val meta = "OK|$safeName|${data.effectiveMimeType}|${data.originalSizeBytes}|${data.isPreviewOnly}|$safeNote"
                            repository.upsertFileTransferSession("file_$deviceId", deviceId, meta, packed, seq, "ACTIVE")
                            "Sent ${data.fileName} (${data.bytes.size / 1024} KB)"
                        }
                    },
                    onFailure = { err ->
                        val errMsg = (err.localizedMessage ?: "Unable to read file").replace("|", " ")
                        val errMeta = "ERROR|$fileName|$mimeType|0|false|$errMsg"
                        repository.upsertFileTransferSession("file_$deviceId", deviceId, errMeta, "", seq, "STOPPED")
                        errMsg
                    }
                )
            }
            "WRITE_FROM_SESSION" -> {
                // WRITE_FROM_SESSION|<folderPath>|<treeUri>||<docId>
                val parts = payload.split("|", limit = 3)
                val folderPath = parts.getOrNull(1).orEmpty()
                val packedRef = parts.getOrNull(2).orEmpty()
                val session = repository.getFileTransferSession("write_$deviceId").getOrNull()
                val encrypted = session?.liveFrame.orEmpty()
                if (encrypted.isBlank()) {
                    return "No pending file edit found"
                }
                val bytes = withContext(Dispatchers.Default) {
                    CryptoManager.decryptPackedToBytes(encrypted, ownerUid)
                } ?: return "Failed to decrypt file edit"

                val writeRes = SafFolderSyncHelper.writeBytesToDocument(context, packedRef, bytes)
                writeRes.fold(
                    onSuccess = {
                        // Refresh folder index so updated size shows in Admin Panel
                        if (folderPath.isNotBlank()) {
                            SafFolderSyncHelper.syncAuthorizedFolders(context, prefs, repository, deviceId, "")
                        }
                        "Saved edited file (${bytes.size} bytes)"
                    },
                    onFailure = { err ->
                        err.localizedMessage ?: "Failed to save file (check write permission)"
                    }
                )
            }
            "RENAME" -> {
                // RENAME|<newName>|<folderPath>|<treeUri>||<docId>
                val parts = payload.split("|", limit = 4)
                val newName = parts.getOrNull(1).orEmpty().trim()
                val packedRef = parts.getOrNull(3).orEmpty()
                if (newName.isBlank()) return "New filename required"
                val res = SafFolderSyncHelper.renameDocument(context, packedRef, newName)
                res.onSuccess {
                    SafFolderSyncHelper.syncAuthorizedFolders(context, prefs, repository, deviceId, "")
                }
                res.fold(onSuccess = { it }, onFailure = { it.localizedMessage ?: "Rename failed" })
            }
            "DELETE" -> {
                // DELETE|<folderPath>|<treeUri>||<docId>
                val parts = payload.split("|", limit = 3)
                val packedRef = parts.getOrNull(2).orEmpty()
                val res = SafFolderSyncHelper.deleteDocument(context, packedRef)
                res.onSuccess {
                    SafFolderSyncHelper.syncAuthorizedFolders(context, prefs, repository, deviceId, "")
                }
                res.fold(onSuccess = { it }, onFailure = { it.localizedMessage ?: "Delete failed" })
            }
            else -> "Unsupported file operation"
        }
    }
}

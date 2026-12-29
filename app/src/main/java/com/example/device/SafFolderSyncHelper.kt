package com.example.device

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.data.local.AppPreferences
import com.example.data.repository.GuardLinkRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

object SafFolderSyncHelper {

    suspend fun syncAuthorizedFolders(
        context: Context,
        prefs: AppPreferences,
        repository: GuardLinkRepository,
        deviceId: String,
        payload: String
    ): String {
        val folders = prefs.sharedFoldersFlow.first()
        if (folders.isEmpty()) {
            return "No folder authorized yet — tap Add Folder once on Managed Device"
        }

        // Case 1: Specific folder or subfolder request -> "SUB|<folderPath>|<treeUri>||<docId>"
        if (payload.startsWith("SUB|")) {
            val parts = payload.split("|", limit = 3)
            val folderPath = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "/Authorized"
            val packedRef = parts.getOrNull(2).orEmpty()
            val refParts = packedRef.split("||", limit = 2)
            val treeUriStr = refParts.getOrNull(0).orEmpty()
            val parentDocId = refParts.getOrNull(1)?.takeIf { it.isNotBlank() }

            val targetTreeUri = if (treeUriStr.startsWith("content://")) {
                treeUriStr
            } else {
                folders.first().uri
            }
            val parsedUri = try {
                Uri.parse(targetTreeUri)
            } catch (_: Exception) {
                return "Invalid saved folder URI"
            }

            val listResult = withContext(Dispatchers.IO) {
                SafFolderBrowser.listChildren(
                    context = context,
                    treeUri = parsedUri,
                    parentDocumentId = if (treeUriStr.startsWith("content://")) parentDocId else packedRef.ifBlank { null }
                )
            }
            return listResult.fold(
                onSuccess = { entries ->
                    val tagged = entries.map { entry ->
                        entry.copy(documentId = "$targetTreeUri||${entry.documentId}")
                    }
                    repository.replaceIndexedFolderFiles(deviceId, folderPath, tagged)
                        .fold(
                            onSuccess = { count -> "Synced $count item(s) from $folderPath" },
                            onFailure = { it.localizedMessage ?: "Failed to sync folder" }
                        )
                },
                onFailure = { err ->
                    "Unable to read folder (${err.localizedMessage ?: "permission needed"})"
                }
            )
        }

        // Case 2: Root request with 1 authorized folder -> list contents directly
        if (folders.size == 1) {
            val single = folders.first()
            val parsedUri = try {
                Uri.parse(single.uri)
            } catch (_: Exception) {
                return "Invalid saved folder URI"
            }
            val rootPath = "/${single.displayName.ifBlank { "Authorized" }}"
            val listResult = withContext(Dispatchers.IO) {
                SafFolderBrowser.listChildren(context, parsedUri, null)
            }
            return listResult.fold(
                onSuccess = { entries ->
                    val tagged = entries.map { entry ->
                        entry.copy(documentId = "${single.uri}||${entry.documentId}")
                    }
                    repository.replaceIndexedFolderFiles(deviceId, rootPath, tagged)
                        .fold(
                            onSuccess = { count -> "Synced $count item(s) from $rootPath" },
                            onFailure = { it.localizedMessage ?: "Failed to sync folder" }
                        )
                },
                onFailure = { err ->
                    "Unable to read folder (${err.localizedMessage ?: "permission needed"})"
                }
            )
        }

        // Case 3: Root request with multiple authorized folders -> show virtual root listing all of them
        val virtualEntries = folders.mapNotNull { folder ->
            val rootDocId = try {
                DocumentsContract.getTreeDocumentId(Uri.parse(folder.uri))
            } catch (_: Exception) {
                ""
            }
            if (rootDocId.isBlank()) null else {
                IndexedFolderEntry(
                    documentId = "${folder.uri}||$rootDocId",
                    name = folder.displayName.ifBlank { "Folder" },
                    mimeType = DocumentsContract.Document.MIME_TYPE_DIR,
                    sizeBytes = 0L,
                    isDirectory = true
                )
            }
        }
        return repository.replaceIndexedFolderFiles(deviceId, "/All Allowed Folders", virtualEntries)
            .fold(
                onSuccess = { count -> "Listed $count allowed folder(s)" },
                onFailure = { it.localizedMessage ?: "Failed to list allowed folders" }
            )
    }
}

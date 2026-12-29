package com.example.device

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import com.example.data.local.AppPreferences
import com.example.data.repository.GuardLinkRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

data class FileTransferReadResult(
    val bytes: ByteArray,
    val effectiveMimeType: String,
    val fileName: String,
    val originalSizeBytes: Long,
    val isPreviewOnly: Boolean,
    val note: String
)

object SafFolderSyncHelper {

    private const val MAX_DIRECT_BYTES = 450_000

    fun parsePackedDocUri(packedRef: String): Pair<Uri, String>? {
        val parts = packedRef.split("||", limit = 2)
        val treeStr = parts.getOrNull(0).orEmpty()
        val docId = parts.getOrNull(1).orEmpty()
        if (!treeStr.startsWith("content://") || docId.isBlank()) return null
        return try {
            val treeUri = Uri.parse(treeStr)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            treeUri to docUri.toString()
        } catch (_: Exception) {
            null
        }
    }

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

    suspend fun readFileForTransfer(
        context: Context,
        packedRef: String,
        fallbackName: String,
        fallbackMime: String
    ): Result<FileTransferReadResult> = withContext(Dispatchers.IO) {
        try {
            val pair = parsePackedDocUri(packedRef)
                ?: return@withContext Result.failure(IllegalArgumentException("Invalid file reference"))
            val docUri = Uri.parse(pair.second)
            val resolver = context.contentResolver
            val actualMime = resolver.getType(docUri)?.takeIf { it.isNotBlank() } ?: fallbackMime
            var sizeBytes = 0L
            var displayName = fallbackName
            resolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                    if (!cursor.isNull(1)) sizeBytes = cursor.getLong(1).coerceAtLeast(0L)
                }
            }

            // Images: return original if small, otherwise high-clarity compressed JPEG
            if (actualMime.startsWith("image/")) {
                val raw = readUpToLimit(context, docUri, MAX_DIRECT_BYTES + 1)
                if (raw != null && raw.size <= MAX_DIRECT_BYTES) {
                    return@withContext Result.success(
                        FileTransferReadResult(
                            bytes = raw,
                            effectiveMimeType = actualMime,
                            fileName = displayName,
                            originalSizeBytes = sizeBytes.coerceAtLeast(raw.size.toLong()),
                            isPreviewOnly = false,
                            note = "Original image"
                        )
                    )
                }
                val compressed = compressImageUri(context, docUri, 960, 78)
                    ?: return@withContext Result.failure(IllegalStateException("Unable to compress image"))
                return@withContext Result.success(
                    FileTransferReadResult(
                        bytes = compressed,
                        effectiveMimeType = "image/jpeg",
                        fileName = displayName,
                        originalSizeBytes = sizeBytes,
                        isPreviewOnly = true,
                        note = "Optimized preview (original ${sizeBytes / 1024} KB)"
                    )
                )
            }

            // Videos: send full clip if <= 450 KB, otherwise extract crisp thumbnail preview
            if (actualMime.startsWith("video/")) {
                val raw = if (sizeBytes in 1..MAX_DIRECT_BYTES.toLong()) {
                    readUpToLimit(context, docUri, MAX_DIRECT_BYTES)
                } else null
                if (raw != null) {
                    return@withContext Result.success(
                        FileTransferReadResult(
                            bytes = raw,
                            effectiveMimeType = actualMime,
                            fileName = displayName,
                            originalSizeBytes = raw.size.toLong(),
                            isPreviewOnly = false,
                            note = "Full video clip"
                        )
                    )
                }
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, docUri)
                    val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(0L)
                        ?: return@withContext Result.failure(IllegalStateException("Video too large (${sizeBytes / 1024} KB) and frame preview unavailable"))
                    val scaled = scaleBitmapDown(frame, 800)
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 76, out)
                    if (scaled != frame) frame.recycle()
                    scaled.recycle()
                    val sec = durationMs / 1000L
                    return@withContext Result.success(
                        FileTransferReadResult(
                            bytes = out.toByteArray(),
                            effectiveMimeType = "image/jpeg",
                            fileName = "${displayName.substringBeforeLast('.')}_preview.jpg",
                            originalSizeBytes = sizeBytes,
                            isPreviewOnly = true,
                            note = "Video frame preview • ${sec}s • Original ${sizeBytes / 1024} KB"
                        )
                    )
                } finally {
                    try {
                        retriever.release()
                    } catch (_: Exception) {
                    }
                }
            }

            // Documents / Text / PDF / Audio up to 450 KB
            val raw = readUpToLimit(context, docUri, MAX_DIRECT_BYTES + 1)
                ?: return@withContext Result.failure(IllegalStateException("Could not open file"))
            if (raw.size > MAX_DIRECT_BYTES) {
                return@withContext Result.failure(
                    IllegalStateException("File is ${sizeBytes / 1024} KB (direct relay max is 450 KB)")
                )
            }
            Result.success(
                FileTransferReadResult(
                    bytes = raw,
                    effectiveMimeType = actualMime,
                    fileName = displayName,
                    originalSizeBytes = raw.size.toLong(),
                    isPreviewOnly = false,
                    note = "Full file"
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun writeBytesToDocument(
        context: Context,
        packedRef: String,
        bytes: ByteArray
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val pair = parsePackedDocUri(packedRef)
                ?: return@withContext Result.failure(IllegalArgumentException("Invalid file reference"))
            val docUri = Uri.parse(pair.second)
            val stream = context.contentResolver.openOutputStream(docUri, "wt")
                ?: return@withContext Result.failure(IllegalStateException("Write permission not available — re-add folder to grant write access"))
            stream.use { it.write(bytes); it.flush() }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun renameDocument(
        context: Context,
        packedRef: String,
        newName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val pair = parsePackedDocUri(packedRef)
                ?: return@withContext Result.failure(IllegalArgumentException("Invalid file reference"))
            val docUri = Uri.parse(pair.second)
            val renamed = DocumentsContract.renameDocument(context.contentResolver, docUri, newName.trim())
            if (renamed != null) {
                Result.success("Renamed to $newName")
            } else {
                Result.failure(IllegalStateException("Rename failed on device"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteDocument(
        context: Context,
        packedRef: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val pair = parsePackedDocUri(packedRef)
                ?: return@withContext Result.failure(IllegalArgumentException("Invalid file reference"))
            val docUri = Uri.parse(pair.second)
            val deleted = DocumentsContract.deleteDocument(context.contentResolver, docUri)
            if (deleted) {
                Result.success("File deleted from device")
            } else {
                Result.failure(IllegalStateException("Delete failed or permission denied"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun readUpToLimit(context: Context, uri: Uri, maxBytes: Int): ByteArray? {
        return context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    out.write(buffer, 0, read)
                    break
                }
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }

    private fun compressImageUri(context: Context, uri: Uri, maxDim: Int, quality: Int): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDim * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null

        val scaled = scaleBitmapDown(decoded, maxDim)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (scaled != decoded) decoded.recycle()
        scaled.recycle()
        return out.toByteArray()
    }

    private fun scaleBitmapDown(bitmap: Bitmap, maxDim: Int): Bitmap {
        val currentMax = maxOf(bitmap.width, bitmap.height)
        if (currentMax <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / currentMax
        val targetW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }
}

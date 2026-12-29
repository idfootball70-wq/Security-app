package com.example.device

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

data class IndexedFolderEntry(
    val documentId: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val isDirectory: Boolean
)

object SafFolderBrowser {

    private const val MAX_ENTRIES_PER_FOLDER = 40

    fun getTreeDisplayName(context: Context, treeUri: Uri): String {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }
                } else null
            } ?: fallbackLabelFromDocId(docId)
        } catch (_: Exception) {
            fallbackLabelFromDocId(treeUri.lastPathSegment.orEmpty())
        }
    }

    fun listChildren(
        context: Context,
        treeUri: Uri,
        parentDocumentId: String? = null
    ): Result<List<IndexedFolderEntry>> {
        return try {
            val resolvedParentId = parentDocumentId?.takeIf { it.isNotBlank() }
                ?: DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, resolvedParentId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            val results = mutableListOf<IndexedFolderEntry>()
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext()) {
                    val docId = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else ""
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else "Item"
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else "application/octet-stream"
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                    if (docId.isNotBlank() && name.isNotBlank()) {
                        results.add(
                            IndexedFolderEntry(
                                documentId = docId,
                                name = name.take(200),
                                mimeType = mime.ifBlank { "application/octet-stream" }.take(120),
                                sizeBytes = size,
                                isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                            )
                        )
                    }
                }
            }
            val sorted = results
                .sortedWith(compareByDescending<IndexedFolderEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
                .take(MAX_ENTRIES_PER_FOLDER)
            Result.success(sorted)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fallbackLabelFromDocId(docId: String): String {
        val afterColon = docId.substringAfter(':', docId).trim('/')
        return afterColon.substringAfterLast('/').ifBlank { "Authorized Folder" }
    }
}

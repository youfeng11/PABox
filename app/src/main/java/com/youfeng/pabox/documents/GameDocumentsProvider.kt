package com.youfeng.pabox.documents

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.webkit.MimeTypeMap
import com.youfeng.pabox.R
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

class GameDocumentsProvider : DocumentsProvider() {
    private val app get() = requireNotNull(context)
    private val authority get() = app.packageName + ".documents"

    override fun onCreate() = true

    private fun <T> access(block: GameDocuments.() -> T): T =
        synchronized(SteamRuntimeProvisioner.publicationLock) {
            val target = SteamRuntimeProvisioner.location(app)
            val runtime = if (Files.exists(target, NOFOLLOW_LINKS)) target else SteamRuntimeProvisioner.staging(target)
            try {
                GameDocuments(runtime).block()
            } catch (e: FileNotFoundException) {
                throw e
            } catch (e: IOException) {
                throw FileNotFoundException("Game file unavailable").apply { initCause(e) }
            }
        }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: ROOT_COLUMNS)
        cursor.newRow()
            .add(Root.COLUMN_ROOT_ID, GameDocuments.ROOT)
            .add(Root.COLUMN_DOCUMENT_ID, GameDocuments.ROOT)
            .add(Root.COLUMN_TITLE, app.getString(R.string.app_name))
            .add(Root.COLUMN_SUMMARY, app.getString(R.string.steam_game_title))
            .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
            .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD)
            .add(Root.COLUMN_MIME_TYPES, "*/*")
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor = access {
        MatrixCursor(projection ?: DOC_COLUMNS).also { it.addEntry(entry(documentId)) }
    }

    override fun queryChildDocuments(
        parentDocumentId: String, projection: Array<out String>?, sortOrder: String?,
    ): Cursor = access {
        MatrixCursor(projection ?: DOC_COLUMNS).also { cursor ->
            cursor.setNotificationUri(app.contentResolver, childrenUri(parentDocumentId))
            for (item in children(parentDocumentId)) cursor.addEntry(item)
        }
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        if (!documentId.startsWith("$parentDocumentId/")) return false
        return try {
            access { entry(parentDocumentId).directory && entry(documentId).id == documentId }
        } catch (_: FileNotFoundException) {
            false
        }
    }

    private fun MatrixCursor.addEntry(item: GameDocuments.Entry) {
        val file = item.path?.toFile()
        val mime = if (item.directory) Document.MIME_TYPE_DIR else
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(item.name.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"
        var flags = when {
            item.path == null -> 0
            item.directory -> Document.FLAG_DIR_SUPPORTS_CREATE
            else -> Document.FLAG_SUPPORTS_WRITE
        }
        if (!item.fixed) flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        newRow()
            .add(Document.COLUMN_DOCUMENT_ID, item.id)
            .add(Document.COLUMN_DISPLAY_NAME, if (item.path == null) app.getString(R.string.app_name) else item.name)
            .add(Document.COLUMN_MIME_TYPE, mime)
            .add(Document.COLUMN_FLAGS, flags)
            .add(Document.COLUMN_SIZE, if (item.directory) null else file?.length())
            .add(Document.COLUMN_LAST_MODIFIED, file?.lastModified()?.takeIf { it > 0 })
    }

    private fun childrenUri(id: String) = DocumentsContract.buildChildDocumentsUri(authority, id)

    private fun changed(id: String) {
        app.contentResolver.notifyChange(childrenUri(id.substringBeforeLast('/')), null)
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String =
        access { create(parentDocumentId, displayName, mimeType == Document.MIME_TYPE_DIR) }.also(::changed)

    override fun renameDocument(documentId: String, displayName: String): String =
        access { rename(documentId, displayName) }.also(::changed)

    override fun deleteDocument(documentId: String) {
        access { delete(documentId) }
        changed(documentId)
    }

    override fun openDocument(
        documentId: String, mode: String, signal: CancellationSignal?,
    ): ParcelFileDescriptor = access {
        signal?.throwIfCanceled()
        val item = entry(documentId)
        if (item.directory) throw FileNotFoundException("Expected a regular file")
        val flags = when (mode) {
            "r" -> OsConstants.O_RDONLY
            "w", "wt" -> OsConstants.O_WRONLY or OsConstants.O_TRUNC
            "wa" -> OsConstants.O_WRONLY or OsConstants.O_APPEND
            "rw" -> OsConstants.O_RDWR
            "rwt" -> OsConstants.O_RDWR or OsConstants.O_TRUNC
            else -> throw IllegalArgumentException("Invalid file mode")
        }
        try {
            val fd = Os.open(item.path.toString(), flags or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC, 0)
            try {
                ParcelFileDescriptor.dup(fd)
            } finally {
                Os.close(fd)
            }
        } catch (e: ErrnoException) {
            throw FileNotFoundException("Cannot open game file").apply { initCause(e) }
        }
    }

    private companion object {
        val ROOT_COLUMNS = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_ICON, Root.COLUMN_FLAGS, Root.COLUMN_MIME_TYPES,
        )
        val DOC_COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
    }
}

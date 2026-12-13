package com.youfeng.pabox

import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class GameDocumentsDeviceTest {
    @Test fun manageBothTreesThroughContentResolver() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = app.contentResolver
        val authority = app.packageName + ".documents"
        val roots = DocumentsContract.buildRootsUri(authority)
        val root = resolver.query(roots, arrayOf(DocumentsContract.Root.COLUMN_DOCUMENT_ID), null, null, null)!!.use {
            assertTrue(it.moveToFirst())
            it.getString(0)
        }
        val uri = DocumentsContract.buildChildDocumentsUri(authority, root)
        val ids = resolver.query(uri, arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)!!.use {
            buildList { while (it.moveToNext()) add(it.getString(0)) }
        }
        assertEquals(setOf("game/Prison Architect", "game/workshop"), ids.toSet())
        for (id in ids) {
            val parent = DocumentsContract.buildDocumentUri(authority, id)
            val dir = DocumentsContract.createDocument(resolver, parent, Document.MIME_TYPE_DIR,
                "PABox-test-" + System.nanoTime())!!
            try {
                val item = DocumentsContract.createDocument(resolver, dir, "text/plain", "中文.txt")!!
                assertTrue(DocumentsContract.isChildDocument(resolver, parent, item))
                resolver.openOutputStream(item, "wt")!!.use { it.write("test".toByteArray()) }
                resolver.openOutputStream(item, "wa")!!.use { it.write("123".toByteArray()) }
                val renamed = DocumentsContract.renameDocument(resolver, item, "renamed.txt")!!
                assertEquals("test123", resolver.openInputStream(renamed)!!.bufferedReader().use { it.readText() })
                resolver.openOutputStream(renamed, "rwt")!!.use { it.write("x".toByteArray()) }
                assertEquals("x", resolver.openInputStream(renamed)!!.bufferedReader().use { it.readText() })
            } finally {
                assertTrue(DocumentsContract.deleteDocument(resolver, dir))
            }
        }
    }
}

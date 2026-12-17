package com.youfeng.pabox

import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.youfeng.pabox.data.ReportSnapshot
import com.youfeng.pabox.diagnostics.LogShare
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LogShareDeviceTest {
    @Test fun sharesTheDiagnosticZipWithReadAccessOnly() = runBlocking<Unit> {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val report = ReportSnapshot("SteamRuntime\n测试 […]\n")
        val intent = LogShare.intent(app, report)
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("application/zip", intent.type)
        assertTrue(intent.hasExtra(Intent.EXTRA_STREAM))
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        val uri = checkNotNull(intent.clipData?.getItemAt(0)?.uri)
        assertEquals("content", uri.scheme)
        assertEquals("${app.packageName}.logs", uri.authority)
        val resolver = app.contentResolver
        try {
            assertEquals("application/zip", resolver.getType(uri))
            ZipInputStream(checkNotNull(resolver.openInputStream(uri))).use { zip ->
                assertEquals("upload-preview.txt", zip.nextEntry.name)
                assertEquals(report.text.trimEnd(), zip.bufferedReader().readText().trimEnd())
            }
            val chooser = Intent.createChooser(intent, null)
            assertEquals(uri, chooser.clipData?.getItemAt(0)?.uri)
            assertTrue(chooser.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            assertFalse(chooser.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
            assertThrows(IllegalArgumentException::class.java) {
                FileProvider.getUriForFile(app, "${app.packageName}.logs", app.cacheDir.resolve("other.txt"))
            }
        } finally {
            resolver.delete(uri, null, null)
        }
    }
}

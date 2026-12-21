package com.youfeng.pabox.diagnostics

import com.github.luben.zstd.Zstd
import com.github.luben.zstd.ZstdCompressCtx
import com.github.luben.zstd.ZstdInputStream
import com.youfeng.pabox.steam.SessionCache
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticReportTest {
    @get:Rule val temp = TemporaryFolder()

    private fun snapshot() = SessionLogs.snapshot(temp.root, temp.root.resolve("history"))

    @Test fun ignoresSessionLikeFilesOutsideRuntime() {
        val unrelated = temp.newFolder("pa123")
        unrelated.resolve(".pabox-session").createNewFile()
        unrelated.resolve("game.log").writeText("error: unrelated-folder")
        assertFalse(snapshot().contains("unrelated-folder"))
    }

    @Test fun audioBufferAndUnderrunCountersSurviveSessionCleanup() {
        val history = temp.newFolder("history")
        val cache = temp.newFolder("steam-runtime").toPath()
        val session = SessionCache.create(cache)
        val counters = "bootMs=1234 bufferFrames=512 capacityFrames=6150 peakQueuedFrames=512 underruns=0"
        session.resolve("audio.log").toFile().writeText(counters + "\n")
        SessionCache.release(session, history)
        val summary = SessionLogs.snapshot(temp.root, history)
        assertTrue(summary.contains(counters))
    }

    @Test fun startupTraceAndRendererErrorsSurviveCleanupInOriginalOrder() {
        val history = temp.newFolder("history")
        val cache = temp.newFolder("steam-runtime").toPath()
        val session = SessionCache.create(cache)
        val trace = listOf(
            "boot_s=10.45 shell begin mode=local session=local",
            "boot_s=10.86 android stage=gpu-connected surface=true",
            "boot_s=11.34 shell failure=no-first-frame",
            "boot_s=11.34 shell stage=first-frame result=9 workerExit=0 frameMarker=missing",
        )
        session.resolve("startup.log").toFile().writeText(trace.joinToString("\n") + "\nCookie: private\n")
        session.resolve("game.log").toFile().writeText("GL_VERSION vendor\nEGL_BAD_ALLOC\nundefined symbol: glDraw\n")
        fun checkReport() {
            val summary = SessionLogs.snapshot(temp.root, history)
            assertTrue(summary.contains(trace.joinToString("\n")))
            assertTrue(summary.contains("GL_VERSION vendor\nEGL_BAD_ALLOC\nundefined symbol: glDraw"))
            assertFalse(summary.contains("private"))
        }
        checkReport()
        SessionCache.release(session, history)
        checkReport()
        val zip = history.listFiles()!!.single { it.extension == "zip" }
        java.util.zip.ZipFile(zip).use {
            val text = it.getInputStream(it.getEntry("startup.log")).bufferedReader().readText()
            assertTrue(text.startsWith(trace.joinToString("\n")))
            assertFalse(text.contains("private"))
        }
    }

    @Test fun uploadUsesMaximumLevelAndDoesNotChangeLocalFiles() {
        val current = temp.newFile("launcher.log")
        val original = "device : test\nI PABox/X11: 画面正常\nI SteamDesktop: token=private\n" +
            "E AndroidRuntime: error 192.0.2.1 test@example.org 76561198000000000\n"
        current.writeText(original)
        temp.newFile("launcher.prev.log").writeText("I PABox/Web: previous\n")
        val session = temp.newFolder("steam-runtime", "pa123")
        session.resolve(".pabox-session").createNewFile()
        session.resolve("game.log").writeText("OpenGL Version : 4.6\nERROR: Cookie private\n")
        val report = snapshot()
        for (part in listOf("画面正常", "previous", "OpenGL Version")) assertTrue(part, part in report)
        for (part in listOf("private", "192.0.2.1", "test@example.org", "76561198000000000")) assertFalse(part in report)
        assertEquals(22, Zstd.maxCompressionLevel())
        val data = DiagnosticReport.compress(report).toByteArray()
        val expected = ZstdCompressCtx().use { it.setLevel(22).setChecksum(true).compress(report.toByteArray()) }
        assertArrayEquals(expected, data)
        assertArrayEquals(report.toByteArray(), Zstd.decompress(data, report.toByteArray().size))
        assertEquals(original, current.readText())
    }

    @Test fun recentLinesAndHeaderSurviveTruncation() {
        temp.newFile("launcher.log").writeText("device : test\nI SteamDesktop: old\n" +
            "I SteamDesktop: repeated\n".repeat(20000) + "I SteamDesktop: latest\n")
        val report = snapshot()
        assertTrue(report.contains("device : test"))
        assertTrue(report.endsWith("latest\n"))
        assertFalse(report.contains("old"))
        assertTrue(report.length < 400 * 1024)
    }

    @Test fun sessionCleanupAndCrashRecoveryPreserveOnlyThreeSanitizedReports() {
        val history = temp.newFolder("history")
        val cache = temp.newFolder("steam-runtime").toPath()
        repeat(4) { i ->
            val session = SessionCache.create(cache)
            session.resolve("game.log").toFile().writeText("E FEX signal $i\nERROR: Cookie veryprivate\n")
            session.resolve("runtime.log").toFile().writeText("touchPatch=true fpsLimit=60\n")
            session.resolve("webhelper.log").toFile().writeText("ANGLE Display failed\n")
            session.resolve("other.txt").toFile().writeText("ERROR: veryprivate\n")
            if (i == 3) SessionCache.reap(cache, history) else SessionCache.release(session, history)
            assertFalse(session.toFile().exists())
        }
        assertEquals(3, history.listFiles()!!.count { it.extension == "log" })
        assertEquals(3, history.listFiles()!!.count { it.extension == "zip" })
        val report = SessionLogs.snapshot(temp.root, history)
        assertFalse("signal 0" in report)
        for (marker in listOf("signal 1", "signal 2", "signal 3", "ANGLE Display failed", "fpsLimit=60")) {
            assertTrue(marker, marker in report)
        }
        assertFalse("veryprivate" in report)
    }

    @Test fun steamLogsAndStartupTagsAreIncludedWithoutChatOrCredentials() {
        val logs = temp.newFolder("steam-runtime", "profile", "Steam", "logs")
        logs.resolve("cloud_log.txt").writeText("Sync failed\nERROR: save.prison\n")
        logs.resolve("steamui_login.txt").writeText("private SetLoginState: WaitingForNetwork - OK\n" +
            "SetLoginState: Success - OK private\nSetLoginState: PrivateData - OK\n")
        logs.resolve("connection_log.txt").writeText("Connection timeout 192.0.2.1\n")
        logs.resolve("content_log.txt").writeText("Download failed\n")
        logs.resolve("webhelper_gpu.txt").writeText("GL_RENDERER Mali\n")
        logs.resolve("chat_log.txt").writeText("ERROR: private\n")
        temp.newFile("launcher.prev2.log").writeText("E WorkshopProxy: timeout\nI SteamRuntime: starting\n")
        val report = snapshot()
        for (item in listOf("Sync failed", "Connection timeout", "Download failed", "GL_RENDERER", "WorkshopProxy", "SteamRuntime")) {
            assertTrue(item, item in report)
        }
        assertTrue("WaitingForNetwork -> Success" in report)
        assertFalse("PrivateData" in report)
        assertFalse(report.contains("192.0.2.1") || report.contains("save.prison") || report.contains("private"))
    }

    @Test fun multiFrameReportFitsActualCompressedBudgetAndDecodesAsUtf8() {
        val report = "测试 GPU diagnostic line\n".repeat(44000)
        fun decode(bytes: ByteArray) = ZstdInputStream(bytes.inputStream()).bufferedReader().use { it.readText() }
        assertEquals(4194304, DiagnosticReport.MAX_UPLOAD_BYTES)
        assertEquals(report, decode(DiagnosticReport.compress(report).toByteArray()))
        val varied = (1..5000).joinToString("") { "故障 #$it\n" }
        val limited = DiagnosticReport.compress(varied, 1024)
        assertTrue(limited.size in 1..1024)
        val prefix = decode(limited.toByteArray())
        assertTrue(prefix.endsWith("\n") && varied.startsWith(prefix) && prefix.length < varied.length)
    }
}

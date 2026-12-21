package com.youfeng.pabox.diagnostics

import com.youfeng.pabox.data.ReportSnapshot
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LogShareTest {
    @get:Rule val folder = TemporaryFolder()

    private fun share(text: String) =
        LogShare.write(folder.root, folder.root, folder.root.resolve("reports"), ReportSnapshot(text))

    private fun ZipFile.text(name: String) = getInputStream(getEntry(name)).bufferedReader().use { it.readText() }

    @Test fun keepsFullFilesInOrderWithoutSharingPrivateData() {
        val session = folder.newFolder("steam-runtime", "pa123")
        session.resolve(".pabox-session").createNewFile()
        val raw = "first\n" + "普通行\n".repeat(110000) + "fatal error\n" + "中".repeat(3000) + "\nend\n"
        session.resolve("game.log").writeText(raw)
        session.resolve("private.log").writeText("private")
        val steam = folder.newFolder("steam-runtime", "profile", "Steam", "logs")
        steam.resolve("connection_log.txt").writeText("before\nCookie: private\n192.0.2.1 private@example.org\n" +
            "https://example.org/private\n76561198000000000\nuser_name=private\nend\n")
        steam.resolve("steamui_login.txt").writeText("private SetLoginState: Success - OK private")
        steam.resolve("chat_log.txt").writeText("private")
        ZipFile(share("summary")).use { zip ->
            assertEquals(raw, zip.text("live/1/game.log"))
            assertEquals("Success\n", zip.text("steam/login-states.txt"))
            val text = zip.text("steam/connection_log.txt")
            assertTrue(text.startsWith("before\n") && text.endsWith("end\n"))
            for (value in listOf("private", "192.0.2.1", "76561198000000000", "example.org")) {
                assertFalse(value in text)
            }
            assertNull(zip.getEntry("live/1/private.log"))
            assertNull(zip.getEntry("steam/chat_log.txt"))
        }
        assertEquals(raw, session.resolve("game.log").readText())
    }

    @Test fun sharesThreeCompleteHistoricalSessionsWithoutChangingCloudSummaries() {
        val reports = folder.newFolder("reports")
        repeat(4) { i ->
            val dir = folder.newFolder("session-$i")
            dir.resolve("game.log").writeText("ordinary $i\npassword=private\nerror $i\n")
            SessionLogs.preserve(dir, reports)
        }
        val summary = SessionLogs.snapshot(folder.root, reports)
        assertFalse("ordinary" in summary)
        ZipFile(share(summary)).use { zip ->
            val logs = zip.entries().asSequence().filter { it.name.endsWith("/game.log") }.map { zip.text(it.name) }.toList()
            assertEquals((3 downTo 1).map { "ordinary $it\n[…]\nerror $it\n" }, logs)
        }
    }

    @Test fun filesExpireIndependently() {
        val cache = folder.root
        val original = cache.resolve("launcher.log").apply { writeText("private") }
        val snapshot = ReportSnapshot("设备：测试\n" + "GPU frame […]\n".repeat(100000))
        val first = share(snapshot.text)
        val second = share("next")
        assertNotEquals(first, second)
        ZipFile(first).use { assertEquals(snapshot.text.trimEnd(), it.text("upload-preview.txt").trimEnd()) }
        assertEquals("zip", first.extension)
        assertTrue(first.setLastModified(1L))
        assertTrue(original.setLastModified(1L))
        LogShare.prune(cache)
        assertFalse(first.exists())
        ZipFile(second).use { assertEquals("next", it.text("upload-preview.txt").trimEnd()) }
        assertEquals("private", original.readText())
    }

    @Test fun debugModeKeepsModuleIdentityButRedactsSensitiveLines() {
        val session = folder.newFolder("steam-runtime", "pa456")
        session.resolve(".pabox-session").createNewFile()
        val trace = "PABOX_TRACE syscall tid=123 nr=439 arch=0xc00000b7 call_site=0x1234\n" +
            "PABOX_TRACE pc module=linker64 file_offset=0x52800 build_id=2d19d9f6b326ee3428e5526fa3e9abf5\n"
        session.resolve("game.log").writeText(trace + "PABOX_TRACE Cookie: private-cookie\n")
        ZipFile(share("summary")).use { zip ->
            assertEquals(trace + "[…]\n", zip.text("live/1/game.log"))
        }
    }

    @Test fun emptyReportsCreateNoFiles() {
        assertThrows(IllegalArgumentException::class.java) {
            share("  ")
        }
        assertTrue(folder.root.listFiles().orEmpty().isEmpty())
    }
}

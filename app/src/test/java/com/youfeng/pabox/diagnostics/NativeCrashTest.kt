package com.youfeng.pabox.diagnostics

import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeCrashTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun keepsBothStacksAndAddressesAfterSessionCleanup() {
        val session = temp.newFolder("pa123")
        val reports = temp.newFolder("reports")
        session.resolve(".pabox-session").createNewFile()
        session.resolve("game.log").writeText(
            "[BOX64] Using emulated /home/private/Prison Architect/lib64/libsndio.so.6.1\n" +
                "[\u001b[31mBOX64\u001b[0m] NativeBT: /data/app/private/libpabox_box64.so() [0x34d879c4]\n" +
                "[BOX64] NativeBT: /data/app/private/libdemo.so(do_work+0x8) [0x748f]\n" +
                "[BOX64] EmulatedBT: /home/private/fault(broken+6) [0x201266]\n" +
                "[BOX64] 12546|SIGSEGV @0x73ec2df28c (???) (x64pc=0x201266/\"/home/private/fault\", " +
                "rsp=0x1), for accessing (nil) (code=1/prot=0)\n" +
                "RSP+0x00:0xdeadbeef\n"
        )
        fun verify(text: String) {
            assertTrue(text, "libsndio.so.6.1" in text)
            assertTrue(text, "NativeBT libpabox_box64.so pc=0x34d879c4" in text)
            assertTrue(text, "NativeBT libdemo.so(do_work+0x8) pc=0x748f" in text)
            assertTrue(text, "EmulatedBT fault(broken+6) pc=0x201266" in text)
            assertTrue(text, "SIGSEGV pc=0x73ec2df28c x64pc=0x201266 fault=0x0 code=1" in text)
            assertFalse("private" in text || "deadbeef" in text)
        }
        verify(SessionLogs.snapshot(temp.root, temp.root, reports))
        SessionLogs.preserve(session, reports)
        assertTrue(session.resolve("game.log").delete())
        verify(SessionLogs.snapshot(temp.root, temp.root, reports))
        ZipFile(reports.listFiles()!!.single { it.extension == "zip" }).use { zip ->
            verify(zip.getInputStream(zip.getEntry("game.log")).bufferedReader().readText())
        }
    }

    @Test fun extractsOnlyCrashingThreadFromAndroidTombstone() {
        fun field(id: Int, data: ByteArray) = byteArrayOf((id * 8 + 2).toByte(), data.size.toByte()) + data
        fun thread(id: Int, name: String): ByteArray {
            val frame = byteArrayOf(8, 16, 16, 64, 40, 5) + field(4, name.toByteArray()) +
                field(6, "/data/private/libdemo.so".toByteArray())
            val body = byteArrayOf(8, id.toByte()) + field(4, frame) + field(5, "secret".toByteArray())
            val entry = byteArrayOf(8, id.toByte()) + field(2, body)
            return byteArrayOf(0x82.toByte(), 1, entry.size.toByte()) + entry
        }
        val trace = field(9, "secret".toByteArray()) + thread(3, "hidden") + thread(7, "draw") +
            byteArrayOf(48, 7) + field(10, byteArrayOf(8, 11, 24, 1, 64, 1, 72, 0))
        assertEquals("Android native tid=7 signal=11 code=1 fault=0x0\n#0 pc=0x40 relPc=0x10 libdemo.so draw+0x5\n",
            AndroidTombstone.read(ByteArrayInputStream(trace)))
        assertThrows(IOException::class.java) { AndroidTombstone.read(trace.dropLast(1).toByteArray().inputStream()) }
    }
}

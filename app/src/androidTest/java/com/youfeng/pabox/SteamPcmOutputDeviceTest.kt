package com.youfeng.pabox

import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.youfeng.pabox.steam.SteamPcmOutput
import java.io.FileOutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class SteamPcmOutputDeviceTest {
    private fun fields(line: String) = Regex("(\\w+)=(\\d+)").findAll(line)
        .associate { it.groupValues[1] to it.groupValues[2].toLong() }

    @Test fun boundedAudioQueuePlaysSilentFramesAndCloses() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val session = Files.createTempDirectory(context.cacheDir.toPath(), "audio-test-")
        try {
            val audio = SteamPcmOutput.prepare(context, session)
            val config = fields(session.resolve("audio.log").toFile().readLines().first())
            Log.i("AudioOutputTest", "configured $config")
            assertEquals(48000, config.getValue("rate").toInt())
            assertEquals(960, config.getValue("chunkBytes").toInt())
            assertTrue(config.getValue("pipeBytes") in 4096..65536)
            assertTrue(config.getValue("bufferFrames") > 0)
            assertTrue(config.getValue("bufferFrames") <= config.getValue("capacityFrames"))
            try {
                // Silence exercises backpressure without changing system volume.
                FileOutputStream(session.resolve("game.pcm").toFile()).use { writer ->
                    val block = ByteArray(480 * 4)
                    repeat(1200) { writer.write(block) }
                }
                Thread.sleep(100)
            } finally {
                audio.close()
            }
            val deadline = SystemClock.elapsedRealtime() + 3000
            val log = session.resolve("audio.log").toFile()
            while (SystemClock.elapsedRealtime() < deadline && !log.readText().contains("stopped")) Thread.sleep(20)
            val stopped = log.readLines().last()
            Log.i("AudioOutputTest", stopped)
            assertTrue(stopped.contains("stopped"))
            assertTrue(fields(stopped).getValue("writtenFrames") >= 480_000)
        } finally {
            session.toFile().deleteRecursively()
        }
    }

    @Test fun emptyAudioStreamClosesWithoutWaitingForAWriter() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val session = Files.createTempDirectory(context.cacheDir.toPath(), "audio-close-")
        try {
            val audio = SteamPcmOutput.prepare(context, session)
            audio.close()
            val log = session.resolve("audio.log").toFile()
            val deadline = SystemClock.elapsedRealtime() + 2000
            while (SystemClock.elapsedRealtime() < deadline && !log.readText().contains("stopped")) Thread.sleep(20)
            assertTrue(log.readText().contains("stopped writtenFrames=0"))
        } finally {
            session.toFile().deleteRecursively()
        }
    }
}

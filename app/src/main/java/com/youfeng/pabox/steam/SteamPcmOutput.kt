package com.youfeng.pabox.steam

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.FileDescriptor
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Plays the fixed-format PCM stream written by the game's ALSA output. */
class SteamPcmOutput private constructor(
    private val track: AudioTrack,
    private val input: FileDescriptor
) : AutoCloseable {
    @Volatile private var closed = false
    private val worker = Thread(::play, "pridroid-pcm").apply { start() }

    private fun play() {
        var started = false
        var audible = true
        var carry = 0
        val data = ByteArray(8192 + FRAME_BYTES)
        val poll = arrayOf(StructPollfd().apply {
            fd = input
            events = OsConstants.POLLIN.toShort()
        })
        try {
            while (!closed) {
                if (Os.poll(poll, 100) == 0) continue
                val count = try {
                    Os.read(input, data, carry, data.size - carry)
                } catch (error: ErrnoException) {
                    if (error.errno == OsConstants.EAGAIN || error.errno == OsConstants.EINTR) continue
                    throw error
                }
                if (count <= 0) continue
                val available = count + carry
                val aligned = available - available % FRAME_BYTES
                if (audible && aligned > 0) {
                    if (!started) {
                        track.play()
                        started = true
                        Log.i(TAG, "Playing game PCM at $RATE Hz")
                    }
                    var offset = 0
                    while (!closed && offset < aligned) {
                        val written = track.write(data, offset, aligned - offset, AudioTrack.WRITE_BLOCKING)
                        if (written <= 0) {
                            audible = false
                            Log.w(TAG, "Android audio output stopped: $written")
                            break
                        }
                        offset += written
                    }
                }
                if (!audible) Thread.sleep(maxOf(1L, 1000L * aligned / (RATE * FRAME_BYTES)))
                carry = available - aligned
                if (carry != 0) System.arraycopy(data, aligned, data, 0, carry)
            }
        } catch (failure: Exception) {
            if (failure !is ErrnoException && failure !is IOException &&
                failure !is InterruptedException && failure !is RuntimeException
            ) throw failure
            if (!closed) Log.w(TAG, "Game audio stream ended", failure)
        } finally {
            closeInput(input)
            track.release()
        }
    }

    override fun close() {
        closed = true
        worker.interrupt()
    }

    companion object {
        private const val TAG = "SteamPCM"
        private const val RATE = 48000
        private const val FRAME_BYTES = 4

        @JvmStatic
        @Throws(IOException::class, InterruptedException::class, ErrnoException::class)
        fun prepare(session: Path): SteamPcmOutput {
            val fifo = session.resolve("game.pcm")
            val pipe = ProcessBuilder("/system/bin/mkfifo", "-m", "600", fifo.toString())
                .redirectErrorStream(true).start()
            if (!pipe.waitFor(4, TimeUnit.SECONDS)) {
                pipe.destroyForcibly()
                throw IOException("Timed out creating game audio output")
            }
            if (pipe.exitValue() != 0) throw IOException("Unable to create game audio output")

            val format = AudioFormat.Builder()
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()
            val minimum = AudioTrack.getMinBufferSize(
                RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minimum <= 0) throw IOException("Stereo PCM is unavailable")
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minimum, 8192))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            var input: FileDescriptor? = null
            var handedOff = false
            try {
                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    throw IOException("Android rejected the game audio stream")
                }
                // Keep a local writer open so poll stays idle between game clients.
                val descriptor = Os.open(
                    fifo.toString(), OsConstants.O_RDWR or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0
                )
                input = descriptor
                val config = """
                    pcm.!default {
                        type plug
                        slave {
                            pcm {
                                type file
                                slave.pcm { type null }
                                file "$fifo"
                                format "raw"
                            }
                            format S16_LE
                            channels 2
                            rate $RATE
                        }
                    }
                """.trimIndent() + "\n"
                Files.write(session.resolve("alsa.conf"), config.toByteArray(Charsets.US_ASCII))
                return SteamPcmOutput(track, descriptor).also { handedOff = true }
            } finally {
                if (!handedOff) {
                    closeInput(input)
                    track.release()
                }
            }
        }

        private fun closeInput(descriptor: FileDescriptor?) {
            if (descriptor == null) return
            try {
                Os.close(descriptor)
            } catch (_: ErrnoException) {
            }
        }
    }
}

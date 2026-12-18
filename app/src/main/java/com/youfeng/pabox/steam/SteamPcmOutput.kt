package com.youfeng.pabox.steam

import android.content.Context
import android.media.AudioManager
import android.os.Process
import android.os.SystemClock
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
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.util.concurrent.TimeUnit

/** Plays the fixed-format PCM stream written by the game's ALSA output. */
class SteamPcmOutput private constructor(
    private val track: AudioTrack,
    private val input: FileDescriptor,
    private val session: Path,
    private val burst: Int,
) : AutoCloseable {
    @Volatile private var closed = false
    private val worker = Thread(::play, "pridroid-pcm").apply { start() }

    private fun play() {
        var started = false
        var writtenFrames = 0L
        var peakQueued = 0L
        var underruns = track.underrunCount
        var nextReport = SystemClock.elapsedRealtime() + 10_000
        var nextTune = SystemClock.elapsedRealtime() + 1_000
        var audible = true
        var carry = 0
        val data = ByteArray(CHUNK_BYTES + FRAME_BYTES)
        val poll = arrayOf(StructPollfd().apply {
            fd = input
            events = OsConstants.POLLIN.toShort()
        })
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            while (!closed) {
                if (Os.poll(poll, 100) == 0) continue
                val count = try {
                    Os.read(input, data, carry, CHUNK_BYTES - carry)
                } catch (error: ErrnoException) {
                    if (error.errno == OsConstants.EAGAIN || error.errno == OsConstants.EINTR) continue
                    throw error
                }
                if (count <= 0) continue
                val available = count + carry
                val aligned = available - available % FRAME_BYTES
                if (audible && aligned > 0) {
                    var offset = 0
                    while (!closed && offset < aligned) {
                        val written = track.write(data, offset, aligned - offset, AudioTrack.WRITE_BLOCKING)
                        if (written <= 0) {
                            audible = false
                            Log.w(TAG, "Android audio output stopped: $written")
                            break
                        }
                        offset += written
                        writtenFrames += written / FRAME_BYTES
                        if (!started) {
                            // Prime with real samples before starting the hardware clock.
                            track.play()
                            started = true
                            Log.i(TAG, "Playing game PCM at $RATE Hz")
                        }
                        val played = track.playbackHeadPosition.toLong() and 0xffff_ffffL
                        peakQueued = maxOf(peakQueued, (writtenFrames - played) and 0xffff_ffffL)
                    }
                }
                val now = SystemClock.elapsedRealtime()
                if (started && now >= nextTune) {
                    val observed = track.underrunCount
                    if (observed > underruns) {
                        val requested = minOf(track.bufferCapacityInFrames,
                            maxOf(2 * burst, RATE / 20), track.bufferSizeInFrames + burst)
                        if (requested > track.bufferSizeInFrames) track.setBufferSizeInFrames(requested)
                    }
                    underruns = observed
                    nextTune = now + 1_000
                }
                if (started && now >= nextReport) {
                    diagnostic(session, "bufferFrames=${track.bufferSizeInFrames} capacityFrames=${track.bufferCapacityInFrames} " +
                        "peakQueuedFrames=$peakQueued underruns=$underruns")
                    peakQueued = 0
                    nextReport = now + 10_000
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
            // Cancellation interrupts this worker. Clear it before NIO logging and cleanup.
            Thread.interrupted()
            diagnostic(session, "stopped writtenFrames=$writtenFrames underruns=${track.underrunCount}")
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
        private const val CHUNK_BYTES = RATE / 200 * FRAME_BYTES
        // Linux fcntl pipe-size operations. The kernel rounds up to its page size.
        private const val SET_PIPE_SIZE = 1031
        private const val GET_PIPE_SIZE = 1032

        @JvmStatic
        @Throws(IOException::class, InterruptedException::class, ErrnoException::class)
        fun prepare(context: Context, session: Path): SteamPcmOutput {
            val audio = context.getSystemService(AudioManager::class.java)
            val burst = audio?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)
                ?.toIntOrNull()?.takeIf { it in 16..1024 } ?: (RATE / 200)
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
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setBufferSizeInBytes(maxOf(minimum, 2 * burst * FRAME_BYTES))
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
                val pipeBytes = try {
                    Os.fcntlInt(descriptor, SET_PIPE_SIZE, 4096)
                } catch (_: ErrnoException) {
                    Os.fcntlInt(descriptor, GET_PIPE_SIZE, 0)
                }
                track.setBufferSizeInFrames(maxOf(2 * burst, minOf(4 * burst, RATE / 20)))
                diagnostic(session, "rate=$RATE burstFrames=$burst chunkBytes=$CHUNK_BYTES pipeBytes=$pipeBytes " +
                    "performanceMode=${track.performanceMode} bufferFrames=${track.bufferSizeInFrames} " +
                    "capacityFrames=${track.bufferCapacityInFrames}")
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
                return SteamPcmOutput(track, descriptor, session, burst).also { handedOff = true }
            } finally {
                if (!handedOff) {
                    closeInput(input)
                    track.release()
                }
            }
        }

        private fun diagnostic(session: Path, message: String) {
            try {
                Files.write(session.resolve("audio.log"),
                    "bootMs=${SystemClock.elapsedRealtime()} $message\n".toByteArray(Charsets.US_ASCII), CREATE, APPEND)
            } catch (_: IOException) {
                Log.d(TAG, "Audio diagnostic unavailable")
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

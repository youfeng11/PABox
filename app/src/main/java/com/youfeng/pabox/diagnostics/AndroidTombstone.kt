package com.youfeng.pabox.diagnostics

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import okio.buffer
import okio.source

/**
 * Reads only the faulting thread from Android 12+ ApplicationExitInfo traces.
 * Schema: platform/system/core/debuggerd/proto/tombstone.proto (AOSP).
 * Never copy command lines, memory dumps, registers, file descriptors or other threads.
 */
internal object AndroidTombstone {
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val MAX_FRAMES = 100

    fun read(stream: InputStream): String {
        val data = stream.source().buffer().use {
            if (it.request(MAX_BYTES + 1)) return ""
            ByteBuffer.wrap(it.readByteArray())
        }
        val tid = data.number(6)
        if (tid == 0L) return ""
        val signal = data.message(10)
        val result = StringBuilder("Android native tid=$tid")
        if (signal != null) {
            result.append(" signal=").append(signal.number(1))
                .append(" code=").append(signal.number(3).toInt())
            if (signal.number(8) != 0L) result.append(" fault=").append(signal.hex(9))
        }
        result.appendLine()
        data.messages(16) { entry ->
            if (entry.number(1) == tid) {
                val thread = entry.message(2) ?: return@messages
                var index = 0
                thread.messages(4) { frame ->
                    if (index < MAX_FRAMES) {
                        val image = NativeCrash.moduleName(frame.text(6))
                        val function = NativeCrash.symbolName(frame.text(4))
                        result.appendLine("#$index pc=" + frame.hex(2) + " relPc=" + frame.hex(1) +
                            " $image $function+" + frame.hex(5))
                        index++
                    }
                }
                return result.toString()
            }
        }
        return if (signal != null) result.toString() else ""
    }

    private fun ByteBuffer.hex(id: Int) = "0x" + number(id).toULong().toString(16)

    private fun ByteBuffer.number(id: Int): Long {
        fields { tag, value, _ -> if (tag == id * 8) return value }
        return 0L
    }

    private fun ByteBuffer.text(id: Int): String {
        val bytes = message(id) ?: return ""
        if (bytes.remaining() > 1024) return ""
        return Charsets.UTF_8.decode(bytes).toString()
    }

    private fun ByteBuffer.message(id: Int): ByteBuffer? {
        messages(id) { return it }
        return null
    }

    private inline fun ByteBuffer.messages(id: Int, consume: (ByteBuffer) -> Unit) {
        fields { tag, _, bytes -> if (tag == id * 8 + 2 && bytes != null) consume(bytes) }
    }

    private fun ByteBuffer.varint(): Long {
        var value = 0L
        for (shift in 0..63 step 7) {
            if (!hasRemaining()) throw IOException("Truncated tombstone")
            val byte = get().toInt() and 255
            if (shift == 63 && byte > 1) break
            value = value or ((byte and 127).toLong() shl shift)
            if (byte < 128) return value
        }
        throw IOException("Invalid tombstone varint")
    }

    private inline fun ByteBuffer.fields(visit: (Int, Long, ByteBuffer?) -> Unit) {
        val input = duplicate()
        while (input.hasRemaining()) {
            val tag = input.varint()
            if (tag !in 8L..0xffffffffL) throw IOException("Invalid tombstone tag")
            val wire = tag.toInt() and 7
            val size = when (wire) {
                0 -> {
                    visit(tag.toInt(), input.varint(), null)
                    continue
                }
                1 -> 8L
                2 -> input.varint()
                5 -> 4L
                else -> throw IOException("Unknown tombstone wire type")
            }
            if (size !in 0L..input.remaining().toLong()) throw IOException("Truncated tombstone field")
            if (wire == 2) {
                val field = input.slice()
                field.limit(size.toInt())
                visit(tag.toInt(), 0L, field)
            }
            input.position(input.position() + size.toInt())
        }
    }
}

package com.youfeng.pabox.game

import com.youfeng.pabox.data.AppStorage
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val GAME_EXECUTABLE = "PrisonArchitect.x86_64"

class GameInstance(private val name: String) {
    val gamePath: String
        get() = AppStorage.requireSingleton().getInstanceDir(name).absolutePath

    fun missingCoreFiles(): List<String> {
        val root = File(gamePath)
        val required = listOf(GAME_EXECUTABLE, "main.dat", "lib64/libSDL2-2.0.so.0")
        val missing = required.filterNot { File(root, it).isFile }
        if (missing.isEmpty() && !isX86_64Elf(File(root, GAME_EXECUTABLE))) {
            return listOf("$GAME_EXECUTABLE (incomplete or corrupted)")
        }
        return missing
    }

    fun isComplete(): Boolean = missingCoreFiles().isEmpty()

    private fun isX86_64Elf(file: File): Boolean {
        val length = file.length()
        if (!file.isFile || length < 64) return false
        val header = ByteArray(64)
        try {
            DataInputStream(file.inputStream()).use { it.readFully(header) }
        } catch (_: IOException) {
            return false
        }

        if (header[0] != 0x7f.toByte() || header[1] != 'E'.code.toByte() ||
            header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte()
        ) return false
        if (header[4] != 2.toByte() || header[5] != 1.toByte()) return false

        val elf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        if (elf.getShort(18).toInt() != 0x3e) return false

        // A truncated executable can still have a valid header. Check both tables fit in the file.
        val programTableEnd = elf.getLong(32) +
            elf.getShort(54).toUShort().toLong() * elf.getShort(56).toUShort().toLong()
        val sectionTableEnd = elf.getLong(40) +
            elf.getShort(58).toUShort().toLong() * elf.getShort(60).toUShort().toLong()
        return programTableEnd <= length && sectionTableEnd <= length
    }
}

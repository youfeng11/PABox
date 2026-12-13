package com.youfeng.pabox.game

import com.youfeng.pabox.BuildConfig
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

    fun isComplete(): Boolean = GameFiles.complete(File(gamePath))
}

internal object GameFiles {
    val required = BuildConfig.REQUIRED_GAME_FILES.split(',')

    fun complete(root: File): Boolean {
        val executable = File(root, GAME_EXECUTABLE)
        return executable.canExecute() && required.all { name ->
            val file = File(root, name)
            file.isFile && file.length() > 0
        } && isX86_64Elf(executable)
    }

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
        return programTableEnd in 0..length && sectionTableEnd in 0..length
    }
}

package com.youfeng.pabox.gamepatch

import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

/** Builds a verified overlay for one executable and one revision of its patches. */
internal class GameBinaryPatch(
    val fileName: String,
    private val cacheKey: String,
    private val sourceSize: Long,
    private val sourceSha256: ByteArray,
    private val edits: List<Edit>
) {
    @Throws(IOException::class)
    fun prepare(gameDirectory: Path, cacheDirectory: Path): Path? {
        val source = gameDirectory.resolve(fileName)
        if (!Files.isRegularFile(source) || Files.size(source) != sourceSize) return null
        if (!matchesSource(source)) return null

        val directory = cacheDirectory.resolve(cacheKey)
        val target = directory.resolve(fileName)
        if (Files.isExecutable(target) && Files.size(target) == sourceSize) return target

        Files.createDirectories(directory)
        val temporary = Files.createTempFile(directory, fileName, ".part")
        try {
            Files.copy(source, temporary, REPLACE_EXISTING)
            if (!matchesSource(temporary)) return null
            RandomAccessFile(temporary.toFile(), "rw").use { binary ->
                for (edit in edits) if (!edit.apply(binary)) return null
            }
            if (!temporary.toFile().setExecutable(true)) throw IOException("Could not make game patch executable")
            Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING)
            return target
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun matchesSource(path: Path): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().contentEquals(sourceSha256)
    }

    internal class Edit(
        private val offset: Long,
        private val expected: ByteArray,
        private val replacement: ByteArray
    ) {
        init {
            require(expected.size == replacement.size)
        }

        fun apply(binary: RandomAccessFile): Boolean {
            val original = ByteArray(expected.size)
            binary.seek(offset)
            binary.readFully(original)
            if (!original.contentEquals(expected)) return false
            binary.seek(offset)
            binary.write(replacement)
            return true
        }
    }
}

@OptIn(ExperimentalStdlibApi::class)
internal fun hex(value: String): ByteArray = value.replace(" ", "").hexToByteArray()

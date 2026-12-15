package com.youfeng.pabox.steam

import okio.buffer
import okio.sink
import okio.source
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** The caller owns the input (possibly a TAR entry) and the unpublished destination. */
internal fun InputStream.copyResource(
    destination: Path,
    size: Long,
    checkCancelled: () -> Unit,
) {
    if (size < 0) throw IOException("Invalid resource size")
    val source = source()
    destination.toFile().sink().buffer().use { output ->
        var remaining = size
        while (remaining > 0) {
            val chunk = minOf(remaining, 64 * 1024L)
            output.write(source, chunk)
            remaining -= chunk
            if (remaining > 0) checkCancelled()
        }
        if (read() != -1) throw IOException("Resource exceeds declared size")
    }
}

/** Runtime files can already be in use. Publish each replacement only once complete. */
internal fun InputStream.installResource(
    destination: Path,
    size: Long,
    executable: Boolean = false,
    checkCancelled: () -> Unit = {},
) {
    val temp = Files.createTempFile(destination.parent, ".pabox-", ".part")
    try {
        copyResource(temp, size, checkCancelled)
        if (executable && !temp.toFile().setExecutable(true, true)) {
            throw IOException("Cannot prepare executable resource")
        }
        Files.move(temp, destination, ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}

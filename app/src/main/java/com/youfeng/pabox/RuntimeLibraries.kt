package com.youfeng.pabox

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Extracts the bundled x86-64 compatibility libraries. */
internal object RuntimeLibraries {
    @JvmStatic
    @Synchronized
    @Throws(IOException::class)
    fun prepare(context: Context) {
        val preferences = LauncherPreferences.requireSingleton()
        if (preferences.areDependenciesInstalled()) return

        val root = context.filesDir.toPath().resolve(C.deps.ROOT)
        context.assets.open(C.assets.BUNDLES_LIBS).use { source ->
            TarArchiveInputStream(XZCompressorInputStream(source).buffered()).use { archive ->
                while (true) {
                    val entry = archive.nextEntry ?: break
                    val output = root.resolve(entry.name).normalize()
                    if (!output.startsWith(root)) throw IOException("Invalid runtime archive path")
                    when {
                        entry.isDirectory -> Files.createDirectories(output)
                        entry.isSymbolicLink -> {
                            val target = Paths.get(entry.linkName)
                            if (target.isAbsolute || !output.resolveSibling(target).normalize().startsWith(root)) {
                                throw IOException("Invalid runtime library link")
                            }
                            Files.createDirectories(output.parent)
                            Files.deleteIfExists(output)
                            Files.createSymbolicLink(output, target)
                        }
                        entry.isFile -> {
                            Files.createDirectories(output.parent)
                            Files.copy(archive, output, REPLACE_EXISTING)
                        }
                    }
                }
            }
        }
        preferences.setDependenciesInstalled(true)
    }
}

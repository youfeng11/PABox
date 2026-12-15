package com.youfeng.pabox.steam.runtime

import android.content.Context
import com.youfeng.pabox.data.settings.LauncherPreferences
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import javax.inject.Inject
import javax.inject.Singleton
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

/** Extracts the bundled x86-64 compatibility libraries. */
@Singleton
internal class RuntimeLibraries @Inject constructor(private val preferences: LauncherPreferences) {
    @Synchronized
    @Throws(IOException::class)
    fun prepare(context: Context) {
        if (preferences.areDependenciesInstalled()) return

        val root = context.filesDir.toPath().resolve("dependencies")
        context.assets.open("bundles/libs.tar.xz").use { source ->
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

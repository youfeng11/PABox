package com.youfeng.pabox.steam.runtime

import android.content.Context
import com.github.luben.zstd.ZstdInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Properties
import java.util.function.BooleanSupplier

/** Keep FEXServer's GNU runtime separate from the worker's patched libc. */
internal object FexRuntime {
    const val BUNDLE = "fex-runtime-v1"

    fun prepare(context: Context, root: Path, cancelled: BooleanSupplier) {
        val loader = Paths.get(context.applicationInfo.nativeLibraryDir, "libpabox_fexld.so")
        if (!Files.isExecutable(loader)) throw IOException("FEX server loader unavailable")
        val index = Properties().apply { context.assets.open("$BUNDLE.properties").use { load(it) } }
        val sizes = index.stringPropertyNames().associateWith { index.getProperty(it).toLong() }
        install(root, sizes, cancelled) { context.assets.open("$BUNDLE.tar.zst") }
    }

    internal fun install(root: Path, sizes: Map<String, Long>, cancelled: BooleanSupplier, open: () -> InputStream) {
        val target = root.resolve(BUNDLE)
        val marker = target.resolve(".ready")
        if (Files.isSymbolicLink(target)) throw IOException("Invalid FEX directory")
        if (!sizes.keys.containsAll(listOf("FEX", "FEXServer", "x64/libGL.so.1")) ||
            sizes.any { (name, size) -> size <= 0 || !target.resolve(name).normalize().startsWith(target) }
        ) throw IOException("Invalid FEX index")

        fun complete() = sizes.all { (name, size) ->
            val file = target.resolve(name)
            Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file) == size &&
                (name.contains('/') || Files.isExecutable(file))
        }

        if (!Files.isRegularFile(marker, NOFOLLOW_LINKS) || !complete()) {
            Files.createDirectories(target)
            Files.deleteIfExists(marker)
            val count = open().use { input ->
                ZstdInputStream(input).buffered().use {
                    SteamRuntimeProvisioner.extractBundledRuntime(it, target, cancelled)
                }
            }
            if (count != sizes.size || !complete()) throw IOException("Incomplete FEX runtime")
            Files.createFile(marker)
        }

        // Both libGLU and SDL must use the same guest GL dispatch table.
        val alias = target.resolve("x64/libOpenGL.so.0")
        val guest = Paths.get("libGL.so.1")
        if (!Files.isSymbolicLink(alias) || Files.readSymbolicLink(alias) != guest) {
            Files.deleteIfExists(alias)
            Files.createSymbolicLink(alias, guest)
        }
    }
}

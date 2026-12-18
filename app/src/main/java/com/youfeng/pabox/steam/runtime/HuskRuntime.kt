package com.youfeng.pabox.steam.runtime

import android.content.Context
import com.youfeng.pabox.steam.installResource
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.function.BooleanSupplier

/** GNU desktop runtime. Never put these libraries on the game's glibc-worker search path. */
internal object HuskRuntime {
    const val VERSION = "0.0.41"
    const val BUNDLE = "husk-$VERSION"
    // Exact sizes for the pinned release. Detect incomplete upgrades without
    // re-reading the library contents on every launch.
    private val libraries = mapOf(
        "libc.so.6" to 1_777_664L, "libm.so.6" to 591_800L,
        "libpthread.so.0" to 67_440L, "libresolv.so.2" to 67_720L, "librt.so.1" to 67_512L,
        "libanl.so.1" to 67_440L, "libdl.so.2" to 67_440L, "libutil.so.1" to 67_440L,
        "libnss_files.so.2" to 67_440L, "libnss_dns.so.2" to 67_440L,
    )

    fun prepare(context: Context, root: Path, cancelled: BooleanSupplier) {
        val loader = java.io.File(context.applicationInfo.nativeLibraryDir, "libpabox_husk.so")
        if (!loader.canExecute()) throw IOException("Husk loader unavailable")
        install(root, cancelled) { context.assets.open("$BUNDLE.tar.xz") }
    }

    internal fun install(root: Path, cancelled: BooleanSupplier, open: () -> InputStream) {
        val target = root.resolve(BUNDLE)
        val marker = target.resolve(".ready")
        if (Files.isDirectory(target, NOFOLLOW_LINKS) && Files.isRegularFile(marker, NOFOLLOW_LINKS) &&
            libraries.all { (name, size) ->
                val file = target.resolve(name)
                Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file) == size
            }
        ) return
        if (Files.isSymbolicLink(target)) throw IOException("Invalid Husk directory")
        Files.createDirectories(target)
        Files.deleteIfExists(marker)
        Files.deleteIfExists(target.resolve("cache-warm"))
        val pending = libraries.toMutableMap()
        open().use { input ->
            TarArchiveInputStream(XZInputStream(input.buffered())).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    if (!entry.isFile || pending.remove(entry.name) != entry.size) {
                        throw IOException("Invalid Husk runtime entry")
                    }
                    tar.installResource(target.resolve(entry.name), entry.size) {
                        if (cancelled.asBoolean) throw InterruptedException("Husk extraction cancelled")
                    }
                }
            }
        }
        if (pending.isNotEmpty()) throw IOException("Incomplete Husk runtime")
        Files.createFile(marker)
    }

    // Only called on package-manifest changes. Never traverse a redirected directory.
    fun removeLegacyShims(root: Path) {
        val compat = root.resolve("native-compat")
        if (!Files.isDirectory(compat, NOFOLLOW_LINKS)) return
        for (name in listOf(
            "libtgcompat-exec.so", "libtgcompat-robust.so", "steam-legacy-tmp-shim.so",
            "steam-open-shim.so", "steam-cert-shim.so", "steam-unix-socket-shim.so", "steam-proc-self-shim.so",
        )) {
            val path = compat.resolve(name)
            if (Files.isRegularFile(path, NOFOLLOW_LINKS)) Files.deleteIfExists(path)
        }
    }

    // A session ending after a hand-off must not remove the new session's links.
    fun unbindSession(session: Path) {
        val root = session.parent
        for (name in listOf("tmp", "dev/shm")) {
            val link = root.resolve(name)
            val target = if (name == "tmp") session else session.resolve("shm")
            if (Files.isDirectory(link.parent, NOFOLLOW_LINKS) && Files.isSymbolicLink(link) &&
                link.parent.resolve(Files.readSymbolicLink(link)).normalize() == target
            ) Files.deleteIfExists(link)
        }
    }

    /** All links are relative to the guest root and can be reproduced after an update. */
    fun bindSession(root: Path, session: Path) {
        require(session.parent == root && session.fileName.toString().matches(Regex("pa[0-9]+")))
        val run = session.fileName.toString()
        Files.createDirectories(session.resolve("shm"))
        for (dir in listOf("bin", "dev", "etc", "etc/ssl", "etc/ssl/certs", "etc/pki", "etc/pki/tls",
                "usr", "usr/bin", "usr/share", "usr/share/X11",
                "run", "run/husk", "run/husk/ipc", "run/husk/ipc/shm", "run/husk/ipc/sem",
                "run/husk/ipc/msg", "var", "var/lib", "var/lib/xkb", "proc", "sys")) {
            val path = root.resolve(dir)
            if (!Files.exists(path, NOFOLLOW_LINKS)) Files.createDirectory(path)
            if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw IOException("Invalid Husk directory $dir")
        }
        for ((name, dest) in mapOf(
            "etc/ssl/certs/ca-certificates.crt" to "ca-certificates.crt",
            "etc/ssl/ca-bundle.pem" to "ca-certificates.crt",
            "etc/pki/tls/cert.pem" to "ca-certificates.crt",
            "tmp" to run, "dev/shm" to "$run/shm", "bin/bash" to "shell-tools/usr/bin/bash",
            "bin/sh" to "shell-tools/usr/bin/bash", "usr/bin/xkbcomp" to "x11-test/usr/bin/xkbcomp",
            "usr/share/X11/xkb" to "x11-test/usr/share/X11/xkb",
            "usr/share/X11/locale" to "x11-test/usr/share/X11/locale",
            "usr/share/fonts" to "x11-test/usr/share/fonts",
        )) {
            val link = root.resolve(name)
            val relative = link.parent.relativize(root.resolve(dest))
            if (Files.isSymbolicLink(link) && Files.readSymbolicLink(link) == relative) continue
            if (Files.exists(link, NOFOLLOW_LINKS) && !Files.isSymbolicLink(link))
                throw IOException("Cannot replace unmanaged guest path $name")
            // The container lock excludes all guests during binding. Directory links cannot
            // be atomically replaced on every host. Recreate only the managed link itself.
            if (Files.isSymbolicLink(link)) Files.delete(link)
            Files.createSymbolicLink(link, relative)
        }
    }
}

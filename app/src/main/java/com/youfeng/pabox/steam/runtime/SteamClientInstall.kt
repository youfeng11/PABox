package com.youfeng.pabox.steam.runtime

import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** The optional client has an independent lifecycle from the offline Linux runtime. */
internal object SteamClientInstall {
    private const val CLIENT = "profile/Steam/steamrtarm64/"
    private const val PENDING = "profile/Steam/.pabox-installing-client"
    private val flag = Regex("""\s*"(MostRecent|AllowAutoLogin)"\s+"([01])"\s*""", RegexOption.IGNORE_CASE)

    fun isComplete(root: Path): Boolean =
        Files.isRegularFile(root.resolve(CLIENT + "steam")) &&
            Files.isRegularFile(root.resolve(CLIENT + "steamwebhelper.sh")) &&
            !Files.exists(root.resolve(PENDING))

    // Steam updates itself after provisioning. Resolve the game's SDK just before each launch.
    // The native client and the license probe continue to use steamrtarm64.
    @Throws(IOException::class)
    fun prepareGameSdk(root: Path): String {
        val profile = root.resolve("profile")
        val dotSteam = profile.resolve(".steam")
        val link = dotSteam.resolve("sdk64")
        if (Files.isSymbolicLink(dotSteam) ||
            (Files.exists(link, NOFOLLOW_LINKS) && !Files.isSymbolicLink(link))
        ) return "unmanaged"

        val sdk = listOf("linux64", "steamrt64").firstOrNull { name ->
            isGameClient(profile.resolve("Steam/$name/steamclient.so"))
        } ?: return "missing"

        val target = dotSteam.relativize(profile.resolve("Steam/$sdk"))
        if (Files.isSymbolicLink(link) && Files.readSymbolicLink(link) == target) return sdk

        Files.createDirectories(dotSteam)
        val pending = dotSteam.resolve(".pabox-sdk64-${System.nanoTime()}")
        Files.createSymbolicLink(pending, target)
        try {
            Files.move(pending, link, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(pending)
        }
        return sdk
    }

    private fun isGameClient(path: Path): Boolean {
        if (!Files.isRegularFile(path)) return false
        val header = ByteArray(64) // ELF64 header
        try {
            DataInputStream(Files.newInputStream(path)).use { it.readFully(header) }
        } catch (_: IOException) {
            return false
        }
        val elf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        return elf.getInt(0) == 0x464c457f && // ELF magic
            header[4].toInt() == 2 && header[5].toInt() == 1 && // ELF64, little-endian
            elf.getShort(16).toInt() == 3 && elf.getShort(18).toInt() == 62 // ET_DYN, EM_X86_64
    }

    fun install(root: Path, extract: () -> Unit) {
        val marker = root.resolve(PENDING)
        Files.createDirectories(marker.parent)
        Files.write(marker, byteArrayOf())
        extract()
        Files.delete(marker)
    }

    // This preference only requests a client start. Steam still authenticates each session.
    private const val PREFERENCE = "profile/.pabox-start-steam"

    fun setPrelaunch(root: Path, enabled: Boolean) {
        val file = root.resolve(PREFERENCE)
        Files.createDirectories(file.parent)
        val pending = file.resolveSibling(".pabox-start-steam.new")
        Files.write(pending, byteArrayOf(if (enabled) 1 else 0))
        Files.move(pending, file, ATOMIC_MOVE, REPLACE_EXISTING)
    }

    fun autoLoginEnabled(root: Path): Boolean = try {
        val file = root.resolve(PREFERENCE)
        if (Files.exists(file)) Files.newInputStream(file).use { it.read() == 1 }
        else legacyLogin(root)
    } catch (_: IOException) {
        false
    }

    // Upgrade only. A single recent profile may omit AllowAutoLogin.
    private fun legacyLogin(root: Path): Boolean = try {
        Files.newBufferedReader(root.resolve("profile/Steam/config/loginusers.vdf")).useLines { lines ->
            hasAutoLoginUser(lines)
        }
    } catch (_: IOException) {
        false
    }

    // Only consider the flags within a single user block. Empty or signed-out profiles stay local.
    internal fun hasAutoLoginUser(lines: Sequence<String>): Boolean {
        var recent = false
        var allowed: Boolean? = null
        var records = 0
        var candidate = false
        for (line in lines) {
            when (line.trim()) {
                "{" -> {
                    recent = false
                    allowed = null
                }
                "}" -> {
                    if (recent && allowed == true) return true
                    if (recent || allowed != null) records++
                    if (recent && allowed == null) candidate = true
                    recent = false
                    allowed = null
                }
                else -> {
                    val (name, value) = flag.matchEntire(line)?.destructured ?: continue
                    if (name.equals("MostRecent", ignoreCase = true)) recent = value == "1"
                    else allowed = value == "1"
                }
            }
        }
        return records == 1 && candidate
    }
}

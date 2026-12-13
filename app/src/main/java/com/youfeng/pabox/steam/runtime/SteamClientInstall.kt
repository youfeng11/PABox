package com.youfeng.pabox.steam.runtime

import java.io.IOException
import java.nio.file.Files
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

    fun install(root: Path, extract: () -> Unit) {
        val marker = root.resolve(PENDING)
        Files.createDirectories(marker.parent)
        Files.write(marker, byteArrayOf())
        extract()
        Files.delete(marker)
    }

    fun autoLoginEnabled(root: Path): Boolean = legacyLogin(root)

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

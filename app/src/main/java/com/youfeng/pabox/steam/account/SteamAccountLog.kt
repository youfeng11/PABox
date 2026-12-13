package com.youfeng.pabox.steam.account

import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path

internal enum class SteamAccountState { STOPPED, STARTING, SIGNED_OUT, CONNECTING, READY, OFFLINE, FAILED, VERIFYING, REJECTED, VERIFY_FAILED }

/** Reads only login-state events emitted by this client instance, never credentials. */
internal class SteamAccountLog(private val file: Path) {
    private var offset = if (Files.isRegularFile(file)) Files.size(file) else 0L
    private var state = SteamAccountState.STARTING
    var logoutCount = 0L
        private set
    var version = 0L
        private set

    fun read(): SteamAccountState {
        if (!Files.isRegularFile(file)) return state
        try {
            RandomAccessFile(file.toFile(), "r").use { input ->
                if (input.length() < offset) offset = 0
                input.seek(offset)
                while (input.filePointer < input.length()) {
                    val start = input.filePointer
                    val line = input.readLine() ?: break
                    // Do not consume a partially written final event.
                    val end = input.filePointer
                    input.seek(end - 1)
                    val terminator = input.read()
                    if (terminator != 10 && terminator != 13) { input.seek(start); break }
                    input.seek(end)
                    val name = EVENT.find(line)?.groupValues?.get(1) ?: continue
                    if (name == "Logout" || name == "LoggedOut") logoutCount++
                    if (name == "Success" || name == "Offline" || name == "OfflineMode") version++
                    state = when (name) {
                        "Success" -> SteamAccountState.READY
                        "WaitingForCredentials", "LoggedOut", "Logout", "NoUser" -> SteamAccountState.SIGNED_OUT
                        "Offline", "OfflineMode" -> SteamAccountState.OFFLINE
                        "Failed", "Failure", "Error" -> SteamAccountState.FAILED
                        else -> SteamAccountState.CONNECTING
                    }
                }
                offset = input.filePointer
            }
        } catch (_: IOException) { /* Rotation/replacement is retried on the next observation. */ }
        return state
    }

    private companion object {
        val EVENT = Regex("SetLoginState: ([A-Za-z]+) - OK")
    }
}

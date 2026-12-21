package com.youfeng.pabox.steam.account

import com.youfeng.pabox.domain.launch.SteamAccountState
import java.nio.file.Files
import java.nio.file.StandardOpenOption.APPEND
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamAccountLogTest {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
    private val accounts = SteamAccountSession(scope)
    @org.junit.After fun closeScope() { scope.cancel() }
    @get:Rule val folder = TemporaryFolder()
    private fun event(name: String) = "SetLoginState: $name - OK\n".toByteArray()

    @Test fun ignoresThePreviousClientsLoginSuccess() {
        val file = folder.root.toPath().resolve("login.txt")
        Files.write(file, event("Success"))
        val log = SteamAccountLog(file)
        assertEquals(SteamAccountState.STARTING, log.read())
        Files.write(file, event("WaitingForCredentials"), APPEND)
        assertEquals(SteamAccountState.SIGNED_OUT, log.read())
        Files.write(file, event("WaitingForLibraryReady"), APPEND)
        assertEquals(SteamAccountState.CONNECTING, log.read())
        Files.write(file, event("Success"), APPEND)
        assertEquals(SteamAccountState.READY, log.read())
    }

    @Test fun doesNotConsumeAnUnfinishedLogRecord() {
        val file = folder.root.toPath().resolve("login.txt")
        val log = SteamAccountLog(file)
        Files.write(file, "SetLoginState: Success - O".toByteArray())
        assertEquals(SteamAccountState.STARTING, log.read())
        Files.write(file, "K\n".toByteArray(), APPEND)
        assertEquals(SteamAccountState.READY, log.read())
    }

    @Test fun handlesRotationAndSigningOutAfterSigningIn() {
        val file = folder.root.toPath().resolve("login.txt")
        val log = SteamAccountLog(file)
        Files.write(file, ("padding ".repeat(50) + "\n").toByteArray())
        Files.write(file, event("Success"), APPEND)
        assertEquals(SteamAccountState.READY, log.read())
        Files.write(file, event("WaitingForCredentials"))
        assertEquals(SteamAccountState.SIGNED_OUT, log.read())
    }

    @Test fun distinguishesOfflineAndReconnectingFromReady() {
        val file = folder.root.toPath().resolve("login.txt")
        val log = SteamAccountLog(file)
        Files.write(file, event("Success"))
        assertEquals(SteamAccountState.READY, log.read())
        Files.write(file, event("WaitingForNetwork"), APPEND)
        assertEquals(SteamAccountState.CONNECTING, log.read())
        Files.write(file, event("OfflineMode"), APPEND)
        assertEquals(SteamAccountState.OFFLINE, log.read())
        Files.write(file, event("Failed"), APPEND)
        assertEquals(SteamAccountState.FAILED, log.read())
    }

    @Test fun recognizesAccountSwitchesWithinOnePoll() {
        val file = folder.root.toPath().resolve("login.txt")
        val log = SteamAccountLog(file)
        Files.write(file, event("Success"))
        assertEquals(SteamAccountState.READY, log.read())
        val first = log.version
        Files.write(file, event("WaitingForCredentials") + event("Success"), APPEND)
        assertEquals(SteamAccountState.READY, log.read())
        assertTrue(log.version > first)
    }

    @Test fun oldSessionCannotOverwriteTheNewSessionsState() {
        val runtime = folder.root.toPath()
        val old = accounts.begin(runtime, runtime)
        val latest = accounts.begin(runtime, runtime)
        old.failed()
        assertEquals(SteamAccountState.STARTING, accounts.state.value)
        latest.failed()
        assertEquals(SteamAccountState.FAILED, accounts.state.value)
    }
}

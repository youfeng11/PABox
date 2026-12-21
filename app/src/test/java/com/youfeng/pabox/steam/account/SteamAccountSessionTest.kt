package com.youfeng.pabox.steam.account

import com.youfeng.pabox.domain.launch.SteamAccountState
import com.youfeng.pabox.steam.runtime.SteamClientInstall
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamAccountSessionTest {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
    private val accounts = SteamAccountSession(scope)
    @org.junit.After fun closeScope() { scope.cancel() }
    @get:Rule val folder = TemporaryFolder()
    private class Client : Process() {
        @Volatile private var alive = true
        override fun isAlive() = alive
        override fun destroy() { alive = false }
        override fun exitValue(): Int { if (alive) throw IllegalThreadStateException(); return 0 }
        override fun waitFor() = 0
        override fun getOutputStream() = ByteArrayOutputStream()
        override fun getInputStream() = ByteArrayInputStream(byteArrayOf())
        override fun getErrorStream() = ByteArrayInputStream(byteArrayOf())
    }
    private fun until(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 7_000_000_000L
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue("Expected account transition; current state is ${accounts.state.value}", condition())
    }
    private fun login(runtime: Path) {
        val file = runtime.resolve("profile/Steam/logs/steamui_login.txt")
        Files.createDirectories(file.parent)
        if (!Files.exists(file)) Files.createFile(file)
        Files.write(file, "SetLoginState: Success - OK\n".toByteArray(), APPEND)
    }
    private fun token(directory: Path): String {
        val file = directory.resolve("license-check-request")
        until { Files.isRegularFile(file) }
        return Files.readAllBytes(file).toString(Charsets.US_ASCII)
    }
    private fun reply(directory: Path, token: String, verdict: String) {
        Files.write(directory.resolve("license-check-result"), "$token $verdict\n".toByteArray())
    }
    @Test fun loginRequiresAMatchingOwnedVerdictBeforePublishingReady() {
        val runtime = folder.newFolder("runtime").toPath()
        val directory = folder.newFolder("session").toPath()
        val client = Client()
        try {
            accounts.begin(runtime, directory).observe(client)
            login(runtime)
            val token = token(directory)
            assertEquals(SteamAccountState.VERIFYING, accounts.state.value)
            reply(directory, "stale-request", "owned")
            Thread.sleep(600)
            assertEquals(SteamAccountState.VERIFYING, accounts.state.value)
            reply(directory, token, "owned")
            until { accounts.state.value == SteamAccountState.READY }
            assertTrue(Files.isRegularFile(directory.resolve("license-check-granted")))
        } finally { client.destroy() }
    }
    @Test fun aMissingLicenseRejectsLoginWithoutGrantingWorkshopAccess() {
        val runtime = folder.newFolder("runtime").toPath()
        val directory = folder.newFolder("session").toPath()
        val client = Client()
        try {
            accounts.begin(runtime, directory).observe(client)
            login(runtime)
            reply(directory, token(directory), "not-owned")
            until { accounts.state.value == SteamAccountState.REJECTED }
            assertFalse(accounts.state.value.canUseWorkshop)
            assertFalse(Files.exists(directory.resolve("license-check-granted")))
        } finally { client.destroy() }
    }
    @Test fun aVerifiedOfflineClientCanReconnectWithoutAnotherLoginEvent() {
        val runtime = folder.newFolder("runtime").toPath()
        val directory = folder.newFolder("session").toPath()
        val client = Client()
        val time = java.util.concurrent.atomic.AtomicLong()
        try {
            accounts.begin(runtime, directory, time::get).observe(client)
            login(runtime)
            val initial = token(directory)
            reply(directory, initial, "owned-offline")
            until { accounts.state.value == SteamAccountState.OFFLINE }
            Files.delete(directory.resolve("license-check-request"))
            time.set(31_000_000_000L)
            val next = token(directory)
            assertNotEquals(initial, next)
            assertEquals(SteamAccountState.OFFLINE, accounts.state.value)
            reply(directory, next, "owned")
            until { accounts.state.value.canUseWorkshop }
            assertTrue(directory.resolve("license-check-granted").toFile().readText().startsWith("online "))
        } finally { client.destroy() }
    }

    @Test fun verificationCanBeRetriedAfterAFileSystemFailure() {
        val runtime = folder.newFolder("runtime").toPath()
        val directory = runtime.resolve("not-created-yet")
        val client = Client()
        try {
            accounts.begin(runtime, directory).observe(client)
            login(runtime)
            until { accounts.state.value == SteamAccountState.VERIFY_FAILED }
            Files.createDirectory(directory)
            accounts.retryLicense()
            reply(directory, token(directory), "owned")
            until { accounts.state.value == SteamAccountState.READY }
        } finally { client.destroy() }
    }

    @Test fun acceptedLoginPersistsUntilExplicitLogout() {
        val runtime = folder.newFolder("runtime").toPath()
        val session = folder.newFolder("desktop").toPath()
        val client = Client()
        val log = runtime.resolve("profile/Steam/logs/steamui_login.txt")
        try {
            accounts.begin(runtime, session).observe(client)
            login(runtime)
            reply(session, token(session), "owned")
            until { accounts.state.value == SteamAccountState.READY }
            assertTrue(SteamClientInstall.autoLoginEnabled(runtime))
            Files.write(log, "SetLoginState: WaitingForCredentials - OK\n".toByteArray(), APPEND)
            until { accounts.state.value == SteamAccountState.SIGNED_OUT }
            assertTrue(SteamClientInstall.autoLoginEnabled(runtime))
            Files.write(log, "SetLoginState: Logout - OK\nSetLoginState: NoUser - OK\n".toByteArray(), APPEND)
            until { !SteamClientInstall.autoLoginEnabled(runtime) }
        } finally { client.destroy() }
    }

    @Test fun stoppingDesktopDoesNotForgetTheLogin() {
        val runtime = folder.newFolder("runtime").toPath()
        val session = folder.newFolder("desktop").toPath()
        val client = Client()
        val log = runtime.resolve("profile/Steam/logs/steamui_login.txt")
        SteamClientInstall.setPrelaunch(runtime, true)
        Files.createDirectories(log.parent)
        try {
            accounts.begin(runtime, session, closing = { true }).observe(client)
            Files.write(log, "SetLoginState: LoggedOut - OK\n".toByteArray())
            until { accounts.state.value == SteamAccountState.SIGNED_OUT }
            assertTrue(SteamClientInstall.autoLoginEnabled(runtime))
        } finally { client.destroy() }
    }
}

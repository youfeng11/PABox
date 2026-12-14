package com.youfeng.pabox.steam.account

import com.youfeng.pabox.steam.runtime.SteamClientInstall
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.atomic.AtomicLong

/** One account/admission state for the real Steam process, shared by all app pages. */
internal object SteamAccountSession {
    private val generation = AtomicLong()
    private val retries = AtomicLong()
    private val current = MutableStateFlow(SteamAccountState.STOPPED)
    val state = current.asStateFlow()
    @Synchronized
    fun retryLicense() {
        if (current.value.hasAcceptedAccount) current.value = SteamAccountState.VERIFYING
        retries.incrementAndGet()
    }

    @Synchronized
    fun begin(
        runtime: Path, directory: Path, now: () -> Long = System::nanoTime,
        closing: () -> Boolean = { false },
    ): Monitor {
        val id = generation.incrementAndGet()
        current.value = SteamAccountState.STARTING
        return Monitor(id, runtime, closing, SteamAccountLog(runtime.resolve("profile/Steam/logs/steamui_login.txt")), directory, now)
    }

    class Monitor internal constructor(
        private val id: Long, private val runtime: Path, private val closing: () -> Boolean,
        private val log: SteamAccountLog, private val directory: Path,
        private val now: () -> Long,
    ) {
        private var seenLogout = 0L
        private var saved: Boolean? = null
        private var nextOnlineCheck = 0L
        private val admission = SteamAccountAdmission()
        private var requestNumber = 0L
        private var observedRetry = retries.get()
        fun failed() { publish(SteamAccountState.FAILED) }

        fun observe(process: Process, onUnexpectedExit: () -> Unit = {}) {
            Thread({
                try {
                    while (generation.get() == id && process.isAlive) {
                        try {
                            update(process)
                        } catch (_: IOException) {
                            admission.complete(log.version, SteamLicenseResult.UNAVAILABLE)
                            runCatching { Files.deleteIfExists(directory.resolve("license-check-granted")) }
                            publish(SteamAccountState.VERIFY_FAILED)
                        }
                        Thread.sleep(1000)
                    }
                    if (!process.isAlive) {
                        runCatching { Files.deleteIfExists(directory.resolve("license-check-granted")) }
                        val failed = process.exitValue() != 0
                        publish(if (failed) SteamAccountState.FAILED else SteamAccountState.STOPPED)
                        if (failed && !closing() && generation.get() == id) onUnexpectedExit()
                    }
                } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            }, "steam-account").apply { isDaemon = true }.start()
        }

        private fun update(process: Process) {
            val auth = log.read()
            val retry = retries.get()
            if (retry != observedRetry) { admission.retry(); observedRetry = retry }
            val status = admission.state(auth, log.version)
            if (status != SteamAccountState.READY && status != SteamAccountState.OFFLINE) {
                Files.deleteIfExists(directory.resolve("license-check-granted"))
            }
            publish(status)
            // Steam can reconnect without writing another Success event. Keep the verified
            // offline state visible until this login epoch receives an online verdict.
            val reconnect = auth == SteamAccountState.READY && status == SteamAccountState.OFFLINE &&
                now() - nextOnlineCheck >= 0L
            if (status == SteamAccountState.VERIFYING || reconnect) {
                val version = log.version
                val result = verify(process, version)
                val after = log.read()
                if (after.hasAcceptedAccount && log.version == version) {
                    if (!reconnect || result != SteamLicenseResult.UNAVAILABLE) admission.complete(version, result)
                }
                val accepted = admission.state(after, log.version)
                if (accepted == SteamAccountState.OFFLINE) nextOnlineCheck = now() + 30_000_000_000L
                if (!accepted.hasAcceptedAccount) Files.deleteIfExists(directory.resolve("license-check-granted"))
                if (accepted.hasAcceptedAccount && !(reconnect && accepted == status)) {
                    val grant = directory.resolve("license-check-granted.new")
                    val kind = if (accepted.canUseWorkshop) "online" else "offline"
                    Files.write(grant, "$kind $id-$version".toByteArray(Charsets.US_ASCII))
                    Files.move(grant, directory.resolve("license-check-granted"), ATOMIC_MOVE, REPLACE_EXISTING)
                }
                publish(accepted)
            }
        }

        private fun verify(process: Process, version: Long): SteamLicenseResult {
            val request = "$id-$version-${++requestNumber}"
            val temporary = directory.resolve("license-check-request.new")
            Files.write(temporary, request.toByteArray(Charsets.US_ASCII))
            Files.move(temporary, directory.resolve("license-check-request"), ATOMIC_MOVE, REPLACE_EXISTING)
            val deadline = System.nanoTime() + 30_000_000_000L
            while (generation.get() == id && process.isAlive && System.nanoTime() < deadline) {
                val auth = log.read()
                if ((auth != SteamAccountState.READY && auth != SteamAccountState.OFFLINE) || log.version != version) return SteamLicenseResult.UNAVAILABLE
                val file = directory.resolve("license-check-result")
                if (Files.isRegularFile(file)) {
                    SteamAccountAdmission.parseReply(Files.readAllBytes(file).toString(Charsets.US_ASCII), request)?.let { return it }
                }
                Thread.sleep(500)
            }
            return SteamLicenseResult.UNAVAILABLE
        }

        private fun publish(value: SteamAccountState) {
            synchronized(SteamAccountSession) {
                if (generation.get() != id) return
                if (value.hasAcceptedAccount && observedRetry != retries.get()) return
                // Do not interpret a shutdown, reconnect or initial credentials prompt as user logout.
                val explicitLogout = log.logoutCount != seenLogout
                val desired = when {
                    value.hasAcceptedAccount -> true
                    explicitLogout && !closing() -> false
                    else -> null
                }
                if (desired != null && desired != saved) {
                    try {
                        SteamClientInstall.setPrelaunch(runtime, desired)
                        saved = desired
                        seenLogout = log.logoutCount
                    } catch (_: IOException) {
                        // The next poll retries without changing the live authentication result.
                    }
                } else seenLogout = log.logoutCount
                current.value = value
            }
        }
    }
}

package com.youfeng.pabox.steam.account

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
    fun begin(runtime: Path, directory: Path): Monitor {
        val id = generation.incrementAndGet()
        current.value = SteamAccountState.STARTING
        return Monitor(id, SteamAccountLog(runtime.resolve("profile/Steam/logs/steamui_login.txt")), directory)
    }

    class Monitor internal constructor(private val id: Long, private val log: SteamAccountLog, private val directory: Path) {
        private val admission = SteamAccountAdmission()
        private var requestNumber = 0L
        private var observedRetry = retries.get()
        fun failed() { publish(SteamAccountState.FAILED) }

        fun observe(process: Process) {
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
                        publish(if (process.exitValue() == 0) SteamAccountState.STOPPED else SteamAccountState.FAILED)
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
            if (status == SteamAccountState.VERIFYING) {
                val version = log.version
                val result = verify(process, version)
                val after = log.read()
                if ((after == SteamAccountState.READY || after == SteamAccountState.OFFLINE) && log.version == version) admission.complete(version, result)
                val accepted = admission.state(after, log.version)
                if (accepted == SteamAccountState.READY || accepted == SteamAccountState.OFFLINE) {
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
                current.value = value
            }
        }
    }
}

package com.youfeng.pabox.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import android.os.storage.StorageManager
import android.system.Os
import android.system.OsConstants
import com.youfeng.pabox.BuildConfig
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Device, package and storage information recorded in the launcher log. */
object ReportInfo {
    @JvmStatic
    fun buildId(): String =
        "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${if (BuildConfig.DEBUG) "debug" else "release"})"

    @JvmStatic
    fun deviceSoc(): String = buildString {
        if (Build.VERSION.SDK_INT >= 31) append(Build.SOC_MANUFACTURER).append(' ').append(Build.SOC_MODEL).append(' ')
        append("[hw=").append(Build.HARDWARE).append(']')
    }.trim()

    @JvmStatic
    fun isAdoptable(context: Context): Boolean = runCatching {
        val info = context.applicationInfo
        info.dataDir?.startsWith("/mnt/expand/") == true ||
            (info.storageUuid != null && StorageManager.UUID_DEFAULT != info.storageUuid)
    }.getOrDefault(false)

    @JvmStatic
    fun storageKind(context: Context): String =
        if (isAdoptable(context)) "ADOPTABLE STORAGE (SD card used as internal)" else "internal"

    @JvmStatic
    fun gpu(): String = try {
        val info = GpuInfo.query()
        listOfNotNull(info.displayName(), info.vendor, info.driver).joinToString(" / ")
    } catch (failure: Throwable) {
        "probe failed: $failure"
    }

    @JvmStatic
    fun vulkanVersion(context: Context): String {
        var best = 0
        for (feature in context.packageManager.systemAvailableFeatures) {
            if (feature.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION) best = maxOf(best, feature.version)
        }
        return if (best == 0) "none declared" else "${best shr 22}.${(best shr 12) and 0x3ff}.${best and 0xfff}"
    }

    /** Includes a GPU probe and disk reads. Call off the UI thread. */
    @JvmStatic
    fun header(context: Context): String = buildString(4096) {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
        appendLine("=== PABox report ===")
        line(this, "generated", format.format(Date()))
        line(this, "device", "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        line(this, "soc", deviceSoc())
        line(this, "gpu", gpu())
        line(this, "vulkan", vulkanVersion(context))
        val pageSize = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE).toString() }.getOrDefault("?")
        line(this, "android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), " +
            "abis ${Build.SUPPORTED_ABIS.joinToString(",")}, page size $pageSize")
        line(this, "ram", ramSummary(context))
        line(this, "pabox", buildId())
        appendPackageInfo(this, context, format)

        try {
            val info = context.applicationInfo
            line(this, "storage", storageKind(context) + (info.storageUuid?.let { ", uuid $it" } ?: ""))
            line(this, "source dir", info.sourceDir.toString())
            line(this, "data dir", info.dataDir.toString())
            line(this, "native libs", info.nativeLibraryDir.toString())
        } catch (failure: Throwable) {
            line(this, "storage", "unavailable: $failure")
        }
        val files = context.filesDir
        line(this, "files dir", files.absolutePath)
        line(this, "cache dir", context.cacheDir.absolutePath)
        line(this, "free space", freeSpace(files))
        line(this, "launcher log", LauncherLog.status())
        line(this, "launcher.log", age(File(files, LauncherLog.FILE), format))
        appendLine("=======================")
    }

    private fun appendPackageInfo(result: StringBuilder, context: Context, format: SimpleDateFormat) {
        try {
            val manager = context.packageManager
            val packageName = context.packageName
            val installer = runCatching { manager.getInstallSourceInfo(packageName).installingPackageName }.getOrNull()
            line(result, "installer", installer ?: "(none / sideloaded)")
            val info = manager.getPackageInfo(packageName, 0)
            line(result, "app installed", "${format.format(Date(info.firstInstallTime))}, " +
                "updated ${format.format(Date(info.lastUpdateTime))}")
        } catch (failure: Throwable) {
            line(result, "installer", "unavailable: $failure")
        }
        line(result, "signature", signature(context))
    }

    @JvmStatic
    fun signature(context: Context): String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val signers = checkNotNull(info.signingInfo).apkContentsSigners
        signers.joinToString("; ") { signer ->
            val encoded = signer.toByteArray()
            val digest = MessageDigest.getInstance("SHA-256").digest(encoded)
            val hex = digest.joinToString("") { String.format(Locale.US, "%02x", it) }
            val subject = runCatching {
                val certificate = CertificateFactory.getInstance("X.509")
                    .generateCertificate(encoded.inputStream()) as X509Certificate
                certificate.subjectX500Principal.name
            }.getOrDefault("?")
            "$subject, sha256 $hex"
        }.ifEmpty { "(no signers)" }
    } catch (failure: Throwable) {
        "unavailable: $failure"
    }

    @JvmStatic
    fun ramSummary(context: Context): String {
        var total = -1L
        var available = -1L
        var swapTotal = -1L
        var swapFree = -1L
        val meminfo = runCatching {
            File("/proc/meminfo").useLines { lines ->
                for (entry in lines) {
                    when (entry.substringBefore(':')) {
                        "MemTotal" -> total = meminfoKb(entry)
                        "MemAvailable" -> available = meminfoKb(entry)
                        "SwapTotal" -> swapTotal = meminfoKb(entry)
                        "SwapFree" -> swapFree = meminfoKb(entry)
                    }
                }
            }
        }
        return buildString {
            if (meminfo.isFailure || total < 0) {
                append("meminfo unavailable")
            } else {
                append("${gbKb(total)} total")
                if (available >= 0) append(", ${gbKb(available)} available")
                if (swapTotal >= 0) append(", swap ${gbKb(maxOf(swapFree, 0L))} free of ${gbKb(swapTotal)}")
            }
            val lowMemory = runCatching {
                val manager = checkNotNull(context.getSystemService(ActivityManager::class.java))
                val memory = ActivityManager.MemoryInfo()
                manager.getMemoryInfo(memory)
                "lowMemory=${memory.lowMemory} (threshold ${gb(memory.threshold)})"
            }.getOrDefault("lowMemory unavailable")
            append(", ").append(lowMemory)
        }
    }

    private fun meminfoKb(line: String): Long =
        line.trim().split(WHITESPACE).getOrNull(1)?.toLongOrNull() ?: -1
    private fun gbKb(kb: Long): String = String.format(Locale.US, "%.1f GB", kb / 1048576.0)
    private fun gb(bytes: Long): String = String.format(Locale.US, "%.1f GB", bytes / 1073741824.0)

    @JvmStatic
    fun freeSpace(directory: File): String = try {
        val stats = StatFs(directory.absolutePath)
        "${gb(stats.availableBytes)} free of ${gb(stats.totalBytes)}"
    } catch (failure: Throwable) {
        "unavailable: $failure"
    }

    private fun age(file: File, format: SimpleDateFormat): String =
        if (!file.isFile) "(absent)" else "modified ${format.format(Date(file.lastModified()))}, ${file.length() / 1024} KB"

    @JvmStatic
    fun line(result: StringBuilder, key: String, value: String) {
        result.append(key.padEnd(14)).append(": ").appendLine(value)
    }

    private val WHITESPACE = Regex("""\s+""")
}

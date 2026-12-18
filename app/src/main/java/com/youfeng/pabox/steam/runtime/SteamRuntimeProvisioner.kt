package com.youfeng.pabox.steam.runtime

import android.content.Context
import android.telephony.TelephonyManager
import android.util.Base64
import android.util.Log
import com.github.luben.zstd.ZstdInputStream
import com.youfeng.pabox.steam.installResource
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.tukaani.xz.XZInputStream
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Enumeration
import java.util.Locale
import java.util.Properties
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit.SECONDS
import java.util.function.BooleanSupplier
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Installs the pinned Linux dependencies and Valve's initial ARM64 client. */
object SteamRuntimeProvisioner {
    internal class ClientDownloadFailure(cause: Throwable) : IOException("Steam client download failed", cause)

    fun interface Progress {
        fun update(complete: Long, total: Long)
    }

    private const val TAG = "SteamRuntime"
    private const val MANIFEST = "steam-runtime-1.json"
    private const val BUNDLED_RUNTIME = "steam-runtime-base"
    private const val BUNDLED_MARKER = ".pabox-bundled-runtime-v1"
    private const val DIRECT_GRAPHICS = "steam-worker-v6"
    private const val DEBIAN_POOL = "https://deb.debian.org/debian/pool/"
    private const val USTC_DEBIAN_POOL = "https://mirrors.ustc.edu.cn/debian/pool/"
    private const val DOWNLOAD_WORKERS = 6
    private const val PACKAGE_CHECKPOINT = ".pabox-runtime-packages"
    private const val SHARED_LIBRARIES_MARKER = ".pabox-shared-libraries-v1"
    private const val SHARED_LIBRARIES_DIRECTORY = ".pabox-library-data"
    private const val GITHUB_MIN_WINDOW_BYTES = 15 * 64 * 1024
    private const val GITHUB_PROBE_BYTES = 256 * 1024
    private const val DOWNLOAD_WINDOW_SECONDS = 15L
    private const val VALVE_MIN_WINDOW_BYTES = 1024 * 1024
    private const val OWNER_EXECUTE = 64
    private val sharedLibraryName = Regex("""lib[A-Za-z0-9_+.-]+\.so(?:\.[A-Za-z0-9_+.-]+)?""")

    // Pre-launch imports move with the staged runtime. Serialize publication with document access.
    internal val publicationLock = Any()
    internal fun staging(target: Path): Path = target.resolveSibling("steam-runtime-staging")

    @JvmStatic
    fun location(context: Context): Path = context.filesDir.toPath().resolve("steam-runtime")

    @JvmStatic
    @Synchronized
    @Throws(IOException::class)
    internal fun prepareClientGraphics(context: Context): String {
        // Keep the GNU client out of the Android server's and the game's library paths.
        val directory = location(context).resolve("steam-mobilegl-5bfe17d-v1")
        Files.createDirectories(directory)
        // Older releases linked libGL.so.1 directly to MobileGL. Replace the link
        // atomically, without following it or recopying the unchanged frontend.
        val libraries = mapOf(
            "libMobileGL.so" to 15_632_528L,
            "libEGL.so.1" to 10_176L,
            "libGL.so.1" to 6_808L,
        )
        for ((name, size) in libraries) {
            val target = directory.resolve(name)
            if (Files.isRegularFile(target, NOFOLLOW_LINKS) && Files.size(target) == size) continue
            val temp = Files.createTempFile(directory, "client", ".part")
            try {
                context.assets.open("steam-mobilegl/$name").use { Files.copy(it, temp, REPLACE_EXISTING) }
                Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temp)
            }
        }
        for (name in listOf("libGLX.so.0", "libGLESv2.so.2", "libGL.so", "libEGL.so", "libGLESv2.so")) {
            val link = directory.resolve(name)
            val target = when (name) {
                "libGL.so", "libGLX.so.0" -> Paths.get("libGL.so.1")
                "libEGL.so" -> Paths.get("libEGL.so.1")
                else -> Paths.get("libMobileGL.so")
            }
            if (Files.isSymbolicLink(link) && Files.readSymbolicLink(link) == target) continue
            Files.deleteIfExists(link)
            Files.createSymbolicLink(link, target)
        }
        return directory.toFile().canonicalPath
    }

    @JvmStatic
    @Synchronized
    @Throws(IOException::class)
    fun prepareDirectGraphics(context: Context): Path {
        val directory = context.filesDir.toPath().resolve(DIRECT_GRAPHICS)
        val assets = context.assets.list(DIRECT_GRAPHICS)
        if (assets.isNullOrEmpty()) throw IOException("Missing $DIRECT_GRAPHICS assets")
        Files.createDirectories(directory)
        for (name in assets) {
            val file = directory.resolve(name)
            if (Files.isRegularFile(file) && Files.size(file) > 0) continue
            val temporary = Files.createTempFile(directory, name, ".part")
            try {
                context.assets.open("$DIRECT_GRAPHICS/$name").use {
                    Files.copy(it, temporary, REPLACE_EXISTING)
                    Files.move(temporary, file, ATOMIC_MOVE, REPLACE_EXISTING)
                }
            } finally {
                Files.deleteIfExists(temporary)
            }
        }

        // SDL and Box64 must share the same translator and GLX state.
        val libGL = directory.resolve("libGL.so.1")
        if (!Files.isSymbolicLink(libGL)) Files.createSymbolicLink(libGL, Paths.get("libpridroid_worker_egl.so"))

        // Retire only the files PABox extracted, and only after the new set is ready.
        val previous = directory.resolveSibling("steam-worker-v5")
        if (Files.isDirectory(previous, NOFOLLOW_LINKS)) {
            try {
                for (name in assets + arrayOf("libGL.so.1", "libMobileGL-a54c7b4.so")) {
                    Files.deleteIfExists(previous.resolve(name))
                }
                Files.deleteIfExists(previous)
            } catch (failure: IOException) {
                Log.w(TAG, "Could not remove previous worker runtime", failure)
            }
        }
        return directory
    }

    @JvmStatic
    fun isPrepared(root: Path): Boolean =
        Files.isRegularFile(root.resolve("native-compat/ld-linux-aarch64.so.1")) &&
            Files.isRegularFile(root.resolve("x11-test/usr/bin/Xvfb")) &&
            Files.isRegularFile(root.resolve("qemu-x86_64")) &&
            Files.isRegularFile(root.resolve("ca-certificates.crt"))

    internal fun hasClient(root: Path) = SteamClientInstall.isComplete(root)

    internal fun canPrelaunch(root: Path) =
        isPrepared(root) && hasClient(root) && SteamClientInstall.autoLoginEnabled(root)

    @JvmStatic
    @Synchronized
    @Throws(IOException::class, InterruptedException::class)
    fun prepare(
        context: Context, cancelled: BooleanSupplier, progress: Progress, withSteam: Boolean,
    ): Path {
        val target = location(context)
        val existing = isPrepared(target)
        val installClient = withSteam && !hasClient(target)
        val locales = Files.isRegularFile(target.resolve("native-compat/locale/en_US.utf8/LC_CTYPE")) &&
            Files.isRegularFile(target.resolve("x11-test/usr/share/X11/locale/locale.alias"))
        val translator = Files.isExecutable(target.resolve("box64-linux"))
        val parent = target.parent
        val downloads = parent.resolve("steam-runtime-downloads")
        val stage = if (existing) target else staging(target)

        try {
            val manifestBytes = context.assets.open(MANIFEST).use { it.readBytes() }
            val manifest = JSONObject(manifestBytes.toString(Charsets.UTF_8))
            val manifestKey = hexDigest(MessageDigest.getInstance("SHA-256").digest(manifestBytes))
            val allPackages = manifest.getJSONArray("packages")
            val packages = mutableListOf<JSONObject>()
            for (i in 0 until allPackages.length()) {
                val entry = allPackages.getJSONObject(i)
                if (entry.getString("format") == "valve-zip") continue
                val requiredPath = entry.optString("requiredPath")
                if (!existing || (!translator && entry.optBoolean("box64")) ||
                    (requiredPath.isNotEmpty() && !Files.isRegularFile(destination(stage, requiredPath)))
                ) {
                    packages.add(entry)
                } else if (!locales && entry.optBoolean("locale")) {
                    val files = entry.getJSONArray("files")
                    val localeFiles = JSONArray()
                    for (j in 0 until files.length()) {
                        val file = files.getJSONArray(j)
                        if ("/locale/" in file.getString(1)) localeFiles.put(file)
                    }
                    entry.put("files", localeFiles)
                    packages.add(entry)
                }
            }
            if (!existing || packages.isNotEmpty()) {
                Files.createDirectories(downloads)
                Files.createDirectories(stage)
                val links = manifest.getJSONObject("links")
                val bundled = installBundledRuntime(context, manifestKey, packages, stage, cancelled)
                val online = packages.filterNot { it.getString("sha256") in bundled }
                if (!withSteam && online.isNotEmpty()) throw IOException("Incomplete bundled game runtime")
                for (hash in bundled) {
                    removeCachedArchive(downloads.resolve(hash))
                    removeCachedArchive(downloads.resolve("$hash.part"))
                }
                // The checkpoint now counts only packages that still need an online download.
                val installationKey = "$manifestKey-base-v1".takeUnless { existing }
                val installed = if (online.isEmpty()) emptyList() else preparePackages(
                    online, downloads, stage, prefersDebianMirror(context), cancelled, progress, installationKey,
                )

                checkCancelled(cancelled)
                if (!existing) {
                    for (name in links.keys()) link(stage, name, links.getString(name))
                    writeSystemCertificates(stage.resolve("ca-certificates.crt"))
                    if (!isPrepared(stage)) throw IOException("Incomplete Steam runtime")
                    if (Files.exists(target)) throw IOException("Existing Steam runtime is incomplete")
                    synchronized(publicationLock) { Files.move(stage, target, ATOMIC_MOVE) }
                    removeCachedArchive(target.resolve(PACKAGE_CHECKPOINT))
                }
                installed.forEach(::removeCachedArchive)
            }
            // A cancelled client transfer must not leave local play waiting for a download.
            if (installClient) {
                val client = (0 until allPackages.length()).map { allPackages.getJSONObject(it) }
                    .singleOrNull { it.getString("format") == "valve-zip" }
                    ?: throw IOException("Missing Steam client package")
                Files.createDirectories(downloads)
                preparePackages(listOf(client), downloads, target, false, cancelled, progress, null)
                    .forEach(::removeCachedArchive)
                if (!hasClient(target)) throw IOException("Incomplete Steam client")
            }
            shareInstalledLibraries(target, allPackages, manifestKey, cancelled)
            HuskRuntime.prepare(context, target, cancelled)
            return target
        } catch (error: JSONException) {
            throw IOException("Cannot prepare Steam runtime", error)
        } catch (error: GeneralSecurityException) {
            throw IOException("Cannot prepare Steam runtime", error)
        }
    }

    private fun installBundledRuntime(
        context: Context,
        manifestKey: String,
        packages: List<JSONObject>,
        stage: Path,
        cancelled: BooleanSupplier
    ): Set<String> {
        val index = Properties().apply {
            context.assets.open("$BUNDLED_RUNTIME/index.properties").use { load(it) }
        }
        if (index.getProperty("manifest") != manifestKey) {
            throw IOException("Bundled Linux runtime does not match its package manifest")
        }
        if (index.getProperty("compression") != "zstd") {
            throw IOException("Unsupported bundled Linux runtime compression")
        }
        val hashes = index.getProperty("packages").split(' ').toSet()
        val selected = packages.filter { it.getString("sha256") in hashes }
        if (selected.isEmpty()) return hashes
        val marker = stage.resolve(BUNDLED_MARKER)
        val key = index.getProperty("archiveSha256")
        val complete = readRuntimeMarker(marker) == key && selected.all { entry ->
            val files = entry.getJSONArray("files")
            (0 until files.length()).all { i ->
                Files.isRegularFile(destination(stage, files.getJSONArray(i).getString(1)))
            }
        }
        if (complete) return hashes

        checkCancelled(cancelled)
        Files.deleteIfExists(marker)
        val parts = index.getProperty("parts").toInt()
        val sources = object : Enumeration<InputStream> {
            private var next = 0
            override fun hasMoreElements() = next < parts
            override fun nextElement(): InputStream =
                context.assets.open("$BUNDLED_RUNTIME/runtime-${"%03d".format(Locale.ROOT, next++)}.tar.zst.part")
        }
        val count = SequenceInputStream(sources).use { partsStream ->
            ZstdInputStream(partsStream).buffered(64 * 1024).use { archive ->
                extractBundledRuntime(archive, stage, cancelled)
            }
        }
        if (count != index.getProperty("files").toInt() + index.getProperty("links").toInt()) {
            throw IOException("Incomplete bundled Linux runtime")
        }
        writeRuntimeMarker(marker, key)
        Log.i(TAG, "Installed bundled Linux runtime: ${selected.size} packages, $count entries")
        return hashes
    }

    internal fun extractBundledRuntime(archive: InputStream, root: Path, cancelled: BooleanSupplier): Int {
        var count = 0
        TarArchiveInputStream(archive).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                checkCancelled(cancelled)
                val output = destination(root, entry.name)
                when {
                    entry.isSymbolicLink -> link(root, entry.name, entry.linkName)
                    entry.isFile -> {
                        Files.createDirectories(output.parent)
                        tar.installResource(output, entry.size, entry.mode and OWNER_EXECUTE != 0) {
                            checkCancelled(cancelled)
                        }
                    }
                    else -> throw IOException("Unexpected bundled runtime entry")
                }
                count++
            }
        }
        return count
    }

    private fun prefersDebianMirror(context: Context): Boolean {
        val networkCountry = try {
            context.getSystemService(TelephonyManager::class.java)?.networkCountryIso.orEmpty()
        } catch (_: UnsupportedOperationException) {
            ""
        }
        return networkCountry.ifEmpty { Locale.getDefault().country }.equals("CN", ignoreCase = true)
    }

    private fun preparePackages(
        packages: List<JSONObject>,
        downloads: Path,
        stage: Path,
        useDebianMirror: Boolean,
        cancelled: BooleanSupplier,
        progress: Progress,
        installationKey: String?
    ): List<Path> {
        val total = packages.sumOf { it.getLong("size") }
        val checkpoint = stage.resolve(PACKAGE_CHECKPOINT)
        val first = installationKey?.let { completedPackages(checkpoint, it, packages.size) } ?: 0
        for (index in 0 until first) {
            removeCachedArchive(downloads.resolve(packages[index].getString("sha256")))
        }
        val transfers = Executors.newFixedThreadPool(DOWNLOAD_WORKERS)
        val pending = arrayOfNulls<Future<Path>>(packages.size)
        val installed = ArrayList<Path>(packages.size)
        val progressLock = Any()
        var complete = packages.take(first).sumOf { it.getLong("size") }
        progress.update(complete, total)
        val advance = Progress { amount, _ ->
            synchronized(progressLock) {
                complete += amount
                progress.update(complete, total)
            }
        }
        try {
            val downloadOrder = (first until packages.size).toList()
            var next = 0
            fun scheduleDownload() {
                if (next >= downloadOrder.size) return
                val index = downloadOrder[next++]
                pending[index] = transfers.submit(Callable {
                    download(packages[index], downloads, useDebianMirror, cancelled, advance)
                })
            }
            repeat(DOWNLOAD_WORKERS * 2) { scheduleDownload() }
            for (index in first until packages.size) {
                checkCancelled(cancelled)
                val entry = packages[index]
                val archive = try {
                    checkNotNull(pending[index]).get()
                } catch (error: ExecutionException) {
                    val cause = error.cause
                    if (cause is InterruptedException) throw cause
                    if (entry.getString("format") == "valve-zip") throw ClientDownloadFailure(cause ?: error)
                    throw IOException("Cannot download Steam runtime component $index", cause)
                }
                extract(archive, entry, stage, cancelled)
                if (installationKey != null) {
                    // Record the extracted prefix before releasing its verified archive.
                    writeRuntimeMarker(checkpoint, "$installationKey:${index + 1}")
                    removeCachedArchive(archive)
                } else {
                    installed.add(archive)
                }
                scheduleDownload()
            }
        } finally {
            pending.forEach { it?.cancel(true) }
            transfers.shutdownNow()
        }
        return installed
    }

    private fun download(
        entry: JSONObject,
        cache: Path,
        useDebianMirror: Boolean,
        cancelled: BooleanSupplier,
        progress: Progress
    ): Path {
        val hash = entry.getString("sha256")
        val size = entry.getLong("size")
        val archive = cache.resolve(hash)
        if (Files.isRegularFile(archive) && Files.size(archive) == size && digest(archive) == hash) {
            progress.update(size, 0)
            return archive
        }

        var reported = 0L
        val report = Progress { received, total ->
            if (received > reported) {
                progress.update(received - reported, total)
                reported = received
            }
        }
        val origin = entry.getString("url")
        if (origin.startsWith(SteamDownloadRoutes.ORIGIN) && entry.getString("format") == "valve-zip") {
            return downloadSteamArchive(origin, archive, size, cancelled, report)
        }
        val accept = entry.optString("accept")
        val github = githubDownloadSources(origin, accept, entry.optString("publicUrl"))
        if (github.isNotEmpty()) {
            val partial = resumeFile(archive, size)
            val probeBytes = minOf(size, GITHUB_PROBE_BYTES.toLong()).toInt()
            val cached = if (Files.isRegularFile(partial)) Files.size(partial) else 0L
            val offset = minOf(cached, size - probeBytes)
            val fastest = fastestDownloadSource(github, offset, probeBytes, requireRange = offset > 0)
            val ordered = listOfNotNull(fastest) + github.filter { it != fastest }
            Log.i(TAG, "Selected GitHub download source ${URL(ordered.first().address).host}")
            return downloadFromSources(
                ordered, archive, size, cancelled, report, partial, minimumWindowBytes = GITHUB_MIN_WINDOW_BYTES
            )
        }
        if (useDebianMirror && origin.startsWith(DEBIAN_POOL)) {
            val mirror = USTC_DEBIAN_POOL + origin.removePrefix(DEBIAN_POOL)
            return downloadFromSources(
                listOf(PublicDownloadSource(mirror), PublicDownloadSource(origin, accept)),
                archive, size, cancelled, report
            )
        }
        return downloadFrom(origin, accept, archive, size, cancelled, report)
    }

    private fun downloadSteamArchive(
        origin: String, archive: Path, size: Long, cancelled: BooleanSupplier, progress: Progress
    ): Path {
        val partial = resumeFile(archive, size)
        val filename = origin.removePrefix(SteamDownloadRoutes.ORIGIN)
        val cached = if (Files.isRegularFile(partial)) Files.size(partial) else 0L
        val offset = minOf(maxOf(cached, 12L * 1024 * 1024), (size - SteamDownloadRoutes.PROBE_BYTES).coerceAtLeast(0))
        val sources = SteamDownloadRoutes.addresses(filename, offset).map { PublicDownloadSource(it) }
        return downloadFromSources(
            sources, archive, size, cancelled, progress, partial, minimumWindowBytes = VALVE_MIN_WINDOW_BYTES,
            onVerified = SteamDownloadRoutes::rememberSuccessfulAddress
        )
    }

    private fun resumeFile(archive: Path, size: Long): Path {
        val partial = archive.resolveSibling("${archive.fileName}.part")
        if (!Files.exists(partial)) {
            // Older builds used a random suffix after the hash.
            Files.newDirectoryStream(archive.parent, "${archive.fileName}[0-9]*.part").use { files ->
                val prior = files.filter { Files.isRegularFile(it) && Files.size(it) in 1..size }
                    .maxByOrNull(Files::size)
                if (prior != null) Files.move(prior, partial, ATOMIC_MOVE)
            }
        }
        return partial
    }

    private class SlowTransfer(host: String, val bytesPerSecond: Long) :
        IOException("Runtime download from $host slowed to ${bytesPerSecond / 1024} KiB/s")
    private class RangeUnavailable : IOException("Runtime source does not support resuming")

    private fun downloadFromSources(
        sources: List<PublicDownloadSource>,
        archive: Path,
        size: Long,
        cancelled: BooleanSupplier,
        progress: Progress,
        partial: Path? = null,
        minimumWindowBytes: Int = 0,
        onVerified: (String) -> Unit = {}
    ): Path {
        var firstFailure: IOException? = null
        var slowSource: PublicDownloadSource? = null
        var bestSlowRate = -1L
        var restartSource: PublicDownloadSource? = null
        for (source in sources) {
            checkCancelled(cancelled)
            try {
                return downloadFrom(
                    source.address, source.accept, archive, size, cancelled, progress, partial,
                    allowRestart = partial == null,
                    minimumWindowBytes = minimumWindowBytes
                ).also { onVerified(source.address) }
            } catch (failure: IOException) {
                when {
                    failure is SlowTransfer && failure.bytesPerSecond > bestSlowRate -> {
                        slowSource = source
                        bestSlowRate = failure.bytesPerSecond
                    }
                    failure is RangeUnavailable && restartSource == null -> restartSource = source
                }
                val previous = firstFailure
                if (previous == null) firstFailure = failure else previous.addSuppressed(failure)
                Log.w(TAG, "Runtime download from ${URL(source.address).host} failed: ${failure.message}")
            }
        }
        (slowSource ?: restartSource)?.let { source ->
            // Keep making progress on the fastest available slow route.
            return downloadFrom(source.address, source.accept, archive, size, cancelled, progress, partial)
                .also { onVerified(source.address) }
        }
        throw checkNotNull(firstFailure)
    }

    private fun downloadFrom(
        address: String,
        accept: String,
        archive: Path,
        size: Long,
        cancelled: BooleanSupplier,
        progress: Progress,
        partial: Path? = null,
        allowRestart: Boolean = true,
        minimumWindowBytes: Int = 0
    ): Path {
        val url = URL(address)
        if (url.protocol != "https") throw IOException("Invalid runtime package URL")
        val hash = archive.fileName.toString()
        val temporary = partial ?: Files.createTempFile(archive.parent, hash, ".part")
        var received = if (partial != null && Files.isRegularFile(partial)) Files.size(partial) else 0L
        if (received == size && digest(temporary) == hash) {
            checkCancelled(cancelled)
            Files.move(temporary, archive, ATOMIC_MOVE, REPLACE_EXISTING)
            progress.update(size, size)
            return archive
        }
        if (received >= size) {
            Files.deleteIfExists(temporary)
            received = 0
        }
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Accept-Encoding", "identity")
            if (accept.isNotEmpty()) setRequestProperty("Accept", accept)
            if (received > 0) setRequestProperty("Range", "bytes=$received-")
        }
        try {
            checkCancelled(cancelled)
            val code = connection.responseCode
            val range = connection.getHeaderField("Content-Range")
            val resumed = received > 0 && code == HttpURLConnection.HTTP_PARTIAL &&
                range == "bytes $received-${size - 1}/$size"
            if (connection.url.protocol != "https" || (code != HttpURLConnection.HTTP_OK && !resumed)) {
                throw IOException("Cannot retrieve ${url.host} runtime package")
            }
            if (!resumed && received > 0 && !allowRestart) {
                throw RangeUnavailable()
            }
            if (!resumed) received = 0
            val length = connection.contentLengthLong
            if (length >= 0 && length != size - received) throw IOException("Unexpected runtime archive length")
            progress.update(received, size)
            val mode = if (resumed) APPEND else TRUNCATE_EXISTING
            val buffer = ByteArray(64 * 1024)
            var lastBytes = received
            var lastCheck = System.nanoTime()
            connection.inputStream.use { content ->
                Files.newOutputStream(temporary, WRITE, CREATE, mode).use { file ->
                    while (true) {
                        val count = content.read(buffer)
                        if (count == -1) break
                        checkCancelled(cancelled)
                        if (count > size - received) throw IOException("Unexpected runtime archive size")
                        file.write(buffer, 0, count)
                        received += count
                        progress.update(received, size)
                        if (minimumWindowBytes > 0 && size - received > 64 * 1024) {
                            val now = System.nanoTime()
                            val elapsed = now - lastCheck
                            if (elapsed >= SECONDS.toNanos(DOWNLOAD_WINDOW_SECONDS)) {
                                val rate = (received - lastBytes) * 1_000 / (elapsed / 1_000_000)
                                if (rate * DOWNLOAD_WINDOW_SECONDS < minimumWindowBytes) {
                                    throw SlowTransfer(url.host, rate)
                                }
                                lastBytes = received
                                lastCheck = now
                            }
                        }
                    }
                }
            }
            if (received != size) throw IOException("Incomplete Steam runtime archive from ${url.host}")
            if (digest(temporary) != hash) {
                Files.deleteIfExists(temporary)
                throw IOException("Steam runtime archive checksum mismatch")
            }
            Files.move(temporary, archive, ATOMIC_MOVE, REPLACE_EXISTING)
            return archive
        } finally {
            connection.disconnect()
            if (partial == null) Files.deleteIfExists(temporary)
        }
    }

    private fun digest(path: Path): String {
        val sha = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(bytes)
                if (count == -1) break
                sha.update(bytes, 0, count)
            }
        }
        return hexDigest(sha.digest())
    }

    private fun hexDigest(hash: ByteArray): String = buildString(hash.size * 2) {
        val hex = "0123456789abcdef"
        for (value in hash) {
            append(hex[(value.toInt() and 255) ushr 4])
            append(hex[value.toInt() and 15])
        }
    }

    private fun completedPackages(checkpoint: Path, key: String, total: Int): Int {
        val marker = readRuntimeMarker(checkpoint) ?: return 0
        if (marker.substringBefore(':') != key) return 0
        return marker.substringAfter(':', "").toIntOrNull()?.takeIf { it in 0..total } ?: 0
    }

    private fun readRuntimeMarker(path: Path): String? = try {
        if (Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) <= 128) path.toFile().readText() else null
    } catch (_: IOException) {
        null
    }

    private fun writeRuntimeMarker(path: Path, value: String) {
        val temporary = Files.createTempFile(path.parent, ".pabox-runtime-", ".part")
        try {
            Files.write(temporary, value.toByteArray(Charsets.US_ASCII))
            Files.move(temporary, path, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun removeCachedArchive(archive: Path) {
        try {
            Files.deleteIfExists(archive)
        } catch (_: IOException) {
            Log.w(TAG, "Unable to remove runtime cache file ${archive.fileName}")
        }
    }

    private fun shareInstalledLibraries(root: Path, packages: JSONArray, key: String, cancelled: BooleanSupplier) {
        val marker = root.resolve(SHARED_LIBRARIES_MARKER)
        if (readRuntimeMarker(marker) == key) return
        try {
            for (i in 0 until packages.length()) {
                checkCancelled(cancelled)
                val files = packages.getJSONObject(i).optJSONArray("files") ?: continue
                val outputs = mutableMapOf<Pair<String, Int>, MutableList<Path>>()
                for (j in 0 until files.length()) {
                    val item = files.getJSONArray(j)
                    val name = item.getString(1)
                    if (!sharedLibraryName.matches(name.substringAfterLast('/'))) continue
                    val output = destination(root, name)
                    if (Files.isRegularFile(output, NOFOLLOW_LINKS)) {
                        outputs.getOrPut(item.getString(0) to item.getInt(2)) { mutableListOf() }.add(output)
                    }
                }
                for (copies in outputs.values) {
                    if (copies.size > 1) shareLibraryCopies(root, copies)
                }
            }
            HuskRuntime.removeLegacyShims(root)
            writeRuntimeMarker(marker, key)
        } catch (failure: IOException) {
            Log.w(TAG, "Could not finish runtime library cleanup", failure)
        } catch (failure: UnsupportedOperationException) {
            Log.w(TAG, "Runtime filesystem does not support library sharing", failure)
        }
    }

    private fun shareLibraryCopies(root: Path, copies: List<Path>) {
        val source = copies.first()
        val size = Files.size(source)
        val permissions = Files.getPosixFilePermissions(source, NOFOLLOW_LINKS)
        val hash by lazy { digest(source) }
        val identical = copies.drop(1).filter { copy ->
            !Files.isSameFile(source, copy) && Files.size(copy) == size &&
                Files.getPosixFilePermissions(copy, NOFOLLOW_LINKS) == permissions && digest(copy) == hash
        }
        if (identical.isEmpty()) return

        val mode = permissions.sumOf { 1 shl it.ordinal }
        val shared = destination(root, "$SHARED_LIBRARIES_DIRECTORY/$hash-$mode/${source.fileName}")
        if (Files.exists(shared, NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(shared, NOFOLLOW_LINKS) || Files.size(shared) != size ||
                Files.getPosixFilePermissions(shared, NOFOLLOW_LINKS) != permissions || digest(shared) != hash
            ) return
        } else {
            Files.createDirectories(shared.parent)
            val temporary = Files.createTempFile(shared.parent, ".pabox-library-", ".part")
            try {
                Files.copy(source, temporary, REPLACE_EXISTING)
                Files.setPosixFilePermissions(temporary, permissions)
                Files.move(temporary, shared, ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
        // Each dependency keeps its original path while the shared file is immutable across updates.
        for (copy in listOf(source) + identical) {
            val temporary = Files.createTempFile(copy.parent, ".pabox-library-", ".link")
            try {
                Files.delete(temporary)
                Files.createSymbolicLink(temporary, copy.parent.relativize(shared))
                Files.move(temporary, copy, ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
    }

    private fun extract(archive: Path, entry: JSONObject, stage: Path, cancelled: BooleanSupplier) {
        val format = entry.getString("format")
        if (format == "valve-zip") {
            val clientRoot = destination(stage, entry.getString("directory"))
            SteamClientInstall.install(stage) { unzipValve(archive, clientRoot, cancelled) }
            return
        }

        val pending = mutableMapOf<String, MutableList<JSONArray>>()
        val entries = entry.getJSONArray("files")
        for (i in 0 until entries.length()) {
            val item = entries.getJSONArray(i)
            pending.getOrPut(item.getString(0).removePrefix("./")) { mutableListOf() }.add(item)
        }
        Files.newInputStream(archive).buffered().use { source ->
            when (format) {
                "deb" -> ArArchiveInputStream(source).use { ar ->
                    while (true) {
                        val member = ar.nextEntry ?: break
                        val data = when (member.name) {
                            "data.tar.xz" -> XZInputStream(ar)
                            "data.tar.zst" -> ZstdInputStream(ar)
                            else -> continue
                        }
                        untar(data, stage, pending, cancelled)
                        break
                    }
                }
                "tar-zstd" -> untar(ZstdInputStream(source), stage, pending, cancelled)
                else -> throw IOException("Unsupported runtime archive $format")
            }
        }
        if (pending.isNotEmpty()) throw IOException("Steam runtime archive is missing required files")
    }

    private fun untar(
        archive: InputStream, stage: Path, pending: MutableMap<String, MutableList<JSONArray>>, cancelled: BooleanSupplier
    ) {
        TarArchiveInputStream(archive).use { tar ->
            while (true) {
                val item = tar.nextEntry ?: break
                checkCancelled(cancelled)
                val outputs = pending.remove(item.name.removePrefix("./")) ?: continue
                if (!item.isFile) throw IOException("Unexpected runtime TAR entry")
                var first: Path? = null
                for (entry in outputs) {
                    val output = destination(stage, entry.getString(1))
                    Files.createDirectories(output.parent)
                    val executable = entry.getInt(2) and OWNER_EXECUTE != 0
                    if (first == null) {
                        tar.installResource(output, item.size, executable) { checkCancelled(cancelled) }
                        first = output
                    } else {
                        Files.newInputStream(first).use { input ->
                            input.installResource(output, item.size, executable) { checkCancelled(cancelled) }
                        }
                    }
                }
            }
        }
    }

    private fun unzipValve(archive: Path, root: Path, cancelled: BooleanSupplier) {
        ZipFile.builder().setPath(archive).get().use { zip ->
            for (entry in zip.entries) {
                checkCancelled(cancelled)
                val output = destination(root, entry.name)
                when {
                    entry.isDirectory -> Files.createDirectories(output)
                    entry.isUnixSymlink -> link(root, entry.name, zip.getUnixSymlink(entry))
                    else -> {
                        Files.createDirectories(output.parent)
                        val executable = entry.unixMode and OWNER_EXECUTE != 0 ||
                            entry.name.endsWith("/steam") || entry.name.endsWith("/steamwebhelper.sh")
                        zip.getInputStream(entry).use { input ->
                            input.installResource(output, entry.size, executable) { checkCancelled(cancelled) }
                        }
                    }
                }
            }
        }
    }

    private fun link(root: Path, name: String, target: String) {
        val output = destination(root, name)
        val value = Paths.get(target)
        if (value.isAbsolute || !output.resolveSibling(value).normalize().startsWith(root)) {
            throw IOException("Invalid runtime symbolic link")
        }
        Files.createDirectories(output.parent)
        if (Files.isSymbolicLink(output) && Files.readSymbolicLink(output) == value) return
        if (!Files.isSymbolicLink(output) && Files.exists(output)) throw IOException("Runtime link would replace a file")
        Files.deleteIfExists(output)
        Files.createSymbolicLink(output, value)
    }

    private fun destination(root: Path, entry: String): Path {
        val target = root.resolve(entry).normalize()
        if (!target.startsWith(root) || target == root) throw IOException("Invalid runtime entry path")
        var cursor = target.parent
        while (cursor != root) {
            if (Files.isSymbolicLink(cursor)) throw IOException("Runtime entry has a symbolic parent")
            cursor = cursor.parent
        }
        return target
    }

    private fun checkCancelled(cancelled: BooleanSupplier) {
        if (cancelled.asBoolean || Thread.currentThread().isInterrupted) {
            throw InterruptedException("Steam runtime preparation cancelled")
        }
    }

    private fun writeSystemCertificates(output: Path) {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        Files.newOutputStream(output).use { file ->
            for (trust in factory.trustManagers) {
                if (trust !is X509TrustManager) continue
                for (certificate in trust.acceptedIssuers) {
                    val encoded = Base64.encodeToString(certificate.encoded, Base64.DEFAULT)
                    val pem = "-----BEGIN CERTIFICATE-----\n" + encoded + "-----END CERTIFICATE-----\n"
                    file.write(pem.toByteArray(Charsets.US_ASCII))
                }
            }
        }
    }
}

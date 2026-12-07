package com.youfeng.pabox

import android.content.Context
import android.util.Base64
import android.util.Log
import com.github.luben.zstd.ZstdInputStream
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.tukaani.xz.XZInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.function.BooleanSupplier
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Installs the pinned Linux dependencies and Valve's initial ARM64 client. */
object SteamRuntimeProvisioner {
    fun interface Progress {
        fun update(complete: Long, total: Long)
    }

    private const val TAG = "SteamRuntime"
    private const val MANIFEST = "steam-runtime-1.json"
    private const val CLIENT = "profile/Steam/steamrtarm64/"
    private const val DIRECT_GRAPHICS = "steam-worker-v4"
    private const val DOWNLOAD_WORKERS = 6
    private const val OWNER_EXECUTE = 64

    @JvmStatic
    fun location(context: Context): Path = context.filesDir.toPath().resolve("steam-runtime")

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
        return directory
    }

    @JvmStatic
    fun isPrepared(root: Path): Boolean =
        Files.isRegularFile(root.resolve(CLIENT + "steam")) &&
            Files.isRegularFile(root.resolve(CLIENT + "steamwebhelper.sh")) &&
            Files.isRegularFile(root.resolve("native-compat/ld-linux-aarch64.so.1")) &&
            Files.isRegularFile(root.resolve("x11-test/usr/bin/Xvfb")) &&
            Files.isRegularFile(root.resolve("qemu-x86_64")) &&
            Files.isRegularFile(root.resolve("ca-certificates.crt"))

    @JvmStatic
    @Synchronized
    @Throws(IOException::class, InterruptedException::class)
    fun prepare(context: Context, cancelled: BooleanSupplier, progress: Progress): Path {
        val target = location(context)
        val existing = isPrepared(target)
        val locales = Files.isRegularFile(target.resolve("native-compat/locale/en_US.utf8/LC_CTYPE")) &&
            Files.isRegularFile(target.resolve("x11-test/usr/share/X11/locale/locale.alias"))
        val translator = Files.isExecutable(target.resolve("box64-linux"))
        val parent = target.parent
        val downloads = parent.resolve("steam-runtime-downloads")
        val stage = if (existing) target else parent.resolve("steam-runtime-staging")

        try {
            val manifest = context.assets.open(MANIFEST).use { JSONObject(it.readBytes().toString(Charsets.UTF_8)) }
            val allPackages = manifest.getJSONArray("packages")
            val packages = mutableListOf<JSONObject>()
            for (i in 0 until allPackages.length()) {
                val entry = allPackages.getJSONObject(i)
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
            if (existing && packages.isEmpty()) return target
            Files.createDirectories(downloads)
            Files.createDirectories(stage)
            val links = manifest.getJSONObject("links")
            val installed = preparePackages(packages, downloads, stage, cancelled, progress)

            checkCancelled(cancelled)
            if (!existing) {
                for (name in links.keys()) link(stage, name, links.getString(name))
                writeSystemCertificates(stage.resolve("ca-certificates.crt"))
                if (!isPrepared(stage)) throw IOException("Incomplete Steam runtime")
                if (Files.exists(target)) throw IOException("Existing Steam runtime is incomplete")
                Files.move(stage, target, ATOMIC_MOVE)
            }
            for (archive in installed) {
                try {
                    Files.deleteIfExists(archive)
                } catch (_: IOException) {
                    Log.w(TAG, "Unable to remove a verified package cache")
                }
            }
            return target
        } catch (error: JSONException) {
            throw IOException("Cannot prepare Steam runtime", error)
        } catch (error: GeneralSecurityException) {
            throw IOException("Cannot prepare Steam runtime", error)
        }
    }

    private fun preparePackages(
        packages: List<JSONObject>, downloads: Path, stage: Path, cancelled: BooleanSupplier, progress: Progress
    ): List<Path> {
        val total = packages.sumOf { it.getLong("size") }
        val transfers = Executors.newFixedThreadPool(DOWNLOAD_WORKERS)
        val pending = ArrayList<Future<Path>>(packages.size)
        val installed = ArrayList<Path>(packages.size)
        val progressLock = Any()
        var complete = 0L
        val advance = Progress { amount, _ ->
            synchronized(progressLock) {
                complete += amount
                progress.update(complete, total)
            }
        }
        try {
            for (entry in packages) {
                pending.add(transfers.submit(Callable { download(entry, downloads, cancelled, advance) }))
            }
            for ((index, future) in pending.withIndex()) {
                checkCancelled(cancelled)
                val archive = try {
                    future.get()
                } catch (error: ExecutionException) {
                    val cause = error.cause
                    if (cause is InterruptedException) throw cause
                    throw IOException("Cannot download Steam runtime component $index", cause)
                }
                extract(archive, packages[index], stage, cancelled)
                installed.add(archive)
            }
        } finally {
            pending.forEach { it.cancel(true) }
            transfers.shutdownNow()
        }
        return installed
    }

    private fun download(entry: JSONObject, cache: Path, cancelled: BooleanSupplier, progress: Progress): Path {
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
        val accept = entry.optString("accept")
        val mirror = entry.optString("mirror")
        if (mirror.isEmpty()) return downloadFrom(origin, accept, archive, size, cancelled, report)

        try {
            val verified = downloadFrom(mirror, "", archive, size, cancelled, report)
            Log.i(TAG, "Verified public runtime component from gh-proxy.com")
            return verified
        } catch (mirrorFailure: IOException) {
            checkCancelled(cancelled)
            Log.w(TAG, "GitHub mirror unavailable, using the official release API")
            try {
                return downloadFrom(origin, accept, archive, size, cancelled, report)
            } catch (originFailure: IOException) {
                originFailure.addSuppressed(mirrorFailure)
                throw originFailure
            }
        }
    }

    private fun downloadFrom(
        address: String, accept: String, archive: Path, size: Long, cancelled: BooleanSupplier, progress: Progress
    ): Path {
        val url = URL(address)
        if (url.protocol != "https") throw IOException("Invalid runtime package URL")
        val hash = archive.fileName.toString()
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Accept-Encoding", "identity")
            if (accept.isNotEmpty()) setRequestProperty("Accept", accept)
        }
        val temporary = Files.createTempFile(archive.parent, hash, ".part")
        try {
            checkCancelled(cancelled)
            if (connection.responseCode != HttpURLConnection.HTTP_OK || connection.url.protocol != "https") {
                throw IOException("Cannot retrieve ${url.host} runtime package")
            }
            var received = 0L
            val buffer = ByteArray(64 * 1024)
            connection.inputStream.use { content ->
                Files.newOutputStream(temporary).use { file ->
                    while (true) {
                        val count = content.read(buffer)
                        if (count == -1) break
                        checkCancelled(cancelled)
                        received += count
                        if (received > size) throw IOException("Unexpected runtime archive size")
                        file.write(buffer, 0, count)
                        progress.update(received, size)
                    }
                }
            }
            if (received != size || digest(temporary) != hash) throw IOException("Steam runtime archive checksum mismatch")
            Files.move(temporary, archive, ATOMIC_MOVE, REPLACE_EXISTING)
            return archive
        } finally {
            connection.disconnect()
            Files.deleteIfExists(temporary)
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
        val hash = sha.digest()
        val hex = "0123456789abcdef"
        return buildString(hash.size * 2) {
            for (value in hash) {
                append(hex[(value.toInt() and 255) ushr 4])
                append(hex[value.toInt() and 15])
            }
        }
    }

    private fun extract(archive: Path, entry: JSONObject, stage: Path, cancelled: BooleanSupplier) {
        val format = entry.getString("format")
        if (format == "valve-zip") {
            unzipValve(archive, destination(stage, entry.getString("directory")), cancelled)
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
                    if (first == null) {
                        Files.copy(tar, output, REPLACE_EXISTING)
                        first = output
                    } else {
                        Files.copy(first, output, REPLACE_EXISTING)
                    }
                    if (entry.getInt(2) and OWNER_EXECUTE != 0 && !output.toFile().setExecutable(true, true)) {
                        throw IOException("Cannot prepare runtime executable")
                    }
                }
            }
        }
    }

    private fun unzipValve(archive: Path, root: Path, cancelled: BooleanSupplier) {
        ZipFile(archive.toFile()).use { zip ->
            for (entry in zip.entries) {
                checkCancelled(cancelled)
                val output = destination(root, entry.name)
                when {
                    entry.isDirectory -> Files.createDirectories(output)
                    entry.isUnixSymlink -> link(root, entry.name, zip.getUnixSymlink(entry))
                    else -> {
                        Files.createDirectories(output.parent)
                        zip.getInputStream(entry).use { Files.copy(it, output, REPLACE_EXISTING) }
                        val executable = entry.unixMode and OWNER_EXECUTE != 0 ||
                            entry.name.endsWith("/steam") || entry.name.endsWith("/steamwebhelper.sh")
                        if (executable && !output.toFile().setExecutable(true, true)) {
                            throw IOException("Cannot prepare Steam client executable")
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

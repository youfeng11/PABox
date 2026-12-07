package com.youfeng.pabox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Displays the Steam client's header artwork, with Steam's public CDN as a fallback. */
internal object SteamCoverArtwork {
    private const val MAX_HEADER_BYTES = 512 * 1024
    private val cdnRoots = listOf(
        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps",
        "https://cdn.cloudflare.steamstatic.com/steam/apps",
    )

    suspend fun load(context: Context, language: String): Bitmap? = withContext(Dispatchers.IO) {
        val appId = SteamGameInstallation.APP_ID.toString()
        val clientCache = SteamRuntimeProvisioner.location(context)
            .resolve("profile/Steam/appcache/librarycache/$appId").toFile()
        val localCache = File(context.cacheDir, "steam-cover/$appId")
        val names = if (language == "zh") listOf("header_schinese.jpg", "header.jpg")
        else listOf("header.jpg", "header_schinese.jpg")
        for (name in names) {
            decodeFile(File(clientCache, name))?.let { return@withContext it }
            decodeFile(File(localCache, name))?.let { return@withContext it }
        }
        for (name in names) {
            val roots = if (name == "header_schinese.jpg") cdnRoots.asReversed() else cdnRoots
            for (root in roots) {
                val bytes = download("$root/$appId/$name") ?: continue
                val header = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                cacheHeader(File(localCache, name), bytes)
                return@withContext header
            }
        }
        null
    }

    private fun decodeFile(file: File): Bitmap? =
        if (file.isFile && file.length() in 1..MAX_HEADER_BYTES.toLong()) BitmapFactory.decodeFile(file.path)
        else null

    private fun download(address: String): ByteArray? {
        val connection = try {
            (URL(address).openConnection() as HttpURLConnection).apply {
                connectTimeout = 2500
                readTimeout = 3500
                instanceFollowRedirects = false
            }
        } catch (_: IOException) {
            return null
        }
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK ||
                connection.contentLength > MAX_HEADER_BYTES ||
                connection.contentType?.startsWith("image/") != true
            ) return null
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    if (output.size() + size > MAX_HEADER_BYTES) return null
                    output.write(buffer, 0, size)
                }
                output.toByteArray()
            }
        } catch (_: IOException) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun cacheHeader(file: File, bytes: ByteArray) {
        val cache = AtomicFile(file)
        val stream = try {
            cache.startWrite()
        } catch (_: IOException) {
            return
        }
        try {
            stream.write(bytes)
            cache.finishWrite(stream)
        } catch (_: IOException) {
            cache.failWrite(stream)
        }
    }
}

@Composable
internal fun rememberSteamCover(): State<ImageBitmap?> {
    val context = LocalContext.current.applicationContext
    val language = LocalConfiguration.current.locales[0].language
    return produceState(null, context, language) {
        value = SteamCoverArtwork.load(context, language)?.asImageBitmap()
    }
}

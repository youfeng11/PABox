package com.youfeng.pabox.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import com.youfeng.pabox.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The control editor owns one optional reference image, independent of gamepad mappings. */
@Singleton
internal class EditorBackgroundRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) {
    private val background = AtomicFile(File(context.filesDir, "editor_bg.png"))

    private val lock = Mutex()

    private suspend fun <T> access(block: () -> T): T = withContext(io) { lock.withLock { block() } }

    suspend fun loadBackground() = access {
        try {
            background.openRead().use { BitmapFactory.decodeStream(it) }
        } catch (_: IOException) { null }
    }

    suspend fun clearBackground() = access { background.delete() }

    suspend fun importBackground(uri: Uri): Bitmap? = access {
        try {
            val image = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: return@access null
            val output = background.startWrite()
            try {
                if (!image.compress(Bitmap.CompressFormat.PNG, 100, output)) throw IOException("Image encoding failed")
                background.finishWrite(output)
                image
            } catch (failure: IOException) {
                background.failWrite(output)
                null
            }
        } catch (_: IOException) { null }
          catch (_: SecurityException) { null }
    }
}

package com.youfeng.pabox.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import com.youfeng.pabox.input.GamepadMapping
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal interface GamepadRepository {
    fun keys(): List<Int>
    fun save(keys: List<Int>)
    fun reset()
}

@Singleton
internal class InputToolsRepository @Inject constructor(@param:ApplicationContext private val context: Context) : GamepadRepository {
    private val background = AtomicFile(File(context.filesDir, "editor_bg.png"))

    override fun keys(): List<Int> {
        GamepadMapping.load(context)
        return GamepadMapping.get().toList()
    }

    override fun save(keys: List<Int>) = GamepadMapping.save(context, keys.toIntArray())
    override fun reset() = GamepadMapping.reset(context)

    suspend fun loadBackground() = withContext(Dispatchers.IO) {
        try {
            background.openRead().use { BitmapFactory.decodeStream(it) }
        } catch (_: IOException) { null }
    }

    suspend fun clearBackground() = withContext(Dispatchers.IO) { background.delete() }

    suspend fun importBackground(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val image = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: return@withContext null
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

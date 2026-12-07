package com.youfeng.pabox.input

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log

/** Caches the built-in button icons, including missing assets for which buttons draw a label. */
object ControlIcons {
    private const val TAG = "PriDroid/ControlIcons"
    private const val ASSET_DIR = "control_icons"
    private val cache = mutableMapOf<String, Bitmap?>()

    @JvmStatic
    @Synchronized
    fun get(context: Context, name: String?): Bitmap? {
        if (name.isNullOrEmpty()) return null
        if (cache.containsKey(name)) return cache[name]
        val bitmap = try {
            context.assets.open("$ASSET_DIR/$name.png").use { BitmapFactory.decodeStream(it) }
        } catch (error: Exception) {
            Log.w(TAG, "no icon '$name': ${error.message}")
            null
        }
        cache[name] = bitmap
        return bitmap
    }
}

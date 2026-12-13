package com.youfeng.pabox.data

import android.content.Context
import java.io.File

/** Resolves the app-private location of files from earlier installations. */
class AppStorage private constructor(context: Context) {
    private val instancesDir = File(context.filesDir, "instances")

    fun getInstanceDir(name: String): File = File(instancesDir, name)

    companion object {
        private var singleton: AppStorage? = null

        @JvmStatic
        fun init(context: Context) {
            singleton = AppStorage(context.applicationContext)
        }

        @JvmStatic
        fun requireSingleton(): AppStorage = checkNotNull(singleton) { "AppStorage is not initialized" }
    }
}

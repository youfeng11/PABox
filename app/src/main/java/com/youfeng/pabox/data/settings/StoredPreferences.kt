package com.youfeng.pabox.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Synchronous input callbacks read memory only; one writer persists ordered DataStore transactions. */
internal class StoredPreferences(
    private val dataStore: DataStore<Preferences>,
    scope: CoroutineScope,
    private val onWriteFailure: (Exception) -> Unit,
) {
    @Volatile private var snapshot: Preferences? = null
    private val initialization = Mutex()
    private val writes = Channel<Write>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (write in writes) {
                var retryDelay = 1_000L
                while (true) {
                    try {
                        if (write.actions.isNotEmpty()) dataStore.edit { target ->
                            write.actions.forEach { it(target) }
                        }
                        write.done?.complete(Unit)
                        break
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        // Keep this transaction queued: a later write must never overtake it.
                        onWriteFailure(failure)
                        delay(retryDelay)
                        retryDelay = (retryDelay * 2).coerceAtMost(30_000L)
                    }
                }
            }
        }
    }

    suspend fun awaitReady() = initialization.withLock {
        if (snapshot == null) snapshot = dataStore.data.first()
    }

    private fun values() = checkNotNull(snapshot) { "Settings must be loaded before use" }
    fun getBoolean(key: String, default: Boolean) = values()[booleanPreferencesKey(key)] ?: default
    fun getInt(key: String, default: Int) = values()[intPreferencesKey(key)] ?: default
    fun getLong(key: String, default: Long) = values()[longPreferencesKey(key)] ?: default
    fun getFloat(key: String, default: Float) = values()[floatPreferencesKey(key)] ?: default
    fun getString(key: String, default: String?) = values()[stringPreferencesKey(key)] ?: default
    fun contains(key: String) = keys().contains(key)
    fun keys(): Set<String> = values().asMap().keys.mapTo(mutableSetOf()) { it.name }

    @Synchronized
    fun edit(block: Editor.() -> Unit) {
        val editor = Editor(values().toMutablePreferences()).apply(block)
        if (editor.actions.isEmpty()) return
        check(writes.trySend(Write(editor.actions.toList())).isSuccess)
        snapshot = editor.values.toPreferences()
    }

    /** Wait for all edits submitted before this call, for orderly shutdown and tests. */
    @Synchronized
    private fun barrier(): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also {
        check(writes.trySend(Write(emptyList(), it)).isSuccess)
    }

    suspend fun flush() = barrier().await()

    private data class Write(
        val actions: List<(MutablePreferences) -> Unit>,
        val done: CompletableDeferred<Unit>? = null,
    )

    class Editor internal constructor(internal val values: MutablePreferences) {
        internal val actions = mutableListOf<(MutablePreferences) -> Unit>()
        private fun <T> put(key: Preferences.Key<T>, value: T) {
            values[key] = value
            actions += { it[key] = value }
        }
        fun putBoolean(key: String, value: Boolean) = put(booleanPreferencesKey(key), value)
        fun putInt(key: String, value: Int) = put(intPreferencesKey(key), value)
        fun putLong(key: String, value: Long) = put(longPreferencesKey(key), value)
        fun putFloat(key: String, value: Float) = put(floatPreferencesKey(key), value)
        fun putString(key: String, value: String?) {
            if (value == null) remove(key) else put(stringPreferencesKey(key), value)
        }
        fun remove(name: String) {
            values.asMap().keys.firstOrNull { it.name == name }?.let { key ->
                values.remove(key)
                actions += { it.remove(key) }
            }
        }
    }
}

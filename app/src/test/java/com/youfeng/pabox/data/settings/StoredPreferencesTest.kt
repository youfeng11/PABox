package com.youfeng.pabox.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class StoredPreferencesTest {
    @Test fun doesNotExposeDefaultsBeforeInitialReadCompletes() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val release = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val source = object : DataStore<Preferences> {
            override val data = flow {
                entered.complete(Unit)
                release.await()
                emit(emptyPreferences())
            }
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                transform(emptyPreferences())
        }
        try {
            val prefs = StoredPreferences(source, scope) { throw AssertionError(it) }
            val loading = async { prefs.awaitReady() }
            entered.await()
            assertFalse(loading.isCompleted)
            assertThrows(IllegalStateException::class.java) { prefs.getInt("resolution", 100) }
            release.complete(Unit)
            loading.await()
            assertEquals(100, prefs.getInt("resolution", 100))
        } finally { scope.coroutineContext[Job]!!.cancelAndJoin() }
    }

    @Test fun retriesFailedTransactionBeforeWritingNextEdit() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val failed = CompletableDeferred<Unit>()
        val saved = mutableListOf<Int>()
        var attempt = 0
        var values: Preferences = emptyPreferences()
        val source = object : DataStore<Preferences> {
            override val data = flowOf(values)
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                if (attempt++ == 0) throw IOException("storage temporarily unavailable")
                values = transform(values)
                saved += values[intPreferencesKey("count")]!!
                return values
            }
        }
        try {
            val prefs = StoredPreferences(source, scope) { failed.complete(Unit) }
            prefs.awaitReady()
            prefs.edit { putInt("count", 1) }
            failed.await()
            prefs.edit { putInt("count", 2) }
            assertEquals(2, prefs.getInt("count", 0))
            withTimeout(10_000) { prefs.flush() }
            assertEquals(listOf(1, 2), saved)
        } finally { scope.coroutineContext[Job]!!.cancelAndJoin() }
    }
}

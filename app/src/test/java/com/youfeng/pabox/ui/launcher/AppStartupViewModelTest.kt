package com.youfeng.pabox.ui.launcher

import com.youfeng.pabox.testing.MainDispatcherRule
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AppStartupViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test fun initialLoadAndRetryAreSingleFlight() {
        var starts = 0
        var attempt = CompletableDeferred<Unit>()
        val model = AppStartupViewModel {
            starts++
            attempt.await()
        }
        model.retry()
        assertEquals(1, starts)
        assertEquals(AppStartup.Loading, model.state.value)
        attempt.completeExceptionally(IOException("busy"))
        assertEquals(AppStartup.Failed, model.state.value)

        attempt = CompletableDeferred()
        model.retry()
        model.retry()
        assertEquals(2, starts)
        assertEquals(AppStartup.Loading, model.state.value)
        attempt.complete(Unit)
        assertEquals(AppStartup.Ready, model.state.value)
        model.retry()
        assertEquals(2, starts)
    }
}

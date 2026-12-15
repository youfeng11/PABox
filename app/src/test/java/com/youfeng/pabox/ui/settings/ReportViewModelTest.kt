package com.youfeng.pabox.ui.settings

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.youfeng.pabox.data.ReportRepository
import com.youfeng.pabox.data.ReportSnapshot
import com.youfeng.pabox.diagnostics.DiagnosticAlerts
import com.youfeng.pabox.diagnostics.DiagnosticAlerts.Reason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReportViewModelTest {
    private val alerts = DiagnosticAlerts()
    private val store = ViewModelStore()
    private val prepared = CompletableDeferred<ReportSnapshot>()
    private var sent = CompletableDeferred<String>()
    private val uploads = mutableListOf<ReportSnapshot>()
    private var cancelled = false
    private val repository = object : ReportRepository {
        override suspend fun prepare() = prepared.await()
        override suspend fun upload(snapshot: ReportSnapshot): String {
            uploads += snapshot
            return try { sent.await() } finally { cancelled = !sent.isCompleted }
        }
    }
    private val factory = viewModelFactory { initializer { ReportViewModel(alerts, repository) } }
    private fun model() = ViewModelProvider.create(store, factory)[ReportViewModel::class]

    @Before fun start() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun stop() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test fun automaticPromptRequiresConsentAndRecreationDoesNotRepeatUpload() {
        alerts.show(Reason.GAME)
        val model = model()
        assertEquals(ReportState.Preparing, model.dialog.value?.state)
        model.upload()
        val snapshot = ReportSnapshot("reviewed")
        prepared.complete(snapshot)
        assertTrue(uploads.isEmpty())
        assertEquals(ReportState.Review(snapshot.lines), model.dialog.value?.state)
        model.upload()
        model.dismiss()
        val recreated = model()
        recreated.upload()
        assertEquals(ReportState.Uploading, recreated.dialog.value?.state)
        assertEquals(listOf(snapshot), uploads)
        sent.complete("PA-TEST")
        assertEquals(ReportState.Sent("PA-TEST"), recreated.dialog.value?.state)
        recreated.dismiss()
        assertNull(alerts.current.value)
        assertNull(recreated.dialog.value)
    }

    @Test fun dismissedSnapshotCannotReopenTheDialog() {
        val model = model()
        model.open()
        model.dismiss()
        prepared.complete(ReportSnapshot("late"))
        model.upload()
        assertNull(model.dialog.value)
        assertTrue(uploads.isEmpty())
    }

    @Test fun retryReusesTheSamePreviewAndStoreClearCancelsWork() {
        val model = model()
        val report = ReportSnapshot("original")
        prepared.complete(report)
        model.open()
        model.upload()
        sent.completeExceptionally(ReportRepository.RateLimited(true))
        assertEquals(ReportState.Review(report.lines, ReportState.Failure.DailyLimit), model.dialog.value?.state)
        sent = CompletableDeferred()
        model.upload()
        assertEquals(listOf(report, report), uploads)
        store.clear()
        assertTrue(cancelled)
    }
}

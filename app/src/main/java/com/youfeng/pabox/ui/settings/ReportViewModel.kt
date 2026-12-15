package com.youfeng.pabox.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.youfeng.pabox.data.ReportRepository
import com.youfeng.pabox.data.ReportSnapshot
import com.youfeng.pabox.diagnostics.DiagnosticAlerts
import com.youfeng.pabox.diagnostics.DiagnosticAlerts.Reason
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal sealed interface ReportState {
    data object Preparing : ReportState
    data object Empty : ReportState
    data object Unavailable : ReportState
    data class Review(val lines: List<String>, val error: Failure? = null) : ReportState
    data object Uploading : ReportState
    data class Sent(val id: String) : ReportState
    enum class Failure { Network, MinuteLimit, DailyLimit }
}

internal data class ReportDialog(val reason: Reason, val state: ReportState)

@HiltViewModel
internal class ReportViewModel @Inject constructor(
    private val alerts: DiagnosticAlerts,
    private val reports: ReportRepository,
) : ViewModel() {
    private val current = MutableStateFlow<ReportDialog?>(null)
    val dialog = current.asStateFlow()
    private var snapshot: ReportSnapshot? = null

    init {
        viewModelScope.launch {
            alerts.current.collectLatest { reason ->
                snapshot = null
                current.value = reason?.let { ReportDialog(it, ReportState.Preparing) }
                if (reason == null) return@collectLatest
                val state = try {
                    val report = reports.prepare()
                    if (report.text.isBlank()) ReportState.Empty else {
                        snapshot = report
                        ReportState.Review(report.lines)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    ReportState.Unavailable
                }
                current.value = ReportDialog(reason, state)
            }
        }
    }

    fun open() = alerts.show(Reason.MANUAL)

    fun dismiss() {
        val shown = current.value ?: return
        if (shown.state == ReportState.Uploading) return
        current.value = null
        snapshot = null
        alerts.dismiss(shown.reason)
    }

    fun upload() {
        val shown = current.value ?: return
        if (shown.state !is ReportState.Review) return
        val report = snapshot ?: return
        current.value = shown.copy(state = ReportState.Uploading)
        viewModelScope.launch {
            val result = try {
                ReportState.Sent(reports.upload(report)).also { snapshot = null }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (limit: ReportRepository.RateLimited) {
                shown.state.copy(error = if (limit.daily) ReportState.Failure.DailyLimit else ReportState.Failure.MinuteLimit)
            } catch (_: Exception) {
                shown.state.copy(error = ReportState.Failure.Network)
            }
            current.value = shown.copy(state = result)
        }
    }
}

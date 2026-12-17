package com.youfeng.pabox.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.youfeng.pabox.R
import com.youfeng.pabox.data.ReportSnapshot
import com.youfeng.pabox.diagnostics.DiagnosticAlerts.Reason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun LogUploadDialog(
    dialog: ReportDialog, onUpload: () -> Unit, onCopy: (String) -> Unit, dismiss: () -> Unit,
    onShare: suspend (ReportSnapshot) -> Unit,
) {
    val (reason, state) = dialog
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    var shareFailed by remember(state) { mutableStateOf(false) }
    val title = when (reason) {
        Reason.MANUAL -> R.string.report_logs
        Reason.PREVIOUS_CRASH -> R.string.report_crash
        Reason.GAME -> R.string.report_game_failure
        Reason.RUNTIME -> R.string.report_runtime_failure
    }
    val manual = reason == Reason.MANUAL
    AlertDialog(
        onDismissRequest = { if (state != ReportState.Uploading) dismiss() },
        title = { Text(stringResource(if (state is ReportState.Sent) R.string.report_title else title)) },
        text = {
            Column {
                when (state) {
                    ReportState.Preparing, ReportState.Uploading -> {
                        Text(stringResource(if (state == ReportState.Preparing) R.string.report_preparing else R.string.report_uploading))
                        LinearProgressIndicator(Modifier.padding(top = 12.dp).fillMaxWidth())
                    }
                    ReportState.Empty -> Text(stringResource(R.string.report_empty))
                    ReportState.Unavailable -> Text(stringResource(R.string.report_unavailable))
                    is ReportState.Sent -> Text(stringResource(R.string.report_success, state.id))
                    is ReportState.Review -> {
                        val message = when (state.error) {
                            ReportState.Failure.Network -> R.string.report_failed
                            ReportState.Failure.DailyLimit -> R.string.report_daily_limit
                            ReportState.Failure.MinuteLimit -> R.string.report_minute_limit
                            null -> if (manual) R.string.report_confirm else R.string.report_offer
                        }
                        Text(stringResource(message))
                        var expanded by remember { mutableStateOf(false) }
                        if (shareFailed) {
                            Text(stringResource(R.string.report_share_failed), color = MaterialTheme.colorScheme.error)
                        }
                        FlowRow {
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(stringResource(if (expanded) R.string.report_hide else R.string.report_preview))
                            }
                            TextButton(enabled = !sharing, onClick = {
                                if (sharing) return@TextButton
                                sharing = true
                                shareFailed = false
                                scope.launch {
                                    try {
                                        onShare(state.snapshot)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        shareFailed = true
                                    } finally {
                                        sharing = false
                                    }
                                }
                            }) {
                                Text(stringResource(if (sharing) R.string.report_preparing else R.string.report_share))
                            }
                        }
                        if (expanded) {
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                                items(state.snapshot.lines) { Text(it, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (state is ReportState.Sent) {
                TextButton(onClick = { onCopy(state.id); dismiss() }) { Text(stringResource(R.string.report_copy)) }
            } else if (state is ReportState.Review) {
                TextButton(enabled = !sharing, onClick = onUpload) {
                    Text(stringResource(if (manual) R.string.report_send else R.string.report_title))
                }
            }
        },
        dismissButton = {
            if (state != ReportState.Uploading) TextButton(onClick = dismiss) {
                Text(stringResource(if (state is ReportState.Sent) android.R.string.ok else android.R.string.cancel))
            }
        },
    )
}

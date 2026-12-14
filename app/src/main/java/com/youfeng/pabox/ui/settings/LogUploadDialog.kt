package com.youfeng.pabox.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.youfeng.pabox.R
import com.youfeng.pabox.diagnostics.DiagnosticAlerts.Reason
import com.youfeng.pabox.diagnostics.DiagnosticReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LogUploadDialog(reason: Reason, dismiss: () -> Unit) {
    val title = when (reason) {
        Reason.MANUAL -> R.string.report_title
        Reason.PREVIOUS_CRASH -> R.string.report_crash
        Reason.GAME -> R.string.report_game_failure
        Reason.RUNTIME -> R.string.report_runtime_failure
    }
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf("") }
    var status by remember { mutableIntStateOf(R.string.report_preparing) }
    var expanded by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var id by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        try {
            report = withContext(Dispatchers.IO) { DiagnosticReport.snapshot(app) }
            status = if (report.isEmpty()) R.string.report_empty else R.string.report_confirm
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = R.string.report_failed
        }
    }

    fun send() {
        if (sending || report.isEmpty()) return
        expanded = false
        sending = true
        scope.launch {
            try {
                status = R.string.report_uploading
                val data = withContext(Dispatchers.Default) { DiagnosticReport.compress(report) }
                id = withContext(Dispatchers.IO) {
                    ensureActive()
                    DiagnosticReport.upload(data)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (limit: DiagnosticReport.RateLimited) {
                status = if (limit.daily) R.string.report_daily_limit else R.string.report_minute_limit
            } catch (_: Exception) {
                status = R.string.report_failed
            } finally {
                sending = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!sending) dismiss() },
        title = { Text(stringResource(if (id.isEmpty()) title else R.string.report_title)) },
        text = {
            Column {
                if (id.isNotEmpty()) {
                    Text(stringResource(R.string.report_success, id))
                } else {
                    val prompt = reason != Reason.MANUAL && status == R.string.report_confirm
                    Text(stringResource(if (prompt) R.string.report_offer else status))
                    if (sending || status == R.string.report_preparing) {
                        LinearProgressIndicator(Modifier.padding(top = 12.dp).fillMaxWidth())
                    } else if (report.isNotEmpty()) {
                        TextButton(onClick = { expanded = !expanded }) {
                            Text(stringResource(if (expanded) R.string.report_hide else R.string.report_preview))
                        }
                    }
                    if (expanded && !sending) {
                        val lines = remember(report) { report.lines() }
                        LazyColumn(Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(max = 220.dp)) {
                            items(lines) { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (id.isNotEmpty()) {
                TextButton(onClick = {
                    app.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("PABox", id))
                    dismiss()
                }) { Text(stringResource(R.string.report_copy)) }
            } else if (report.isNotEmpty() && !sending) {
                TextButton(onClick = ::send) {
                    Text(stringResource(if (reason == Reason.MANUAL) R.string.report_send else R.string.report_title))
                }
            }
        },
        dismissButton = {
            if (!sending) TextButton(onClick = dismiss) {
                Text(stringResource(if (id.isEmpty()) android.R.string.cancel else android.R.string.ok))
            }
        },
    )
}

package com.youfeng.pabox.ui.launcher

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.youfeng.pabox.R
import com.youfeng.pabox.data.ReportSnapshot
import com.youfeng.pabox.ui.settings.LogUploadDialog
import com.youfeng.pabox.ui.settings.ReportViewModel
import com.youfeng.pabox.ui.settings.SettingsViewModel

@Composable
internal fun StartupScreen(model: AppStartupViewModel, onCancel: () -> Unit) {
    val startup by model.state.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (startup == AppStartup.Failed) {
            AlertDialog(
                onDismissRequest = {},
                text = { Text(stringResource(R.string.settings_load_failed)) },
                confirmButton = {
                    TextButton(onClick = model::retry) { Text(stringResource(R.string.settings_retry)) }
                },
                dismissButton = {
                    TextButton(onClick = onCancel) { Text(stringResource(android.R.string.cancel)) }
                },
            )
        } else {
            CircularProgressIndicator()
        }
    }
}

@Composable
internal fun LauncherRoute(
    launcher: LauncherViewModel,
    settings: SettingsViewModel,
    reports: ReportViewModel,
    desktop: LauncherDesktop,
    onGitHub: () -> Unit,
    onCopy: (String) -> Unit,
    onShare: suspend (ReportSnapshot) -> Unit,
) {
    val ui by launcher.state.collectAsStateWithLifecycle()
    val preferences by settings.state.collectAsStateWithLifecycle()
    val diagnostic by reports.dialog.collectAsStateWithLifecycle()

    LaunchedEffect(ui.desktop, ui.closing) {
        if (ui.closing) desktop.closeApplication() else desktop.showDestination(ui.desktop)
    }
    LauncherContent(
        ui, preferences, launcher::dispatch, settings::applyChange, onGitHub, desktop::back, reports::open,
    ) { desktop.Content() }
    if (!ui.closing) diagnostic?.let { dialog ->
        LogUploadDialog(dialog, reports::upload, onCopy, reports::dismiss, onShare)
    }
}

package com.youfeng.pabox.ui.launcher

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.youfeng.pabox.data.settings.SettingsLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class AppStartup { Loading, Ready, Failed }

/** Settings-backed screens are created only after the first DataStore snapshots are available. */
@HiltViewModel
internal class AppStartupViewModel @Inject constructor(private val settings: SettingsLoader) : ViewModel() {
    private val current = MutableStateFlow(AppStartup.Loading)
    val state = current.asStateFlow()

    init { load() }

    fun retry() {
        if (current.compareAndSet(AppStartup.Failed, AppStartup.Loading)) load()
    }

    private fun load() {
        viewModelScope.launch {
            try {
                settings.awaitReady()
                current.value = AppStartup.Ready
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                current.value = AppStartup.Failed
            }
        }
    }
}

package com.youfeng.pabox.ui.controls

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.youfeng.pabox.data.EditorBackgroundRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@HiltViewModel
internal class ControlsEditorViewModel @Inject constructor(private val repository: EditorBackgroundRepository) : ViewModel() {
    private val current = MutableStateFlow<Bitmap?>(null)
    val background = current.asStateFlow()
    private val lock = Mutex()

    fun load() {
        viewModelScope.launch { lock.withLock { current.value = repository.loadBackground() } }
    }

    fun importImage(uri: Uri) {
        viewModelScope.launch {
            lock.withLock { repository.importBackground(uri)?.let { current.value = it } }
        }
    }

    fun clear() {
        viewModelScope.launch {
            lock.withLock {
                repository.clearBackground()
                current.value = null
            }
        }
    }
}

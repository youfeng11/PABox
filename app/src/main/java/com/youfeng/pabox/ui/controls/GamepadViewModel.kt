package com.youfeng.pabox.ui.controls

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.youfeng.pabox.data.GamepadRepository
import com.youfeng.pabox.input.GamepadMapping
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class GamepadUiState(val step: Int = 0, val active: Boolean = false, val completed: Boolean = false)
internal enum class MappingResult { Ignored, Duplicate, Recorded, Complete }

@HiltViewModel
internal class GamepadViewModel @Inject constructor(
    private val repository: GamepadRepository,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val order = GamepadMapping.WIZARD_ORDER
    private var draft = saved.get<IntArray>(DRAFT)?.toMutableList()
    private val current = MutableStateFlow(GamepadUiState(
        step = saved.get<Int>(STEP) ?: 0, active = draft != null,
        completed = saved.get<Boolean>(DONE) ?: false,
    ))
    val state = current.asStateFlow()

    fun savedKeys(): List<Int> = repository.keys()

    fun start() {
        draft = savedKeys().toMutableList()
        update(GamepadUiState(active = true))
    }

    fun cancel() {
        draft = null
        update(GamepadUiState())
    }

    fun reset() {
        repository.reset()
        cancel()
    }

    fun key(code: Int): MappingResult {
        val keys = draft ?: return MappingResult.Ignored
        val step = current.value.step
        if ((0 until step).any { keys[order[it]] == code }) return MappingResult.Duplicate
        keys[order[step]] = code
        if (step + 1 == order.size) {
            repository.save(keys.toList())
            draft = null
            update(GamepadUiState(completed = true))
            return MappingResult.Complete
        }
        update(GamepadUiState(step + 1, active = true))
        return MappingResult.Recorded
    }

    private fun update(next: GamepadUiState) {
        saved[DRAFT] = draft?.toIntArray()
        saved[STEP] = next.step
        saved[DONE] = next.completed
        current.value = next
    }

    private companion object {
        const val DRAFT = "gamepad.draft"
        const val STEP = "gamepad.step"
        const val DONE = "gamepad.completed"
    }
}

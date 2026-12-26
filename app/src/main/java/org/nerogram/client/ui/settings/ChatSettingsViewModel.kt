package org.nerogram.client.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class ChatSettingsViewModel(private val repository: ChatSettingsRepository) : ViewModel() {
    private val _state = MutableStateFlow(repository.load())
    val state: StateFlow<ChatSettingsState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.screen.collect { screen ->
                _state.update { current ->
                    if (current.previews == screen.previews && current.timestamps == screen.timestamps) current
                    else current.copy(previews = screen.previews, timestamps = screen.timestamps)
                }
            }
        }
    }

    fun setTheme(value: Int) {
        if (_state.value.theme == value) return
        repository.setTheme(value)
        _state.update { it.copy(theme = value) }
    }

    fun setMessageSize(value: Int) {
        if (_state.value.messageSizeIndex == value) return
        repository.setMessageSize(value)
        _state.update { it.copy(messageSizeIndex = value) }
    }

    fun setPalette(value: Int) {
        if (_state.value.palette == value) return
        repository.setPalette(value)
        _state.update { it.copy(palette = value) }
    }

    fun setDynamicColors(value: Boolean) {
        if (_state.value.dynamicColors == value) return
        repository.setDynamicColors(value)
        _state.update { it.copy(dynamicColors = value) }
    }

    fun setRadius(value: Int) {
        if (_state.value.radius == value) return
        repository.setRadius(value)
        _state.update { it.copy(radius = value) }
    }

    fun setDensity(value: Int) {
        if (_state.value.density == value) return
        repository.setDensity(value)
        _state.update { it.copy(density = value) }
    }

    fun setPreviews(value: Boolean) = updatePreferences(previews = value, timestamps = _state.value.timestamps)

    fun setTimestamps(value: Boolean) = updatePreferences(previews = _state.value.previews, timestamps = value)

    private fun updatePreferences(previews: Boolean, timestamps: Boolean) {
        val current = _state.value
        if (current.previews == previews && current.timestamps == timestamps) return
        _state.value = current.copy(previews = previews, timestamps = timestamps)
        repository.setPreferences(previews, timestamps)
    }
}

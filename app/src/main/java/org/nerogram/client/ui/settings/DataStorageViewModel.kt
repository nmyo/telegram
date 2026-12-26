package org.nerogram.client.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class DataStorageViewModel(private val repository: DataStorageRepository) : ViewModel() {
    private val _state = MutableStateFlow(repository.load())
    val state: StateFlow<DataStorageState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.screen.map { it.cacheBytes }.distinctUntilChanged().collect { bytes ->
                _state.update { if (it.cacheBytes == bytes) it else it.copy(cacheBytes = bytes) }
            }
        }
    }

    fun setThumbnails(enabled: Boolean) {
        if (_state.value.thumbnails == enabled) return
        repository.setThumbnails(enabled)
        _state.update { it.copy(thumbnails = enabled) }
    }

    fun setCacheLimit(index: Int) {
        val current = _state.value
        if (index !in current.cacheLimits.indices || index == current.cacheLimitIndex) return
        repository.setCacheLimit(current.cacheLimits[index])
        _state.update { it.copy(cacheLimitIndex = index) }
    }

    fun refreshCache() = repository.refreshCache()

    fun clearCache() = repository.clearCache()
}

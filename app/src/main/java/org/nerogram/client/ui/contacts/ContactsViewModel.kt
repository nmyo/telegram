package org.nerogram.client.ui.contacts

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.nerogram.client.Panel
import org.nerogram.client.Person
import org.nerogram.client.Screen
import org.nerogram.client.ui.ContactsRepository

internal class ContactsViewModel(private val repository: ContactsRepository) : ViewModel() {
    val state: StateFlow<Screen> = repository.state

    private val _secretTarget = MutableStateFlow<Person?>(null)
    val secretTarget: StateFlow<Person?> = _secretTarget.asStateFlow()

    fun openPerson(person: Person) = repository.openPerson(person)

    fun requestSecret(person: Person) {
        _secretTarget.value = person
    }

    fun dismissSecret() {
        _secretTarget.value = null
    }

    fun confirmSecret() {
        _secretTarget.value?.let(repository::startSecret)
        _secretTarget.value = null
    }

    fun showPanel(panel: Panel) = repository.showPanel(panel)

    fun dismissError() = repository.dismissError()

    fun back() = repository.back()

    suspend fun avatar(file: Int, edge: Int = 256): Bitmap? = repository.avatar(file, edge)
}

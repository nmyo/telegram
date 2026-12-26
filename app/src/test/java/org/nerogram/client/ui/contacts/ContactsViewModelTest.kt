package org.nerogram.client.ui.contacts

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.nerogram.client.Panel
import org.nerogram.client.Person
import org.nerogram.client.Screen
import org.nerogram.client.ui.ContactsRepository

private class FakeContactsRepository : ContactsRepository {
    val mutableState = MutableStateFlow(Screen())
    override val state: StateFlow<Screen> = mutableState
    val opened = mutableListOf<Person>()
    val secrets = mutableListOf<Person>()
    val panels = mutableListOf<Panel>()
    var dismissErrors = 0
    var backs = 0

    override fun openPerson(person: Person) { opened += person }
    override fun startSecret(person: Person) { secrets += person }
    override fun showPanel(panel: Panel) { panels += panel }
    override fun dismissError() { dismissErrors++ }
    override fun back() { backs++ }
    override suspend fun avatar(file: Int, edge: Int): Bitmap? = null
}

class ContactsViewModelTest {
    private val person = Person(7, "Alice", "alice")
    private val repository = FakeContactsRepository()
    private val viewModel = ContactsViewModel(repository)

    @Test
    fun stateComesFromRepository() {
        val screen = Screen(account = 3, people = listOf(person))
        repository.mutableState.value = screen
        assertEquals(screen, viewModel.state.value)
    }

    @Test
    fun longPressRequestsConfirmationBeforeStartingSecretChat() {
        viewModel.requestSecret(person)
        assertEquals(person, viewModel.secretTarget.value)
        assertTrue(repository.secrets.isEmpty())

        viewModel.confirmSecret()
        assertEquals(listOf(person), repository.secrets)
        assertNull(viewModel.secretTarget.value)
    }

    @Test
    fun dismissingSecretDialogDoesNotStartChat() {
        viewModel.requestSecret(person)
        viewModel.dismissSecret()
        assertNull(viewModel.secretTarget.value)
        assertTrue(repository.secrets.isEmpty())
    }

    @Test
    fun confirmWithoutTargetIsNoOp() {
        viewModel.confirmSecret()
        assertTrue(repository.secrets.isEmpty())
        assertNull(viewModel.secretTarget.value)
    }

    @Test
    fun actionsForwardToRepository() {
        viewModel.openPerson(person)
        viewModel.showPanel(Panel.SETTINGS)
        viewModel.dismissError()
        viewModel.back()

        assertEquals(listOf(person), repository.opened)
        assertEquals(listOf(Panel.SETTINGS), repository.panels)
        assertEquals(1, repository.dismissErrors)
        assertEquals(1, repository.backs)
    }

    @Test
    fun contactDisplayHelpersPreserveOldBehavior() {
        assertEquals("@alice", contactHandle("alice"))
        assertEquals("@alice", contactHandle("@alice"))
        assertEquals("", contactHandle(" "))
        assertEquals("A", contactInitial("Alice"))
        assertEquals("?", contactInitial(""))
        assertEquals("😀", contactInitial("😀abc"))
    }
}

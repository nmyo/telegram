package org.nerogram.client.ui

import android.graphics.Bitmap
import kotlinx.coroutines.flow.StateFlow
import org.nerogram.client.Client
import org.nerogram.client.Panel
import org.nerogram.client.Person
import org.nerogram.client.Pictures
import org.nerogram.client.Screen

/**
 * Repository boundary for the migrated Compose screens. The UI talks to this
 * interface (or a ViewModel using it), never to the TDLib client directly.
 */
internal interface ContactsRepository {
    val state: StateFlow<Screen>
    fun openPerson(person: Person)
    fun startSecret(person: Person)
    fun showPanel(panel: Panel)
    fun dismissError()
    fun back()
    suspend fun avatar(file: Int, edge: Int = 256): Bitmap?
}

internal class NeroRepository(private val client: Client) : ContactsRepository {
    internal val pictures = Pictures(client)

    override val state: StateFlow<Screen> get() = client.state

    override fun openPerson(person: Person) = client.openForward(0, 0, person.id)
    override fun startSecret(person: Person) = client.startSecret(person)
    override fun showPanel(panel: Panel) = client.showPanel(panel)
    override fun dismissError() = client.dismissError()
    override fun back() = client.back()
    override suspend fun avatar(file: Int, edge: Int): Bitmap? = pictures.load(file, edge)
}

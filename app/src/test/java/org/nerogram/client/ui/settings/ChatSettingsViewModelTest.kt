package org.nerogram.client.ui.settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.nerogram.client.Screen

private class FakeChatSettingsRepository : ChatSettingsRepository {
    val mutableScreen = MutableStateFlow(Screen())
    override val screen: StateFlow<Screen> = mutableScreen
    var loaded = ChatSettingsState()
    val calls = mutableListOf<String>()
    var preferences: Pair<Boolean, Boolean>? = null

    override fun load() = loaded
    override fun setTheme(value: Int) { calls += "theme:$value" }
    override fun setMessageSize(value: Int) { calls += "size:$value" }
    override fun setPalette(value: Int) { calls += "palette:$value" }
    override fun setDynamicColors(value: Boolean) { calls += "dynamic:$value" }
    override fun setRadius(value: Int) { calls += "radius:$value" }
    override fun setDensity(value: Int) { calls += "density:$value" }
    override fun setPreferences(previews: Boolean, timestamps: Boolean) {
        preferences = previews to timestamps
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatSettingsViewModelTest {
    private val repository = FakeChatSettingsRepository()
    private lateinit var viewModel: ChatSettingsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel = ChatSettingsViewModel(repository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun initialStateComesFromRepositoryAndScreen() {
        repository.mutableScreen.value = Screen(previews = false, timestamps = false)

        val fresh = ChatSettingsViewModel(repository)

        assertFalse(fresh.state.value.previews)
        assertFalse(fresh.state.value.timestamps)
        assertEquals(0, fresh.state.value.theme)
        assertEquals(1, fresh.state.value.messageSizeIndex)
    }

    @Test
    fun appearanceChangesForwardOnlyWhenValueDiffers() {
        viewModel.setTheme(2)
        viewModel.setTheme(2)
        viewModel.setMessageSize(0)
        viewModel.setPalette(1)
        viewModel.setDynamicColors(false)
        viewModel.setRadius(2)
        viewModel.setDensity(1)

        assertEquals(
            listOf("theme:2", "size:0", "palette:1", "dynamic:false", "radius:2", "density:1"),
            repository.calls
        )
        assertEquals(2, viewModel.state.value.theme)
        assertEquals(0, viewModel.state.value.messageSizeIndex)
        assertEquals(1, viewModel.state.value.palette)
        assertFalse(viewModel.state.value.dynamicColors)
        assertEquals(2, viewModel.state.value.radius)
        assertEquals(1, viewModel.state.value.density)
    }

    @Test
    fun preferenceChangesForwardBothValues() {
        viewModel.setPreviews(false)

        assertEquals(false to true, repository.preferences)
        assertFalse(viewModel.state.value.previews)
        assertTrue(viewModel.state.value.timestamps)

        viewModel.setTimestamps(false)

        assertEquals(false to false, repository.preferences)
        assertFalse(viewModel.state.value.timestamps)
    }

    @Test
    fun settingSamePreferenceValueIsNoOp() {
        viewModel.setPreviews(true)
        viewModel.setTimestamps(true)

        assertEquals(null, repository.preferences)
    }

    @Test
    fun screenChangesUpdatePreferenceToggles() {
        repository.mutableScreen.value = Screen(previews = false, timestamps = true)

        assertFalse(viewModel.state.value.previews)
        assertTrue(viewModel.state.value.timestamps)
    }
}

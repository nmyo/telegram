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
import org.nerogram.client.CACHE_LIMITS
import org.nerogram.client.Screen

private class FakeDataStorageRepository : DataStorageRepository {
    val mutableScreen = MutableStateFlow(Screen(cacheBytes = 128))
    override val screen: StateFlow<Screen> = mutableScreen
    var loaded = DataStorageState(
        thumbnails = true,
        cacheLimitIndex = CACHE_LIMITS.lastIndex,
        cacheBytes = 128,
        cacheLimits = CACHE_LIMITS
    )
    val calls = mutableListOf<String>()

    override fun load() = loaded
    override fun setThumbnails(enabled: Boolean) { calls += "thumbnails:$enabled" }
    override fun setCacheLimit(gib: Int) { calls += "limit:$gib" }
    override fun refreshCache() { calls += "refresh" }
    override fun clearCache() { calls += "clear" }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DataStorageViewModelTest {
    private val repository = FakeDataStorageRepository()
    private lateinit var viewModel: DataStorageViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel = DataStorageViewModel(repository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun initialStateComesFromRepository() {
        repository.loaded = DataStorageState(
            thumbnails = false,
            cacheLimitIndex = 1,
            cacheBytes = 128,
            cacheLimits = CACHE_LIMITS
        )
        val fresh = DataStorageViewModel(repository)

        assertFalse(fresh.state.value.thumbnails)
        assertEquals(1, fresh.state.value.cacheLimitIndex)
        assertEquals(128L, fresh.state.value.cacheBytes)
        assertEquals(CACHE_LIMITS, fresh.state.value.cacheLimits)
    }

    @Test
    fun screenCacheBytesUpdatesState() {
        repository.mutableScreen.value = Screen(cacheBytes = 256)
        assertEquals(256L, viewModel.state.value.cacheBytes)

        repository.mutableScreen.value = Screen(cacheBytes = null)
        assertEquals(null, viewModel.state.value.cacheBytes)
    }

    @Test
    fun thumbnailChangesForwardOnlyWhenValueDiffers() {
        viewModel.setThumbnails(false)
        viewModel.setThumbnails(false)

        assertEquals(listOf("thumbnails:false"), repository.calls)
        assertFalse(viewModel.state.value.thumbnails)
    }

    @Test
    fun cacheLimitForwardsValidChangesOnly() {
        viewModel.setCacheLimit(1)
        viewModel.setCacheLimit(1)
        viewModel.setCacheLimit(9)
        viewModel.setCacheLimit(-1)
        viewModel.setCacheLimit(0)

        assertEquals(listOf("limit:10", "limit:5"), repository.calls)
        assertEquals(0, viewModel.state.value.cacheLimitIndex)
    }

    @Test
    fun refreshAndClearForwardToRepository() {
        viewModel.refreshCache()
        viewModel.clearCache()

        assertEquals(listOf("refresh", "clear"), repository.calls)
        assertTrue(repository.calls.contains("clear"))
    }
}

package org.nerogram.client.ui.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.StateFlow
import org.nerogram.client.CACHE_LIMITS
import org.nerogram.client.Client
import org.nerogram.client.Screen

internal data class DataStorageState(
    val thumbnails: Boolean = true,
    val cacheLimitIndex: Int = CACHE_LIMITS.lastIndex,
    val cacheBytes: Long? = null,
    val cacheLimits: List<Int> = CACHE_LIMITS
)

internal interface DataStorageRepository {
    val screen: StateFlow<Screen>
    fun load(): DataStorageState
    fun setThumbnails(enabled: Boolean)
    fun setCacheLimit(gib: Int)
    fun refreshCache()
    fun clearCache()
}

internal class NeroDataStorageRepository(
    context: Context,
    private val client: Client,
    private val clearPictures: () -> Unit
) : DataStorageRepository {
    private val appearance = context.applicationContext.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private val display = context.applicationContext.getSharedPreferences("display", Context.MODE_PRIVATE)

    override val screen: StateFlow<Screen> = client.state

    override fun load(): DataStorageState {
        val stored = display.getInt("appCacheLimitGiB", 0)
        val index = CACHE_LIMITS.indexOf(stored).let { if (it < 0) CACHE_LIMITS.lastIndex else it }
        return DataStorageState(
            thumbnails = appearance.getBoolean("thumbnails", true),
            cacheLimitIndex = index,
            cacheBytes = screen.value.cacheBytes
        )
    }

    private fun edit(prefs: SharedPreferences, block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).apply()
    }

    override fun setThumbnails(enabled: Boolean) =
        edit(appearance) { putBoolean("thumbnails", enabled) }

    override fun setCacheLimit(gib: Int) {
        if (gib !in CACHE_LIMITS) return
        edit(display) { putInt("appCacheLimitGiB", gib) }
        client.cacheLimit(gib)
    }

    override fun refreshCache() = client.storage(false)

    override fun clearCache() {
        clearPictures()
        client.storage(true)
    }
}

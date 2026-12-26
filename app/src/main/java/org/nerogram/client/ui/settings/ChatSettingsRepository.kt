package org.nerogram.client.ui.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.StateFlow
import org.nerogram.client.Client
import org.nerogram.client.Screen

internal data class ChatSettingsState(
    val theme: Int = 0,
    val messageSizeIndex: Int = 1,
    val palette: Int = 0,
    val dynamicColors: Boolean = true,
    val radius: Int = 0,
    val density: Int = 0,
    val previews: Boolean = true,
    val timestamps: Boolean = true
)

internal interface ChatSettingsRepository {
    val screen: StateFlow<Screen>
    fun load(): ChatSettingsState
    fun setTheme(value: Int)
    fun setMessageSize(value: Int)
    fun setPalette(value: Int)
    fun setDynamicColors(value: Boolean)
    fun setRadius(value: Int)
    fun setDensity(value: Int)
    fun setPreferences(previews: Boolean, timestamps: Boolean)
}

internal class NeroChatSettingsRepository(context: Context, private val client: Client) : ChatSettingsRepository {
    private val appearance = context.applicationContext.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    override val screen: StateFlow<Screen> = client.state

    override fun load() = ChatSettingsState(
        theme = appearance.getInt("theme", 0).coerceIn(0, 2),
        messageSizeIndex = appearance.getInt("size", 1).coerceIn(0, 4),
        palette = appearance.getInt("palette", 0).coerceIn(0, 2),
        dynamicColors = appearance.getBoolean("dynamicColors", true),
        radius = appearance.getInt("radius", 0).coerceIn(0, 2),
        density = appearance.getInt("density", 0).coerceIn(0, 1),
        previews = screen.value.previews,
        timestamps = screen.value.timestamps
    )

    private fun edit(block: SharedPreferences.Editor.() -> Unit) {
        appearance.edit().apply(block).apply()
    }

    override fun setTheme(value: Int) = edit { putInt("theme", value.coerceIn(0, 2)) }
    override fun setMessageSize(value: Int) = edit { putInt("size", value.coerceIn(0, 4)) }
    override fun setPalette(value: Int) = edit { putInt("palette", value.coerceIn(0, 2)) }
    override fun setDynamicColors(value: Boolean) = edit { putBoolean("dynamicColors", value) }
    override fun setRadius(value: Int) = edit { putInt("radius", value.coerceIn(0, 2)) }
    override fun setDensity(value: Int) = edit { putInt("density", value.coerceIn(0, 1)) }
    override fun setPreferences(previews: Boolean, timestamps: Boolean) = client.preferences(previews, timestamps)
}

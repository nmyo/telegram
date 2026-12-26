package org.nerogram.client.ui.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.nerogram.client.R
import org.nerogram.client.ui
import org.nerogram.client.ui.theme.NeroDimens

private data class ChoiceDialog(
    val title: String,
    val options: List<String>,
    val selected: Int,
    val onSelect: (Int) -> Unit
)

@Composable
internal fun ChatSettingsRoute(viewModel: ChatSettingsViewModel, onRecreate: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ChatSettingsScreen(
        state = state,
        onTheme = { viewModel.setTheme(it); onRecreate() },
        onMessageSize = { viewModel.setMessageSize(it); onRecreate() },
        onPalette = { viewModel.setPalette(it); onRecreate() },
        onDynamicColors = { viewModel.setDynamicColors(it); onRecreate() },
        onRadius = { viewModel.setRadius(it); onRecreate() },
        onDensity = { viewModel.setDensity(it); onRecreate() },
        onPreviews = viewModel::setPreviews,
        onTimestamps = viewModel::setTimestamps
    )
}

@Composable
internal fun ChatSettingsScreen(
    state: ChatSettingsState,
    onTheme: (Int) -> Unit,
    onMessageSize: (Int) -> Unit,
    onPalette: (Int) -> Unit,
    onDynamicColors: (Boolean) -> Unit,
    onRadius: (Int) -> Unit,
    onDensity: (Int) -> Unit,
    onPreviews: (Boolean) -> Unit,
    onTimestamps: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val ui = { text: String -> context.ui(text) }
    val colors = MaterialTheme.colorScheme
    var dialog by remember { mutableStateOf<ChoiceDialog?>(null) }

    val themeLabels = listOf(ui("跟随系统"), ui("浅色"), ui("深色"))
    val paletteLabels = listOf(ui("天蓝"), ui("青绿"), ui("紫罗兰"))
    val radiusLabels = listOf(ui("标准"), ui("小圆角"), ui("大圆角"))
    val densityLabels = listOf(ui("舒适"), ui("紧凑"))
    val sizeLabels = listOf(14, 16, 18, 20, 22).map { "$it sp" }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = NeroDimens.ScreenHorizontal, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                SettingsSection(ui("外观")) {
                    ChoiceRow(
                        icon = R.drawable.ic_menu_day,
                        title = ui("主题"),
                        value = themeLabels.getOrElse(state.theme) { themeLabels.first() },
                        onClick = {
                            dialog = ChoiceDialog(ui("主题"), themeLabels, state.theme, onTheme)
                        }
                    )
                    SettingsDivider()
                    ChoiceRow(
                        icon = R.drawable.ic_menu_zoom,
                        title = ui("消息字号"),
                        value = sizeLabels.getOrElse(state.messageSizeIndex) { sizeLabels[1] },
                        onClick = {
                            dialog = ChoiceDialog(ui("消息字号"), sizeLabels, state.messageSizeIndex, onMessageSize)
                        }
                    )
                    SettingsDivider()
                    ChoiceRow(
                        icon = R.drawable.ic_menu_gallery,
                        title = ui("发出消息配色"),
                        value = paletteLabels.getOrElse(state.palette) { paletteLabels.first() },
                        onClick = {
                            dialog = ChoiceDialog(ui("发出消息配色"), paletteLabels, state.palette, onPalette)
                        }
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        SettingsDivider()
                        ToggleRow(
                            icon = R.drawable.ic_menu_gallery,
                            title = ui("动态取色"),
                            checked = state.dynamicColors,
                            onCheckedChange = onDynamicColors
                        )
                    }
                    SettingsDivider()
                    ChoiceRow(
                        icon = R.drawable.ic_menu_send,
                        title = ui("气泡圆角"),
                        value = radiusLabels.getOrElse(state.radius) { radiusLabels.first() },
                        onClick = {
                            dialog = ChoiceDialog(ui("气泡圆角"), radiusLabels, state.radius, onRadius)
                        }
                    )
                }
            }
            item {
                SettingsSection(ui("聊天列表")) {
                    ChoiceRow(
                        icon = R.drawable.ic_menu_sort_by_size,
                        title = ui("列表间距"),
                        value = densityLabels.getOrElse(state.density) { densityLabels.first() },
                        onClick = {
                            dialog = ChoiceDialog(ui("列表间距"), densityLabels, state.density, onDensity)
                        }
                    )
                }
            }
            item {
                SettingsSection(ui("会话")) {
                    ToggleRow(
                        icon = R.drawable.ic_dialog_email,
                        title = ui("聊天列表显示消息预览"),
                        checked = state.previews,
                        onCheckedChange = onPreviews
                    )
                    SettingsDivider()
                    ToggleRow(
                        icon = R.drawable.ic_menu_recent_history,
                        title = ui("会话气泡显示时间"),
                        checked = state.timestamps,
                        onCheckedChange = onTimestamps
                    )
                }
            }
        }
    }

    dialog?.let { current ->
        SettingsChoiceDialog(
            title = current.title,
            options = current.options,
            selected = current.selected,
            onDismiss = { dialog = null },
            onSelect = { index ->
                dialog = null
                if (index != current.selected) current.onSelect(index)
            }
        )
    }
}

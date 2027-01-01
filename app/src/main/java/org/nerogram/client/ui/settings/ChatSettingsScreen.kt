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
import org.nerogram.client.*
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.sp
import org.nerogram.client.ui
import androidx.compose.foundation.layout.fillMaxWidth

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
        onDynamicColors = viewModel::setDynamicColors,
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

    val prefs = context.getSharedPreferences("appearance", 0)
    var backdrop by remember { mutableStateOf(prefs.getInt("backdrop", 0)) }
    var swipe by remember { mutableStateOf(prefs.getInt("chatSwipe", 0)) }
    val backgrounds = listOf(ui("默认"), ui("主题色"), ui("柔和"), ui("深浅对比"))
    val gestures = listOf(ui("切换文件夹"), ui("置顶或取消置顶"), ui("关闭"))
    val themeLabels = listOf(ui("跟随系统"), ui("浅色"), ui("深色"))
    val paletteLabels = listOf(ui("天蓝"), ui("青绿"), ui("紫罗兰"))
    val radiusLabels = listOf(ui("标准"), ui("小圆角"), ui("大圆角"))
    val densityLabels = listOf(ui("舒适"), ui("紧凑"))
    val sizeLabels = listOf(14, 16, 18, 20, 22).map { "$it sp" }

    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
    Box(
        modifier = Modifier.weight(1f)
            .fillMaxSize()
            .background(colors.background)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                SettingsSection(ui("外观")) {
                    Box(Modifier.fillMaxWidth().padding(12.dp).background(chatBackdrop(backdrop), MaterialTheme.shapes.medium).padding(16.dp), contentAlignment = androidx.compose.ui.Alignment.CenterEnd) {
                        Text(ui("聊天预览"), Modifier.background(colors.sentBubble(backdrop), androidx.compose.foundation.shape.RoundedCornerShape(listOf(17,6,24)[state.radius].dp)).padding(12.dp),
                            color = colors.onSecondaryContainer, fontSize = (14 + state.messageSizeIndex * 2).sp)
                    }
                    ChoiceRow(R.drawable.ic_menu_gallery, ui("聊天背景"), backgrounds[backdrop]) {
                        dialog = ChoiceDialog(ui("聊天背景"), backgrounds, backdrop) { backdrop = it; prefs.edit().putInt("backdrop", it).apply() }
                    }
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
                        value = if (Build.VERSION.SDK_INT >= 31 && state.dynamicColors) ui("跟随系统壁纸")
                            else paletteLabels.getOrElse(state.palette) { paletteLabels.first() },
                        onClick = {
                            dialog = ChoiceDialog(ui("发出消息配色"), paletteLabels, state.palette) { choice ->
                                if (Build.VERSION.SDK_INT >= 31) onDynamicColors(false)
                                onPalette(choice)
                            }
                        }
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        SettingsDivider()
                        ToggleRow(
                            icon = R.drawable.ic_menu_gallery,
                            title = ui("莫奈取色"),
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
                    Preference(prefs, "threeLines", "三行聊天列表", false)
                    ChoiceRow(R.drawable.ic_menu_sort_by_size, ui("滑动操作"), gestures[swipe]) {
                        dialog = ChoiceDialog(ui("滑动操作"), gestures, swipe) { swipe = it; prefs.edit().putInt("chatSwipe", it).apply() }
                    }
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
                    Preference(prefs, "enterSend", "回车发送消息", false)
                    Preference(prefs, "edgeTap", "点击视频边缘切换附件", false)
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
}

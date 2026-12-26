package org.nerogram.client.ui.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(current.title, style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(Modifier.selectableGroup()) {
                    current.options.forEachIndexed { index, label ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = index == current.selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        dialog = null
                                        if (index != current.selected) current.onSelect(index)
                                    }
                                )
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = index == current.selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { dialog = null }) { Text(ui("取消")) }
            },
            containerColor = colors.surface,
            titleContentColor = colors.onSurface,
            textContentColor = colors.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            modifier = Modifier.padding(horizontal = 6.dp),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            content = { Column(content = { content() }) }
        )
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 54.dp),
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    )
}

@Composable
private fun ChoiceRow(icon: Int, title: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ToggleRow(icon: Int, title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

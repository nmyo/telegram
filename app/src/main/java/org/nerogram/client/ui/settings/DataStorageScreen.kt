package org.nerogram.client.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import org.nerogram.client.TextButton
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
import org.nerogram.client.ui

@Composable
internal fun DataStorageRoute(
    viewModel: DataStorageViewModel, client: Client, settings: AccountSettings,
    onProxySettings: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    DataStorageScreen(
        state = state, extra = { StorageOptions(client, settings) },
        onProxySettings = onProxySettings,
        onRefreshCache = viewModel::refreshCache,
        onClearCache = viewModel::clearCache,
        onThumbnails = viewModel::setThumbnails,
        onCacheLimit = viewModel::setCacheLimit
    )
}

@Composable
internal fun DataStorageScreen(
    state: DataStorageState,
    onProxySettings: () -> Unit,
    onRefreshCache: () -> Unit,
    onClearCache: () -> Unit,
    onThumbnails: (Boolean) -> Unit,
    onCacheLimit: (Int) -> Unit, extra: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    val ui = { text: String -> context.ui(text) }
    val colors = MaterialTheme.colorScheme
    var confirmClear by remember { mutableStateOf(false) }
    var showLimitDialog by remember { mutableStateOf(false) }
    var pendingLimitIndex by remember { mutableStateOf<Int?>(null) }

    val limits = state.cacheLimits
    val limitLabels = limits.map { if (it == 0) ui("不限制") else "${it}G" }
    val cacheSize = state.cacheBytes?.let { Formatter.formatFileSize(context, it) } ?: ui("未知")

    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
    LazyColumn(
        modifier = Modifier.weight(1f)
            .fillMaxSize()
            .background(colors.background),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SettingsSection {
                SettingsRow(
                    icon = R.drawable.ic_menu_manage,
                    title = ui("代理设置"),
                    onClick = onProxySettings
                )
            }
        }
        item {
            SettingsSection(ui("存储用量")) {
                ChoiceRow(
                    icon = R.drawable.ic_menu_save,
                    title = ui("缓存上限"),
                    value = limitLabels.getOrElse(state.cacheLimitIndex) { limitLabels.lastOrNull().orEmpty() },
                    onClick = { showLimitDialog = true }
                )
                SettingsDivider()
                ChoiceRow(
                    icon = R.drawable.ic_popup_sync,
                    title = ui("全部账号缓存"),
                    value = cacheSize,
                    onClick = onRefreshCache
                )
                SettingsDivider()
                SettingsRow(
                    icon = R.drawable.ic_menu_delete,
                    title = ui("清理媒体缓存"),
                    destructive = true,
                    onClick = { confirmClear = true }
                )
            }
        }
        item {
            SettingsSection(ui("媒体预览")) {
                ToggleRow(
                    icon = R.drawable.ic_menu_gallery,
                    title = ui("自动加载图片和视频封面"),
                    checked = state.thumbnails,
                    onCheckedChange = onThumbnails
                )
            }
        }
        item { extra() }
    }

    if (showLimitDialog) {
        SettingsChoiceDialog(
            title = ui("缓存上限"),
            options = limitLabels,
            selected = state.cacheLimitIndex,
            onDismiss = { showLimitDialog = false },
            onSelect = { index ->
                showLimitDialog = false
                if (index != state.cacheLimitIndex) {
                    if (limits.getOrNull(index) == 0) onCacheLimit(index)
                    else pendingLimitIndex = index
                }
            }
        )
    }

    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(ui("清理媒体缓存")) },
        text = { Text(ui("将清理当前账号的媒体缓存和应用图片缓存，不删除聊天记录。其他账号的媒体仍计入总量。")) },
        confirmButton = { TextButton({ confirmClear = false; onClearCache() }) { Text(ui("确认")) } },
        dismissButton = { TextButton({ confirmClear = false }) { Text(ui("取消")) } }
    )
    pendingLimitIndex?.let { index ->
        AlertDialog(
            onDismissRequest = { pendingLimitIndex = null },
            title = { Text(ui("缓存上限"), style = MaterialTheme.typography.headlineSmall) },
            text = {
                Text(
                    ui("所有账号共用此上限。超出时清理当前账号较旧的下载缓存，其他账号切换后清理。不删除聊天记录。"),
                    color = colors.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingLimitIndex = null
                    onCacheLimit(index)
                }) { Text(ui("确认")) }
            },
            dismissButton = {
                TextButton(onClick = { pendingLimitIndex = null }) { Text(ui("取消")) }
            },
            containerColor = colors.surface,
            titleContentColor = colors.onSurface,
            textContentColor = colors.onSurfaceVariant
        )
    }

}

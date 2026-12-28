package org.nerogram.client

import android.content.SharedPreferences
import android.text.format.DateFormat
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.nerogram.client.ui.contacts.contactInitial

private val categories = listOf(
    "聊天" to R.drawable.ic_dialog_email, "隐私与安全" to R.drawable.ic_lock_lock,
    "通知" to R.drawable.ic_dialog_info, "数据与存储" to R.drawable.ic_menu_save,
    "省电" to R.drawable.ic_lock_idle_low_battery, "聊天文件夹" to R.drawable.ic_menu_agenda,
    "设备" to R.drawable.ic_menu_manage, "语言" to R.drawable.ic_menu_sort_alphabetically
)

@Composable
private fun Entry(title: String, detail: String = "", icon: Int? = null, enabled: Boolean = true,
                  danger: Boolean = false, trailing: (@Composable () -> Unit)? = null, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val color = when { !enabled -> colors.onSurface.copy(alpha = 0.38f); danger -> colors.error; else -> colors.onSurface }
    ListItem(headlineContent = { Text(title, color = color) },
        supportingContent = if (detail.isBlank()) null else {{ Text(detail, maxLines = 2, overflow = TextOverflow.Ellipsis) }},
        leadingContent = icon?.let { { Icon(painterResource(it), null, tint = color) } },
        trailingContent = trailing, modifier = Modifier.clickable(enabled = enabled, onClick = click))
}

@Composable
private fun Preference(prefs: SharedPreferences, key: String, title: String, default: Boolean, change: (Boolean) -> Unit = {}) {
    var checked by remember(key) { mutableStateOf(prefs.getBoolean(key, default)) }
    Entry(LocalContext.current.ui(title), trailing = { Switch(checked, null) }) {
        checked = !checked
        prefs.edit().putBoolean(key, checked).apply()
        change(checked)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(client: Client, pictures: Pictures, page: String?, prefs: SharedPreferences,
    accounts: List<AccountInfo>, folderList: List<ChatFolder>, settings: AccountSettings,
    back: () -> Unit, open: (String) -> Unit, photo: () -> Unit, username: () -> Unit, edit: (Boolean) -> Unit,
    switch: (Int, String) -> Unit, logout: () -> Unit, move: (ChatFolder) -> Unit, terminate: (Device) -> Unit,
    power: (Boolean) -> Unit, recreate: () -> Unit, chat: @Composable () -> Unit, storage: @Composable () -> Unit) {
    val state by client.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val english = ctx.ui("设置") == "Settings"
    val colors = MaterialTheme.colorScheme
    val holder = rememberSaveableStateHolder()
    val section = page ?: "设置"
    Scaffold(contentWindowInsets = WindowInsets(0,0,0,0), topBar = {
        TopAppBar(title = { Text(ctx.ui(section)) }, navigationIcon = {
            IconButton(back) { Icon(painterResource(R.drawable.ic_menu_revert), ctx.ui("返回")) }
        }, windowInsets = WindowInsets(0,0,0,0))
    }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            holder.SaveableStateProvider(section) {
                when (section) {
                    "聊天" -> chat()
                    "数据与存储" -> storage()
                    else -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                        fun heading(label: String) = item {
                            Text(ctx.ui(label), color = colors.primary, style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(16.dp, 12.dp))
                        }
                        when (section) {
                            "设置" -> {
                                val me = state.profile
                                val editable = me != null && !state.searching && !state.savingProfile
                                val current = accounts.find { it.slot == state.account }
                                val title = me?.name?.ifBlank { ctx.ui("未设置姓名") } ?: current?.title ?: ctx.ui("正在获取个人资料…")
                                val handle = me?.username?.takeIf(String::isNotBlank)?.let { "@" + it.removePrefix("@") }
                                item {
                                    ListItem(headlineContent = { Text(title, style = MaterialTheme.typography.titleLarge) },
                                        supportingContent = { Text(listOfNotNull(current?.phone, handle).joinToString(" · ")) },
                                        leadingContent = {
                                            Picture(pictures, state.account, me?.avatar?.small ?: 0, 256,
                                                Modifier.size(64.dp).clip(CircleShape).background(colors.secondaryContainer)) {
                                                Text(contactInitial(title), color = colors.onSecondaryContainer)
                                            }
                                        })
                                    Text(ctx.ui("NeroGram 是非官方第三方客户端，与 Telegram 无任何关联。"),
                                        Modifier.padding(16.dp, 8.dp), style = MaterialTheme.typography.bodySmall)
                                }
                                heading("个人资料")
                                item {
                                    Entry(ctx.ui("更换头像"), icon = R.drawable.ic_menu_camera, enabled = editable, click = photo)
                                    Entry(ctx.ui("用户名"), handle ?: ctx.ui("未设置"), R.drawable.ic_menu_myplaces, editable, click = username)
                                    Entry(ctx.ui("编辑姓名"), title, R.drawable.ic_menu_edit, editable) { edit(true) }
                                    Entry(ctx.ui("个人简介"), me?.bio.orEmpty().ifBlank { ctx.ui("暂无简介") }, R.drawable.ic_menu_info_details,
                                        editable && state.bioLoaded) { edit(false) }
                                    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                                    Entry(ctx.ui("切换或添加账号"), icon = R.drawable.ic_menu_myplaces,
                                        trailing = { Text(ctx.ui(if (expanded) "收起" else "展开")) }) { expanded = !expanded }
                                    if (expanded) {
                                        accounts.sortedByDescending { it.slot == state.account }.forEach { info ->
                                            val active = info.slot == state.account
                                            val bitmap = remember(info.avatar) { runCatching {
                                                val bytes = android.util.Base64.decode(info.avatar, android.util.Base64.DEFAULT)
                                                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                            }.getOrNull() }
                                            ListItem(headlineContent = { Text(if (active) title else info.title) },
                                                supportingContent = { Text(info.phone) }, trailingContent = { if (active) Text(ctx.ui("当前")) },
                                                leadingContent = { if (bitmap != null) Image(bitmap, null, Modifier.size(44.dp).clip(CircleShape))
                                                    else Text(contactInitial(info.title)) }, modifier = Modifier.clickable(!active) {
                                                    switch(info.slot, "切换到 ${info.title}？")
                                                })
                                        }
                                        accounts.freeAccount(state.account)?.let { slot ->
                                            Entry(ctx.ui("＋ 添加账号")) { switch(slot, ctx.ui("添加账号？")) }
                                        }
                                    }
                                }
                                heading("设置")
                                items(categories) { (title, icon) ->
                                    Entry(ctx.ui(title), if (title == "语言") (if (english) "English" else "简体中文") else "", icon) { open(title) }
                                }
                                heading("账号")
                                item { Entry(ctx.ui("注销"), icon = R.drawable.ic_lock_power_off, danger = true, click = logout) }
                            }
                            "隐私与安全" -> {
                                heading(if (english) "Security" else "安全")
                                item {
                                    Entry(ctx.ui("两步验证状态")) { settings.security() }
                                    Entry(ctx.ui("设备")) { open("设备") }
                                }
                                heading(if (english) "Privacy" else "隐私")
                                items(settings.privacyLabels.toList()) { label -> Entry(ctx.ui(label)) { settings.privacy(label) } }
                                heading(if (english) "Delete my account" else "自动删除账号")
                                item { Entry(ctx.ui("离线多久后自动删除账号")) { settings.accountTtl() } }
                            }
                            "通知" -> {
                                heading(if (english) "Notifications for chats" else "聊天通知")
                                item { Entry(ctx.ui("私聊、群组和频道")) { settings.notifications() } }
                                heading(if (english) "In-app notifications" else "应用内通知")
                                item { Preference(prefs, "reminders", "前台新消息提醒", true) }
                            }
                            "省电" -> item { Preference(prefs, "power", "省电", false, power) }
                            "聊天文件夹" -> {
                                item { Entry(ctx.ui("新建文件夹"), icon = R.drawable.ic_menu_add) { settings.folder(null) } }
                                items(folderList, key = { it.id }) { folder ->
                                    ListItem(headlineContent = { Text(if (folder.id == 0) ctx.ui("全部") else folder.title) },
                                        trailingContent = { TextButton({ move(folder) }) { Text(ctx.ui("移动")) } },
                                        modifier = Modifier.combinedClickable(onLongClick = { move(folder) }, onClick = {
                                            if (folder.id == 0) move(folder) else settings.folder(folder)
                                        }))
                                }
                            }
                            "语言" -> itemsIndexed(listOf("简体中文", "English", ctx.ui("跟随系统"))) { index, language ->
                                val selected = prefs.getInt("language", 0) == index
                                Entry(language, trailing = { RadioButton(selected, null) }) {
                                    if (!selected) { prefs.edit().putInt("language", index).apply(); recreate() }
                                }
                            }
                            "设备" -> {
                                heading(if (english) "Active sessions" else "登录设备")
                                item {
                                    val status = when {
                                        state.loadingDevices -> ctx.ui("正在处理…")
                                        !state.error.isNullOrBlank() -> state.error.orEmpty()
                                        state.devices.isNullOrEmpty() -> ctx.ui("暂无设备信息")
                                        else -> ctx.ui("%d 台").format(state.devices.orEmpty().size)
                                    }
                                    Entry(ctx.ui("刷新"), status, R.drawable.ic_popup_sync, !state.loadingDevices) { client.devices() }
                                }
                                items(state.devices.orEmpty()) { d ->
                                    ListItem(headlineContent = { Text(d.name.ifBlank { ctx.ui("未知设备") }) }, supportingContent = {
                                        Column {
                                            listOf(d.app to d.version, d.platform to d.system, d.ip to d.location).forEach { (a,b) ->
                                                val line = listOf(a,b).filter(String::isNotBlank).joinToString(" · ")
                                                if (line.isNotBlank()) Text(line)
                                            }
                                            if (d.active > 0) Text((if (english) "Last active · " else "最近活跃 · ") +
                                                DateFormat.format("yyyy-MM-dd HH:mm", d.active * 1000L))
                                        }
                                    }, trailingContent = {
                                        if (d.current) Text(if (english) "This device" else "当前设备", color = colors.primary)
                                        else TextButton({ terminate(d) }, enabled = !state.loadingDevices) { Text(ctx.ui("注销"), color = colors.error) }
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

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
import androidx.compose.ui.unit.sp
import org.nerogram.client.ui.settings.SettingsSection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.nerogram.client.ui.contacts.contactInitial

private data class Category(val title: String, val icon: Int, val summary: String)

private val categories = listOf(
    Category("账号", R.drawable.ic_menu_accounts, "头像、用户名与账号切换"),
    Category("聊天设置", R.drawable.ic_chats, "主题、消息字号与气泡"),
    Category("隐私与安全", R.drawable.ic_lock_lock, "两步验证与隐私权限"),
    Category("通知", R.drawable.ic_notifications, "聊天通知与前台提醒"),
    Category("数据与存储", R.drawable.ic_menu_save, "代理、存储用量与缓存"),
    Category("聊天文件夹", R.drawable.ic_menu_agenda, "创建、编辑与排序"),
    Category("设备", R.drawable.ic_menu_manage, "查看和管理登录设备"),
    Category("省电", R.drawable.ic_lock_idle_low_battery, "省电模式"),
    Category("语言", R.drawable.ic_menu_sort_alphabetically, "")
)

@Composable
private fun SettingsHome(client: Client, state: Screen, pictures: Pictures, account: AccountInfo?, language: String,
    open: (String) -> Unit, photo: () -> Unit, monet: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val me = state.profile
    val title = me?.name?.ifBlank { ctx.ui("未设置姓名") } ?: account?.title ?: ctx.ui("正在获取个人资料…")
    val editable = me != null && !state.searching && !state.savingProfile
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box {
                    Picture(pictures, state.account, (me?.avatar ?: state.ownAvatar)?.small ?: 0, 256,
                        Modifier.size(76.dp).clip(CircleShape).background(colors.secondaryContainer)
                            .clickable { open("账号") }) {
                        Text(contactInitial(title), color = colors.onSecondaryContainer, style = MaterialTheme.typography.headlineMedium)
                    }
                    IconButton(photo, enabled = editable, modifier = Modifier.align(Alignment.BottomEnd).offset(8.dp, 8.dp)) {
                        Icon(painterResource(R.drawable.ic_menu_camera), ctx.ui("更换头像"),
                            Modifier.size(32.dp).background(colors.surfaceContainerHighest, CircleShape).padding(7.dp), colors.onSurfaceVariant)
                    }
                }
                Text(title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val subtitle = me?.username?.takeIf(String::isNotBlank)?.let { "@" + it.removePrefix("@") } ?: account?.phone
                if (!subtitle.isNullOrBlank()) Text(subtitle, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        items(listOf(categories.take(3), categories.slice(3..5), categories.drop(6))) { group ->
            Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainer) {
                Column {
                    group.forEachIndexed { index, category ->
                        Row(Modifier.fillMaxWidth().clickable { open(category.title) }.heightIn(min = 60.dp).padding(16.dp, 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(painterResource(category.icon), null, Modifier.size(36.dp).background(colors.surfaceContainerHighest, CircleShape).padding(7.dp), colors.onSurfaceVariant)
                            Column(Modifier.weight(1f)) {
                                Text(ctx.ui(category.title), style = MaterialTheme.typography.titleMedium)
                                Text(if (category.title == "语言") language else ctx.ui(category.summary),
                                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(painterResource(R.drawable.ic_settings_next), null, Modifier.size(18.dp), colors.onSurfaceVariant)
                        }
                        if (category.title == "聊天设置" && android.os.Build.VERSION.SDK_INT >= 31) {
                            HorizontalDivider(Modifier.padding(start = 64.dp), color = colors.outlineVariant.copy(alpha = .55f))
                            monet()
                        }
                        if (index < group.lastIndex) HorizontalDivider(Modifier.padding(start = 64.dp), color = colors.outlineVariant.copy(alpha = .55f))
                    }
                }
            }
        }
        item { CheckUpdates(client, state.account) }
        item {
            Text(ctx.ui("NeroGram 是使用 Telegram API 的非官方客户端，未经 Telegram 官方背书。"),
                Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun Entry(title: String, detail: String = "", icon: Int? = null, enabled: Boolean = true,
                  danger: Boolean = false, trailing: (@Composable () -> Unit)? = null, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val color = when { !enabled -> colors.onSurface.copy(alpha = 0.38f); danger -> colors.error; else -> colors.onSurface }
    ListItem(colors = ListItemDefaults.colors(containerColor = colors.surfaceContainer), headlineContent = { Text(title, color = color, style = MaterialTheme.typography.bodyLarge, fontSize = 15.sp) },
        supportingContent = if (detail.isBlank()) null else {{ Text(detail, fontSize = 13.sp, color = colors.onSurfaceVariant) }},
        leadingContent = icon?.let { { Icon(painterResource(it), null, Modifier.size(36.dp).background(if (danger) colors.errorContainer else colors.surfaceContainerHighest, CircleShape).padding(7.dp), tint = if (danger) colors.onErrorContainer else colors.onSurfaceVariant) } },
        trailingContent = trailing, modifier = Modifier.clickable(enabled = enabled, onClick = click))
}

@Composable
internal fun Preference(prefs: SharedPreferences, key: String, title: String, default: Boolean, change: (Boolean) -> Unit = {}) {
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
    back: () -> Unit, open: (String) -> Unit, photo: () -> Unit, username: () -> Unit,
    switch: (Int, String) -> Unit, logout: () -> Unit, move: (List<ChatFolder>) -> Unit, terminate: (Device) -> Unit,
    power: (Boolean) -> Unit, recreate: () -> Unit, monet: @Composable () -> Unit, chat: @Composable () -> Unit, storage: @Composable () -> Unit) {
    val state by client.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val english = ctx.ui("设置") == "Settings"
    val colors = MaterialTheme.colorScheme
    val holder = rememberSaveableStateHolder()
    val portrait = state.ownAvatar?.small
    LaunchedEffect(state.account, portrait) {
        if (portrait == null || state.auth != Auth.READY) return@LaunchedEffect
        val image = pictures.load(portrait, 128) ?: return@LaunchedEffect
        val data = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val out = java.io.ByteArrayOutputStream()
            image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 84, out)
            android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
        }
        if (client.state.value.account == state.account && client.state.value.ownAvatar?.small == portrait)
            ctx.getSharedPreferences("display", 0).edit().putString("portrait-" + state.account, data).apply()
    }
    if (page == QR_LOGIN) {
        key(state.account) { DeviceScanner(settings, client, back) }
        return
    }
    val section = page ?: "设置"
    Scaffold(contentWindowInsets = WindowInsets(0,0,0,0), topBar = {
        if (page != null) TopAppBar(title = { Text(ctx.ui(section), style = MaterialTheme.typography.titleLarge) }, navigationIcon = {
            IconButton(back) { Icon(painterResource(R.drawable.ic_menu_revert), ctx.ui("返回")) }
        }, windowInsets = WindowInsets(0,0,0,0))
    }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            holder.SaveableStateProvider(section) {
                when (section) {
                    "设置" -> SettingsHome(client, state, pictures, accounts.find { it.slot == state.account },
                        if (english) "English" else "简体中文", open, photo, monet)
                    "聊天设置" -> chat()
                    "数据与存储" -> storage()
                    "省电" -> PowerOptions(prefs, power)
                    "通知" -> NotificationOptions(client, state.account, settings, prefs)
                    "隐私与安全" -> PrivacyOptions(client, state.account, settings, open)
                    "聊天文件夹" -> FolderOptions(client, state.account, settings, folderList, move)
                    else -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        when (section) {
                            "账号" -> {
                                val me = state.profile
                                val editable = me != null && !state.searching && !state.savingProfile
                                val current = accounts.find { it.slot == state.account }
                                val title = me?.name?.ifBlank { ctx.ui("未设置姓名") } ?: current?.title ?: ctx.ui("正在获取个人资料…")
                                val handle = me?.username?.takeIf(String::isNotBlank)?.let { "@" + it.removePrefix("@") }
                                item { AccountEditor(state, client) }
                                item { SettingsSection(ctx.ui("个人信息")) {
                                    current?.phone?.takeIf { it.isNotBlank() }?.let { number ->
                                        ProfilePhone(client, state.account, number, editable)
                                    }
                                    Entry(ctx.ui("更换头像"), icon = R.drawable.ic_menu_camera, enabled = editable, click = photo)
                                    ProfileField("用户名", handle.orEmpty(), editable, username)
                                    Entry(ctx.ui("添加生日"), icon = R.drawable.ic_menu_day, enabled = editable) { settings.birthday() }
                                    Entry(ctx.ui("生日可见范围")) { settings.privacy("生日") }
                                    Entry(ctx.ui("个人频道"), icon = R.drawable.ic_notifications, enabled = editable) { settings.channels() }
                                } }
                                item { SettingsSection {
                                    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
                                    Entry(ctx.ui("切换或添加账号"), icon = R.drawable.ic_menu_myplaces,
                                        trailing = { Text(ctx.ui(if (expanded) "收起" else "展开")) }) { expanded = !expanded }
                                    if (expanded) {
                                        accounts.sortedByDescending { it.slot == state.account }.forEach { info ->
                                            val active = info.slot == state.account
                                            val avatar = if (active) me?.avatar ?: state.ownAvatar else null
                                            val encoded = if (active) info.avatar else info.avatar.ifBlank {
                                                ctx.getSharedPreferences("display", 0).getString("portrait-" + info.slot, null).orEmpty()
                                            }
                                            val bitmap = remember(encoded) { runCatching {
                                                val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                                                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                            }.getOrNull() }
                                            ListItem(colors = ListItemDefaults.colors(containerColor = colors.surfaceContainer),
                                                headlineContent = { Text(if (active) title else info.title, maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                                                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) },
                                                supportingContent = if (info.phone.isBlank()) null else {{ Text(info.phone, fontSize = 13.sp) }},
                                                trailingContent = { if (active) Text(ctx.ui("当前"), color = colors.onPrimaryContainer,
                                                    modifier = Modifier.background(colors.primaryContainer, CircleShape).padding(12.dp, 5.dp),
                                                    style = MaterialTheme.typography.labelMedium) },
                                                leadingContent = {
                                                    Picture(pictures, info.slot, avatar?.small ?: 0, 128,
                                                        Modifier.size(46.dp).clip(CircleShape).background(colors.secondaryContainer)) {
                                                        if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize())
                                                        else Text(contactInitial(info.title), color = colors.onSecondaryContainer)
                                                    }
                                                }, modifier = Modifier.clickable(!active) {
                                                    switch(info.slot, "切换到 ${info.title}？")
                                                })
                                        }
                                        accounts.freeAccount(state.account)?.let { slot ->
                                            Entry(ctx.ui("＋ 添加账号")) { switch(slot, ctx.ui("添加账号？")) }
                                        }
                                    }
                                } }
                                item { SettingsSection { Entry(ctx.ui("注销"), icon = R.drawable.ic_lock_power_off, danger = true, click = logout) } }
                            }
                            "语言" -> item { SettingsSection { listOf("简体中文", "English", ctx.ui("跟随系统")).forEachIndexed { index, language ->
                                val selected = prefs.getInt("language", 0) == index
                                Entry(language, trailing = { RadioButton(selected, null) }) {
                                    if (!selected) { prefs.edit().putInt("language", index).apply(); recreate() }
                                }
                            } } }
                            "设备" -> {
                                item { DeviceIntro(settings, state, open) }
                                item {
                                    val status = when {
                                        state.loadingDevices -> ctx.ui("正在处理…")
                                        !state.error.isNullOrBlank() -> state.error.orEmpty()
                                        state.devices.isNullOrEmpty() -> ctx.ui("暂无设备信息")
                                        else -> ctx.ui("%d 台").format(state.devices.orEmpty().size)
                                    }
                                    SettingsSection { Entry(ctx.ui("刷新"), status, R.drawable.ic_popup_sync, !state.loadingDevices) { client.devices() } }
                                }
                                items(state.devices.orEmpty()) { d ->
                                    org.nerogram.client.ui.settings.SettingsSection(ctx.ui(if (d.current) "此设备" else "其他登录设备")) {
                                    ListItem(colors = ListItemDefaults.colors(containerColor = colors.surfaceContainer), leadingContent = { Icon(painterResource(R.drawable.ic_menu_manage), null, Modifier.size(42.dp).background(colors.surfaceContainerHighest, CircleShape).padding(10.dp), colors.onSurfaceVariant) }, headlineContent = { Text(d.name.ifBlank { ctx.ui("未知设备") }) }, supportingContent = {
                                        Column {
                                            if (d.official) Text(ctx.ui("Telegram 官方客户端"), color = colors.primary)
                                            if (d.deviceType.isNotBlank() && d.deviceType != d.name && d.deviceType != d.platform) Text(d.deviceType)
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
}

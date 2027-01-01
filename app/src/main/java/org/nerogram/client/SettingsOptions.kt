package org.nerogram.client

import android.content.SharedPreferences
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.nerogram.client.ui.settings.SettingsSection
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSlider(value: Float, onValueChange: (Float) -> Unit, steps: Int,
                            valueRange: ClosedFloatingPointRange<Float>, onValueChangeFinished: (() -> Unit)? = null) {
    Slider(value, onValueChange, steps = steps, valueRange = valueRange,
        onValueChangeFinished = onValueChangeFinished,
        thumb = { Box(Modifier.size(20.dp).background(MaterialTheme.colorScheme.primary, CircleShape)) },
        track = { state ->
            SliderDefaults.Track(sliderState = state, modifier = Modifier.height(4.dp),
                thumbTrackGapSize = 0.dp, trackInsideCornerSize = 0.dp)
        })
}

@Composable
internal fun chatBackdrop(index: Int) = MaterialTheme.colorScheme.chatBackground(index)

internal fun ColorScheme.chatBackground(index: Int) = run {
    when (index) {
        1 -> primaryContainer.copy(alpha = .35f).compositeOver(surface)
        2 -> tertiaryContainer.copy(alpha = .35f).compositeOver(surface)
        3 -> surfaceContainerHighest
        else -> surfaceContainerLow
    }
}

internal fun colorContrast(first: Color, second: Color): Float {
    val a = first.luminance() + .05f
    val b = second.luminance() + .05f
    return maxOf(a, b) / minOf(a, b)
}

internal fun ColorScheme.sentBubble(index: Int): Color {
    val background = chatBackground(index)
    val tint = if (background.luminance() > .45f) Color.Black else Color.White
    // Retain the chosen hue and adjust only as far as needed for legibility.
    for (step in 0..20) {
        val candidate = tint.copy(alpha = step * .025f).compositeOver(secondaryContainer)
        if (colorContrast(candidate, background) >= 1.35f && colorContrast(candidate, onSecondaryContainer) >= 4.5f)
            return candidate
    }
    return secondaryContainer
}

@Composable
internal fun Client.settingValue(account: Int, query: JSONObject, revision: Int = 0): JSONObject? {
    val key = query.toString()
    return key(account, key) {
        produceState<JSONObject?>(null, revision) {
            val reply = CompletableDeferred<JSONObject>()
            setting(account, query) { reply.complete(it) }
            value = withTimeoutOrNull(15000) { reply.await() } ?: td("error")
        }.value
    }
}

@Composable
internal fun AccountEditor(state: Screen, client: Client) {
    val ctx = LocalContext.current
    val me = state.profile
    if (me == null) { if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    val enabled = !state.searching && !state.savingProfile
    var first by rememberSaveable(me.id, state.firstName) { mutableStateOf(state.firstName) }
    var last by rememberSaveable(me.id, state.lastName) { mutableStateOf(state.lastName) }
    var bio by rememberSaveable(me.id, me.bio) { mutableStateOf(me.bio) }
    val valid = first.isNotBlank() && listOf(first, last).all { it.codePointCount(0, it.length) <= 64 }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSection(ctx.ui("你的姓名")) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(first, { first = it }, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
                    label = { Text(ctx.ui("名字")) }, isError = !valid)
                OutlinedTextField(last, { last = it }, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
                    label = { Text(ctx.ui("姓氏（可选）")) })
                if (first != state.firstName || last != state.lastName) TextButton({ client.changeName(first, last) }, enabled = enabled && valid) { Text(ctx.ui("保存")) }
            }
        }
        SettingsSection(ctx.ui("个人简介")) {
            OutlinedTextField(bio, { bio = it.replace('\n', ' ').replace('\r', ' ') }, Modifier.fillMaxWidth().padding(16.dp, 6.dp),
                enabled = enabled && state.bioLoaded, minLines = 2, maxLines = 5,
                supportingText = { Text(bio.codePointCount(0, bio.length).toString()) })
            if (bio != me.bio) TextButton({ client.changeBio(bio.trim()) }, enabled = enabled && state.bioLoaded) { Text(ctx.ui("保存")) }
        }
    }
}

@Composable
private fun Sections(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
internal fun DeviceIntro(settings: AccountSettings, state: Screen, open: (String) -> Unit) {
    val ctx = LocalContext.current
    val days = state.inactiveDays
    SettingsSection {
        key(state.account) { DeviceScannerEntry(state.loadingDevices, open) }
        Entry(ctx.ui("自动退出不活跃设备"), if (days > 0) "$days " + ctx.ui("天") else "—", enabled = days > 0) {
            val choices = listOf(7, 30, 90, 180, 365)
            settings.pick("自动退出不活跃设备", choices.map { "$it " + ctx.ui("天") }, choices.indexOf(days)) {
                settings.send(td("setInactiveSessionTtl", "inactive_session_ttl_days" to choices[it]))
            }
        }
    }
}

@Composable
internal fun StorageOptions(client: Client, settings: AccountSettings) {
    val ctx = LocalContext.current
    val stats = client.settingValue(client.state.value.account, td("getNetworkStatistics", "only_current" to false))
    val entries = stats?.optJSONArray("entries")
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DownloadOptions(client)
        SettingsSection(ctx.ui("流量用量")) {
            for ((field, label) in listOf("sent_bytes" to "已发送", "received_bytes" to "已接收")) {
                val bytes = entries?.let { list -> (0 until list.length()).sumOf { list.getJSONObject(it).optLong(field) } }
                if (field == "received_bytes") HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ctx.ui(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    val value = if (bytes == null) (if (stats == null) "…" else ctx.ui("加载失败")) else {
                        var n = bytes.toDouble()
                        var unit = 0
                        while (n >= 1000 && unit < 4) { n /= 1000; unit++ }
                        "%.2f %s".format(n, listOf("B", "KB", "MB", "GB", "TB")[unit])
                    }
                    Text(value, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        SettingsSection {
            Entry(ctx.ui("删除所有云端草稿"), danger = true) {
                settings.message("删除所有云端草稿", ctx.ui("此操作无法撤销。"), "确认") { settings.send(td("clearAllDraftMessages", "exclude_secret_chats" to true)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PowerOptions(prefs: SharedPreferences, power: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    var level by remember { mutableIntStateOf(prefs.getInt("powerThreshold", if (prefs.getBoolean("power", false)) 100 else 0)) }
    Sections {
        SettingsSection(ctx.ui("省电模式")) {
            Column(Modifier.padding(16.dp)) {
                val colors = MaterialTheme.colorScheme
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("$level%", style = MaterialTheme.typography.displaySmall, color = colors.primary,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Surface(shape = CircleShape, color = colors.primaryContainer) {
                        Text(if (level in 1..99) ctx.ui("低于 %d%%").format(level) else ctx.ui(if (level == 0) "关闭" else "开启"),
                            Modifier.padding(14.dp, 7.dp), style = MaterialTheme.typography.labelLarge)
                    }
                }
                SettingsSlider(level.toFloat(), { level = it.roundToInt() }, valueRange = 0f..100f, steps = 19,
                    onValueChangeFinished = {
                    prefs.edit().putInt("powerThreshold", level).putBoolean("power", level == 100).apply()
                    power(level == 100)
                })
                Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf(0, 25, 50, 75, 100).forEach { mark -> Text("$mark%", color = if (mark == level) colors.primary else colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium) }
                }
                Text(ctx.ui("省电时减少动画和封面加载，降低后台轮询频率。"), style = MaterialTheme.typography.bodySmall)
            }
        }
        SettingsSection(ctx.ui("省电选项")) { Preference(prefs, "smoothMotion", "启用平滑过渡", true) }
    }
}

@Composable
internal fun FolderOptions(client: Client, account: Int, settings: AccountSettings, folders: List<ChatFolder>, move: (List<ChatFolder>) -> Unit) {
    val ctx = LocalContext.current
    val recommendations = client.settingValue(account, td("getRecommendedChatFolders"), settings.revision)?.optJSONArray("chat_folders")
    Sections {
        Icon(painterResource(R.drawable.ic_menu_agenda), null, Modifier.size(40.dp).align(Alignment.CenterHorizontally), MaterialTheme.colorScheme.onSurfaceVariant)
        Text(ctx.ui("按聊天类型整理消息，在聊天列表中左右滑动切换文件夹。"), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        if (recommendations != null && recommendations.length() > 0) SettingsSection(ctx.ui("推荐的文件夹")) {
            for (i in 0 until recommendations.length()) {
                val item = recommendations.optJSONObject(i) ?: continue
                val folder = item.optJSONObject("folder") ?: continue
                val name = folder.optJSONObject("name")?.optJSONObject("text")?.optString("text") ?: continue
                Entry(name, item.optString("description"), trailing = { Text(ctx.ui("添加"), color = MaterialTheme.colorScheme.primary) }) {
                    settings.message("新建文件夹", name, "添加") { settings.send(td("createChatFolder", "folder" to folder)) }
                }
            }
        }
        SettingsSection(ctx.ui("聊天文件夹")) {
            FolderRows(folders, move) { settings.folder(it) }
            Entry(ctx.ui("新建文件夹"), icon = R.drawable.ic_menu_add) { settings.folder(null) }
        }
    }
}

@Composable
internal fun PrivacyOptions(client: Client, account: Int, settings: AccountSettings, open: (String) -> Unit) {
    val ctx = LocalContext.current
    val revision = settings.revision
    val timer = client.settingValue(account, td("getDefaultMessageAutoDeleteTime"), revision)?.optInt("time", -1) ?: -1
    val blocked = client.settingValue(account, td("getBlockedMessageSenders", "block_list" to td("blockListMain"), "offset" to 0, "limit" to 100), revision)
    val keys = client.settingValue(account, td("getLoginPasskeys"), revision)?.optJSONArray("passkeys")
    val ttl = client.settingValue(account, td("getAccountTtl"), revision)?.optInt("days") ?: 0
    val password = client.settingValue(account, td("getPasswordState"), revision)
    val lock = (ctx.applicationContext as NeroApp).appLock
    Sections {
        SettingsSection(ctx.ui("安全")) {
            Entry(ctx.ui("锁定码"), ctx.ui(if (lock.enabled) "已开启" else "未开启"), R.drawable.ic_lock_lock) { settings.lockSettings(lock) }
            Entry(ctx.ui("两步验证"), password?.takeIf { it.has("has_password") }?.let { ctx.ui(if (it.optBoolean("has_password")) "已开启" else "未开启") } ?: "—",
                R.drawable.ic_lock_lock, password?.has("has_password") == true) { settings.security(password?.optBoolean("has_password") == true) }
            Entry(ctx.ui("自动删除消息"), when { timer < 0 -> "—"; timer == 0 -> ctx.ui("关闭"); else -> "${timer / 86400} " + ctx.ui("天") }, R.drawable.ic_menu_recent_history, timer >= 0) { settings.autoDelete(timer) }
            Entry(ctx.ui("通行密钥"), keys?.length()?.toString() ?: "—", R.drawable.ic_lock_lock, keys != null) {
                if (keys != null) settings.passkeys(keys)
            }
            Entry(ctx.ui("已屏蔽的用户"), blocked?.optString("total_count", "—") ?: "—", R.drawable.ic_people, blocked?.type == "messageSenders") {
                val senders = blocked?.optJSONArray("senders")
                val names = client.state.value.chats.associateBy { it.id }
                val rows = (0 until (senders?.length() ?: 0)).map { index ->
                    val sender = senders!!.getJSONObject(index)
                    val id = sender.optLong("user_id", sender.optLong("chat_id"))
                    names[id]?.title ?: id.toString()
                }
                settings.message("已屏蔽的用户", rows.joinToString("\n").ifBlank { ctx.ui("暂无记录") })
            }
            Entry(ctx.ui("设备"), icon = R.drawable.ic_menu_manage) { open("设备") }
        }
        SettingsSection(ctx.ui("隐私")) {
            settings.privacyLabels.forEach { label ->
                val rules = client.settingValue(account, td("getUserPrivacySettingRules", "setting" to settings.privacyType(label)), revision)?.optJSONArray("rules")
                val value = rules?.let { list ->
                    val base = (0 until list.length()).map { list.getJSONObject(it).type }.firstOrNull { it in privacyBases }
                    listOf("所有人", "我的联系人", "没有人").getOrNull(privacyBases.indexOf(base)) ?: "没有人"
                }
                Entry(ctx.ui(label), trailing = { Text(value?.let { ctx.ui(it) } ?: "—", color = MaterialTheme.colorScheme.primary) }) { settings.privacy(label, rules) }
            }
        }
        SettingsSection(ctx.ui("自动删除账号")) { Entry(ctx.ui("离线多久后自动删除账号"), if (ttl > 0) "$ttl " + ctx.ui("天") else "—", enabled = ttl > 0) { settings.accountTtl(ttl) } }
        SettingsSection(ctx.ui("机器人与网站")) {
            listOf("清除付款信息" to "deleteSavedCredentials", "清除配送信息" to "deleteSavedOrderInfo").forEach { (label, method) ->
                Entry(ctx.ui(label), danger = true) { settings.message(label, ctx.ui("此操作无法撤销。"), "确认") { settings.send(td(method)) } }
            }
        }
    }
}

@Composable
internal fun NotificationOptions(client: Client, account: Int, settings: AccountSettings, prefs: SharedPreferences) {
    val ctx = LocalContext.current
    Sections {
        SettingsSection(ctx.ui("聊天通知")) {
            listOf("私聊" to "PrivateChats", "群组" to "GroupChats", "频道" to "ChannelChats").forEach { (label, kind) ->
                val scope = td("notificationSettingsScope$kind")
                val current = client.settingValue(account, td("getScopeNotificationSettings", "scope" to scope), settings.revision)
                    ?.takeIf { it.type == "scopeNotificationSettings" }
                val count = client.settingValue(account, td("getChatNotificationSettingsExceptions", "scope" to scope, "compare_sound" to true))?.optJSONArray("chat_ids")?.length()
                val enabled = current?.optInt("mute_for") == 0
                var expanded by remember { mutableStateOf(false) }
                Entry(ctx.ui(label), count?.let { ctx.ui("%d 个例外").format(it) }.orEmpty(), enabled = current != null,
                    trailing = { if (current != null) Switch(enabled, { settings.updateScope(scope, current, "mute_for", if (it) 0 else Int.MAX_VALUE) }) }) { expanded = !expanded }
                if (expanded && current != null) {
                    Entry(ctx.ui("通知时长"), ctx.ui(if (enabled) "已开启" else "已静音")) { settings.notificationDuration(label, scope, current) }
                    listOf("动态" to "mute_stories", "置顶消息" to "disable_pinned_message_notifications", "提及" to "disable_mention_notifications").forEach { (name, key) ->
                        val disabled = current.optBoolean(key)
                        Entry(ctx.ui(name), trailing = { Switch(!disabled, null) }) { settings.updateScope(scope, current, key, !disabled) }
                    }
                }
            }
        }
        SettingsSection(ctx.ui("应用内通知")) {
            Preference(prefs, "reminders", "前台新消息提醒", true)
            Preference(prefs, "inAppSound", "应用内提示音", false)
            Preference(prefs, "inAppVibrate", "应用内振动", false)
        }
        SettingsSection { Entry(ctx.ui("重置所有通知策略"), danger = true) {
            settings.message("重置所有通知策略", ctx.ui("将重置所有聊天的通知设置和例外。"), "确认") {
                settings.send(td("resetAllNotificationSettings"))
            }
        } }
    }
}

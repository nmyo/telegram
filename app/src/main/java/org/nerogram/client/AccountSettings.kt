package org.nerogram.client

import android.app.Activity
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal val privacyBases = listOf("AllowAll", "AllowContacts", "RestrictAll").map { "userPrivacySettingRule$it" }
internal fun JSONArray.withPrivacyBase(base: String): JSONArray {
    require(base in privacyBases)
    val updated = JSONArray()
    for (i in 0 until length()) {
        val rule = getJSONObject(i)
        if (rule.type !in privacyBases) updated.put(rule)
    }
    return updated.put(td(base))
}

internal class AccountSettings(private val host: Activity, private val client: Client, private val account: Int,
                               private val show: (Popup) -> Unit) {
    fun send(query: JSONObject, next: (JSONObject) -> Unit = {
        Toast.makeText(host, host.ui("已保存"), Toast.LENGTH_SHORT).show()
    }) {
        client.setting(account, query) { result ->
            host.runOnUiThread {
                val s = client.state.value
                if (!host.isFinishing && !host.isDestroyed && s.account == account && s.panel == Panel.SETTINGS && s.auth == Auth.READY)
                    if (result.type == "error") Toast.makeText(host, result.optString("message"), Toast.LENGTH_LONG).show()
                    else { if (result.type == "ok" || result.type == "chatFolderInfo") revision++; next(result) }
            }
        }
    }
    @Composable
    private fun SettingsDialog(title: String, dismiss: () -> Unit, action: String? = null,
                               confirm: () -> Unit = {}, body: @Composable () -> Unit) {
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(host.ui(title)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { body() } },
            dismissButton = { TextButton(onClick = dismiss) { Text(host.ui("取消")) } },
            confirmButton = { if (action != null) TextButton(onClick = confirm) { Text(host.ui(action)) } }
        )
    }

    fun message(title: String, text: String, action: String? = null, accept: () -> Unit = {}) {
        show { dismiss ->
            SettingsDialog(title, dismiss, action, { dismiss(); accept() }) { Text(text) }
        }
    }

    fun pick(title: String, labels: List<String>, selected: Int? = null, choice: (Int) -> Unit) {
        show { dismiss ->
            SettingsDialog(title, dismiss) {
                Column(if (selected == null) Modifier else Modifier.selectableGroup()) {
                    labels.forEachIndexed { i, label ->
                        val choose = { dismiss(); choice(i) }
                        val input = if (selected == null) Modifier.clickable(onClick = choose)
                            else Modifier.selectable(i == selected, role = Role.RadioButton, onClick = choose)
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(input),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (selected != null) RadioButton(i == selected, onClick = null,
                                modifier = Modifier.padding(end = 16.dp))
                            Text(host.ui(label))
                        }
                    }
                }
            }
        }
    }
    private val privacy = linkedMapOf(
        "手机号码" to "ShowPhoneNumber", "通过号码找到我" to "AllowFindingByPhoneNumber",
        "最后上线时间" to "ShowStatus", "个人头像" to "ShowProfilePhoto", "个人简介" to "ShowBio",
        "生日" to "ShowBirthdate", "转发消息" to "ShowLinkInForwardedMessages", "通话" to "AllowCalls",
        "点对点通话" to "AllowPeerToPeerCalls", "群组邀请" to "AllowChatInvites",
        "语音和视频消息" to "AllowPrivateVoiceAndVideoNoteMessages", "个人资料音乐" to "ShowProfileAudio",
        "自动展示礼物" to "AutosaveGifts"
    )
    val privacyLabels get() = privacy.keys
    fun privacyType(label: String) = td("userPrivacySetting" + privacy.getValue(label))
    var revision by mutableIntStateOf(0)
        private set
    fun privacy(title: String) {
        val name = privacy.getValue(title)
        val setting = td("userPrivacySetting$name")
        show { dismiss ->
            var status by remember(setting) { mutableStateOf(host.ui("正在获取设置…")) }
            SettingsDialog(title, dismiss) { Text(status) }
            LaunchedEffect(setting) {
                val reply = CompletableDeferred<JSONObject>()
                client.setting(account, td("getUserPrivacySettingRules", "setting" to setting)) { reply.complete(it) }
                val current = withTimeoutOrNull(12000) { reply.await() } ?: run {
                    status = host.ui("获取超时，请检查网络后重试")
                    reply.await()
                }
                if (host.isFinishing || host.isDestroyed || client.state.value.account != account) return@LaunchedEffect
                val rules = current.optJSONArray("rules")
                if (rules == null) {
                    status = current.optString("message", host.ui("获取失败，请重试"))
                    return@LaunchedEffect
                }
                val options = if (name == "AllowFindingByPhoneNumber") privacyBases.take(2) else privacyBases
                val labels = listOf("所有人", "我的联系人", "没有人").take(options.size)
                val types = (0 until rules.length()).map { rules.getJSONObject(it).type }
                val selected = options.indexOf(types.firstOrNull { it in privacyBases } ?: privacyBases.last())
                dismiss()
                pick(title, labels, selected) { index ->
                    if (index != selected) {
                        val updated = rules.withPrivacyBase(options[index])
                        val note = if (updated.length() > 1) "\n" + host.ui("保留已有例外规则") else ""
                        message(title, host.ui(labels[index]) + note, "保存") {
                            send(td("setUserPrivacySettingRules", "setting" to setting,
                                "rules" to td("userPrivacySettingRules", "rules" to updated)))
                        }
                    }
                }
            }
        }
    }
    fun security() = send(td("getPasswordState")) { state ->
        message("两步验证", host.ui(if (state.optBoolean("has_password")) "已开启" else "未开启"))
    }
    fun accountTtl() = send(td("getAccountTtl")) { state ->
        val days = listOf(30, 90, 180, 365, 730)
        val labels = days.map { "$it " + host.ui("天") }
        val title = "离线多久后自动删除账号"
        pick(title, labels, days.indexOf(state.optInt("days"))) { index ->
            message(title, labels[index], "保存") {
                send(td("setAccountTtl", "ttl" to td("accountTtl", "days" to days[index])))
            }
        }
    }
    fun notificationDuration(title: String, scope: JSONObject, current: JSONObject) {
        val values = listOf("开启通知", "静音 1 小时", "静音 8 小时", "关闭通知")
        pick(title, values) { index -> updateScope(scope, current, "mute_for", listOf(0, 3600, 28800, Int.MAX_VALUE)[index]) }
    }
    fun updateScope(scope: JSONObject, current: JSONObject, key: String, value: Any) {
        val updated = JSONObject(current.toString()).apply {
            remove("@extra"); remove("@client_id"); put(key, value)
            if (key == "mute_stories") put("use_default_mute_stories", false)
        }
        send(td("setScopeNotificationSettings", "scope" to scope, "notification_settings" to updated))
    }
    fun autoDelete(seconds: Int) {
        val days = listOf(0, 1, 7, 30, 90, 180, 365)
        val labels = days.map { if (it == 0) host.ui("关闭") else "$it " + host.ui("天") }
        pick("自动删除消息", labels, days.indexOf(seconds / 86400)) { i ->
            message("自动删除消息", host.ui("仅对新聊天生效") + " · " + labels[i], "保存") {
                send(td("setDefaultMessageAutoDeleteTime", "message_auto_delete_time" to td("messageAutoDeleteTime", "time" to days[i] * 86400)))
            }
        }
    }
    fun birthday() {
        show { dismiss ->
            var date by remember { mutableStateOf("") }
            var invalid by remember { mutableStateOf(false) }
            SettingsDialog("添加生日", dismiss, "保存", {
                val parsed = runCatching { java.time.LocalDate.parse(date) }.getOrNull()
                if (parsed == null || parsed > java.time.LocalDate.now() || parsed.year < 1900) invalid = true
                else {
                    dismiss()
                    message("生日", date + " · " + host.ui("请先确认生日可见范围"), "保存") {
                        send(td("setBirthdate", "birthdate" to td("birthdate", "year" to parsed.year, "month" to parsed.monthValue, "day" to parsed.dayOfMonth)))
                    }
                }
            }) { OutlinedTextField(date, { date = it; invalid = false }, singleLine = true, isError = invalid, label = { Text("YYYY-MM-DD") }) }
        }
    }
    fun channels() = send(td("getSuitablePersonalChats")) { result ->
        val ids = result.optJSONArray("chat_ids") ?: JSONArray()
        val options = (0 until ids.length()).map { ids.getLong(it) }
        val chats = client.state.value.chats.associateBy { it.id }
        pick("个人频道", options.map { chats[it]?.title ?: it.toString() } + host.ui("移除个人频道")) { i ->
            val id = options.getOrNull(i) ?: 0L
            message("个人频道", if (id == 0L) host.ui("移除个人频道") else chats[id]?.title ?: id.toString(), "保存") {
                send(td("setPersonalChat", "chat_id" to id))
            }
        }
    }
    fun folder(folder: ChatFolder?) {
        if (folder == null) edit(null, td("chatFolder", "color_id" to -1, "exclude_archived" to true))
        else pick(folder.title, listOf("编辑", "删除")) { action ->
            if (action == 0) send(td("getChatFolder", "chat_folder_id" to folder.id)) { edit(folder, it) }
            else message("删除文件夹？", folder.title, "删除") {
                send(td("deleteChatFolder", "chat_folder_id" to folder.id, "leave_chat_ids" to JSONArray()))
            }
        }
    }
    private fun edit(info: ChatFolder?, folder: JSONObject) {
        if (folder.type != "chatFolder") return
        folder.remove("@extra")
        folder.remove("@client_id")
        val fields = listOf("include_contacts", "include_non_contacts", "include_groups", "include_channels", "include_bots",
            "exclude_muted", "exclude_read", "exclude_archived")
        val titles = listOf("联系人", "非联系人", "群组", "频道", "机器人", "排除静音", "排除已读", "排除已归档")
        show { dismiss ->
            var name by remember(folder) { mutableStateOf(info?.title.orEmpty()) }
            var error by remember(folder) { mutableStateOf<String?>(null) }
            SettingsDialog("聊天文件夹", dismiss, "保存", {
                val title = name.trim()
                error = when {
                    title.isBlank() || title.codePointCount(0, title.length) > 12 -> host.ui("请输入 1 至 12 个字符")
                    fields.take(5).none { folder.optBoolean(it) } && listOf("included_chat_ids", "pinned_chat_ids").none {
                        (folder.optJSONArray(it)?.length() ?: 0) > 0 } -> host.ui("请选择会话类型")
                    else -> null
                }
                if (error == null) {
                    if (title != info?.title) folder.put("name", td("chatFolderName", "text" to td("formattedText", "text" to title)))
                    dismiss()
                    send(if (info == null) td("createChatFolder", "folder" to folder)
                         else td("editChatFolder", "chat_folder_id" to info.id, "folder" to folder))
                }
            }) {
                OutlinedTextField(name, { name = it; error = null }, Modifier.fillMaxWidth(),
                    label = { Text(host.ui("文件夹名称")) }, singleLine = true, isError = error != null)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!folder.optBoolean("is_shareable")) fields.forEachIndexed { i, key ->
                    var checked by remember(folder, key) { mutableStateOf(folder.optBoolean(key)) }
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox) {
                        checked = it
                        folder.put(key, it)
                        error = null
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 16.dp))
                        Text(host.ui(titles[i]))
                    }
                }
            }
        }
    }
}

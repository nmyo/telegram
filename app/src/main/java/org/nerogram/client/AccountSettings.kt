package org.nerogram.client

import android.app.Activity
import android.widget.*
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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
                               private val show: (AlertDialog) -> Unit) {
    private fun send(query: JSONObject, next: (JSONObject) -> Unit = {
        Toast.makeText(host, host.ui("已保存"), Toast.LENGTH_SHORT).show()
    }) {
        client.setting(account, query) { result ->
            host.runOnUiThread {
                val s = client.state.value
                if (!host.isFinishing && !host.isDestroyed && s.account == account && s.panel == Panel.SETTINGS && s.auth == Auth.READY)
                    if (result.type == "error") Toast.makeText(host, result.optString("message"), Toast.LENGTH_LONG).show()
                    else next(result)
            }
        }
    }
    private fun dialog(title: String) = MaterialAlertDialogBuilder(host).setTitle(host.ui(title))
        .setNegativeButton(host.ui("取消"), null)
    private fun pick(title: String, labels: List<String>, choice: (Int) -> Unit) {
        show(dialog(title).setItems(labels.map { host.ui(it) }.toTypedArray()) { _, i -> choice(i) }.show())
    }
    private val privacy = linkedMapOf(
        "手机号码" to "ShowPhoneNumber", "通过号码找到我" to "AllowFindingByPhoneNumber",
        "最后上线时间" to "ShowStatus", "个人头像" to "ShowProfilePhoto", "个人简介" to "ShowBio",
        "生日" to "ShowBirthdate", "转发消息" to "ShowLinkInForwardedMessages", "通话" to "AllowCalls",
        "点对点通话" to "AllowPeerToPeerCalls", "群组邀请" to "AllowChatInvites",
        "语音和视频消息" to "AllowPrivateVoiceAndVideoNoteMessages", "个人资料音乐" to "ShowProfileAudio"
    )
    val privacyLabels get() = privacy.keys
    fun privacy(title: String) {
        val name = privacy.getValue(title)
        val setting = td("userPrivacySetting$name")
        val waiting = dialog(title).setMessage(host.ui("正在获取设置…")).show()
        show(waiting)
        val timeout = Runnable {
            if (waiting.isShowing) waiting.setMessage(host.ui("获取超时，请检查网络后重试"))
        }
        host.window.decorView.postDelayed(timeout, 12000)
        client.setting(account, td("getUserPrivacySettingRules", "setting" to setting)) { current ->
            host.runOnUiThread {
                host.window.decorView.removeCallbacks(timeout)
                if (!waiting.isShowing || host.isFinishing || host.isDestroyed || client.state.value.account != account) return@runOnUiThread
                val rules = current.optJSONArray("rules")
                if (rules == null) {
                    waiting.setMessage(current.optString("message", host.ui("获取失败，请重试")))
                    return@runOnUiThread
                }
                waiting.dismiss()
                val options = if (name == "AllowFindingByPhoneNumber") privacyBases.take(2) else privacyBases
                val labels = listOf("所有人", "我的联系人", "没有人").take(options.size).map { host.ui(it) }.toTypedArray()
                val types = (0 until rules.length()).map { rules.getJSONObject(it).type }
                val selected = options.indexOf(types.firstOrNull { it in privacyBases } ?: privacyBases.last())
                show(dialog(title).setSingleChoiceItems(labels, selected) { picker, index ->
                    picker.dismiss()
                    if (index != selected) {
                        val updated = rules.withPrivacyBase(options[index])
                        val note = if (updated.length() > 1) "\n" + host.ui("保留已有例外规则") else ""
                        show(dialog(title).setMessage(labels[index] + note).setPositiveButton(host.ui("保存")) { _, _ ->
                            send(td("setUserPrivacySettingRules", "setting" to setting,
                                "rules" to td("userPrivacySettingRules", "rules" to updated)))
                        }.show())
                    }
                }.show())
            }
        }
    }
    fun security() = send(td("getPasswordState")) { state ->
        show(dialog("两步验证").setMessage(host.ui(if (state.optBoolean("has_password")) "已开启" else "未开启")).show())
    }
    fun accountTtl() = send(td("getAccountTtl")) { state ->
        val days = listOf(30, 90, 180, 365, 730)
        val labels = days.map { "$it " + host.ui("天") }.toTypedArray()
        show(dialog("离线多久后自动删除账号").setSingleChoiceItems(labels, days.indexOf(state.optInt("days"))) { d, index ->
            d.dismiss()
            show(dialog("离线多久后自动删除账号").setMessage(labels[index]).setPositiveButton(host.ui("保存")) { _, _ ->
                send(td("setAccountTtl", "ttl" to td("accountTtl", "days" to days[index])))
            }.show())
        }.show())
    }
    fun notifications() {
        val types = listOf("PrivateChats", "GroupChats", "ChannelChats")
        val labels = listOf("私聊", "群组", "频道")
        pick("通知", labels) { i ->
            val scope = td("notificationSettingsScope" + types[i])
            send(td("getScopeNotificationSettings", "scope" to scope)) { current ->
                if (current.type != "scopeNotificationSettings") return@send
                val values = listOf("开启通知", "静音 1 小时", "静音 8 小时", "关闭通知")
                val status = if (current.optInt("mute_for") > 0) "已静音" else "已开启"
                pick(host.ui(labels[i]) + " · " + host.ui(status), values) { index ->
                    current.remove("@extra")
                    current.remove("@client_id")
                    current.put("mute_for", listOf(0, 3600, 28800, Int.MAX_VALUE)[index])
                    send(td("setScopeNotificationSettings", "scope" to scope, "notification_settings" to current))
                }
            }
        }
    }
    fun folder(folder: ChatFolder?) {
            if (folder == null) edit(null, td("chatFolder", "color_id" to -1, "exclude_archived" to true))
            else {
                pick(folder.title, listOf("编辑", "删除")) { action ->
                    if (action == 0) send(td("getChatFolder", "chat_folder_id" to folder.id)) { edit(folder, it) }
                    else show(dialog("删除文件夹？").setMessage(folder.title)
                        .setPositiveButton(host.ui("删除")) { _, _ ->
                            send(td("deleteChatFolder", "chat_folder_id" to folder.id, "leave_chat_ids" to JSONArray()))
                        }.show())
                }
            }
    }
    private fun edit(info: ChatFolder?, folder: JSONObject) {
        if (folder.type != "chatFolder") return
        folder.remove("@extra")
        folder.remove("@client_id")
        val body = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 0, 40, 0) }
        val name = EditText(host).apply { hint = host.ui("文件夹名称"); setSingleLine(); setText(info?.title.orEmpty()) }
        body.addView(name)
        val fields = listOf("include_contacts", "include_non_contacts", "include_groups", "include_channels", "include_bots",
            "exclude_muted", "exclude_read", "exclude_archived")
        val titles = listOf("联系人", "非联系人", "群组", "频道", "机器人", "排除静音", "排除已读", "排除已归档")
        if (!folder.optBoolean("is_shareable")) fields.forEachIndexed { i, key ->
            body.addView(CheckBox(host).apply {
                text = host.ui(titles[i]); isChecked = folder.optBoolean(key)
                setOnCheckedChangeListener { _, checked -> folder.put(key, checked) }
            })
        }
        val editor = dialog("聊天文件夹").setView(ScrollView(host).apply { addView(body) })
            .setPositiveButton(host.ui("保存"), null).show()
        show(editor)
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val title = name.text.toString().trim()
            if (title.isBlank() || title.codePointCount(0, title.length) > 12) name.error = host.ui("请输入 1 至 12 个字符")
            else if (fields.take(5).none { folder.optBoolean(it) } && listOf("included_chat_ids", "pinned_chat_ids").none {
                    (folder.optJSONArray(it)?.length() ?: 0) > 0 }) name.error = host.ui("请选择会话类型")
            else {
                if (title != info?.title) folder.put("name", td("chatFolderName", "text" to td("formattedText", "text" to title)))
                editor.dismiss()
                send(if (info == null) td("createChatFolder", "folder" to folder)
                     else td("editChatFolder", "chat_folder_id" to info.id, "folder" to folder))
            }
        }
    }
}

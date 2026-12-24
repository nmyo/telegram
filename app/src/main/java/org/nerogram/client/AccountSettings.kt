package org.nerogram.client

import android.app.Activity
import android.widget.*
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject

internal class AccountSettings(private val host: Activity, private val client: Client, private val account: Int,
                               private val show: (AlertDialog) -> Unit) {
    private fun send(query: JSONObject, next: (JSONObject) -> Unit = {
        Toast.makeText(host, host.ui("已保存"), Toast.LENGTH_SHORT).show()
    }) {
        client.setting(account, query) { result ->
            host.runOnUiThread {
                val s = client.state.value
                if (!host.isFinishing && !host.isDestroyed && s.account == account && s.panel == Panel.SETTINGS && s.auth == Auth.READY)
                    next(result)
            }
        }
    }
    private fun dialog(title: String) = MaterialAlertDialogBuilder(host).setTitle(host.ui(title))
        .setNegativeButton(host.ui("取消"), null)
    private fun pick(title: String, labels: List<String>, choice: (Int) -> Unit) {
        show(dialog(title).setItems(labels.map { host.ui(it) }.toTypedArray()) { _, i -> choice(i) }.show())
    }
    fun privacy() {
        val settings = listOf("ShowPhoneNumber", "ShowStatus", "ShowProfilePhoto", "AllowCalls", "AllowChatInvites", "ShowBio")
        val labels = listOf("手机号码", "最后上线时间", "个人头像", "通话", "群组邀请", "个人简介")
        pick("隐私与安全", labels) { i ->
            val setting = td("userPrivacySetting" + settings[i])
            send(td("getUserPrivacySettingRules", "setting" to setting)) { current ->
                val rules = current.optJSONArray("rules") ?: return@send
                val options = listOf("AllowAll", "AllowContacts", "RestrictAll").map { "userPrivacySettingRule" + it }
                val types = (0 until rules.length()).map { rules.getJSONObject(it).type }
                // Never discard an existing exception or a nonstandard privacy policy.
                if (types.any { it !in options } || types.size > 1 && types != listOf(options[1], options[2])) {
                    show(dialog(labels[i]).setMessage(host.ui("已有自定义隐私规则，请在官方客户端管理例外。")).show())
                    return@send
                }
                val values = listOf("所有人", "我的联系人", "没有人").map { host.ui(it) }.toTypedArray()
                val selected = options.indexOf(types.firstOrNull() ?: options.last())
                show(dialog(labels[i]).setSingleChoiceItems(values, selected) { picker, index ->
                    picker.dismiss()
                    if (index != selected) show(dialog(labels[i]).setMessage(values[index])
                        .setPositiveButton(host.ui("保存")) { _, _ ->
                            val updated = JSONArray().put(td(options[index]))
                            send(td("setUserPrivacySettingRules", "setting" to setting,
                                "rules" to td("userPrivacySettingRules", "rules" to updated)))
                        }.show())
                }.show())
            }
        }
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
    fun folders() {
        val folders = client.state.value.folders.filter { it.id != 0 }
        show(dialog("聊天文件夹").setItems((listOf(host.ui("新建文件夹")) + folders.map { it.title }).toTypedArray()) { _, i ->
            if (i == 0) edit(null, td("chatFolder", "color_id" to -1, "exclude_archived" to true))
            else {
                val folder = folders[i - 1]
                pick(folder.title, listOf("编辑", "删除")) { action ->
                    if (action == 0) send(td("getChatFolder", "chat_folder_id" to folder.id)) { edit(folder, it) }
                    else show(dialog("删除文件夹？").setMessage(folder.title)
                        .setPositiveButton(host.ui("删除")) { _, _ ->
                            send(td("deleteChatFolder", "chat_folder_id" to folder.id, "leave_chat_ids" to JSONArray()))
                        }.show())
                }
            }
        }.show())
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

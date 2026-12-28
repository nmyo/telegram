package org.nerogram.client

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal class MessageActions(
    val host: MainActivity,
    val client: Client,
    val show: (Popup) -> Unit,
    val saveAttachment: (Long, Message, Attachment) -> Unit,
    val chatSearch: (Long, (Long) -> Unit) -> Unit
) {
    private fun ui(key: String) = host.ui(key)

    private inner class Session(val id: Long, val account: Int, val conversation: Long) {
        fun current(): Screen? = client.state.value.takeIf {
            !host.isFinishing && !host.isDestroyed && !host.isChangingConfigurations &&
                it.auth == Auth.READY && it.account == account && it.conversationId == conversation &&
                it.selected?.id == id
        }

        fun sheet(title: String, items: List<String>, destructive: Int = -1, choose: (Int) -> Unit) {
            show { dismiss ->
                ActionSheet(title, items, destructive, { index ->
                    if (current() != null) choose(index)
                }, dismiss)
            }
        }

        fun confirm(title: String, label: String, body: String? = null, action: (Chat) -> Unit) {
            show { dismiss ->
                AlertDialog(onDismissRequest = dismiss, title = { Text(title) },
                    text = if (body == null) null else { { Text(body) } },
                    dismissButton = { Cancel(dismiss) },
                    confirmButton = {
                        TextButton(onClick = {
                            dismiss()
                            current()?.selected?.let(action)
                        }) { Text(label, color = MaterialTheme.colorScheme.error) }
                    })
            }
        }
    }

    @Composable
    private fun Cancel(dismiss: () -> Unit) {
        TextButton(onClick = dismiss) { Text(ui("取消")) }
    }

    private fun notice(message: String) {
        show { dismiss ->
            Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(16.dp),
                contentAlignment = Alignment.BottomCenter) {
                Snackbar { Text(message) }
            }
            LaunchedEffect(message) {
                delay(2000)
                dismiss()
            }
        }
    }

    fun messageMenu(id: Long, message: Message) {
        val state = client.state.value
        val session = Session(id, state.account, state.conversationId)
        val chat = session.current()?.selected ?: return
        val actions = linkedMapOf<String, () -> Unit>()
        val content = message.bubbleContent()
        state.activePlayback?.takeIf { it.chat == id && it.message == message.id && it.fileId == message.attachment?.fileId &&
            message.attachment.kind in listOf(MediaKind.AUDIO, MediaKind.VOICE) }?.let { key ->
            actions[ui("跳转到消息")] = { client.jumpToPlayback(key) }
        }
        actions[ui("回复")] = { session.messageInput(message, false) }
        if (!message.selfDestruct) actions[ui("转发")] = { session.forwardTo(message.id) }
        if (content.text.isNotBlank()) actions[ui("复制文本")] = {
            host.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                ClipData.newPlainText(message.sender.ifBlank { ui("消息") }, content.text))
            notice(ui("已复制文本"))
        }
        message.attachment?.takeIf { message.shareable && !message.selfDestruct }?.let { item ->
            actions[ui("保存到本地")] = { saveAttachment(id, message, item) }
            if (message.shareable && item.path.isBlank() && !item.downloading) {
                actions[ui("下载")] = {
                    val latest = session.current()?.messages?.find { it.id == message.id && it.shareable }?.attachment
                    if (latest != null && latest.fileId == item.fileId && latest.path.isBlank() && !latest.downloading)
                        client.download(item.fileId)
                }
            }
        }
        if (message.outgoing && message.editableText) {
            actions[ui("编辑")] = { session.messageInput(message, true) }
        }
        if (chat.kind != ChatKind.SECRET && message.id > 0) {
            val pinned = state.pinnedMessages.any { it.id == message.id }
            actions[ui(if (pinned) "取消置顶" else "置顶")] = {
                if (!pinned) host.getSharedPreferences("display", Context.MODE_PRIVATE).edit().remove("pin_$id").apply()
                client.pinMessage(id, message.id, !pinned)
            }
        }
        val personal = chat.kind == ChatKind.PRIVATE || chat.kind == ChatKind.SECRET
        val label = ui(if (personal) "仅为我删除" else "删除")
        actions[label] = {
            session.confirm(ui(if (personal) "仅为我删除这条消息？" else "删除这条消息？"), label) {
                client.delete(id, message.id)
            }
        }
        session.sheet(ui("消息操作"), actions.keys.toList(), actions.size - 1) { actions.values.elementAt(it)() }
    }

    private fun Session.messageInput(message: Message, editing: Boolean) {
        textPrompt(ui(if (editing) "编辑消息" else "回复消息"), ui(if (editing) "编辑消息" else "输入回复…"),
            ui(if (editing) "保存" else "发送"), if (editing) message.markdownForEdit() else "",
            validate = { value ->
                val now = current()
                val latest = now?.messages?.find { it.id == message.id }
                when {
                    value.isBlank() -> ui("请输入消息内容")
                    now == null || !host.canSubmitMessage(id, false) ||
                        (editing && latest != null && (!latest.outgoing || !latest.editableText)) -> ui("暂时无法提交，请稍后重试")
                    else -> null
                }
            }) { text ->
            if (editing) client.edit(id, message.id, text) else client.reply(id, message.id, text)
        }
    }

    private fun Session.textPrompt(title: String, hint: String, label: String, initial: String = "",
                                   validate: (String) -> String? = { null }, submit: (String) -> Unit) {
        show { dismiss ->
            var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
            var error by remember { mutableStateOf<String?>(null) }
            AlertDialog(onDismissRequest = dismiss, title = { Text(title) },
                text = {
                    OutlinedTextField(value = field, onValueChange = { field = it; error = null },
                        modifier = Modifier.fillMaxWidth(), placeholder = { Text(hint) }, maxLines = 6,
                        isError = error != null,
                        supportingText = if (error == null) null else { { Text(error.orEmpty()) } })
                }, dismissButton = { Cancel(dismiss) }, confirmButton = {
                    TextButton(onClick = {
                        error = validate(field.text)
                        if (error == null) {
                            dismiss()
                            if (current() != null) submit(field.text)
                        }
                    }) { Text(label) }
                })
        }
    }

    private fun Session.forwardTo(messageId: Long) {
        val targets = current()?.chats?.filter { it.id != id && it.kind != ChatKind.SECRET } ?: return
        if (targets.isEmpty()) return notice(ui("列表中没有其他会话"))
        val labels = targets.map { chat ->
            val prefix = when (chat.kind) {
                ChatKind.GROUP -> ui("[群组] ")
                ChatKind.CHANNEL -> ui("[频道] ")
                else -> ""
            }
            (if (chat.pinned) "[${ui("置顶")}] " else "") + prefix + chat.title.ifBlank { ui("未命名会话") }
        }
        sheet(ui("转发到"), labels) { index ->
            val target = targets[index]
            if (host.canSubmitMessage(id, false) && current()?.chats?.any {
                    it.id == target.id && it.kind != ChatKind.SECRET
                } == true) client.forward(id, messageId, target.id)
            else notice(ui("暂时无法转发，请重试"))
        }
    }

    fun sendCommand(id: Long, account: Int, conversationId: Long, command: String) {
        if (Session(id, account, conversationId).current() != null && host.canSubmitMessage(id, true))
            client.sendCommand(account, conversationId, id, command)
    }

    fun chatMenu(chatId: Long, jump: (Long) -> Unit) {
        val state = client.state.value
        val session = Session(chatId, state.account, state.conversationId)
        val chat = session.current()?.selected ?: return
        val muted = chat.isMuted(state.mutedScopes)
        val actions = linkedMapOf<String, () -> Unit>()
        actions[ui(if (muted) "取消静音" else "静音")] = { session.current()?.selected?.let { client.muteChat(it, !muted) } }
        actions[ui("搜索")] = { chatSearch(chatId) { if (session.current() != null) jump(it) } }
        actions[ui("清空历史记录")] = { session.clearHistoryDialog() }
        if (chat.canReport) actions[ui("举报")] = { session.reportChatFlow() }
        actions[ui("删除并屏蔽")] = { session.deleteChatDialog(chat) }
        session.sheet(chat.title.ifBlank { ui("会话操作") }, actions.keys.toList(), actions.size - 1) {
            actions.values.elementAt(it)()
        }
    }

    private fun Session.clearHistoryDialog() {
        fun ask(revoke: Boolean) {
            confirm(ui("清空历史记录？"), ui("清空"), ui("将删除此会话中的全部消息，且无法恢复。")) { chat ->
                if (!revoke || chat.canDeleteForAll) client.clearHistory(chat, revoke)
            }
        }
        if (current()?.selected?.canDeleteForAll == true) {
            sheet(ui("清空历史记录"), listOf(ui("仅在我的设备上删除"), ui("为所有人删除")), 0) { ask(it == 1) }
        } else ask(false)
    }

    private fun Session.deleteChatDialog(chat: Chat) {
        confirm(ui("删除并屏蔽？"), ui("删除并屏蔽"), ui(if (chat.kind == ChatKind.PRIVATE)
            "删除此会话并屏蔽该用户，对方将无法再向你发送消息。" else "删除此会话并屏蔽该来源，不再接收其消息。")) {
            client.deleteChat(it, true)
        }
    }

    private fun Session.reportChatFlow() {
        fun submit(optionId: String, text: String, selected: List<Long>) {
            if (current()?.selected?.canReport != true) return
            client.reportChat(id, selected, optionId, text) { result ->
                host.runOnUiThread {
                    val now = current() ?: return@runOnUiThread
                    when (result.type) {
                        "reportChatResultOk" -> notice(ui("已提交举报"))
                        "reportChatResultOptionRequired" -> {
                            val options = result.optJSONArray("options") ?: return@runOnUiThread
                            val entries = (0 until options.length()).mapNotNull { options.optJSONObject(it) }
                            if (entries.isNotEmpty()) sheet(ui(result.optString("title").ifBlank { "举报" }),
                                entries.map { it.optString("text") }) { index ->
                                submit(entries[index].optString("id"), text, selected)
                            }
                        }
                        "reportChatResultTextRequired" -> textPrompt(ui("举报"), ui("补充说明（可选）"), ui("提交")) {
                            submit(result.optString("option_id"), it, selected)
                        }
                        "reportChatResultMessagesRequired" -> selectMessages(now.messages.takeLast(50)) {
                            submit(optionId, text, it)
                        }
                        else -> notice(result.errorMessage() ?: ui("举报失败"))
                    }
                }
            }
        }
        submit("", "", emptyList())
    }

    private fun selectMessages(messages: List<Message>, submit: (List<Long>) -> Unit) {
        if (messages.isEmpty()) return notice(ui("暂无可举报的消息"))
        val rows = messages.map { m ->
            val body = m.bubbleContent().text.ifBlank { m.text }.ifBlank { m.attachment?.name.orEmpty() }
            m.id to (m.sender.ifBlank { ui("消息") } + "：" + body).replace('\n', ' ').take(90)
        }
        show { dismiss ->
            val checked = remember { mutableStateMapOf<Long, Boolean>() }
            AlertDialog(onDismissRequest = dismiss, title = { Text(ui("选择要举报的消息")) },
                text = {
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(rows) { (id, label) ->
                            val selected = checked[id] == true
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(selected, role = Role.Checkbox) { checked[id] = it }
                                .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = selected, onCheckedChange = null)
                                Spacer(Modifier.width(12.dp))
                                Text(label)
                            }
                        }
                    }
                }, dismissButton = { Cancel(dismiss) }, confirmButton = {
                    TextButton(onClick = {
                        val ids = rows.map { it.first }.filter { checked[it] == true }
                        dismiss()
                        if (ids.isEmpty()) notice(ui("请选择至少一条消息")) else submit(ids)
                    }) { Text(ui("举报")) }
                })
        }
    }
}

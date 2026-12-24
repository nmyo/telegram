package org.nerogram.client

import org.json.JSONObject
import org.nerogram.features.contacts.OnlineContacts

/** TDLib encodes int64 positions as strings. Never convert them through Double. */
internal class Timeline {
    private val chats = mutableMapOf<Long, Chat>()
    private val visible = java.util.TreeSet(compareByDescending<Chat> { it.order }.thenByDescending { it.id })
    private val users = mutableMapOf<Long, Person>()

    private var contactIds = emptySet<Long>()
    private fun JSONObject?.rank(): Int = when (this?.type) {
        "userStatusOnline" -> optInt("expires")
        "userStatusOffline" -> optInt("was_online")
        "userStatusRecently" -> -1
        "userStatusLastWeek" -> -2
        "userStatusLastMonth" -> -3
        else -> 0
    }

    fun contacts(ids: Collection<Long>): List<Person> {
        contactIds = ids.toSet()
        return sortedContacts()
    }

    private fun sortedContacts(): List<Person> {
        val result = contactIds.mapNotNullTo(ArrayList(), users::get)
        result.sortBy { it.name.lowercase() }
        OnlineContacts.sort(result, Person::id) { users[it]?.rank ?: 0 }
        return result
    }

    private fun refreshContacts(screen: Screen, userId: Long): Screen =
        if (screen.panel == Panel.CONTACTS && userId in contactIds && !screen.searching)
            screen.copy(people = sortedContacts()) else screen
    fun person(id: Long) = users[id]
    fun chat(id: Long) = chats[id]
    fun readUser(user: JSONObject): Person {
        val username = user.optJSONObject("usernames")?.optJSONArray("active_usernames")?.optString(0).orEmpty()
        val name = (user.optString("first_name") + " " + user.optString("last_name")).trim()
        val person = Person(user.getLong("id"), name.ifBlank { username.ifBlank { "未知用户" } }, username, rank = user.optJSONObject("status").rank())
        users[person.id] = person
        return person
    }

    private val secrets = mutableMapOf<Int, SecretState>()

    fun readChat(c: JSONObject): Chat {
        val key = c.getLong("id")
        val type = c.optJSONObject("type")
        val kind = when (type?.type) {
            "chatTypeSecret" -> ChatKind.SECRET
            "chatTypeBasicGroup" -> ChatKind.GROUP
            "chatTypeSupergroup" -> if (type.optBoolean("is_channel")) ChatKind.CHANNEL else ChatKind.GROUP
            else -> ChatKind.PRIVATE
        }
        val position = c.mainPosition()
        val secretId = type?.optInt("secret_chat_id") ?: 0
        return Chat(key, c.getString("title"), if (kind == ChatKind.SECRET) "" else c.preview(), c.optInt("unread_count"), position?.order() ?: 0,
            kind, position?.optBoolean("is_pinned") == true, type?.type == "chatTypeSupergroup",
            secretId, secrets[secretId] ?: SecretState.PENDING, c.optJSONObject("last_message")?.optInt("date") ?: 0)
    }

    private fun Chat.reposition(pos: JSONObject?) = copy(order = pos?.order() ?: 0, pinned = pos?.optBoolean("is_pinned") == true)
    private fun JSONObject.mainPosition(): JSONObject? {
        val list = optJSONArray("positions") ?: return null
        for (index in 0 until list.length()) {
            val position = list.getJSONObject(index)
            if (position.optJSONObject("list")?.type == "chatListMain") return position
        }
        return null
    }

    private fun JSONObject.order() = optString("order").toLongOrNull() ?: 0L
    private fun JSONObject.preview() = optJSONObject("last_message")?.optJSONObject("content")?.body().orEmpty()
    private fun JSONObject.body(): String = when (type) {
        "messageText" -> optJSONObject("text")?.optString("text").orEmpty()
        "messageDocument" -> "[文件] " + optJSONObject("document")?.optString("file_name").orEmpty()
        "messagePhoto" -> "[图片]"
        "messageVideo" -> "[视频]"
        "messageVoiceNote" -> "[语音]"
        "messageSticker" -> "[贴纸]"
        else -> "[暂不支持此消息]"
    } + optJSONObject("caption")?.optString("text")?.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()

    fun message(raw: JSONObject, secret: Boolean = false): Message {
        val sender = raw.optJSONObject("sender_id")
        val name = when (sender?.type) {
            "messageSenderUser" -> users[sender.optLong("user_id")]?.name
            "messageSenderChat" -> chats[sender.optLong("chat_id")]?.title
            else -> null
        }
        val status = when (raw.optJSONObject("sending_state")?.type) {
            "messageSendingStatePending" -> "发送中"
            "messageSendingStateFailed" -> "发送失败"
            else -> ""
        }
        val shareable = !secret && raw.optBoolean("can_be_saved") && raw.optJSONObject("self_destruct_type") == null
        val text = if (secret && raw.optJSONObject("self_destruct_type") != null) "[暂不支持阅后即焚消息]"
            else raw.getJSONObject("content").body()
        return Message(raw.getLong("id"), text, raw.optBoolean("is_outgoing"),
            raw.optInt("date"), name.orEmpty(), status,
            if (shareable) raw.getJSONObject("content").attachment() else null, shareable,
            raw.optBoolean("is_outgoing") && raw.getJSONObject("content").type == "messageText",
            raw.optJSONObject("reply_to")?.optLong("message_id") ?: 0,
            if (sender?.type == "messageSenderUser") users[sender.optLong("user_id")]?.username.orEmpty() else "")
    }

    fun upsert(screen: Screen, raw: JSONObject, oldId: Long = 0): Screen {
        if (screen.selected?.id != raw.getLong("chat_id")) return screen
        val msg = message(raw, screen.selected.kind == ChatKind.SECRET)
        val rest = screen.messages.filterNot { it.id == msg.id || it.id == oldId }
        return screen.copy(messages = (rest + msg).sortedBy { it.id })
    }

    private var chatsChanged = false
    fun flushChats(screen: Screen): Screen {
        if (!chatsChanged) return screen
        chatsChanged = false
        return if (screen.auth == Auth.READY) screen.copy(chats = visible.toList()) else screen
    }

    fun update(screen: Screen, event: JSONObject, deferChats: Boolean = false): Screen {
        val id = event.optLong("chat_id")
        val changed = when (event.type) {
            "updateSecretChat" -> {
                val secret = event.getJSONObject("secret_chat")
                val key = secret.getInt("id")
                val state = when (secret.optJSONObject("state")?.type) {
                    "secretChatStateReady" -> SecretState.READY
                    "secretChatStateClosed" -> SecretState.CLOSED
                    else -> SecretState.PENDING
                }
                secrets[key] = state
                val target = chats.values.firstOrNull { it.kind == ChatKind.SECRET && it.secretId == key }
                    ?: screen.selected?.takeIf { it.kind == ChatKind.SECRET && it.secretId == key } ?: return screen
                target.copy(secretState = state)
            }
            "updateFile" -> return screen.updateFile(event.getJSONObject("file"))
            "updateUser" -> {
                return refreshContacts(screen, readUser(event.getJSONObject("user")).id)
            }
            "updateUserStatus" -> {
                val userId = event.getLong("user_id")
                val person = users[userId] ?: return screen
                users[userId] = person.copy(rank = event.optJSONObject("status").rank())
                return refreshContacts(screen, userId)
            }
            "updateNewMessage", "updateMessageSendSucceeded", "updateMessageSendFailed" ->
                return upsert(screen, event.getJSONObject("message"), event.optLong("old_message_id"))
            "updateMessageContent" -> if (screen.selected?.id == id) {
                if (screen.selected.kind == ChatKind.SECRET) return screen
                val text = event.getJSONObject("new_content").body()
                return screen.copy(messages = screen.messages.map {
                    if (it.id == event.getLong("message_id")) it.copy(text = text,
                        attachment = if (it.shareable) event.getJSONObject("new_content").attachment() else null) else it
                })
            } else return screen
            "updateDeleteMessages" -> {
                if (screen.selected?.id != id || event.optBoolean("from_cache")) return screen
                val ids = event.getJSONArray("message_ids")
                val deleted = (0 until ids.length()).mapTo(hashSetOf()) { ids.getLong(it) }
                return screen.copy(messages = screen.messages.filterNot { it.id in deleted })
            }
            "updateNewChat" -> {
                readChat(event.getJSONObject("chat"))
            }
            else -> {
                val chat = chats[id] ?: return screen
                when (event.type) {
                    "updateChatTitle" -> chat.copy(title = event.getString("title"))
                    "updateChatReadInbox" -> chat.copy(unread = event.getInt("unread_count"))
                    "updateChatLastMessage" -> chat.copy(preview = if (chat.kind == ChatKind.SECRET) "" else event.preview(),
                        lastDate = event.optJSONObject("last_message")?.optInt("date") ?: 0).reposition(event.mainPosition())
                    "updateChatDraftMessage" -> chat.reposition(event.mainPosition())
                    "updateChatPosition" -> {
                        val pos = event.getJSONObject("position")
                        if (pos.optJSONObject("list")?.type != "chatListMain") return screen
                        chat.reposition(pos)
                    }
                    else -> return screen
                }
            }
        }
        val previous = chats.put(changed.id, changed)
        if (previous == changed) return screen
        if (previous != null && previous.order > 0) visible.remove(previous)
        if (changed.order > 0) visible.add(changed)
        val selected = if (screen.selected?.id == changed.id) changed else screen.selected
        if (changed.order <= 0 && (previous == null || previous.order <= 0) && selected == screen.selected) return screen
        chatsChanged = true
        val result = if (selected == screen.selected) screen else screen.copy(selected = selected)
        return if (deferChats) result else flushChats(result)
    }
}

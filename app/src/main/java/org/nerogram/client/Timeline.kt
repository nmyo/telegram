package org.nerogram.client

import org.json.JSONObject

/** TDLib encodes int64 positions as strings. Never convert them through Double. */
internal class Timeline {
    private val chats = mutableMapOf<Long, Chat>()
    private val visible = java.util.TreeSet(compareByDescending<Chat> { it.order }.thenByDescending { it.id })
    // Position and pin state belong to a list, not to a chat.
    private data class Rank(val order: Long, val pinned: Boolean)
    private val positions = mutableMapOf<Long, MutableMap<Int, Rank>>()
    private fun JSONObject.folderId(): Int? = when (type) {
        "chatListMain" -> 0
        "chatListFolder" -> optInt("chat_folder_id").takeIf { it > 0 }
        else -> null
    }
    private fun remember(id: Long, pos: JSONObject) {
        val folder = pos.optJSONObject("list")?.folderId() ?: return
        if (pos.order() == 0L) positions[id]?.remove(folder)
        else positions.getOrPut(id) { mutableMapOf() }[folder] = Rank(pos.order(), pos.optBoolean("is_pinned"))
    }
    private fun Chat.ranked(folder: Int): Chat {
        val rank = positions[id]?.get(folder)
        return copy(order = rank?.order ?: 0L, pinned = rank?.pinned == true)
    }
    private fun Chat.replaceRanks(raw: JSONObject, folder: Int): Chat {
        positions.remove(id)
        raw.optJSONArray("positions")?.let { list ->
            repeat(list.length()) { remember(id, list.getJSONObject(it)) }
        }
        return ranked(folder)
    }
    fun folderChats(folder: Int) = chats.values.filter { (positions[it.id]?.get(folder)?.order ?: 0L) > 0 }

    fun select(screen: Screen, folder: Int): Screen {
        visible.clear()
        for (entry in chats.entries) {
            val chat = entry.value.ranked(folder)
            entry.setValue(chat)
            if (chat.order > 0) visible.add(chat)
        }
        chatsChanged = false
        return screen.copy(folder = folder, chats = visible.toList(), selected = screen.selected?.let { chats[it.id] ?: it })
    }
    private val users = mutableMapOf<Long, Person>()

    private fun JSONObject?.rank(): Int = when (this?.type) {
        "userStatusOnline" -> optInt("expires")
        "userStatusOffline" -> optInt("was_online")
        "userStatusRecently" -> -1
        "userStatusLastWeek" -> -2
        "userStatusLastMonth" -> -3
        else -> 0
    }

    fun person(id: Long) = users[id]
    fun chat(id: Long) = chats[id]
    fun setBio(id: Long, bio: String) {
        val existing = users[id] ?: return
        if (existing.bio != bio) users[id] = existing.copy(bio = bio)
    }

    fun setAdminCanPost(chatId: Long, value: Boolean): Chat? {
        val chat = chats[chatId] ?: return null
        if (chat.adminCanPost == value && (!value || chat.canSend)) return chat
        val updated = chat.copy(adminCanPost = value, canSend = if (chat.kind == ChatKind.CHANNEL && value) true else chat.canSend)
        chats[chatId] = updated
        visible.remove(chat)
        visible.add(updated)
        return updated
    }
    fun readUser(user: JSONObject): Person {
        val username = user.optJSONObject("usernames")?.optJSONArray("active_usernames")?.optString(0).orEmpty()
        val name = (user.optString("first_name") + " " + user.optString("last_name")).trim()
        val person = Person(user.getLong("id"), name.ifBlank { username.ifBlank { "未知用户" } }, username, rank = user.optJSONObject("status").rank(),
            avatar = user.optJSONObject("profile_photo").portrait(), isBot = user.optJSONObject("type")?.type == "userTypeBot",
            hasMainWebApp = user.optJSONObject("type")?.optBoolean("has_main_web_app") == true,
            canJoinGroups = user.optJSONObject("type")?.optBoolean("can_join_groups") == true)
        users[person.id] = person
        return person
    }

    private val secrets = mutableMapOf<Int, SecretState>()

    private fun JSONObject.muteOverride(): Boolean? = optJSONObject("notification_settings")
        ?.takeUnless { it.optBoolean("use_default_mute_for") }?.let { it.optInt("mute_for") > 0 }

    private fun Chat.withPhoto(photo: Portrait?): Chat {
        val fallback = if (photo == null && kind == ChatKind.PRIVATE)
            users[peerId.takeIf { it > 0 } ?: id]?.takeIf { it.isBot }?.avatar else null
        return copy(avatar = photo ?: fallback, usesBotAvatar = fallback != null)
    }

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
        val permissions = c.optJSONObject("permissions")
        val canSend = if (kind == ChatKind.CHANNEL)
            permissions?.optBoolean("can_send_basic_messages", false) == true else true
        return Chat(key, c.getString("title"), if (kind == ChatKind.SECRET) "" else c.preview(), c.optInt("unread_count"), position?.order() ?: 0,
            kind, position?.optBoolean("is_pinned") == true, type?.type == "chatTypeSupergroup",
            secretId, secrets[secretId] ?: SecretState.PENDING, c.optJSONObject("last_message")?.optInt("date") ?: 0,
            null, when (type?.type) {
                "chatTypePrivate" -> type.optLong("user_id")
                "chatTypeBasicGroup" -> type.optLong("basic_group_id")
                "chatTypeSupergroup" -> type.optLong("supergroup_id")
                else -> 0L
            }, c.optBoolean("is_marked_as_unread"), c.muteOverride(), c.optLong("last_read_inbox_message_id"), canSend,
            c.optJSONObject("notification_settings"), false,
            c.optBoolean("can_be_deleted_only_for_self"), c.optBoolean("can_be_deleted_for_all_users"),
            c.optBoolean("can_be_reported"), c.optJSONObject("last_message")?.optLong("id") ?: 0L,
            lastReadOutbox = c.optLong("last_read_outbox_message_id"), lastOutgoing = c.sentOutgoing())
            .withPhoto(c.optJSONObject("photo").portrait())
    }

    private fun JSONObject.sentOutgoing() = optJSONObject("last_message")?.let {
        it.optBoolean("is_outgoing") && it.optJSONObject("sending_state") == null && forwardOrigin(it) == null
    } == true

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
    fun contentText(content: JSONObject): String = content.body()
    private fun JSONObject.body(): String = when (type) {
        "messageText" -> optJSONObject("text")?.optString("text").orEmpty()
        "messageDocument" -> optJSONObject("document")?.let {
            when (it.documentKind()) {
                MediaKind.PHOTO -> "[图片] "
                MediaKind.VIDEO -> "[视频] "
                MediaKind.AUDIO -> "[音频] "
                else -> "[文件] "
            } + it.optString("file_name")
        } ?: "[文件]"
        "messagePhoto" -> "[图片]"
        "messageVideo" -> "[视频]"
        "messageAudio" -> "[音频] " + optJSONObject("audio")?.audioLabel().orEmpty()
        "messageVoiceNote" -> "[语音]"
        "messageSticker" -> "[贴纸]" + optJSONObject("sticker")?.optString("emoji").orEmpty()
        "messageAnimation" -> "[动图]"
        "messageVideoNote" -> "[视频消息]"
        "messageAnimatedEmoji" -> optString("emoji")
        "messageDice" -> listOf(optString("emoji"), optInt("value").takeIf { it > 0 }?.toString().orEmpty()).joinToString(" ").trim()
        "messageContact" -> optJSONObject("contact")?.let {
            listOf("[联系人]", it.optString("first_name"), it.optString("last_name"), it.optString("phone_number"))
                .filter(String::isNotBlank).joinToString(" ")
        } ?: "[联系人]"
        "messageVenue" -> optJSONObject("venue")?.let { "[地点] " + it.optString("title") + "\n" + it.optString("address") } ?: "[地点]"
        "messageLocation" -> optJSONObject("location")?.let { "[位置] " + it.optString("latitude") + ", " + it.optString("longitude") } ?: "[位置]"
        "messagePinMessage" -> "[置顶消息]"
        "messageExpiredPhoto", "messageExpiredVideo", "messageExpiredVideoNote", "messageExpiredVoiceNote" -> "[消息已销毁]"
        "messagePoll" -> optJSONObject("poll")?.let { poll ->
            val options = poll.optJSONArray("options")
            buildString {
                append("[投票] ").append(poll.optJSONObject("question")?.optString("text").orEmpty())
                for (i in 0 until (options?.length() ?: 0)) {
                    val option = options?.optJSONObject(i) ?: continue
                    append("\n• ").append(option.optJSONObject("text")?.optString("text").orEmpty())
                }
            }
        } ?: "[投票]"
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
        val destruct = raw.optJSONObject("self_destruct_type")
        val selfDestruct = destruct != null
        val shareable = !secret && raw.optBoolean("can_be_saved") && !selfDestruct
        val content = raw.getJSONObject("content")
        val text = content.body()
        val origin = forwardOrigin(raw)
        val outgoing = raw.optBoolean("is_outgoing") && origin == null
        return Message(raw.getLong("id"), text, outgoing,
            raw.optInt("date"), name.orEmpty(), if (origin == null) status else "",
            content.attachment(!shareable || selfDestruct), shareable,
            outgoing && content.type == "messageText",
            raw.optJSONObject("reply_to")?.optLong("message_id") ?: 0,
            if (sender?.type == "messageSenderUser") users[sender.optLong("user_id")]?.username.orEmpty() else "",
            if (secret) emptyList() else content.messageLinks(text),
            raw.optLong("media_album_id"), content.optBoolean("show_caption_above_media"),
            raw.optJSONObject("reply_markup")?.inlineKeyboard().orEmpty(),
            origin?.label.orEmpty(),
            if (content.type == "messagePinMessage") content.optLong("message_id") else 0L,
            selfDestruct, destruct?.optInt("self_destruct_time") ?: 0,
            destruct?.type == "messageSelfDestructTypeImmediately", raw.optDouble("self_destruct_in", 0.0) > 0,
            if (sender?.type == "messageSenderUser") sender.optLong("user_id") else 0L,
            raw.optLong("via_bot_user_id"), null, false,
            origin?.chatId ?: 0L, origin?.messageId ?: 0L, origin?.userId ?: 0L,
            raw.optInt("edit_date") > 0, content.messageStyles(text),
            if (outgoing) content.editSource() else null, content.ballot(), forwardedByMe = origin != null && raw.optBoolean("is_outgoing"))
    }

    private data class ForwardOrigin(val label: String, val chatId: Long = 0L,
        val messageId: Long = 0L, val userId: Long = 0L)

    private fun forwardOrigin(raw: JSONObject): ForwardOrigin? {
        val origin = raw.optJSONObject("forward_info")?.optJSONObject("origin") ?: return null
        val signature = origin.optString("author_signature").takeIf { it.isNotBlank() }
        fun label(name: String) = listOf(name, signature).filterNotNull().joinToString(" · ")
        return when (origin.type) {
            "messageOriginUser" -> {
                val id = origin.optLong("sender_user_id")
                ForwardOrigin(label(users[id]?.name?.takeIf { it.isNotBlank() } ?: "未知用户"), userId = id)
            }
            "messageOriginHiddenUser" -> ForwardOrigin(label(origin.optString("sender_name").ifBlank { "未知用户" }))
            "messageOriginChat" -> {
                val id = origin.optLong("chat_id")
                ForwardOrigin(label(chats[id]?.title?.takeIf { it.isNotBlank() } ?: "群组"), chatId = id)
            }
            "messageOriginChannel" -> {
                val id = origin.optLong("chat_id")
                ForwardOrigin(label(chats[id]?.title?.takeIf { it.isNotBlank() } ?: "频道"),
                    chatId = id, messageId = origin.optLong("message_id"))
            }
            else -> ForwardOrigin("未知来源")
        }
    }

    private fun JSONObject.inlineKeyboard(): List<List<MessageButton>> {
        if (type != "replyMarkupInlineKeyboard") return emptyList()
        val rows = optJSONArray("rows") ?: return emptyList()
        return (0 until rows.length()).mapNotNull { r ->
            val row = rows.optJSONArray(r) ?: return@mapNotNull null
            val buttons = (0 until row.length()).mapNotNull { i ->
                row.optJSONObject(i)?.let(::readButton)
            }
            buttons.takeIf { it.isNotEmpty() }
        }
    }

    private fun readButton(raw: JSONObject): MessageButton {
        val type = raw.optJSONObject("type")
        val (kind, value) = when (type?.type) {
            "inlineKeyboardButtonTypeCallback" -> ButtonKind.CALLBACK to type.optString("data")
            "inlineKeyboardButtonTypeCallbackWithPassword" -> ButtonKind.CALLBACK_PASSWORD to type.optString("data")
            "inlineKeyboardButtonTypeUrl", "inlineKeyboardButtonTypeLoginUrl" -> ButtonKind.URL to type.optString("url")
            "inlineKeyboardButtonTypeWebApp" -> ButtonKind.WEB_APP to type.optString("url")
            "inlineKeyboardButtonTypeCopyText" -> ButtonKind.COPY to type.optString("text")
            "inlineKeyboardButtonTypeUser" -> ButtonKind.USER to type.optLong("user_id").toString()
            else -> ButtonKind.UNSUPPORTED to ""
        }
        return MessageButton(raw.optString("text"), kind, value)
    }

    private fun List<Message>.idIndex(id: Long): Int {
        var low = 0
        var high = size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val midId = this[mid].id
            when {
                midId < id -> low = mid + 1
                midId > id -> high = mid - 1
                else -> return mid
            }
        }
        return -(low + 1)
    }

    fun upsert(screen: Screen, raw: JSONObject, oldId: Long = 0): Screen {
        if (screen.selected?.id != raw.getLong("chat_id")) return screen
        val msg = message(raw, screen.selected.kind == ChatKind.SECRET)
        val current = screen.messages
        if (oldId == 0L) {
            val found = current.idIndex(msg.id)
            if (found >= 0) {
                if (current[found] == msg) return screen
                val updated = current.toMutableList()
                updated[found] = msg
                return screen.copy(messages = updated)
            }
            val insertAt = -found - 1
            val updated = ArrayList<Message>(current.size + 1)
            updated.addAll(current.subList(0, insertAt))
            updated.add(msg)
            updated.addAll(current.subList(insertAt, current.size))
            return screen.copy(messages = updated)
        }
        val remaining = ArrayList<Message>(current.size)
        for (item in current) if (item.id != msg.id && item.id != oldId) remaining.add(item)
        val found = remaining.idIndex(msg.id)
        remaining.add(-found - 1, msg)
        if (remaining == current) return screen
        return screen.copy(messages = remaining)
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
            "updateScopeNotificationSettings" -> {
                val kinds = when (event.optJSONObject("scope")?.type) {
                    "notificationSettingsScopePrivateChats" -> setOf(ChatKind.PRIVATE, ChatKind.SECRET)
                    "notificationSettingsScopeGroupChats" -> setOf(ChatKind.GROUP)
                    "notificationSettingsScopeChannelChats" -> setOf(ChatKind.CHANNEL)
                    else -> return screen
                }
                val muted = event.getJSONObject("notification_settings").optInt("mute_for") > 0
                return screen.copy(mutedScopes = if (muted) screen.mutedScopes + kinds else screen.mutedScopes - kinds)
            }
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
                val json = event.getJSONObject("user")
                val existing = users[json.getLong("id")]
                val raw = readUser(json)
                val person = raw.copy(bio = raw.bio.ifBlank { existing?.bio.orEmpty() })
                users[person.id] = person
                val updated = screen
                val selected = screen.selected
                val bot = updated.bot?.let { b ->
                    if (b.userId == person.id) b.copy(name = person.name, username = person.username, hasMainWebApp = person.hasMainWebApp) else b
                }
                val result = if (selected?.kind == ChatKind.PRIVATE && (selected.peerId.takeIf { it > 0 } ?: selected.id) == person.id)
                    updated.copy(peer = person, bot = bot) else updated.copy(bot = bot)
                // Private chat IDs equal user IDs. A chat-specific photo takes precedence.
                val chat = chats[person.id] ?: return result
                if (chat.kind != ChatKind.PRIVATE || (!chat.usesBotAvatar && (chat.avatar != null || !person.isBot))) return result
                return storeChat(result, chat.withPhoto(null), deferChats)
            }
            "updateUserStatus" -> {
                val userId = event.getLong("user_id")
                val person = users[userId] ?: return screen
                val updatedPerson = person.copy(rank = event.optJSONObject("status").rank())
                users[userId] = updatedPerson
                val updated = screen
                val selected = screen.selected
                return if (selected?.kind == ChatKind.PRIVATE && (selected.peerId.takeIf { it > 0 } ?: selected.id) == userId && updated.peer != null)
                    updated.copy(peer = updatedPerson) else updated
            }
            "updateNewMessage", "updateMessageSendSucceeded", "updateMessageSendFailed" ->
                return upsert(screen, event.getJSONObject("message"), event.optLong("old_message_id"))
            "updateMessageContent" -> if (screen.selected?.id == id) {
                val content = event.getJSONObject("new_content")
                val bodyText = content.body()
                val messageId = event.getLong("message_id")
                fun Message.updated() = if (this.id == messageId) copy(text = bodyText, links = content.messageLinks(bodyText),
                    captionAbove = content.optBoolean("show_caption_above_media"),
                    attachment = content.attachment(!shareable || selfDestruct), poll = content.ballot(),
                    styles = content.messageStyles(bodyText), editSource = if (outgoing) content.editSource() else null,
                    pinTargetId = if (content.type == "messagePinMessage") content.optLong("message_id") else 0L) else this
                val changed = screen.shared[messageId]?.updated()
                return screen.copy(messages = screen.messages.map { it.updated() },
                    shared = if (changed == null) screen.shared else screen.shared + (messageId to changed),
                    pinnedMessages = screen.pinnedMessages.map { it.updated() })
            } else return screen
            "updateMessageContentOpened" -> if (screen.selected?.id == id) {
                val messageId = event.getLong("message_id")
                return screen.copy(messages = screen.messages.map {
                    if (it.id == messageId) it.copy(contentOpened = true) else it
                })
            } else return screen
            "updateMessageEdited" -> if (screen.selected?.id == id) {
                if (screen.selected.kind == ChatKind.SECRET) return screen
                val messageId = event.getLong("message_id")
                fun Message.updated() = if (this.id != messageId) this else copy(
                    buttons = event.optJSONObject("reply_markup")?.inlineKeyboard().orEmpty(),
                    edited = event.optInt("edit_date") > 0)
                return screen.copy(messages = screen.messages.map { it.updated() },
                    pinnedMessages = screen.pinnedMessages.map { it.updated() })
            } else return screen
            "updateDeleteMessages" -> {
                if (screen.selected?.id != id || event.optBoolean("from_cache")) return screen
                val ids = event.getJSONArray("message_ids")
                val deleted = (0 until ids.length()).mapTo(hashSetOf()) { ids.getLong(it) }
                return screen.copy(shared = screen.shared - deleted, messages = screen.messages.filterNot { it.id in deleted },
                    pinnedMessages = screen.pinnedMessages.filterNot { it.id in deleted })
            }
            "updateNewChat" -> {
                val raw = event.getJSONObject("chat")
                readChat(raw).replaceRanks(raw, screen.folder)
            }
            else -> {
                val chat = chats[id] ?: return screen
                when (event.type) {
                    "updateChatNotificationSettings" -> chat.copy(muteOverride = event.muteOverride(),
                        notificationSettings = event.optJSONObject("notification_settings") ?: chat.notificationSettings)
                    "updateChatReadOutbox" -> chat.copy(lastReadOutbox = event.getLong("last_read_outbox_message_id"))
                    "updateChatReadInbox" -> chat.copy(unread = event.getInt("unread_count"),
                        lastReadInbox = event.optLong("last_read_inbox_message_id", chat.lastReadInbox))
                    "updateChatPermissions" -> chat.copy(canSend = if (chat.kind == ChatKind.CHANNEL)
                        chat.adminCanPost || event.optJSONObject("permissions")?.optBoolean("can_send_basic_messages", false) == true else chat.canSend)
                    "updateChatIsMarkedAsUnread" -> chat.copy(markedUnread = event.optBoolean("is_marked_as_unread"))
                    "updateChatPhoto" -> chat.withPhoto(event.optJSONObject("photo").portrait())
                    "updateChatTitle" -> chat.copy(title = event.getString("title"))
                    "updateChatLastMessage" -> chat.copy(preview = if (chat.kind == ChatKind.SECRET) "" else event.preview(),
                        lastDate = event.optJSONObject("last_message")?.optInt("date") ?: 0,
                        lastMessageId = event.optJSONObject("last_message")?.optLong("id") ?: 0L,
                        lastOutgoing = event.sentOutgoing()).replaceRanks(event, screen.folder)
                    "updateChatDraftMessage" -> chat.replaceRanks(event, screen.folder)
                    "updateChatPosition" -> {
                        val pos = event.getJSONObject("position")
                        remember(id, pos)
                        if (pos.optJSONObject("list")?.folderId() != screen.folder) return screen
                        chat.ranked(screen.folder)
                    }
                    else -> return screen
                }
            }
        }
        return storeChat(screen, changed, deferChats)
    }

    private fun storeChat(screen: Screen, changed: Chat, deferChats: Boolean): Screen {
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

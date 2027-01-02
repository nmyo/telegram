package org.nerogram.client

import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

enum class Panel { CHATS, SEARCH, SETTINGS, PROFILE }
data class Person(val id: Long, val name: String, val username: String, val bio: String = "", val rank: Int = 0, val avatar: Portrait? = null, val isBot: Boolean = false, val hasMainWebApp: Boolean = false, val canJoinGroups: Boolean = false)
enum class Auth { STARTING, PHONE, CODE, EMAIL, EMAIL_CODE, PASSWORD, READY, UNSUPPORTED, CLOSED }
internal val Auth.canEditPhone get() = this == Auth.CODE || this == Auth.EMAIL_CODE || this == Auth.EMAIL || this == Auth.PASSWORD
internal val Screen.loginPage get() = if (editingPhone) Auth.PHONE else auth
internal fun monotonicMs() = System.nanoTime() / 1_000_000L

data class LoginCode(val length: Int, val numeric: Boolean, val next: String, val deadline: Long) {
    fun secondsLeft(now: Long = monotonicMs()) = (deadline - now).coerceAtLeast(0L).let { (it + 999) / 1000 }
}

enum class ChatKind { PRIVATE, GROUP, CHANNEL, SECRET }
enum class SecretState { PENDING, READY, CLOSED }
data class Chat(val id: Long, val title: String, val preview: String, val unread: Int, val order: Long,
    val kind: ChatKind = ChatKind.PRIVATE, val pinned: Boolean = false, val supergroup: Boolean = false,
    val secretId: Int = 0, val secretState: SecretState = SecretState.PENDING, val lastDate: Int = 0, val avatar: Portrait? = null,
    val peerId: Long = 0, val markedUnread: Boolean = false, val muteOverride: Boolean? = null,
    val lastReadInbox: Long = 0, val canSend: Boolean = true, val notificationSettings: JSONObject? = null,
    val adminCanPost: Boolean = false, val canDeleteForSelf: Boolean = false,
    val canDeleteForAll: Boolean = false, val canReport: Boolean = false, val lastMessageId: Long = 0,
    val usesBotAvatar: Boolean = false, val lastReadOutbox: Long = 0, val lastOutgoing: Boolean = false)

internal val Chat.acceptsForward get() = kind != ChatKind.SECRET && canSend
internal fun Chat.canReceiveForward(source: Long) = id != source && acceptsForward

internal fun Chat.receipt(id: Long = lastMessageId, outgoing: Boolean = lastOutgoing): String = when {
    !outgoing || id <= 0 || kind == ChatKind.CHANNEL -> ""
    id <= lastReadOutbox -> "✓✓"
    else -> "✓"
}

internal fun unreadLabel(count: Int): String {
    if (count <= 0) return ""
    if (count < 1000) return count.toString()
    val unit = when {
        count >= 1_000_000_000 -> 1_000_000_000
        count >= 1_000_000 -> 1_000_000
        else -> 1000
    }
    val suffix = when (unit) { 1000 -> "K"; 1_000_000 -> "M"; else -> "B" }
    val whole = count / unit
    val tenth = count % unit / (unit / 10)
    return if (whole < 10 && tenth > 0) "$whole.$tenth$suffix" else "$whole$suffix"
}

internal fun Chat.isMuted(defaults: Set<ChatKind>) = muteOverride ?: (kind in defaults)
data class BotCommand(val text: String, val description: String)
data class BotProfile(val userId: Long, val name: String, val username: String, val description: String = "", val menuText: String = "", val menuUrl: String = "", val hasMainWebApp: Boolean = false)
enum class ButtonKind { CALLBACK, CALLBACK_PASSWORD, URL, WEB_APP, COPY, USER, UNSUPPORTED }
data class MessageButton(val text: String, val kind: ButtonKind = ButtonKind.UNSUPPORTED, val value: String = "")
data class Message(val id: Long, val text: String, val outgoing: Boolean, val date: Int, val sender: String = "", val status: String = "", val attachment: Attachment? = null, val shareable: Boolean = false,
    val editableText: Boolean = false, val replyId: Long = 0, val senderUsername: String = "",
    val links: List<MessageLink> = emptyList(), val albumId: Long = 0, val captionAbove: Boolean = false,
    val buttons: List<List<MessageButton>> = emptyList(), val forwardFrom: String = "", val pinTargetId: Long = 0,
    val selfDestruct: Boolean = false, val selfDestructTime: Int = 0, val selfDestructImmediately: Boolean = false,
    val contentOpened: Boolean = false, val senderId: Long = 0, val viaBotId: Long = 0, val sponsored: SponsoredMessage? = null,
    val unreadDivider: Boolean = false, val forwardChatId: Long = 0, val forwardMessageId: Long = 0,
    val forwardUserId: Long = 0, val edited: Boolean = false,
    val styles: List<MessageStyle> = emptyList(), val editSource: String? = null, val poll: PollBallot? = null,
    // Preserve TDLib direction only for permissions and server unread accounting.
    val forwardedByMe: Boolean = false)

internal val Message.transportOutgoing: Boolean get() = outgoing || forwardedByMe

internal val Message.alignAsSent: Boolean get() = outgoing && forwardFrom.isBlank()

internal fun Message.sameAlbum(other: Message?) = albumId != 0L && other?.albumId == albumId &&
    alignAsSent == other.alignAsSent && transportOutgoing == other.transportOutgoing

internal fun Message.senderHeading(chat: Chat): String = when {
    chat.kind == ChatKind.CHANNEL && forwardFrom.isNotBlank() -> chat.title
    transportOutgoing -> ""
    else -> sender
}

data class SponsoredMessage(val id: Long, val title: String, val text: String, val sponsorUrl: String = "", val sponsorName: String = "", val buttonText: String = "", val isRecommended: Boolean = false, val canBeReported: Boolean = false, val additionalInfo: String = "",
    val body: Message? = null, val avatar: Int = 0, val accent: Int = -1, val videoWithSound: Boolean = false)
data class SponsoredChat(val uniqueId: Long, val chatId: Long, val chat: Chat?, val sponsorInfo: String = "", val additionalInfo: String = "")
data class VideoAdvertisement(val uniqueId: Long, val title: String, val text: String, val sponsorUrl: String = "", val sponsorName: String = "", val additionalInfo: String = "", val canBeReported: Boolean = false, val minDuration: Int = 0, val maxDuration: Int = 0, val avatar: Int = 0)
data class VideoAdvertisements(val items: List<VideoAdvertisement> = emptyList(), val startDelay: Int = 5, val betweenDelay: Int = 15)
data class MessageLink(val start: Int, val end: Int, val url: String, val hidden: Boolean = false, val userId: Long = 0)
// TDLib delivers an album as individual messages, including across history pages.
internal fun List<Message>.conversationRows(): List<List<Message>> {
    val rows = mutableListOf<List<Message>>()
    var start = 0
    while (start < size) {
        var end = start + 1
        while (end < size && this[start].sameAlbum(this[end])) end++
        rows.add(subList(start, end))
        start = end
    }
    return rows
}

// Cross a neighbour's midpoint with the leading edge, even for unequal tab widths.
internal fun folderSwipePosition(index: Int, count: Int, distance: Float, width: Int): Float =
    (index - (distance / width.coerceAtLeast(1)).coerceIn(-1f, 1f)).coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat())

internal inline fun folderDropIndex(from: Int, left: Float, width: Int, count: Int, center: (Int) -> Float): Int {
    var target = from
    while (target > 0 && left < center(target - 1)) target--
    if (target == from) while (target + 1 < count && left + width > center(target + 1)) target++
    return target
}
internal fun List<ChatFolder>.inLocalOrder(saved: String?): List<ChatFolder> {
    if (saved.isNullOrEmpty()) return this
    val ids = saved.split(',').mapNotNull { it.toIntOrNull() }
    return sortedBy { ids.indexOf(it.id).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
}
internal fun Message.webLinks() = links.filter {
    it.url.startsWith("https://", true) || it.url.startsWith("http://", true)
}.distinctBy { it.url }

internal fun Message.sharedTitle(): String {
    val media = attachment ?: return text
    val caption = bubbleContent().text.trim()
    return listOf(media.name.trim(), caption).filter { it.isNotBlank() }.distinct().joinToString(" · ")
}

enum class SharedIndex(val filter: String) {
    VISUAL("searchMessagesFilterPhotoAndVideo"), DOCUMENT("searchMessagesFilterDocument"),
    MUSIC("searchMessagesFilterAudio"), VOICE("searchMessagesFilterVoiceNote"),
    ROUND("searchMessagesFilterVideoNote"), ANIMATION("searchMessagesFilterAnimation"),
    URL("searchMessagesFilterUrl")
}

enum class SharedTab(val title: String, vararg val indices: SharedIndex) {
    ALL("全部", *SharedIndex.entries.toTypedArray()),
    MEDIA("媒体", SharedIndex.VISUAL, SharedIndex.ROUND, SharedIndex.ANIMATION, SharedIndex.DOCUMENT),
    FILES("文件", SharedIndex.DOCUMENT), LINKS("链接", SharedIndex.URL),
    AUDIO("音频", SharedIndex.MUSIC, SharedIndex.VOICE, SharedIndex.DOCUMENT);
    fun accepts(m: Message, query: String): Boolean {
        val kind = m.attachment?.kind
        val included = when (this) {
            MEDIA -> kind == MediaKind.PHOTO || kind == MediaKind.VIDEO
            FILES -> kind == MediaKind.DOCUMENT || kind == MediaKind.STICKER
            AUDIO -> kind == MediaKind.AUDIO || kind == MediaKind.VOICE
            LINKS -> m.webLinks().isNotEmpty()
            ALL -> true
        }
        return included && when {
            query.isBlank() -> true
            query.startsWith("#") -> m.links.any { it.isTag && it.url.equals(query, true) }
            else -> m.text.contains(query, true) || m.attachment?.name?.contains(query, true) == true || m.sender.contains(query, true) ||
                m.links.any { it.url.contains(query, true) }
        }
    }
}

data class Device(val id: Long, val name: String, val app: String, val current: Boolean, val active: Long,
    val platform: String = "", val system: String = "", val version: String = "", val ip: String = "",
    val location: String = "", val official: Boolean = false, val deviceType: String = "")
data class ChatFolder(val id: Int, val title: String)
enum class Connection(val title: String?) {
    WAITING("等待网络…"), PROXY("正在连接代理…"), CONNECTING("连接中…"), UPDATING("刷新中…"), READY(null)
}

data class ForwardDraft(val account: Int, val source: Long, val title: String, val items: List<Message>,
    val copy: Boolean = false, val removeCaption: Boolean = false)

data class SearchHit(val chat: Chat, val message: Message)

data class Screen(
    val forwarding: ForwardDraft? = null,
    val selfId: Long = 0,
    val proxyEnabled: Boolean = false,
    val notificationCount: Int = 0,
    val activePlayback: PlaybackKey? = null,
    val playbackQueue: List<Message> = emptyList(),
    val connection: Connection = Connection.CONNECTING,
    val folders: List<ChatFolder> = emptyList(),
    val folder: Int = 0,
    val hasMoreChats: Boolean = true,
    val devices: List<Device>? = null,
    val loadingDevices: Boolean = false,
    val inactiveDays: Int = 0,
    val savingProfile: Boolean = false,
    val firstName: String = "",
    val lastName: String = "",
    val bioLoaded: Boolean = false,
    val account: Int = 1,
    val cacheBytes: Long? = null,
    val auth: Auth = Auth.STARTING,
    val hint: String = "",
    val phone: String = "",
    val loginCode: LoginCode? = null,
    val editingPhone: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val chats: List<Chat> = emptyList(),
    val mutedScopes: Set<ChatKind> = emptySet(),
    val selected: Chat? = null,
    val conversationId: Long = 0,
    val typing: Map<Long, String> = emptyMap(),
    val sponsoredMessages: List<SponsoredMessage> = emptyList(),
    val sponsoredMessagesBetween: Int = 0,
    val sponsoredAtLatest: Boolean = true,
    val unreadAnchor: Long = 0,
    val unreadCount: Int = 0,
    val sponsoredChats: List<SponsoredChat> = emptyList(),
    val pinnedMessages: List<Message> = emptyList(),
    val jumpTarget: Long = 0,
    val botCommands: List<BotCommand> = emptyList(),
    val bot: BotProfile? = null,
    val peer: Person? = null,
    val shared: Map<Long, Message> = emptyMap(),
    val messages: List<Message> = emptyList(), // oldest first
    val loadingHistory: Boolean = false,
    val hasOlder: Boolean = true,
    val sending: Boolean = false,
    val sentCount: Long = 0,
    val panel: Panel = Panel.CHATS,
    val people: List<Person> = emptyList(),
    val results: List<Chat> = emptyList(),
    val personalResults: Int = 0,
    val messageResults: List<SearchHit> = emptyList(),
    val messageOffset: String = "",
    val searchingMessages: Boolean = false,
    val profile: Person? = null,
    val ownAvatar: Portrait? = null,
    val memberCount: Int = 0, val onlineCount: Int = 0,
    val query: String = "",
    val searching: Boolean = false,
    val previews: Boolean = true,
    val savedGifs: List<SavedGif> = emptyList(),
    val stickers: List<FavoriteSticker> = emptyList(),
    val timestamps: Boolean = true
)
interface Client {
    val state: StateFlow<Screen>
    fun authenticate(value: String)
    fun resendCode()
    fun loadChats()
    fun selectFolder(id: Int)
    fun muteFolder(account: Int, id: Int)
    fun open(chat: Chat, jump: Long = 0)
    fun online(online: Boolean)
    fun typing(chatId: Long)
    fun openContent(chatId: Long, messageId: Long)
    fun clickSponsored(chatId: Long, messageId: Long, isMedia: Boolean = false, fullscreen: Boolean = false)
    fun viewSponsored(chatId: Long, messageId: Long)
    fun viewSponsoredChat(uniqueId: Long)
    fun openSponsoredChat(uniqueId: Long, chatId: Long)
    fun reportAd(kind: Int, chatId: Long, messageId: Long, uniqueId: Long, optionId: String, done: (org.json.JSONObject) -> Unit)
    fun videoAds(chatId: Long, messageId: Long, done: (VideoAdvertisements) -> Unit)
    fun viewVideoAd(uniqueId: Long)
    fun clickVideoAd(uniqueId: Long, url: String)
    fun viewed(account: Int, conversationId: Long, chatId: Long, ids: List<Long>)
    fun openMention(chatId: Long, link: MessageLink)
    fun sendCommand(account: Int, conversationId: Long, chatId: Long, command: String)
    fun callbackQuery(account: Int, conversationId: Long, chatId: Long, messageId: Long, data: String,
        password: String? = null, answer: (String, Boolean, String?) -> Unit = { _, _, _ -> })
    fun back()
    fun loadOlder()
    fun jumpToMessage(chatId: Long, messageId: Long)
    fun jumpToPlayback(key: PlaybackKey)
    fun clearJumpTarget()
    fun send(text: String, failed: () -> Unit)
    fun sendFiles(account: Int, conversation: Long, chatId: Long, files: List<OutgoingFile>, caption: String)
    fun loadSavedGifs()
    fun sendGif(chatId: Long, gif: SavedGif)
    fun loadStickers()
    fun sendSticker(chatId: Long, sticker: FavoriteSticker)
    fun playback(key: PlaybackKey?)
    suspend fun mediaRange(key: PlaybackKey, offset: Long, limit: Int): MediaRange?
    suspend fun resolve(account: Int, fileId: Int, priority: Int): String?
    fun download(fileId: Int)
    fun dismissError()
    fun showPanel(panel: Panel)
    fun search(query: String)
    fun moreSearchMessages()
    fun loadShared(account: Int, conversation: Long, chatId: Long, index: SharedIndex, done: (Boolean) -> Unit)
    fun searchChatMessages(chatId: Long, query: String, fromMessageId: Long, done: (List<Message>, Long) -> Unit)
    fun openForward(chatId: Long, messageId: Long, userId: Long)
    fun clearHistory(chat: Chat, revoke: Boolean = false)
    fun deleteChat(chat: Chat, block: Boolean)
    fun messageLink(chatId: Long, messageId: Long, done: (String?) -> Unit)
    fun reportChat(chatId: Long, messageIds: List<Long>, optionId: String, text: String, done: (JSONObject) -> Unit)
    fun openBotWebApp(chatId: Long, botUserId: Long, url: String, done: (Long, String) -> Unit) { done(0L, url) }
    fun closeWebApp(launchId: Long) {}
    fun muteChat(chat: Chat, muted: Boolean, seconds: Int = Int.MAX_VALUE) {}
    fun markChatRead(chat: Chat) {}
    fun markChatUnread(chat: Chat) {}
    fun startSecret(person: Person)
    fun closeSecret(chatId: Long)
    fun preferences(previews: Boolean, timestamps: Boolean)
    fun groupInfo(chatId: Long, done: (ProfileInfo) -> Unit)
    fun profileList(chatId: Long, kind: ProfileList, done: (List<ProfileEntry>, String?) -> Unit)
    fun profileChange(chatId: Long, change: ProfileChange, done: (String?) -> Unit)
    fun membership(chatId: Long, join: Boolean)
    fun pin(chatId: Long, pinned: Boolean)
    fun pinMessage(chatId: Long, messageId: Long, pinned: Boolean)
    fun reply(chatId: Long, messageId: Long, text: String)
    fun forwardChats(folder: Int, term: String, done: (List<Chat>) -> Unit)
    fun prepareForward(account: Int, conversation: Long, ids: List<Long>, target: Long)
    fun changeForward(draft: ForwardDraft, next: ForwardDraft?, target: Long)
    fun sendForward(draft: ForwardDraft, comment: String, accepted: () -> Unit)
    fun forwardToMany(chatId: Long, conversation: Long, ids: List<Long>, targets: Set<Long>)
    fun edit(chatId: Long, messageId: Long, text: String)
    fun delete(chatId: Long, messageId: Long)
    fun selectedAction(chatId: Long, conversation: Long, ids: List<Long>, target: Long?)
    fun vote(chatId: Long, messageId: Long, ballot: PollBallot, choices: List<Int>)
    fun sponsorLink(url: String, fallback: () -> Unit)
    fun switchAccount(account: Int)
    fun proxy(account: Int, query: org.json.JSONObject, done: (org.json.JSONObject) -> Unit)
    fun setting(account: Int, query: org.json.JSONObject, done: (org.json.JSONObject) -> Unit)
    fun devices()
    fun terminate(device: Device)
    fun changeName(first: String, last: String)
    fun changeUsername(name: String)
    fun ownStories(account: Int, archived: Boolean, from: Int, done: (JSONObject) -> Unit)
    fun changeAvatar(path: String)
    fun changeBio(bio: String)
    fun cacheLimit(gib: Int)
    fun storage(clear: Boolean)
    fun logout()
}

package org.nerogram.client

import kotlinx.coroutines.flow.StateFlow

enum class Panel { CHATS, CONTACTS, SEARCH, SETTINGS }
data class Person(val id: Long, val name: String, val username: String, val bio: String = "", val rank: Int = 0)
enum class Auth { STARTING, PHONE, CODE, EMAIL, EMAIL_CODE, PASSWORD, READY, UNSUPPORTED, CLOSED }
enum class ChatKind { PRIVATE, GROUP, CHANNEL, SECRET }
enum class SecretState { PENDING, READY, CLOSED }
data class Chat(val id: Long, val title: String, val preview: String, val unread: Int, val order: Long,
    val kind: ChatKind = ChatKind.PRIVATE, val pinned: Boolean = false, val supergroup: Boolean = false,
    val secretId: Int = 0, val secretState: SecretState = SecretState.PENDING)
data class Message(val id: Long, val text: String, val outgoing: Boolean, val date: Int, val sender: String = "", val status: String = "", val attachment: Attachment? = null, val shareable: Boolean = false,
    val editableText: Boolean = false, val replyId: Long = 0, val senderUsername: String = "")
data class Device(val id: Long, val name: String, val app: String, val current: Boolean, val active: Long)
data class Screen(
    val call: PhoneCall? = null,
    val devices: List<Device>? = null,
    val loadingDevices: Boolean = false,
    val savingProfile: Boolean = false,
    val firstName: String = "",
    val lastName: String = "",
    val bioLoaded: Boolean = false,
    val account: Int = 1,
    val notifications: Boolean = false,
    val cacheBytes: Long? = null,
    val auth: Auth = Auth.STARTING,
    val hint: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val chats: List<Chat> = emptyList(),
    val selected: Chat? = null,
    val messages: List<Message> = emptyList(), // oldest first
    val loadingHistory: Boolean = false,
    val hasOlder: Boolean = true,
    val sending: Boolean = false,
    val sentCount: Long = 0,
    val panel: Panel = Panel.CHATS,
    val people: List<Person> = emptyList(),
    val results: List<Chat> = emptyList(),
    val profile: Person? = null,
    val query: String = "",
    val searching: Boolean = false,
    val previews: Boolean = true,
    val stickers: List<FavoriteSticker> = emptyList(),
    val timestamps: Boolean = true
)
interface Client {
    val state: StateFlow<Screen>
    fun authenticate(value: String)
    fun loadChats()
    fun open(chat: Chat)
    fun back()
    fun loadOlder()
    fun send(text: String)
    fun sendFile(chatId: Long, kind: MediaKind, path: String, width: Int, height: Int, duration: Int)
    fun loadStickers()
    fun sendSticker(chatId: Long, sticker: FavoriteSticker)
    fun download(fileId: Int)
    fun dismissError()
    fun showPanel(panel: Panel)
    fun search(query: String)
    fun openPerson(person: Person)
    fun startSecret(person: Person)
    fun closeSecret(chatId: Long)
    fun preferences(previews: Boolean, timestamps: Boolean)
    fun membership(chatId: Long, join: Boolean)
    fun pin(chatId: Long, pinned: Boolean)
    fun reply(chatId: Long, messageId: Long, text: String)
    fun forward(chatId: Long, messageId: Long, targetId: Long)
    fun edit(chatId: Long, messageId: Long, text: String)
    fun delete(chatId: Long, messageId: Long)
    fun switchAccount(account: Int)
    fun notifications(enabled: Boolean)
    fun dial(userId: Long, video: Boolean, versions: List<String>, maxLayer: Int)
    fun accept(id: Int, versions: List<String>, maxLayer: Int)
    fun hangup(id: Int, duration: Int, relay: Long, failed: Boolean)
    fun signal(id: Int, data: ByteArray)
    fun consumeSignals(id: Int, through: Long)
    fun devices()
    fun terminate(device: Device)
    fun changeName(first: String, last: String)
    fun changeBio(bio: String)
    fun storage(clear: Boolean)
    fun logout()
}

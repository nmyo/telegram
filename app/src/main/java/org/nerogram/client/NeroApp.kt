package org.nerogram.client

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.JsonClient
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class NeroApp : Application() {
    internal val mihomo by lazy { Mihomo(this) }
    internal val appLock by lazy { AppLock(this) }
    internal val network by lazy { NetworkMonitor(this) }
    internal val transfers by lazy { Transfers(this) }
    internal fun foreground() {
        network.foreground()
        notices.start()
        transfers.retry()
    }
    internal val notices by lazy { Notices(this) }
    lateinit var client: Client
        private set

    private var startedActivities = 0

    override fun onCreate() {
        super.onCreate()
        network.observe()
        notices.observeBattery()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (startedActivities++ == 0) client.online(true)
            }
            override fun onActivityStopped(activity: Activity) {
                if (startedActivities > 0 && --startedActivities == 0) {
                    if (!activity.isChangingConfigurations) appLock.background()
                    client.online(false)
                }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        val prefs = getSharedPreferences("display", MODE_PRIVATE)
        if (!prefs.contains("accountIndex")) {
            val edit = prefs.edit()
            for (slot in 1..3) {
                val dir = noBackupFilesDir.resolve(if (slot == 1) "td" else "td-$slot")
                if (!dir.list().isNullOrEmpty()) edit.putString("identity-$slot", AccountInfo(slot, "恢复已有账号", "", "").encode())
            }
            edit.putBoolean("accountIndex", true).apply()
        }
        client = TdClient(prefs, notices, network, transfers, filesDir, mihomo) { account ->
            val suffix = if (account == 1) "" else "-$account"
            val credentials = telegramCredentials(BuildConfig.APP_KEY, BuildConfig.APP_IV, BuildConfig.APP_DATA)
            td("setTdlibParameters",
                "database_directory" to noBackupFilesDir.resolve("td$suffix").absolutePath,
                "files_directory" to filesDir.resolve("media$suffix").absolutePath,
                "use_file_database" to true, "use_chat_info_database" to true,
                "use_message_database" to true, "use_secret_chats" to true,
                "api_id" to credentials.id, "api_hash" to credentials.hash,
                "system_language_code" to Locale.getDefault().language.ifBlank { "en" },
                "device_model" to "Nerogram", "system_version" to Build.VERSION.RELEASE,
                "application_version" to BuildConfig.VERSION_NAME)
        }
    }
}

// One owner for TDLib's process-wide receive queue. All session mutations are serialized here.
private class TdClient(private val prefs: android.content.SharedPreferences, private val notices: Notices, private val network: NetworkMonitor, private val transfers: Transfers, private val filesDir: java.io.File, private val mihomo: Mihomo, parameters: (Int) -> JSONObject) : Client {
    private val screens = MutableStateFlow(Screen())
    override val state = screens.asStateFlow()
    private val actions = ConcurrentLinkedQueue<Session.() -> Unit>()
    private val chatsQueued = AtomicBoolean(false)
    private val olderQueued = AtomicBoolean(false)
    private fun clearActions() {
        actions.clear()
        chatsQueued.set(false)
        olderQueued.set(false)
    }

    init {
        thread(name = "nerogram-tdlib", isDaemon = true) {
            try {
                JsonClient.execute(td("setLogVerbosityLevel", "new_verbosity_level" to 0).toString())
                var account = prefs.getInt("account", 1).coerceIn(1, 3)
                do {
                    mihomo.switch(account)
                    val id = JsonClient.createClientId()
                    val session = Session({ parameters(account) }) { JsonClient.send(id, it.toString()) }
                    session.parseMarkdown = { source ->
                        JsonClient.execute(td("parseMarkdown", "text" to source).toString())
                            ?.let { JSONObject(it) }?.takeIf { it.type == "formattedText" } ?: source
                    }
                    session.configure(account)
                    session.downloadActivity = transfers::downloads
                    session.otherCache = {
                        (1..3).filter { it != account }.sumOf { slot ->
                            val dir = filesDir.resolve(if (slot == 1) "media" else "media-$slot")
                            dir.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }
                                .filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }.sumOf { it.length() }
                        }
                    }
                    session.cacheLimit(prefs.getInt("appCacheLimitGiB", 0))
                    session.identity = { info ->
                        val key = "identity-$account"
                        if (session.screen.ownAvatar == null) prefs.edit().remove("portrait-$account").apply()
                        val value = info.encode()
                        if (prefs.getString(key, null) != value) prefs.edit().putString(key, value).apply()
                    }
                    session.preferences(prefs.getBoolean("previews", true), prefs.getBoolean("timestamps", true))
                    var lastLink: Link? = null
                    session.start()
                    while (session.screen.auth != Auth.CLOSED) {
                        while (session.nextAccount == null) (actions.poll() ?: break).invoke(session)
                        session.checkLoginTimeout()
                        if (session.nextAccount == null && !session.loggingOut && session.screen.auth != Auth.STARTING) {
                            val link = network.route
                            if (link != lastLink) {
                                JsonClient.send(id, link.query().toString())
                                lastLink = link
                            }
                        }
                        screens.value = session.screen
                        // Bound bursts so input is serviced even during a large initial sync.
                        for (index in 0 until 32) {
                            if (actions.isNotEmpty() && session.nextAccount == null) break
                            val wait = if (index != 0) 0.0 else if (notices.visible && !notices.powerSaving) 0.016 else 0.1
                            val raw = JsonClient.receive(wait) ?: break
                            val update = JSONObject(raw)
                            if (update.optInt("@client_id") == id) {
                                session.receive(update, deferChats = true)
                                if (update.type == "updateAuthorizationState" && session.nextAccount == null) {
                                    val key = "identity-$account"
                                    when (session.screen.auth) {
                                        Auth.READY -> if (!prefs.contains(key)) prefs.edit().putString(key, "{}").apply()
                                        Auth.PHONE -> prefs.edit().remove(key).remove("portrait-$account").apply()
                                        else -> if (session.loggingOut) prefs.edit().remove(key).remove("portrait-$account").apply()
                                    }
                                }
                                if (session.screen.auth == Auth.CLOSED) break
                                if (session.screen.auth == Auth.READY) notices.update(update, session.screen.selected?.id)
                            }
                        }
                        session.flushChats()
                        session.trimCache()
                    }
                    transfers.endSession()
                    mihomo.switch(0, session.loggingOut)
                    clearActions()
                    val next = session.nextAccount ?: if (session.loggingOut) prefs.accounts().firstOrNull()?.slot else null
                    if (next != null) {
                        account = next
                        prefs.edit().putInt("account", account).apply()
                    }
                    screens.value = Screen(account = account)
                } while (session.loggingOut || session.nextAccount != null)
                screens.value = Screen(auth = Auth.CLOSED)
            } catch (_: LinkageError) {
                screens.value = Screen(auth = Auth.CLOSED, error = "无法加载 TDLib")
            } catch (_: Exception) {
                screens.value = Screen(auth = Auth.CLOSED, error = "连接已停止，请重新启动应用")
            } finally {
                mihomo.switch(0)
                transfers.endSession()
            }
        }
    }

    override fun authenticate(value: String) {
        val expected = state.value
        actions.add {
            if (screen.account == expected.account && screen.loginPage == expected.loginPage &&
                screen.loginCode == expected.loginCode) authenticate(value)
        }
    }
    override fun muteFolder(account: Int, id: Int) { actions.add { muteFolder(account, id) } }
    override fun selectFolder(id: Int) { actions.add { selectFolder(id) } }
    override fun loadChats() {
        if (!chatsQueued.compareAndSet(false, true)) return
        actions.add {
            chatsQueued.set(false)
            loadChats()
        }
    }
    override fun openMention(chatId: Long, link: MessageLink) { actions.add { openMention(chatId, link) } }
    override fun open(chat: Chat, jump: Long) { actions.add { open(chat, jump) } }
    override fun online(online: Boolean) { actions.add { online(online) } }
    override fun typing(chatId: Long) { actions.add { typing(chatId) } }
    override fun openContent(chatId: Long, messageId: Long) { actions.add { openContent(chatId, messageId) } }
    override fun clickSponsored(chatId: Long, messageId: Long, isMedia: Boolean, fullscreen: Boolean) {
        actions.add { clickSponsored(chatId, messageId, isMedia, fullscreen) }
    }
    override fun viewSponsored(chatId: Long, messageId: Long) { actions.add { viewSponsored(chatId, messageId) } }
    override fun viewSponsoredChat(uniqueId: Long) { actions.add { viewSponsoredChat(uniqueId) } }
    override fun openSponsoredChat(uniqueId: Long, chatId: Long) { actions.add { openSponsoredChat(uniqueId, chatId) } }
    override fun reportAd(kind: Int, chatId: Long, messageId: Long, uniqueId: Long, optionId: String, done: (JSONObject) -> Unit) {
        actions.add { reportAd(kind, chatId, messageId, uniqueId, optionId, done) }
    }
    override fun videoAds(chatId: Long, messageId: Long, done: (VideoAdvertisements) -> Unit) {
        actions.add { videoAds(chatId, messageId, done) }
    }
    override fun viewVideoAd(uniqueId: Long) { actions.add { viewVideoAd(uniqueId) } }
    override fun clickVideoAd(uniqueId: Long, url: String) { actions.add { clickVideoAd(uniqueId, url) } }
    override fun resendCode() { actions.add { resendCode() } }
    override fun viewed(account: Int, conversationId: Long, chatId: Long, ids: List<Long>) {
        actions.add { viewed(account, conversationId, chatId, ids) }
    }
    override fun back() { actions.add { back() } }
    override fun loadOlder() {
        if (!olderQueued.compareAndSet(false, true)) return
        actions.add {
            olderQueued.set(false)
            loadOlder()
        }
    }
    override fun jumpToPlayback(key: PlaybackKey) { actions.add { jumpToPlayback(key) } }
    override fun jumpToMessage(chatId: Long, messageId: Long) { actions.add { jumpToMessage(chatId, messageId) } }
    override fun clearJumpTarget() { actions.add { clearJumpTarget() } }
    override fun sendCommand(account: Int, conversationId: Long, chatId: Long, command: String) {
        actions.add { sendCommand(account, conversationId, chatId, command) }
    }
    override fun callbackQuery(account: Int, conversationId: Long, chatId: Long, messageId: Long, data: String,
        password: String?, answer: (String, Boolean, String?) -> Unit) {
        actions.add { callbackQuery(account, conversationId, chatId, messageId, data, password, answer) }
    }
    override fun send(text: String, failed: () -> Unit) {
        val source = state.value
        val account = source.account
        val conversation = source.conversationId
        val chat = source.selected?.id
        actions.add {
            if (screen.account == account && screen.conversationId == conversation &&
                screen.selected?.id == chat) send(text, failed) else failed()
        }
    }
    override fun sendFiles(account: Int, conversation: Long, chatId: Long, files: List<OutgoingFile>, caption: String) {
        actions.add { sendFiles(account, conversation, chatId, files, caption) }
    }
    override fun loadSavedGifs() { actions.add { loadSavedGifs() } }
    override fun sendGif(chatId: Long, gif: SavedGif) { actions.add { sendGif(chatId, gif) } }
    override fun loadStickers() { actions.add { loadStickers() } }
    override fun sendSticker(chatId: Long, sticker: FavoriteSticker) { actions.add { sendSticker(chatId, sticker) } }
    override fun playback(key: PlaybackKey?) { actions.add { playback(key) } }
    override suspend fun mediaRange(key: PlaybackKey, offset: Long, limit: Int): MediaRange? {
        val pending = kotlinx.coroutines.CompletableDeferred<MediaRange?>()
        actions.add { mediaRange(key, offset, limit, pending) }
        return try { kotlinx.coroutines.withTimeoutOrNull(30000L) { pending.await() } } finally { pending.cancel() }
    }
    override suspend fun resolve(account: Int, fileId: Int, priority: Int): String? {
        val result = kotlinx.coroutines.CompletableDeferred<String?>(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job])
        actions.add { resolve(account, fileId, priority, result) }
        return try { kotlinx.coroutines.withTimeoutOrNull(60000L) { result.await() } } finally { result.cancel() }
    }
    override fun download(fileId: Int) { actions.add { download(fileId) } }
    override fun dismissError() { actions.add { dismissError() } }
    override fun showPanel(panel: Panel) { actions.add { showPanel(panel) } }
    override fun moreSearchMessages() { actions.add { moreSearchMessages() } }
    override fun search(query: String) { actions.add { search(query) } }
    override fun loadShared(account: Int, conversation: Long, chatId: Long, index: SharedIndex, done: (Boolean) -> Unit) {
        actions.add { loadShared(account, conversation, chatId, index, done) }
    }
    override fun searchChatMessages(chatId: Long, query: String, fromMessageId: Long, done: (List<Message>, Long) -> Unit) {
        actions.add { searchChatMessages(chatId, query, fromMessageId, done) }
    }
    override fun startSecret(person: Person) { actions.add { startSecret(person) } }
    override fun closeSecret(chatId: Long) { actions.add { closeSecret(chatId) } }
    override fun openForward(chatId: Long, messageId: Long, userId: Long) { actions.add { openForward(chatId, messageId, userId) } }
    override fun clearHistory(chat: Chat, revoke: Boolean) { actions.add { clearHistory(chat, revoke) } }
    override fun deleteChat(chat: Chat, block: Boolean) { actions.add { deleteChat(chat, block) } }
    override fun messageLink(chatId: Long, messageId: Long, done: (String?) -> Unit) {
        actions.add { messageLink(chatId, messageId, done) }
    }
    override fun reportChat(chatId: Long, messageIds: List<Long>, optionId: String, text: String, done: (JSONObject) -> Unit) { actions.add { reportChat(chatId, messageIds, optionId, text, done) } }
    override fun openBotWebApp(chatId: Long, botUserId: Long, url: String, done: (Long, String) -> Unit) {
        actions.add { openBotWebApp(chatId, botUserId, url, done) }
    }
    override fun closeWebApp(launchId: Long) { actions.add { closeWebApp(launchId) } }
    override fun muteChat(chat: Chat, muted: Boolean, seconds: Int) { actions.add { muteChat(chat, muted, seconds) } }
    override fun markChatRead(chat: Chat) { actions.add { markChatRead(chat) } }
    override fun markChatUnread(chat: Chat) { actions.add { markChatUnread(chat) } }
    override fun preferences(previews: Boolean, timestamps: Boolean) {
        prefs.edit().putBoolean("previews", previews).putBoolean("timestamps", timestamps).apply()
        actions.add { preferences(previews, timestamps) }
    }
    override fun groupInfo(chatId: Long, done: (ProfileInfo) -> Unit) { actions.add { groupInfo(chatId, done) } }
    override fun profileList(chatId: Long, kind: ProfileList, done: (List<ProfileEntry>, String?) -> Unit) {
        actions.add { profileList(chatId, kind, done) }
    }
    override fun profileChange(chatId: Long, change: ProfileChange, done: (String?) -> Unit) {
        actions.add { profileChange(chatId, change, done) }
    }
    override fun membership(chatId: Long, join: Boolean) { actions.add { membership(chatId, join) } }
    override fun pin(chatId: Long, pinned: Boolean) { actions.add { pin(chatId, pinned) } }
    override fun pinMessage(chatId: Long, messageId: Long, pinned: Boolean) { actions.add { pinMessage(chatId, messageId, pinned) } }
    override fun reply(chatId: Long, messageId: Long, text: String) { actions.add { reply(chatId, messageId, text) } }
    override fun forwardChats(folder: Int, term: String, done: (List<Chat>) -> Unit) {
        actions.add { forwardChats(folder, term, done) }
    }
    override fun prepareForward(account: Int, conversation: Long, ids: List<Long>, target: Long) {
        actions.add { prepareForward(account, conversation, ids, target) }
    }
    override fun changeForward(draft: ForwardDraft, next: ForwardDraft?, target: Long) {
        actions.add { changeForward(draft, next, target) }
    }
    override fun sendForward(draft: ForwardDraft, comment: String, accepted: () -> Unit) {
        actions.add { sendForward(draft, comment, accepted) }
    }
    override fun forwardToMany(chatId: Long, conversation: Long, ids: List<Long>, targets: Set<Long>) {
        actions.add { forwardToMany(chatId, conversation, ids, targets) }
    }
    override fun edit(chatId: Long, messageId: Long, text: String) { actions.add { edit(chatId, messageId, text) } }
    override fun selectedAction(chatId: Long, conversation: Long, ids: List<Long>, target: Long?) {
        actions.add { selectedAction(chatId, conversation, ids, target) }
    }
    override fun vote(chatId: Long, messageId: Long, ballot: PollBallot, choices: List<Int>) {
        actions.add { vote(chatId, messageId, ballot, choices) }
    }
    override fun sponsorLink(url: String, fallback: () -> Unit) { actions.add { sponsorLink(url, fallback) } }
    override fun delete(chatId: Long, messageId: Long) { actions.add { delete(chatId, messageId) } }
    override fun switchAccount(account: Int) { actions.add { switchAccount(account) } }
    override fun proxy(account: Int, query: JSONObject, done: (JSONObject) -> Unit) {
        actions.add { proxy(account, query, done) }
    }
    override fun setting(account: Int, query: JSONObject, done: (JSONObject) -> Unit) {
        actions.add { setting(account, query, done) }
    }
    override fun devices() { actions.add { devices() } }
    override fun terminate(device: Device) { actions.add { terminate(device) } }
    override fun changeName(first: String, last: String) { actions.add { changeName(first, last) } }
    override fun changeUsername(name: String) { actions.add { changeUsername(name) } }
    override fun ownStories(account: Int, archived: Boolean, from: Int, done: (org.json.JSONObject) -> Unit) {
        actions.add { ownStories(account, archived, from, done) }
    }
    override fun changeAvatar(path: String) { actions.add { changeAvatar(path) } }
    override fun changeBio(bio: String) { actions.add { changeBio(bio) } }
    override fun cacheLimit(gib: Int) { actions.add { cacheLimit(gib) } }
    override fun storage(clear: Boolean) { actions.add { storage(clear) } }
    override fun logout() {
        actions.add {
            if (screen.auth == Auth.READY || screen.auth == Auth.UNSUPPORTED) {
                logout()
            }
        }
    }
}

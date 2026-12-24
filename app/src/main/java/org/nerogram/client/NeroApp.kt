package org.nerogram.client

import android.app.Application
import android.app.NotificationManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.JsonClient
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread

class NeroApp : Application() {
    internal val notices by lazy { Notices(this) }
    lateinit var client: Client
        private set

    internal fun pushToken(token: String) = (client as TdClient).pushToken(token)
    internal fun pushMessage(payload: String) = (client as TdClient).pushMessage(payload)

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        client = TdClient(getSharedPreferences("display", MODE_PRIVATE), notices, {
            manager?.areNotificationsEnabled() == true &&
                manager.getNotificationChannel("incoming")?.importance != NotificationManager.IMPORTANCE_NONE
        }) { account ->
            val suffix = if (account == 1) "" else "-$account"
            td("setTdlibParameters",
                "database_directory" to noBackupFilesDir.resolve("td$suffix").absolutePath,
                "files_directory" to filesDir.resolve("media$suffix").absolutePath,
                "use_file_database" to true, "use_chat_info_database" to true,
                "use_message_database" to true, "use_secret_chats" to true,
                "api_id" to BuildConfig.API_ID, "api_hash" to BuildConfig.API_HASH,
                "system_language_code" to Locale.getDefault().language.ifBlank { "en" },
                "device_model" to Build.MODEL, "system_version" to Build.VERSION.RELEASE,
                "application_version" to BuildConfig.VERSION_NAME)
        }
    }
}

// One owner for TDLib's process-wide receive queue. All session mutations are serialized here.
private class TdClient(private val prefs: android.content.SharedPreferences, private val notices: Notices, private val allowed: () -> Boolean, parameters: (Int) -> JSONObject) : Client {
    private val screens = MutableStateFlow(Screen())
    override val state = screens.asStateFlow()
    private val actions = ConcurrentLinkedQueue<Session.() -> Unit>()

    init {
        thread(name = "nerogram-tdlib", isDaemon = true) {
            try {
                JsonClient.execute(td("setLogVerbosityLevel", "new_verbosity_level" to 0).toString())
                var account = prefs.getInt("account", 1).coerceIn(1, 3)
                do {
                    val id = JsonClient.createClientId()
                    val session = Session({ parameters(account) }) { JsonClient.send(id, it.toString()) }
                    if (PushProvider.configured) session.setupPush(allowed) { callback ->
                        PushProvider.token { token -> actions.add { if (this === session) callback(token) } }
                    }
                    session.configure(account, prefs.getBoolean("notify-$account", false))
                    session.preferences(prefs.getBoolean("previews", true), prefs.getBoolean("timestamps", true))
                    session.start()
                    while (session.screen.auth != Auth.CLOSED) {
                        while (session.nextAccount == null) (actions.poll() ?: break).invoke(session)
                        screens.value = session.screen
                        // Bound bursts so input is serviced even during a large initial sync.
                        for (index in 0 until 32) {
                            val raw = JsonClient.receive(if (index == 0) 0.1 else 0.0) ?: break
                            val update = JSONObject(raw)
                            if (update.optInt("@client_id") == id) {
                                session.receive(update)
                                if (update.optJSONObject("authorization_state")?.type == "authorizationStateLoggingOut") {
                                    prefs.edit().putBoolean("notify-$account", false).apply()
                                    notices.clear()
                                }
                                if (session.screen.auth == Auth.CLOSED) break
                                if (session.screen.notifications && session.screen.auth == Auth.READY)
                                    notices.update(update.forNotices())
                            }
                        }
                    }
                    MediaProvider.clear()
                    actions.clear()
                    notices.clear()
                    val next = session.nextAccount
                    if (next != null) {
                        account = next
                        prefs.edit().putInt("account", account).apply()
                    }
                    screens.value = Screen(account = account)
                } while (session.loggingOut || session.nextAccount != null)
                screens.value = Screen(auth = Auth.CLOSED)
            } catch (_: LinkageError) {
                screens.value = Screen(auth = Auth.CLOSED, error = "无法加载 ARM64 TDLib")
            } catch (_: Exception) {
                screens.value = Screen(auth = Auth.CLOSED, error = "连接已停止，请重新启动应用")
            }
        }
    }

    fun pushToken(token: String) {
        actions.add { if (screen.notifications && screen.auth == Auth.READY) push?.register(token) }
    }

    fun pushMessage(payload: String) {
        val account = prefs.getInt("account", 1)
        if (!prefs.getBoolean("notify-$account", false) || !allowed()) return
        val done = CountDownLatch(1)
        actions.add {
            val subscription = push
            val id = if (screen.account == account && screen.notifications && subscription != null &&
                screen.auth in listOf(Auth.STARTING, Auth.READY) && !loggingOut && allowed()) {
                JsonClient.execute(td("getPushReceiverId", "payload" to payload).toString())
                    ?.let { JSONObject(it).receiverId() }
            } else null
            if (id == null || subscription == null) done.countDown()
            else subscription.receive(id, payload) { done.countDown() }
        }
        // Keep the FCM worker alive during cold start, never block the TDLib or UI thread.
        done.await(8, TimeUnit.SECONDS)
    }

    override fun authenticate(value: String) { actions.add { authenticate(value) } }
    override fun loadChats() { actions.add { loadChats() } }
    override fun open(chat: Chat) { actions.add { open(chat) } }
    override fun back() { actions.add { back() } }
    override fun loadOlder() { actions.add { loadOlder() } }
    override fun send(text: String) { actions.add { send(text) } }
    override fun sendFile(chatId: Long, kind: MediaKind, path: String, width: Int, height: Int, duration: Int) { actions.add { sendFile(chatId, kind, path, width, height, duration) } }
    override fun loadStickers() { actions.add { loadStickers() } }
    override fun sendSticker(chatId: Long, sticker: FavoriteSticker) { actions.add { sendSticker(chatId, sticker) } }
    override fun download(fileId: Int) { actions.add { download(fileId) } }
    override fun dismissError() { actions.add { dismissError() } }
    override fun showPanel(panel: Panel) { actions.add { showPanel(panel) } }
    override fun search(query: String) { actions.add { search(query) } }
    override fun startSecret(person: Person) { actions.add { startSecret(person) } }
    override fun closeSecret(chatId: Long) { actions.add { closeSecret(chatId) } }
    override fun openPerson(person: Person) { actions.add { openPerson(person) } }
    override fun preferences(previews: Boolean, timestamps: Boolean) {
        prefs.edit().putBoolean("previews", previews).putBoolean("timestamps", timestamps).apply()
        actions.add { preferences(previews, timestamps) }
    }
    override fun membership(chatId: Long, join: Boolean) { actions.add { membership(chatId, join) } }
    override fun pin(chatId: Long, pinned: Boolean) { actions.add { pin(chatId, pinned) } }
    override fun reply(chatId: Long, messageId: Long, text: String) { actions.add { reply(chatId, messageId, text) } }
    override fun forward(chatId: Long, messageId: Long, targetId: Long) { actions.add { forward(chatId, messageId, targetId) } }
    override fun edit(chatId: Long, messageId: Long, text: String) { actions.add { edit(chatId, messageId, text) } }
    override fun delete(chatId: Long, messageId: Long) { actions.add { delete(chatId, messageId) } }
    override fun switchAccount(account: Int) { actions.add { switchAccount(account) } }
    override fun dial(userId: Long, video: Boolean, versions: List<String>, maxLayer: Int) {
        actions.add { calls.dial(userId, video, versions, maxLayer) }
    }
    override fun accept(id: Int, versions: List<String>, maxLayer: Int) {
        actions.add { calls.accept(id, versions, maxLayer) }
    }
    override fun hangup(id: Int, duration: Int, relay: Long, failed: Boolean) {
        actions.add { calls.hangup(id, duration, relay, failed) }
    }
    override fun signal(id: Int, data: ByteArray) { actions.add { calls.signal(id, data) } }
    override fun consumeSignals(id: Int, through: Long) { actions.add { calls.consume(id, through) } }
    override fun devices() { actions.add { devices() } }
    override fun terminate(device: Device) { actions.add { terminate(device) } }
    override fun changeName(first: String, last: String) { actions.add { changeName(first, last) } }
    override fun changeBio(bio: String) { actions.add { changeBio(bio) } }
    override fun storage(clear: Boolean) { actions.add { storage(clear) } }
    override fun notifications(enabled: Boolean) {
        actions.add {
            if (screen.auth == Auth.READY) {
                notifications(enabled)
                prefs.edit().putBoolean("notify-${screen.account}", enabled).apply()
                if (!enabled) notices.clear()
            }
        }
    }
    override fun logout() {
        actions.add {
            if (!calls.busy && (screen.auth == Auth.READY || screen.auth == Auth.UNSUPPORTED)) {
                prefs.edit().putBoolean("notify-${screen.account}", false).apply()
                notices.clear()
                logout()
            }
        }
    }
}

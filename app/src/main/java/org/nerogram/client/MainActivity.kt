package org.nerogram.client

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import org.nerogram.client.ui.MainMemory
import org.nerogram.client.ui.MainStateViewModel
import org.nerogram.client.ui.NeroRepository
import org.nerogram.client.ui.settings.ChatSettingsRoute
import org.nerogram.client.ui.settings.ChatSettingsViewModel
import org.nerogram.client.ui.settings.DataStorageRoute
import org.nerogram.client.ui.settings.DataStorageViewModel
import org.nerogram.client.ui.settings.NeroChatSettingsRepository
import org.nerogram.client.ui.settings.NeroDataStorageRepository
import org.nerogram.client.ui.theme.NeroTheme
import kotlinx.coroutines.*

internal typealias Popup = @Composable (dismiss: () -> Unit) -> Unit

internal fun Context.orderedFolders(state: Screen) = state.folders.inLocalOrder(
    getSharedPreferences("display", Context.MODE_PRIVATE).getString("folderOrder-${state.account}", null))

class MainActivity : ComponentActivity() {


    private val client by lazy { (application as NeroApp).client }
    private val repository by lazy { NeroRepository(client) }
    private val chatSettingsViewModel by lazy {
        ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return ChatSettingsViewModel(NeroChatSettingsRepository(applicationContext, client)) as T
            }
        })[ChatSettingsViewModel::class.java]
    }
    private val dataStorageViewModel by lazy {
        ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return DataStorageViewModel(NeroDataStorageRepository(applicationContext, client) {
                    repository.pictures.clear()
                }) as T
            }
        })[DataStorageViewModel::class.java]
    }
    private val stateHolder by lazy { ViewModelProvider(this)[MainStateViewModel::class.java] }
    private var memory: MainMemory
        get() = stateHolder.memory ?: MainMemory(client.state.value.account).also { stateHolder.memory = it }
        set(value) { stateHolder.memory = value }
    private val appearance by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }
    override fun attachBaseContext(base: Context) {
        val mode = when (base.getSharedPreferences("appearance", MODE_PRIVATE).getInt("theme", 0)) {
            1 -> Configuration.UI_MODE_NIGHT_NO
            2 -> Configuration.UI_MODE_NIGHT_YES
            else -> 0
        }
        val baseConfig = base.resources.configuration
        val config = Configuration(baseConfig).apply {
            if (mode != 0) uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode

        }
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    private val dark by lazy { resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES }
    private val compact by lazy { appearance.getInt("density", 0) == 1 }
    private data class Page(val account: Int, val auth: Auth, val panel: Panel, val chat: Long?) {
        val canGoBack get() = auth.canEditPhone || auth == Auth.READY && (chat != null || panel != Panel.CHATS)
    }
    private var page by mutableStateOf<Page?>(null)
    private var rendered by mutableStateOf<Screen?>(null)
    private var dialog by mutableStateOf<Popup?>(null)
    internal var menuAnchor: androidx.compose.ui.unit.IntOffset? = null
        private set

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            menuAnchor = androidx.compose.ui.unit.IntOffset(event.x.toInt(), event.y.toInt())
        }
        return super.dispatchTouchEvent(event)
    }

    private var buttonMenu by mutableStateOf<ButtonMenu?>(null)
    internal fun buttons(menu: ButtonMenu) {
        hideKeyboard()
        buttonMenu = menu
    }
    private var returnSearch: Popup? = null
    private var profile by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var portrait by mutableStateOf<Pair<Int, String>?>(null)
    private var settingsPath by mutableStateOf<String?>(null)
    private var folderRevision by mutableIntStateOf(0)
    private var hideKeyboard: () -> Unit = {}
    private var collection: Job? = null
    private val bot by lazy { BotActions(this, client) { dialog = it } }
    private val actions by lazy {
        MessageActions(this, client, pictures, { dialog = it }, ::saveAttachment) { chat, jump ->
            returnSearch = null
            val search = ChatSearchState()
            dialog = { close -> ChatSearch(client, chat, search, { target ->
                returnSearch = dialog
                close()
                jump(target)
            }, close) }
        }
    }
    // Never retain a picker result or a copy job across Activity instances.
    private data class Pick(val chat: Long, val kind: MediaKind, val request: Int)
    private var requestCode = 1000
    private var pick: Pick? = null
    private var copying by mutableStateOf<Job?>(null)
    private data class SaveRequest(val chatId: Long, val messageId: Long, val fileId: Int,
        val request: Int, val name: String, val mime: String)
    private data class PendingSave(val chatId: Long, val messageId: Long, val fileId: Int,
        val uri: Uri, val name: String, val requested: Boolean = false)
    private var saveRequest: SaveRequest? = null
    private var pendingSave: PendingSave? = null
    private var saveJob: Job? = null
    private var saveCode = 5000

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setContent {
            val keyboard = LocalSoftwareKeyboardController.current
            SideEffect { hideKeyboard = { keyboard?.hide() } }
            NeroTheme(darkTheme = dark, palette = appearance.getInt("palette", 0)) {
                Surface(Modifier.fillMaxSize()) {
                    val lock = (application as NeroApp).appLock
                    val secure = lock.enabled || rendered?.selected?.kind == ChatKind.SECRET ||
                        settingsPath?.substringAfterLast('/') == QR_LOGIN
                    SideEffect {
                        if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                    if (lock.locked) {
                        LockPrompt(lock)
                        return@Surface
                    }
                    val current = page
                    val state = rendered
                    val notices = remember { SnackbarHostState() }
                    LaunchedEffect(state?.account, state?.error) {
                        val error = state?.error?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
                        val result = notices.showSnackbar(ui(error), actionLabel = ui("关闭"), duration = SnackbarDuration.Short)
                        if (result == SnackbarResult.ActionPerformed && client.state.value.error == error) client.dismissError()
                    }
                    Box(Modifier.fillMaxSize()) {
                        if (current != null && state != null) key(current.account, current.auth) { MainPage(current, state) }
                        SnackbarHost(notices, Modifier.align(androidx.compose.ui.Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 56.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun MainPage(current: Page, state: Screen) {
        BackHandler(current.canGoBack || returnAccount() != null) { goBack() }
        val order = routeOrder(current.panel, current.chat, settingsPath)
        val previous = remember { mutableIntStateOf(order) }
        val direction = remember(current, settingsPath) { if (order < previous.intValue) -1 else 1 }
        SideEffect { previous.intValue = order }
        val scanner = current.panel == Panel.SETTINGS && settingsPath?.substringAfterLast('/') == QR_LOGIN
        if (scanner) DisposableEffect(window) {
            val bars = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            val status = bars.isAppearanceLightStatusBars
            val navigation = bars.isAppearanceLightNavigationBars
            bars.isAppearanceLightStatusBars = false
            bars.isAppearanceLightNavigationBars = false
            onDispose {
                bars.isAppearanceLightStatusBars = status
                bars.isAppearanceLightNavigationBars = navigation
            }
        }
        val backdrop = if (scanner) Modifier.background(androidx.compose.ui.graphics.Color.Black) else Modifier
        Column(Modifier.fillMaxSize().then(backdrop).safeDrawingPadding()) {
            key(current) {
                Box(Modifier.weight(1f).fillMaxWidth().pageEntrance(settingsPath, direction = direction)) {
                    when {
                        current.auth != Auth.READY -> Login(current.auth, current.account)
                        current.chat != null -> Conversation(current.chat, state)
                        current.panel == Panel.PROFILE -> OwnProfile(client, pictures,
                            accountPrefs.accounts().find { it.slot == state.account }?.phone.orEmpty(),
                            ::editProfile, { editUsername(state) }, {
                                memory.fromProfile = true
                                memory.settingsTitle = "账号"
                                client.showPanel(Panel.SETTINGS)
                            }) { if (pick == null) chooseFile(0L, MediaKind.PHOTO) }
                        current.panel == Panel.SETTINGS -> Settings(current.account, state)
                        else -> Chats(state, current.panel == Panel.SEARCH)
                    }
                }
            }
            if (current.auth == Auth.READY && current.chat == null && current.panel != Panel.SEARCH && settingsPath == null)
                MainNavigation(current.panel, client, pictures, state.account, state.ownAvatar?.small ?: 0, state.notificationCount)
        }
        buttonMenu?.let { menu -> ActionButtons(menu) { buttonMenu = null } }
        profile?.let { content ->
            BackHandler { profile = null }
            Surface(Modifier.fillMaxSize().pageEntrance(content)) { Box(Modifier.safeDrawingPadding()) { content() } }
        }
        portrait?.let { (file, title) ->
            BackHandler { portrait = null }
            Surface(Modifier.fillMaxSize().clickable { portrait = null }, color = Color.Black) {
                Picture(pictures, state.account, file, AVATAR_EDGE, Modifier.fillMaxSize().semantics { contentDescription = title }, false) {
                    CircularProgressIndicator()
                }
            }
        }
        dialog?.let { popup -> key(popup) {
            popup { if (dialog === popup) dialog = null }
        } }
    }

    override fun onResume() {
        super.onResume()
        applyMotionRate()
    }

    override fun onStart() {
        super.onStart()
        (application as NeroApp).foreground()
        collection = CoroutineScope(Dispatchers.Main.immediate).launch { client.state.collect { render(it) } }
    }

    override fun onStop() {
        if (copying != null) cancelPick()
        collection?.cancel()
        collection = null
        (application as NeroApp).notices.stop()
        super.onStop()
    }

    override fun onDestroy() {
        cancelPick()
        saveRequest = null
        pendingSave = null
        saveJob?.cancel()
        saveJob = null
        pictures.clear()
        super.onDestroy()
    }

    private fun goBack() {
        if (profile != null) { profile = null; return }
        returnSearch?.let {
            hideKeyboard()
            dialog = it
            returnSearch = null
            return
        }
        if (settingsPath == "账号" && memory.fromProfile) {
            memory.fromProfile = false
            client.showPanel(Panel.PROFILE)
            return
        }
        if (settingsPath != null) { navigate(settingsPath?.substringBeforeLast('/', "")?.ifEmpty { null }); return }
        cancelPick()
        hideKeyboard()
        if (page?.auth?.canEditPhone == true) {
            client.back()
            return
        }
        val previous = returnAccount()
        if (previous != null) client.switchAccount(previous) else client.back()
    }

    private fun render(s: Screen) {
        val id = s.selected?.id.takeIf { s.auth == Auth.READY }
        val key = Page(s.account, s.loginPage, s.panel, id)
        val previous = rendered
        rendered = s
        // A global list update alone does not change the open conversation or settings.
        if (previous != null && page == key && s.auth == Auth.READY && (id != null || s.panel != Panel.CHATS) &&
            s.chats !== previous.chats && s.copy(chats = previous.chats) == previous) return
        if (memory.account != s.account || (previous?.auth == Auth.READY && s.auth != Auth.READY)) {
            pictures.clear()
            memory = MainMemory(s.account)
        }
        if (page != key) {
            portrait = null
            profile = null
            cancelPick()
            saveRequest = null
            if (pendingSave != null && pendingSave?.chatId != id) pendingSave = null
            if (page != null || key.panel != Panel.SEARCH || id != null) hideKeyboard()
            dialog = null
            buttonMenu = null
            returnSearch = null
            if (key.panel != Panel.SETTINGS) { memory.settingsTitle = null; memory.fromProfile = false }
            settingsPath = memory.settingsTitle
            page = key
        }
        flushSave(s)
    }

    private val accountPrefs by lazy { getSharedPreferences("display", MODE_PRIVATE) }
    private fun returnAccount(): Int? {
        val state = client.state.value
        if (state.auth == Auth.READY || state.auth == Auth.STARTING || state.auth == Auth.CLOSED) return null
        val others = accountPrefs.accounts().filter { it.slot != state.account }
        return (others.find { it.slot == accountPrefs.getInt("previousAccount", 0) } ?: others.firstOrNull())?.slot
    }

    @Composable
    private fun Login(auth: Auth, account: Int) {
        val (title, prompt) = when (auth) {
            Auth.STARTING -> "正在连接" to "正在连接 Telegram…"
            Auth.PHONE -> "你的手机号码" to "请选择国家或地区，然后输入你的手机号码。"
            Auth.CODE -> "输入验证码" to "请按下方提示查收验证码。"
            Auth.EMAIL -> "验证邮箱" to "请输入用于接收验证码的邮箱地址"
            Auth.EMAIL_CODE -> "输入邮箱验证码" to "请查看收件箱和垃圾邮件文件夹"
            Auth.PASSWORD -> "两步验证" to "请输入 Telegram 云密码"
            Auth.UNSUPPORTED -> "暂不支持此登录方式" to "请使用官方客户端完成验证后再试。"
            Auth.CLOSED -> "连接已关闭" to "请等待重新登录，若未恢复请重启应用。"
            Auth.READY -> return
        }
        val back = auth.canEditPhone || returnAccount() != null
        LoginScreen(client, account, auth, title, prompt, if (back) ::goBack else null) {
            dialog = proxySettings(client, account)
        }
    }

    private fun editUsername(state: Screen) {
        val field = ui("5–32 位字母、数字或下划线") to state.profile?.username.orEmpty()
        dialog = { close -> EditFields(ui("设置公开用户名"), listOf(field), close) {
            val name = it.first().trim().removePrefix("@")
            if (!name.matches(Regex("[A-Za-z][A-Za-z0-9_]{4,31}"))) ui("以字母开头，5–32 位字母、数字或下划线")
            else { client.changeUsername(name); null }
        } }
    }

    private fun editProfile(editName: Boolean) {
        val s = client.state.value
        val me = s.profile ?: return
        val fields = if (editName) listOf(ui("名字") to s.firstName, ui("姓氏（可选）") to s.lastName)
            else listOf(ui("个人简介") to me.bio)
        dialog = { close -> EditFields(ui(if (editName) "编辑姓名" else "编辑简介"), fields, close) { values ->
            val value = values.first().trim()
            val family = values.getOrNull(1).orEmpty().trim()
            val now = client.state.value
            when {
                now.account != s.account || now.profile?.id != me.id -> null
                editName && (value.isBlank() || value.codePointCount(0, value.length) > 64) -> ui("请输入 1 至 64 个字符")
                editName && family.codePointCount(0, family.length) > 64 -> ui("姓氏最多 64 个字符")
                !editName && value.lines().size > 1 -> ui("简介不能换行")
                else -> {
                    if (editName) client.changeName(value, family) else client.changeBio(value)
                    null
                }
            }
        } }
    }

    private fun confirm(title: String, message: String, positive: String, run: () -> Unit) {
        dialog = { close ->
            AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Text(message) },
                confirmButton = { TextButton({ close(); run() }) { Text(positive) } },
                dismissButton = { TextButton(close) { Text(ui("取消")) } })
        }
    }

    private fun navigate(target: String?) {
        buttonMenu = null
        memory.settingsTitle = target
        settingsPath = target
        when (target?.substringAfterLast('/')) {
            "设备" -> client.devices()
            "数据与存储" -> dataStorageViewModel.refreshCache()
        }
    }

    @Composable
    private fun Settings(account: Int, state: Screen) {
        fun switch(slot: Int, title: String) {
            confirm(title, ui("当前账号会暂时离线，未发送的本地草稿会清除。"), ui("继续")) {
                if (client.state.value.account == account) {
                    accountPrefs.edit().putInt("previousAccount", account).apply()
                    client.switchAccount(slot)
                }
            }
        }
        val settings = remember(account) { AccountSettings(this, client, account) { dialog = it } }
        val folders = remember(state.folders, folderRevision) { state.orderedFolders() }
        SettingsScreen(client, pictures, settingsPath?.substringAfterLast('/'), appearance,
            accountPrefs.accounts(), folders, settings, ::goBack,
            open = { title -> navigate(settingsPath?.let { "$it/$title" } ?: title) },
            photo = { if (pick == null) chooseFile(0L, MediaKind.PHOTO) }, username = { editUsername(state) },
            switch = ::switch, logout = {
                confirm(ui("注销登录？"), ui("将退出当前账号并清除本机未发送的草稿。"), ui("注销")) { client.logout() }
            }, move = { moved -> saveFolders(account, Panel.SETTINGS, folders, moved) }, terminate = { device ->
                confirm(ui("退出 %s？").format(device.name.ifBlank { ui("未知设备") }),
                    ui("该设备需要重新登录。不会退出当前设备。"), ui("注销")) { client.terminate(device) }
            }, power = { (application as NeroApp).notices.refreshPower() }, recreate = ::recreate,
            monet = {
                val settingsState by chatSettingsViewModel.state.collectAsStateWithLifecycle()
                org.nerogram.client.ui.settings.ToggleRow(R.drawable.ic_menu_gallery, ui("莫奈取色"),
                    settingsState.dynamicColors, chatSettingsViewModel::setDynamicColors)
            },
            chat = { ChatSettingsRoute(chatSettingsViewModel) { recreate() } },
            storage = { DataStorageRoute(dataStorageViewModel, client, settings) { dialog = proxySettings(client, account) } })
    }

    private fun Screen.orderedFolders() = this@MainActivity.orderedFolders(this)

    private fun saveFolders(account: Int, panel: Panel, original: List<ChatFolder>, moved: List<ChatFolder>) {
        val now = client.state.value
        if (now.account == account && now.panel == panel && now.selected == null && now.orderedFolders() == original &&
            original.size == moved.size && original.toSet() == moved.toSet() && original != moved) {
            accountPrefs.edit().putString("folderOrder-$account", moved.joinToString(",") { it.id.toString() }).apply()
            folderRevision++
        }
    }

    @Composable
    private fun Chats(state: Screen, searching: Boolean) {
        val folders = remember(state.folders, folderRevision) { state.orderedFolders() }
        ChatListScreen(client, pictures, memory, state.query.takeIf { searching }, compact, folders, motionEnabled(),
            proxy = { dialog = proxySettings(client, state.account) },
            onFolderMenu = { folder ->
                val index = folders.indexOf(folder)
                val options = buildList {
                    if (index > 0) add("左移")
                    if (index < folders.lastIndex) add("右移")
                    add("聊天文件夹")
                }
                actionSheet(if (folder.id == 0) ui("全部") else folder.title, options.map { ui(it) }) { choice ->
                    val now = client.state.value
                    if (now.account == state.account && now.panel == Panel.CHATS && now.selected == null && now.orderedFolders() == folders) {
                        val action = options[choice]
                        if (action == "聊天文件夹") {
                            memory.settingsTitle = action
                            client.showPanel(Panel.SETTINGS)
                        } else {
                            val to = index + if (action == "左移") -1 else 1
                            val moved = folders.toMutableList().apply { add(to, removeAt(index)) }
                            saveFolders(now.account, Panel.CHATS, folders, moved)
                        }
                    }
                }
            },
            onFolderOrder = { account, original, moved -> saveFolders(account, Panel.CHATS, original, moved) }, actions = ::chatActions, report = { bot.reportAdFlow(1, 0, 0, it) })
    }

    private fun chatActions(chat: Chat) {
        val current = client.state.value.chats.firstOrNull { it.id == chat.id } ?: chat
        val items = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        if (current.unread > 0 || current.markedUnread) {
            items.add(ui("标记为已读"))
            actions.add { client.markChatRead(current) }
        } else {
            items.add(ui("标记为未读"))
            actions.add { client.markChatUnread(current) }
        }
        val muted = current.isMuted(client.state.value.mutedScopes)
        items.add(ui(if (muted) "取消静音" else "静音"))
        actions.add { client.muteChat(current, !muted) }
        items.add(ui(if (current.pinned) "取消置顶" else "置顶"))
        actions.add { client.pin(current.id, !current.pinned) }
        buttons(ButtonMenu(current.title.ifBlank { ui("未命名会话") }, items, icons = listOf(
            R.drawable.ic_dialog_email, if (muted) R.drawable.ic_notifications_off else R.drawable.ic_notifications,
            R.drawable.ic_chat_pin)) { actions[it]() })
    }


    private val pictures get() = repository.pictures
    private fun cancelPick() {
        pick = null
        copying?.cancel()
        copying = null
    }

    private fun attachmentName(a: Attachment): String {
        val raw = a.name.substringAfterLast('/').substringAfterLast('\\').trim()
        return raw.ifBlank {
            when (a.kind) {
                MediaKind.PHOTO -> "photo.jpg"
                MediaKind.VIDEO -> "video.mp4"
                MediaKind.AUDIO -> "audio.mp3"
                MediaKind.VOICE -> "voice.ogg"
                MediaKind.STICKER -> "sticker.webp"
                else -> "file"
            }
        }
    }

    private fun attachmentMime(a: Attachment, name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "wav" -> "audio/wav"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "apk" -> "application/vnd.android.package-archive"
            else -> when (a.kind) {
                MediaKind.PHOTO -> "image/*"
                MediaKind.VIDEO -> "video/*"
                MediaKind.AUDIO, MediaKind.VOICE -> "audio/*"
                else -> "application/octet-stream"
            }
        }
    }

    private fun saveAttachment(chatId: Long, message: Message, attachment: Attachment) {
        if (!message.shareable || message.selfDestruct) return
        val name = attachmentName(attachment)
        val mime = attachmentMime(attachment, name)
        saveCode = if (saveCode >= 65535) 5000 else saveCode + 1
        val request = SaveRequest(chatId, message.id, attachment.fileId, saveCode, name, mime)
        saveRequest = request
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime)
                .putExtra(Intent.EXTRA_TITLE, name), request.request)
        } catch (_: Exception) {
            saveRequest = null
            Toast.makeText(this, ui("无法打开系统保存页面"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun flushSave(s: Screen) {
        val pending = pendingSave ?: return
        if (s.selected?.id != pending.chatId || s.account != memory.account) return
        val a = s.messages.firstOrNull { it.id == pending.messageId }?.attachment ?: return
        if (a.path.isNotBlank()) {
            pendingSave = null
            copyToUri(a.path, pending.uri)
        } else if (!a.downloading && a.fileId > 0 && !pending.requested) {
            pendingSave = pending.copy(requested = true)
            client.download(a.fileId)
        }
    }

    private fun copyToUri(path: String, uri: Uri) {
        if (saveJob?.isActive == true) {
            Toast.makeText(this, ui("正在保存其他附件，请稍候"), Toast.LENGTH_SHORT).show()
            return
        }
        saveJob = CoroutineScope(Dispatchers.IO).launch {
            val ok = try {
                contentResolver.openOutputStream(uri, "w")?.use { out ->
                    java.io.FileInputStream(path).use { input -> input.copyTo(out) }
                } != null
            } catch (_: Exception) {
                false
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    val message = if (ok) "已保存到本地" else "保存附件失败"
                    Toast.makeText(this@MainActivity, ui(message), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    internal fun canSubmitMessage(id: Long, command: Boolean) =
        canSend(id) && pick == null && (!command || copying == null)

    internal fun protectedMedia(id: Long, message: Message) {
        if (message.shareable || message.selfDestruct && message.transportOutgoing || message.attachment == null) return
        if (message.attachment.kind !in listOf(MediaKind.PHOTO, MediaKind.VIDEO, MediaKind.AUDIO, MediaKind.VOICE)) {
            Toast.makeText(this, ui("不支持安全预览此文件"), Toast.LENGTH_SHORT).show()
            return
        }
        dialog = { close -> ProtectedMedia(client, pictures, id, message, close) }
    }

    private fun canSend(id: Long): Boolean {
        val s = client.state.value
        return !isFinishing && !isDestroyed && !isChangingConfigurations && page?.chat == id &&
            s.auth == Auth.READY && s.selected?.id == id && !s.sending &&
            (s.selected.kind != ChatKind.CHANNEL || s.selected.canSend) &&
            (s.selected.kind != ChatKind.SECRET || s.selected.secretState == SecretState.READY)
    }

    private fun actionSheet(title: String, items: List<String>, choose: (Int) -> Unit) {
        buttons(ButtonMenu(title, items, choose = choose))
    }

    private fun chooseFile(id: Long, kind: MediaKind, directory: Uri? = null) {
        requestCode = (requestCode + 1) % 65535
        pick = Pick(id, kind, requestCode)
        try {
            val intent = AttachmentPicker.intent(kind, id != 0L && kind != MediaKind.VOICE)
            if (directory != null) intent.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, directory)
            startActivityForResult(intent, requestCode)
        } catch (_: Exception) {
            cancelPick()
            Toast.makeText(this, ui("无法打开系统文件选择器"), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val save = saveRequest
        if (save != null && save.request == requestCode) {
            saveRequest = null
            val uri = data?.data
            if (resultCode != RESULT_OK || uri == null) return
            val state = client.state.value
            val path = if (state.selected?.id == save.chatId)
                state.messages.firstOrNull { it.id == save.messageId }?.attachment?.path.orEmpty() else ""
            if (path.isNotBlank()) copyToUri(path, uri)
            else if (save.fileId > 0) {
                pendingSave = PendingSave(save.chatId, save.messageId, save.fileId, uri, save.name)
                client.download(save.fileId)
            }
            return
        }
        val target = pick ?: return
        if (target.request != requestCode || copying != null) return
        val clip = data?.clipData
        val limit = if (target.chat == 0L || target.kind == MediaKind.VOICE) 1 else 10
        val uris = if (clip == null) listOfNotNull(data?.data) else
            (0 until minOf(clip.itemCount, limit + 1)).mapNotNull { clip.getItemAt(it).uri }.distinct()
        handleSelection(target, if (resultCode == RESULT_OK) uris else emptyList())
    }

    private fun handleSelection(target: Pick, uris: List<Uri>) {
        val limit = if (target.chat == 0L || target.kind == MediaKind.VOICE) 1 else 10
        fun valid() = pick === target && if (target.chat != 0L) canSend(target.chat) else client.state.value.let {
            it.account == memory.account && it.panel in setOf(Panel.SETTINGS, Panel.PROFILE) && it.profile != null && it.selected == null
        }
        if (uris.isEmpty() || !valid() || uris.size > limit || uris.any { it.scheme != "content" }) {
            if (uris.size > limit) Toast.makeText(this, ui("选择数量超过限制"), Toast.LENGTH_SHORT).show()
            cancelPick()
            return
        }
        val state = client.state.value
        fun submit(caption: String) {
            if (!valid() || copying != null) return
            copying = CoroutineScope(Dispatchers.IO).launch {
                val files = try {
                    uris.map { uri ->
                        ensureActive()
                        val kind = if (target.chat != 0L && target.kind == MediaKind.PHOTO &&
                            contentResolver.getType(uri)?.startsWith("video/") == true) MediaKind.VIDEO else target.kind
                        val file = AttachmentPicker.prepare(applicationContext, uri, kind)
                        OutgoingFile(kind, file.path, file.width, file.height, file.duration)
                    }
                } catch (_: Exception) {
                    ensureActive()
                    null
                }
                runOnUiThread {
                    if (pick !== target) return@runOnUiThread
                    val ready = valid() && collection != null
                    copying = null
                    pick = null
                    if (!ready) return@runOnUiThread
                    if (files == null) Toast.makeText(this@MainActivity, ui("无法读取附件，请检查格式和大小"), Toast.LENGTH_LONG).show()
                    else if (target.chat == 0L) client.changeAvatar(files.single().path)
                    else client.sendFiles(state.account, state.conversationId, target.chat, files, caption)
                }
            }
        }
        if (target.chat == 0L) return submit("")
        dialog = { close -> PreviewSend(uris, target.kind, {
            if (pick === target && copying == null) cancelPick()
            close()
        }, ::submit) }
    }

    private fun groupProfile(chat: Chat, jump: (Long) -> Unit, tag: String? = null) {
        if (profile != null || (tag == null && chat.kind !in setOf(ChatKind.PRIVATE, ChatKind.GROUP, ChatKind.CHANNEL))) return
        hideKeyboard()
        val account = client.state.value.account
        fun close() { hideKeyboard(); profile = null }
        val thumbs = loadThumbnails()
        profile = {
            PeerProfile(client, pictures, account, chat, tag, thumbs, ::close,
                onJump = { close(); jump(it) },
                onMedia = { message ->
                    val file = message.attachment
                    if (file != null && file.kind in setOf(MediaKind.DOCUMENT, MediaKind.STICKER)) {
                        if (file.path.isNotBlank()) openAttachment(this, file, chat.id, message.id)
                        else if (!file.downloading) client.download(file.fileId)
                    } else viewMedia(this, client, chat.id, message)
                }, onWeb = bot::openUrl,
                onBot = { close(); bot.openBotApp(chat.id, it.userId, it.menuUrl) },
                onMenu = { close(); actions.chatMenu(chat.id, jump) })
        }
    }

    @Composable
    private fun Conversation(id: Long, state: Screen) {
        val chat = state.selected ?: return
        val jump = remember(id) { { target: Long -> client.jumpToMessage(id, target) } }
        val draft = remember(id) {
            var lastTyping = 0L
            MessageDraft(memory.drafts[id].orEmpty()) { text ->
                if (text.isEmpty()) memory.drafts.remove(id) else memory.drafts[id] = text
                val now = System.currentTimeMillis()
                if (text.isNotEmpty() && canSend(id) && now - lastTyping > 1500L) {
                    lastTyping = now
                    client.typing(id)
                }
            }
        }
        var visible by remember { mutableStateOf(emptySet<Long>()) }
        fun chooseCommand() {
            val state = client.state.value
            val items = state.botCommands
            if (state.auth == Auth.READY && state.selected?.id == id && items.isNotEmpty()) {
                val labels = items.map { listOf(it.text, it.description).filter(String::isNotBlank).joinToString("  ·  ") }
                actionSheet(ui("机器人命令"), labels) { index ->
                    val item = items[index]
                    if (item in client.state.value.botCommands)
                        actions.sendCommand(id, state.account, state.conversationId, item.text)
                }
            }
        }
        fun botMenu() {
            val state = client.state.value
            val bot = state.bot?.takeIf { state.auth == Auth.READY && state.selected?.id == id }
            if (bot != null && (bot.menuUrl.isNotBlank() || bot.hasMainWebApp))
                this@MainActivity.bot.openBotApp(id, bot.userId, bot.menuUrl)
            else chooseCommand()
        }
        fun submitMessage() {
            val conversation = state.conversationId
            val text = draft.value.text
            state.forwarding?.let { pending ->
                if (canSend(id) && pick == null) client.sendForward(pending, text) {
                    runOnUiThread {
                        if (draft.value.text == text) draft.edit(androidx.compose.ui.text.input.TextFieldValue())
                    }
                }
                return
            }
            if (canSend(id) && pick == null && text.isNotBlank()) {
                val owner = memory
                draft.edit(androidx.compose.ui.text.input.TextFieldValue())
                client.send(text) {
                    runOnUiThread {
                        if (memory === owner) {
                            val recovered = listOfNotNull(text, owner.drafts[id]).joinToString("\n")
                            owner.drafts[id] = recovered
                            if (client.state.value.conversationId == conversation && page?.chat == id)
                                draft.edit(androidx.compose.ui.text.input.TextFieldValue(recovered, androidx.compose.ui.text.TextRange(recovered.length)))
                        }
                    }
                }
            }
        }
        var attachments by remember(state.conversationId) { mutableStateOf(false) }
        var responding by remember(state.conversationId) { mutableStateOf<Message?>(null) }
        var selection by remember(state.conversationId) { mutableStateOf(emptySet<Long>()) }
        val selected = if (selection.isEmpty()) emptyList() else state.messages.filter { it.id in selection }
        val ids = selected.map { it.id }
        val choosing = ids.isNotEmpty()
        LaunchedEffect(ids) { if (ids.size != selection.size) selection = ids.toSet() }
        val cancel = { buttonMenu = null; selection = emptySet<Long>() }
        LaunchedEffect(responding?.id, state.messages) {
            responding?.let { target -> responding = state.messages.find { it.id == target.id } }
        }
        BackHandler(responding != null) { responding = null }
        BackHandler(choosing, cancel)
        fun toggle(batch: List<Long>) {
            buttonMenu = null
            attachments = false
            val next = selection.toggleMessages(batch)
            if (next.size > 100) Toast.makeText(this, ui("最多选择 100 项"), Toast.LENGTH_SHORT).show()
            else {
                if (selection.isEmpty()) hideKeyboard()
                selection = next
            }
        }
        val forward: (() -> Unit)? = if (choosing && selected.all { it.shareable && !it.selfDestruct })
            ({ actions.selected(id, ids, true, cancel) }) else null
        val single = selected.singleOrNull()
        val reply = single ?: selected.firstOrNull()?.takeIf { first -> first.albumId != 0L && selected.all { it.albumId == first.albumId } }
        fun beginReply(message: Message) {
            cancel()
            responding = message
        }
        fun more(message: Message) = actions.messageMenu(id, message, ::beginReply)
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().panelSize()) {
                if (choosing) SelectionBar(ids.size, cancel, forward, { actions.selected(id, ids, false, cancel) },
                    single?.let { m -> { more(m) } })
                else ConversationBar(client, id, pictures, ::goBack, { file, title -> if (file > 0) portrait = file to title },
                    { groupProfile(it, jump) }, { actions.chatMenu(id, jump) }) {
                    confirm(ui("结束秘密聊天？"), ui("双方将无法在此会话继续发送消息。"), ui("结束")) { client.closeSecret(id) }
                }
            }
            MiniAudio(client, (application as NeroApp).transfers.player, state.account)
            PinnedBanner(client, pictures, id, visible, jump) { select ->
                dialog = { close -> PinnedList(client, pictures, id, jump, select, close) }
            }
            Box(Modifier.weight(1f)) {
                ConversationTimeline(client, pictures, id, { collection != null && portrait == null && profile == null && dialog == null },
                    visible = { visible = it }, report = { bot.reportAdFlow(0, id, it.id, 0) }) { group, timestamps, highlight ->
                    MessageBubble(client, pictures, id, group, timestamps, chat, highlight,
                        { groupProfile(chat, jump, it) }, { if (canSend(id)) draft.mention(it.senderUsername) },
                        selection, ::toggle, ::more, { msg, button -> bot.pressButton(id, msg, button) },
                        { actions.sendCommand(id, state.account, state.conversationId, it) })
                }
            }
            Column(Modifier.fillMaxWidth().panelSize()) {
                if (choosing) SelectionFooter(if (reply != null && canSend(id)) ({ beginReply(reply) }) else null, forward)
                else if (chat.kind == ChatKind.CHANNEL && !chat.canSend) ChannelMute(client, id)
                else if (responding != null) {
                    val target = responding!!
                    ReplyPanel(target, { responding = null }) { text ->
                        if (canSubmitMessage(id, false) && client.state.value.messages.any { it.id == target.id }) {
                            client.reply(id, target.id, text)
                            responding = null
                        } else Toast.makeText(this@MainActivity, ui("暂时无法提交，请稍后重试"), Toast.LENGTH_SHORT).show()
                    }
                } else if (attachments) {
                    AttachmentPanel({ kind, directory ->
                        if (canSend(id) && pick == null) chooseFile(id, kind, directory)
                    }, { kind, uris ->
                        if (canSend(id) && pick == null) {
                            val target = Pick(id, kind, -1)
                            pick = target
                            handleSelection(target, uris)
                        }
                    }, { attachments = false })
                } else key(state.account, id) {
                    var expanded by remember { mutableStateOf(false) }
                    val focus = androidx.compose.ui.platform.LocalFocusManager.current
                    val keyboard = LocalSoftwareKeyboardController.current
                    state.forwarding?.let { pending ->
                        ForwardPanel(client, pictures, state, pending, id)
                    }
                    MessageComposer(state, draft, copying != null, expanded, {
                        if (!expanded) {
                            focus.clearFocus()
                            keyboard?.hide()
                        }
                        expanded = !expanded
                    }, {
                        expanded = false
                        attachments = true
                    }, ::chooseCommand, ::botMenu, ::submitMessage)
                    if (expanded) EmojiSheet({ expanded = false }) {
                        EmojiPanel(state, draft, pictures, client, { gif ->
                            val current = client.state.value
                            if (current.account == state.account && current.selected?.kind != ChatKind.SECRET &&
                                canSend(id) && pick == null && gif in current.savedGifs) {
                                expanded = false
                                client.sendGif(id, gif)
                            }
                        }, {
                            canSend(id) && pick == null
                        }) { sticker ->
                            val current = client.state.value
                            if (current.account == state.account && current.selected?.kind != ChatKind.SECRET &&
                                canSend(id) && pick == null && sticker in current.stickers) {
                                expanded = false
                                client.sendSticker(id, sticker)
                            }
                        }
                    }
                }
            }
        }
    }
}

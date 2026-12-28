package org.nerogram.client

import androidx.appcompat.app.AlertDialog
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.button.MaterialButton

import com.google.android.material.textview.MaterialTextView
import org.telegram.ui.Components.NeroStyle
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import org.nerogram.client.ui.MainMemory
import org.nerogram.client.ui.MainStateViewModel
import org.nerogram.client.ui.NeroRepository
import org.nerogram.client.ui.Pending
import org.nerogram.client.ui.contacts.ContactsRoute
import org.nerogram.client.ui.contacts.ContactsViewModel
import org.nerogram.client.ui.settings.ChatSettingsRoute
import org.nerogram.client.ui.settings.ChatSettingsViewModel
import org.nerogram.client.ui.settings.DataStorageRoute
import org.nerogram.client.ui.settings.DataStorageViewModel
import org.nerogram.client.ui.settings.NeroChatSettingsRepository
import org.nerogram.client.ui.settings.NeroDataStorageRepository
import org.nerogram.client.ui.theme.NeroTheme
import kotlinx.coroutines.*
import java.util.Date


class MainActivity : ComponentActivity() {


    private val client by lazy { (application as NeroApp).client }
    private val repository by lazy { NeroRepository(client) }
    private val contactsViewModel by lazy {
        ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return ContactsViewModel(repository) as T
            }
        })[ContactsViewModel::class.java]
    }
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
    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            closeImage?.let { it(); return }
            if (page?.canGoBack == true || returnAccount() != null) {
                goBack()
                return
            }
            isEnabled = false
            onBackPressedDispatcher.onBackPressed()
            if (!isFinishing) isEnabled = true
        }
    }
    private val appearance by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }
    private val sizes = intArrayOf(14, 16, 18, 20, 22)
    private val fontIndex by lazy { appearance.getInt("size", 1).coerceIn(sizes.indices) }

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
    private val sky by lazy { if (dark) 0xff101923.toInt() else 0xfff2f9ff.toInt() }
    private val white by lazy { if (dark) 0xff192531.toInt() else 0xffffffff.toInt() }
    private val ink by lazy { if (dark) 0xffedf3fa.toInt() else 0xff17283a.toInt() }
    private val muted by lazy { if (dark) 0xffbdcddd.toInt() else 0xff475f75.toInt() }
    private val blue by lazy { NeroStyle.accent(sky) }
    private val ice by lazy {
        when (appearance.getInt("palette", 0)) {
            1 -> if (dark) 0xff20483f.toInt() else 0xffd2f3e6.toInt()
            2 -> if (dark) 0xff41365d.toInt() else 0xffebe3fc.toInt()
            else -> NeroStyle.outgoing(sky)
        }
    }
    private val toolbarColor get() = if (dark) 0xff20364a.toInt() else 0xffe3f3ff.toInt()
    private val headerInk get() = if (dark) Color.WHITE else ink
    private val headerHint get() = if (dark) 0xffd5e6f5.toInt() else muted
    private val chrome get() = if (dark) 0xff1d2c3b.toInt() else Color.WHITE
    private val subtle get() = if (dark) 0xff9fb4c8.toInt() else 0xff536e84.toInt()
    private val compact by lazy { appearance.getInt("density", 0) == 1 }
    private val bubbleRadius by lazy { listOf(17, 6, 24).getOrElse(appearance.getInt("radius", 0)) { 17 } }
    private val fill = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private lateinit var root: LinearLayout
    private lateinit var error: TextView
    private var collection: Job? = null
    private data class Page(val account: Int, val auth: Auth, val panel: Panel, val chat: Long?) {
        val canGoBack get() = auth.canEditPhone || auth == Auth.READY && (chat != null || panel != Panel.CHATS)
    }
    private var page: Page? = null
    private var update: (Screen) -> Unit = {}
    private var rendered: Screen? = null
    private var dialog: android.app.Dialog? = null
    private lateinit var pages: FrameLayout
    private var navigationView: View? = null
    private var bottomInset = 0
    private var imeBottom = 0
    private var closeProfile: (() -> Unit)? by androidx.compose.runtime.mutableStateOf(null)
    private var refreshProfile: ((Screen) -> Unit)? = null
    private var closeSettings: (() -> Unit)? = null

    // Never retain a picker result or a copy job across Activity instances.
    private data class Pick(val chat: Long, val kind: MediaKind, val request: Int)
    private var requestCode = 1000
    private var pick: Pick? = null
    private var copying: Job? = null
    private var updateStickers: ((List<FavoriteSticker>) -> Unit)? = null
    private data class SaveRequest(val chatId: Long, val messageId: Long, val fileId: Int,
        val request: Int, val name: String, val mime: String)
    private data class PendingSave(val chatId: Long, val messageId: Long, val fileId: Int,
        val uri: Uri, val name: String, val requested: Boolean = false)
    private var saveRequest: SaveRequest? = null
    private var pendingSave: PendingSave? = null
    private var saveJob: Job? = null
    private var saveCode = 5000

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, backCallback)
        root = column().apply { setBackgroundColor(sky) }
        pages = FrameLayout(this).apply { addView(root, fill, fill); setBackgroundColor(sky) }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = if (dark) sky else toolbarColor
        window.navigationBarColor = chrome
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            pages.setOnApplyWindowInsetsListener { v, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                bottomInset = safe.bottom
                imeBottom = if (insets.isVisible(WindowInsets.Type.ime())) insets.getInsets(WindowInsets.Type.ime()).bottom else 0
                v.setPadding(safe.left, safe.top, safe.right, imeBottom)
                applyBottomInset()
                insets
            }
        }
        setContentView(pages)
        if (Build.VERSION.SDK_INT >= 30) {
            val light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (dark) 0 else light, light)
        } else {
            window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }


    override fun onStart() {
        super.onStart()
        (application as NeroApp).foreground()
        collection = CoroutineScope(Dispatchers.Default).launch {
            val job = coroutineContext.job
            val queued = java.util.concurrent.atomic.AtomicBoolean()
            client.state.collect {
                if (queued.compareAndSet(false, true)) root.postOnAnimation {
                    queued.set(false)
                    if (job.isActive) render(client.state.value)
                }
            }
        }
    }

    override fun onStop() {
        if (copying != null) cancelPick()
        collection?.cancel()
        collection = null
        (application as NeroApp).notices.stop()
        super.onStop()
    }

    override fun onDestroy() {
        closeProfile?.invoke()
        closeImage?.invoke()
        cancelPick()
        saveRequest = null
        pendingSave = null
        saveJob?.cancel()
        saveJob = null
        pictures.clear()
        dialog?.dismiss()
        super.onDestroy()
    }

    private fun goBack() {
        closeProfile?.let { it(); return }
        closeSettings?.let { it(); return }
        cancelPick()
        hideKeyboard()
        if (page?.auth?.canEditPhone == true) {
            client.back()
            return
        }
        val previous = returnAccount()
        if (previous != null) client.switchAccount(previous) else client.back()
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken, 0)
    }

    private val easing = android.view.animation.PathInterpolator(0.22f, 0.08f, 0.18f, 1f)
    private fun View.enter(x: Int = 0, y: Int = 0) {
        animate().cancel()
        val motion = motionEnabled()
        translationX = if (motion) dp(x).toFloat() else 0f
        translationY = if (motion) dp(y).toFloat() else 0f
        alpha = if (!motion) 1f else if (x == 0) 0.45f else 0.8f
        if (motion) animate().alpha(1f).translationX(0f).translationY(0f)
            .setInterpolator(easing).setDuration(if (x == 0) 210L else 270L).start()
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
            closeImage?.invoke()
            closeProfile?.invoke()
            cancelPick()
            saveRequest = null
            if (pendingSave != null && pendingSave?.chatId != id) pendingSave = null
            if (memory.pending?.id != id) memory.pending = null
            if (page != null || key.panel != Panel.SEARCH || id != null) hideKeyboard()
            dialog?.dismiss()
            dialog = null
            updateStickers = null
            closeSettings = null
            if (key.panel != Panel.SETTINGS) memory.settingsTitle = null
            val from = page
            page = key
            navigationView = null
            root.removeAllViews()
            root.setBackgroundColor(white)
            if (s.selected?.kind == ChatKind.SECRET) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            error = label("", 14, 0xff952e3e.toInt()).apply {
                setBackgroundColor(0xffffe7ec.toInt())
                pad(16, 12)
                setOnClickListener { client.dismissError() }
            }
            root.addView(error, fill, wrap)
            if (s.auth != Auth.READY) {
                memory = MainMemory(s.account)
                login(key.auth, s.account)
            } else if (id != null) conversation(id) else when (s.panel) {
                Panel.CHATS -> chats()
                Panel.CONTACTS -> contacts()
                Panel.SEARCH -> chats(s.query)
                Panel.SETTINGS -> settings(s.account)
                Panel.PROFILE -> ownProfile()
            }
            if (s.auth == Auth.READY && id == null && s.panel != Panel.SEARCH) navigation(s.panel)
            applyBottomInset()
            if (from?.auth == Auth.READY && s.auth == Auth.READY && from.account == s.account) {
                val direction = when {
                    from.chat != null || from.panel == Panel.SEARCH && id == null -> -1
                    id != null || s.panel == Panel.SEARCH -> 1
                    else -> s.panel.ordinal.compareTo(from.panel.ordinal)
                }
                for (i in 1 until root.childCount) {
                    val child = root.getChildAt(i)
                    // Keep the app bars stable while content moves underneath.
                    if (i > 1 && child !== navigationView && child.visibility == View.VISIBLE)
                        child.enter(x = direction * if (id == null && from.chat == null) 12 else 28)
                }
            }
        }
        val composeContacts = s.auth == Auth.READY && id == null && s.panel == Panel.CONTACTS
        error.visibility = if (composeContacts || s.error.isNullOrBlank()) View.GONE else View.VISIBLE
        error.text = (if (s.auth == Auth.READY) s.error.orEmpty() else ui(s.error.orEmpty())) + ui("　·　点此关闭")
        memory.pending?.let { p ->
            if (s.sentCount > p.count) {
                if (memory.drafts[p.id] == p.text) memory.drafts.remove(p.id)
                memory.pending = null
            } else if (!s.sending && s.error != null) memory.pending = null
        }
        update(s)
        flushSave(s)
        refreshProfile?.invoke(s)
        updateStickers?.invoke(s.stickers)
    }

    private val accountPrefs by lazy { getSharedPreferences("display", MODE_PRIVATE) }
    private fun returnAccount(): Int? {
        val state = client.state.value
        if (state.auth == Auth.READY || state.auth == Auth.STARTING || state.auth == Auth.CLOSED) return null
        val others = accountPrefs.accounts().filter { it.slot != state.account }
        return (others.find { it.slot == accountPrefs.getInt("previousAccount", 0) } ?: others.firstOrNull())?.slot
    }



    private fun login(auth: Auth, account: Int) {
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
        update = {}
        root.addView(composed {
            LoginScreen(client, account, auth, title, prompt, if (back) ::goBack else null) {
                dialog = proxySettings(client, account)
            }
        }, weight())
    }

    private fun applyBottomInset() {
        if (Build.VERSION.SDK_INT < 30) return
        val nav = navigationView?.takeIf { it.visibility == View.VISIBLE }
        val pad = if (imeBottom > 0 || nav != null) 0 else bottomInset
        root.setPadding(0, 0, 0, pad)
        if (nav != null) nav.setPadding(0, 0, 0, if (imeBottom > 0) 0 else bottomInset)
    }

    private fun composed(content: @Composable () -> Unit) = ComposeView(this).apply {
        setContent { NeroTheme(darkTheme = dark, palette = appearance.getInt("palette", 0), content = content) }
    }

    private fun navigation(current: Panel) {
        val nav = composed { MainNavigation(current, client, pictures) }
        navigationView = nav
        if (closeSettings != null) nav.visibility = View.GONE
        root.addView(nav, fill, wrap)
    }



    private fun tool(icon: Int, description: String, click: () -> Unit) = ImageButton(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        contentDescription = description
        setImageResource(icon)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(14), dp(14), dp(14), dp(14))
        setColorFilter(if (dark) Color.WHITE else blue)
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(if (dark) 0x44ffffff else 0x24096db0), null, round(Color.WHITE, 24))
        setOnClickListener { click() }
    }





    private fun contacts() {
        update = {}
        root.addView(composed { ContactsRoute(contactsViewModel) }, weight())
    }

    private fun ownProfile() {
        update = {}
        root.addView(composed {
            OwnProfile(client, pictures, ::editProfile) { chooseFile(0L, MediaKind.PHOTO) }
        }, weight())
    }

    private fun editProfile(editName: Boolean) {
        val s = client.state.value
        val me = s.profile ?: return
        val fields = column().apply { pad(24, 8) }
        fun field(hint: String, value: String) = input(hint).apply {
            setSingleLine()
            setText(value)
            fields.addView(this, LinearLayout.LayoutParams(fill, wrap).apply { topMargin = dp(8) })
        }
        val first = if (editName) field(ui("名字"), s.firstName) else field(ui("个人简介"), me.bio)
        val last = if (editName) field(ui("姓氏（可选）"), s.lastName) else null
        val editor = MaterialAlertDialogBuilder(this).setTitle(if (editName) ui("编辑姓名") else ui("编辑简介"))
            .setView(fields).setNegativeButton(ui("取消"), null).setPositiveButton(ui("保存"), null).show()
        dialog = editor
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = first.text.toString().trim()
            val family = last?.text?.toString()?.trim().orEmpty()
            val now = client.state.value
            when {
                now.account != s.account || now.profile?.id != me.id -> editor.dismiss()
                editName && (value.isBlank() || value.codePointCount(0, value.length) > 64) -> first.error = ui("请输入 1 至 64 个字符")
                editName && family.codePointCount(0, family.length) > 64 -> last?.error = ui("姓氏最多 64 个字符")
                !editName && ('\n' in value || '\r' in value) -> first.error = ui("简介不能换行")
                else -> {
                    if (editName) client.changeName(value, family) else client.changeBio(value)
                    editor.dismiss()
                }
            }
        }
    }

    private fun settings(account: Int) {
        fun confirm(title: String, message: String, positive: String, run: () -> Unit) {
            dialog = MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message)
                .setNegativeButton(ui("取消"), null).setPositiveButton(positive) { _, _ ->
                    val now = client.state.value
                    if (now.account == account && now.auth == Auth.READY && now.panel == Panel.SETTINGS && now.selected == null) run()
                }.show()
        }
        fun switch(slot: Int, title: String) {
            dialog = MaterialAlertDialogBuilder(this@MainActivity).setTitle(title)
                .setMessage(ui("当前账号会暂时离线，未发送的本地草稿会清除。"))
                .setNegativeButton(ui("取消"), null).setPositiveButton(ui("继续")) { _, _ ->
                    val now = client.state.value
                    if (now.account == account && now.auth == Auth.READY) {
                        accountPrefs.edit().putInt("previousAccount", account).apply()
                        client.switchAccount(slot)
                    }
                }.show()
        }
        fun username() {
            val field = input("5–32 位字母、数字或下划线").apply {
                setSingleLine()
                setText(client.state.value.profile?.username.orEmpty())
            }
            val editor = MaterialAlertDialogBuilder(this).setTitle(ui("设置公开用户名")).setView(field)
                .setNegativeButton(ui("取消"), null).setPositiveButton(ui("保存"), null).show()
            dialog = editor
            editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val text = field.text.toString().trim().removePrefix("@")
                if (!text.matches(Regex("[A-Za-z][A-Za-z0-9_]{4,31}"))) field.error = ui("以字母开头，5–32 位字母、数字或下划线")
                else { client.changeUsername(text); editor.dismiss() }
            }
        }
        val settings = AccountSettings(this, client, account) { dialog = it }
        val path = androidx.compose.runtime.mutableStateOf(memory.settingsTitle)
        val folders = androidx.compose.runtime.mutableStateOf(client.state.value.orderedFolders())
        fun navigate(target: String?) {
            memory.settingsTitle = target
            path.value = target
            closeSettings = if (target == null) null else ({ navigate(target.substringBeforeLast('/', "").ifEmpty { null }) })
            navigationView?.visibility = if (target == null) View.VISIBLE else View.GONE
            applyBottomInset()
            when (target?.substringAfterLast('/')) {
                "设备" -> client.devices()
                "数据与存储" -> dataStorageViewModel.refreshCache()
            }
        }
        navigate(path.value)
        update = { folders.value = it.orderedFolders() }
        root.addView(composed {
            SettingsScreen(client, pictures, path.value?.substringAfterLast('/'), appearance,
                accountPrefs.accounts(), folders.value, settings, ::goBack,
                open = { title -> navigate(path.value?.let { "$it/$title" } ?: title) },
                photo = { if (pick == null) chooseFile(0L, MediaKind.PHOTO) }, username = ::username,
                edit = ::editProfile, switch = ::switch, logout = {
                    confirm(ui("注销登录？"), ui("将退出当前账号并清除本机未发送的草稿。"), ui("注销")) { client.logout() }
                }, move = ::moveFolder, terminate = { device ->
                    confirm(ui("退出 %s？").format(device.name.ifBlank { ui("未知设备") }),
                        ui("该设备需要重新登录。不会退出当前设备。"), ui("注销")) { client.terminate(device) }
                }, power = { (application as NeroApp).notices.powerSaving = it }, recreate = ::recreate,
                chat = { ChatSettingsRoute(chatSettingsViewModel) { recreate() } },
                storage = { DataStorageRoute(dataStorageViewModel) { dialog = proxySettings(client, account) } })
        }, weight())
    }


    private fun Screen.orderedFolders() = folders.inLocalOrder(accountPrefs.getString("folderOrder-$account", null))

    private fun moveFolder(item: ChatFolder) {
        val before = client.state.value
        val ordered = before.orderedFolders()
        if (item !in ordered) return
        val names = ordered.mapIndexed { i, f ->
            "${i + 1}. " + if (f.id == 0) ui("全部") else f.title
        }.toTypedArray()
        dialog = MaterialAlertDialogBuilder(this).setTitle(ui("移动到位置"))
            .setSingleChoiceItems(names, ordered.indexOf(item)) { d, target ->
                d.dismiss()
                val now = client.state.value
                if (now.account == before.account && now.folders == before.folders && now.selected == null) {
                    val moved = ordered.toMutableList()
                    moved.remove(item)
                    moved.add(target, item)
                    accountPrefs.edit().putString("folderOrder-${now.account}", moved.joinToString(",") { it.id.toString() }).apply()
                    update(now)
                }
            }.setNegativeButton(ui("取消"), null).show()
    }



    private fun Chat.prefix() = (if (pinned) "[置顶] " else "") + when (kind) {
        ChatKind.PRIVATE -> ""
        ChatKind.SECRET -> ui("[秘密聊天] ")
        ChatKind.GROUP -> ui("[群组] ")
        ChatKind.CHANNEL -> ui("[频道] ")
    }

    private fun Chat.displayTitle() = prefix() + title.ifBlank { ui("未命名会话") }



    private fun chats(query: String? = null) {
        var folders = emptyList<ChatFolder>()
        var folder = -1
        var scrollTop: () -> Unit = {}
        val tabs = object : LinearLayout(this) {
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = blue }
            private val line = android.graphics.RectF()
            private var slide: android.animation.ValueAnimator? = null
            var dragging = false
            init { pad(6, 0) }
            fun highlight(tab: View, animate: Boolean) {
                slide?.cancel()
                val left = (tab.left + dp(13)).toFloat()
                val right = (tab.right - dp(13)).toFloat()
                val start = line.left
                val end = line.right
                fun drawAt(t: Float) {
                    line.set(start + (left - start) * t, (height - dp(3)).toFloat(),
                        end + (right - end) * t, height.toFloat())
                    invalidate()
                }
                if (!animate || line.isEmpty) drawAt(1f)
                else slide = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 190L
                    interpolator = android.view.animation.DecelerateInterpolator()
                    addUpdateListener { drawAt(it.animatedFraction) }
                    start()
                }
            }
            override fun dispatchDraw(canvas: android.graphics.Canvas) {
                super.dispatchDraw(canvas)
                val radius = dp(2).toFloat()
                if (!dragging) canvas.drawRoundRect(line, radius, radius, paint)
            }
            override fun onDetachedFromWindow() {
                slide?.cancel()
                super.onDetachedFromWindow()
            }
        }
        val strip = HorizontalScrollView(this).apply {
            setBackgroundColor(chrome)
            elevation = 0f
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(tabs)
        }

        fun enableDrag(tab: View, from: Int) {
            var pointer = 0f
            var start = 0f
            var target = from
            var initialScroll = 0
            var active = false
            val account = client.state.value.account
            val original = folders
            val frame = object : Runnable {
                override fun run() {
                    if (!active || tab.parent !== tabs || !tab.isAttachedToWindow) return
                    val x = tab.left + pointer - start - initialScroll
                    val edge = dp(32)
                    val step = when {
                        x + tab.width / 2 < edge -> -dp(6)
                        x + tab.width / 2 > strip.width - edge -> dp(6)
                        else -> 0
                    }
                    if (step != 0) strip.scrollBy(step, 0)
                    val left = (x + strip.scrollX).coerceIn(0f, (tabs.width - tab.width).toFloat())
                    tab.translationX = left - tab.left
                    val next = folderDropIndex(from, left, tab.width, tabs.childCount) { i ->
                        val other = tabs.getChildAt(i)
                        (other.left + other.right) / 2f
                    }
                    if (next != target) {
                        target = next
                        for (i in 0 until tabs.childCount) if (i != from) {
                            val offset = when {
                                i in target until from -> tab.width
                                i in (from + 1)..target -> -tab.width
                                else -> 0
                            }.toFloat()
                            val other = tabs.getChildAt(i)
                            if (motionEnabled()) other.animate().translationX(offset).setInterpolator(easing).setDuration(195).start()
                            else other.translationX = offset
                        }
                    }
                    tab.postOnAnimation(this)
                }
            }
            fun finish(save: Boolean) {
                active = false
                tabs.dragging = false
                tab.removeCallbacks(frame)
                strip.requestDisallowInterceptTouchEvent(false)
                tab.translationZ = 0f
                tab.background = null
                for (i in 0 until tabs.childCount) tabs.getChildAt(i).apply {
                    animate().cancel(); translationX = 0f
                }
                tabs.invalidate()
                val now = client.state.value
                if (save && target != from && now.account == account && now.panel == Panel.CHATS &&
                    now.selected == null && now.orderedFolders() == original) {
                    val moved = original.toMutableList().apply { add(target, removeAt(from)) }
                    accountPrefs.edit().putString("folderOrder-$account", moved.joinToString(",") { it.id.toString() }).apply()
                    update(now)
                }
            }
            tab.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) { if (active) finish(false) }
            })
            tab.setOnLongClickListener {
                if (tabs.dragging || tab.parent !== tabs) return@setOnLongClickListener false
                active = true
                tabs.dragging = true
                target = from
                initialScroll = strip.scrollX
                start = pointer
                strip.requestDisallowInterceptTouchEvent(true)
                tab.translationZ = dp(5).toFloat()
                tab.background = round(ice, 12)
                frame.run()
                true
            }
            tab.setOnTouchListener { _, event ->
                pointer = event.rawX
                if (!active) false else {
                    when (event.actionMasked) {
                        android.view.MotionEvent.ACTION_UP -> {
                            tab.removeCallbacks(frame); frame.run(); finish(true)
                        }
                        android.view.MotionEvent.ACTION_CANCEL, android.view.MotionEvent.ACTION_POINTER_DOWN -> finish(false)
                    }
                    false // Let View clear its pressed/long-click state on UP and CANCEL.
                }
            }
        }
        val orderedState = androidx.compose.runtime.mutableStateOf(emptyList<ChatFolder>())
        update = { s ->
            if (query == null) {
                val switched = folder != s.folder
                val animateSwitch = switched && folder != -1 && motionEnabled()
                val ordered = s.orderedFolders()
                if (switched || folders != ordered) {
                    folder = s.folder
                    if (folders != ordered) {
                        folders = ordered
                        strip.visibility = if (folders.size > 1) View.VISIBLE else View.GONE
                        tabs.removeAllViews()
                        tabs.dragging = false
                        for ((index, item) in folders.withIndex()) {
                            val tab = label(if (item.id == 0) ui("全部") else item.title, 15, muted, true).apply {
                                pad(16, 0)
                                gravity = Gravity.CENTER
                                setSingleLine()
                                setOnClickListener { if (item.id == folder) scrollTop() else client.selectFolder(item.id) }
                                enableDrag(this, index)
                            }
                            tabs.addView(tab, wrap, dp(46))
                        }
                    }
                    folders.forEachIndexed { index, item ->
                        val tab = tabs.getChildAt(index) as TextView
                        val active = item.id == folder
                        tab.isSelected = active
                        tab.setTextColor(if (active) blue else muted)
                        if (active) tab.post {
                            if (tab.parent === tabs && tab.isSelected) {
                                tabs.highlight(tab, animateSwitch)
                                val x = tab.left - (strip.width - tab.width) / 2
                                if (motionEnabled()) strip.smoothScrollTo(x, 0) else strip.scrollTo(x, 0)
                            }
                        }
                    }
                }
                orderedState.value = folders
            }
        }
        root.addView(composed {
            ChatListScreen(client, pictures, memory, query, compact, orderedState.value, strip,
                { scrollTop = it }, ::chatActions, { reportAdFlow(1, 0, 0, it) })
        }, weight())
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
        actionSheet(current.title.ifBlank { ui("未命名会话") }, items) { actions[it]() }
    }


    private val pictures get() = repository.pictures
    private var closeImage: (() -> Unit)? by androidx.compose.runtime.mutableStateOf(null)
    private fun viewImage(file: Int, title: String) {
        if (file <= 0 || isFinishing || isDestroyed || closeImage != null) return
        val image = pictures.Picture(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = title
        }
        val layer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(image, fill, fill)
            isFocusableInTouchMode = true
        }
        val oldAccess = root.importantForAccessibility
        var unregister: (() -> Unit)? = null
        fun close() {
            if (layer.parent !== pages) return
            unregister?.invoke()
            layer.animate().cancel()
            pages.removeView(layer)
            root.importantForAccessibility = oldAccess
            closeImage = null
        }
        hideKeyboard()
        closeImage = ::close
        layer.setOnClickListener { close() }
        layer.addView(tool(R.drawable.ic_menu_revert, ui("返回")) { close() }.apply { setColorFilter(Color.WHITE) },
            FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START or Gravity.TOP))
        root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        pages.addView(layer, fill, fill)
        layer.requestFocus()
        if (Build.VERSION.SDK_INT >= 33) {
            val back = OnBackInvokedCallback { close() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, back)
            unregister = { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back) }
        }
        if (motionEnabled()) {
            layer.alpha = 0f
            layer.scaleX = 0.96f; layer.scaleY = 0.96f
            layer.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(easing).start()
        }
        image.bind(file, AVATAR_EDGE, null) {
            if (layer.parent === pages) {
                close()
                Toast.makeText(this, ui("图片加载失败，请重试"), Toast.LENGTH_SHORT).show()
            }
        }
    }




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

    private fun canSend(id: Long): Boolean {
        val s = client.state.value
        return !isFinishing && !isDestroyed && !isChangingConfigurations && page?.chat == id &&
            s.auth == Auth.READY && s.selected?.id == id && !s.sending && memory.pending == null &&
            (s.selected.kind != ChatKind.CHANNEL || s.selected.canSend) &&
            (s.selected.kind != ChatKind.SECRET || s.selected.secretState == SecretState.READY)
    }

    private fun reportAdFlow(kind: Int, chatId: Long, messageId: Long, uniqueId: Long) {
        fun send(option: String) {
            client.reportAd(kind, chatId, messageId, uniqueId, option) { result ->
                runOnUiThread {
                    when (result.type) {
                        "reportSponsoredResultOk" -> Toast.makeText(this, ui("已提交举报"), Toast.LENGTH_SHORT).show()
                        "reportSponsoredResultOptionRequired" -> {
                            val opts = result.optJSONArray("options") ?: return@runOnUiThread
                            val labels = mutableListOf<String>()
                            val ids = mutableListOf<String>()
                            for (i in 0 until opts.length()) {
                                val o = opts.optJSONObject(i) ?: continue
                                labels.add(o.optString("text"))
                                ids.add(o.optString("id"))
                            }
                            if (labels.isNotEmpty()) dialog = MaterialAlertDialogBuilder(this)
                                .setTitle(ui(result.optString("title").ifBlank { "举报广告" }))
                                .setItems(labels.toTypedArray()) { _, index -> send(ids[index]) }
                                .setNegativeButton(ui("取消"), null).show()
                        }
                        "reportSponsoredResultFailed" ->
                            Toast.makeText(this, ui("广告已过期或不存在"), Toast.LENGTH_SHORT).show()
                        else -> Toast.makeText(this, result.errorMessage() ?: ui("举报失败"), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        send("")
    }

    private fun openUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, ui("无法打开链接"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun pressButton(chatId: Long, message: Message, button: MessageButton) {
        when (button.kind) {
            ButtonKind.CALLBACK, ButtonKind.CALLBACK_PASSWORD -> {
                val s = client.state.value
                if (s.auth != Auth.READY || s.selected?.id != chatId) return
                if (button.kind == ButtonKind.CALLBACK_PASSWORD) {
                    val input = EditText(this).apply {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                        hint = ui("密码")
                    }
                    MaterialAlertDialogBuilder(this).setTitle(ui("输入密码")).setView(input)
                        .setPositiveButton(ui("确定")) { _, _ ->
                            sendCallback(chatId, message.id, button.value, input.text?.toString().orEmpty())
                        }
                        .setNegativeButton(ui("取消"), null).show()
                } else {
                    sendCallback(chatId, message.id, button.value, null)
                }
            }
            ButtonKind.URL -> if (button.value.isNotBlank()) openUrl(button.value)
            ButtonKind.WEB_APP -> {
                val s = client.state.value
                val selected = s.selected?.takeIf { it.id == chatId }
                val bot = message.viaBotId.takeIf { it > 0 }
                    ?: selected?.peerId?.takeIf { it > 0 }
                    ?: selected?.id?.takeIf { selected.kind == ChatKind.PRIVATE }
                    ?: message.senderId.takeIf { it > 0 }
                if (button.value.isNotBlank() || bot != null && bot > 0)
                    openBotApp(chatId, bot ?: 0L, button.value, selected?.title.orEmpty())
                else Toast.makeText(this, ui("无法打开此按钮"), Toast.LENGTH_SHORT).show()
            }
            ButtonKind.COPY -> {
                runCatching {
                    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                        ClipData.newPlainText("text", button.value)
                    )
                    Toast.makeText(this, ui("已复制"), Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(this, ui("复制失败"), Toast.LENGTH_SHORT).show()
                }
            }
            else -> Toast.makeText(this, ui("暂不支持此按钮"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendCallback(chatId: Long, messageId: Long, data: String, password: String?) {
        val s = client.state.value
        client.callbackQuery(s.account, s.conversationId, chatId, messageId, data, password) { text, alert, url ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!url.isNullOrBlank()) openUrl(url)
                if (text.isNotBlank()) {
                    if (alert) MaterialAlertDialogBuilder(this).setMessage(text)
                        .setPositiveButton(ui("确定"), null).show()
                    else Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun actionSheet(title: String, items: List<String>, destructive: Int = -1, choose: (Int) -> Unit) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val content = column().apply {
            setBackgroundColor(chrome)
            addView(View(this@MainActivity).apply { background = round(muted, 2) },
                LinearLayout.LayoutParams(dp(34), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(9) })
            addView(label(title, 15, subtle, true).line().apply { pad(20, 14) }, fill, wrap)
            items.forEachIndexed { i, name ->
                val color = if (i != destructive) ink else if (dark) 0xffff8989.toInt() else 0xffc53535.toInt()
                addView(label(name, 16, color).apply {
                    gravity = Gravity.CENTER_VERTICAL; pad(20, 10); minimumHeight = dp(50)
                    background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ice), null, round(white, 0))
                    setOnClickListener { sheet.dismiss(); choose(i) }
                }, fill, wrap)
            }
        }
        sheet.setContentView(ScrollView(this).apply { addView(content, fill, wrap) })
        dialog = sheet
        sheet.show()
    }

    private fun composerSheet(build: LinearLayout.(android.app.Dialog) -> Unit) {
        hideKeyboard()
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val panel = column().apply {
            setBackgroundColor(chrome)
            pad(8, 10)
            addView(View(this@MainActivity).apply { background = round(muted, 2) },
                LinearLayout.LayoutParams(dp(34), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(10) })
            build(sheet)
        }
        sheet.setContentView(ScrollView(this).apply { addView(panel, fill, wrap) })
        dialog = sheet
        sheet.show()
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
    }

    private fun emojis(id: Long, draft: MessageDraft) {
        if (!canSend(id)) return
        composerSheet { sheet ->
            val columns = (resources.configuration.screenWidthDp / 46).coerceIn(5, 10)
            val symbols = "😀 😃 😄 😁 😆 😅 😂 🤣 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😋 😜 🤪 🤗 🤔 🤫 🤭 😎 🥳 😏 😒 😔 🥺 😢 😭 😤 😡 🤯 😱 😴 🤤 😷 🤝 👍 👎 👏 🙌 👋 💪 🙏 🤞 👌 ✌️ ❤️ 🧡 💛 💚 💙 💜 💔 💕 🔥 🎉 🎁 🌹 ✨ ⭐ 🌙 ☀️ 😺 🐶 🐼 🍀 ☕ 🍰 🚀 ✅ 💯"
            symbols.split(' ').chunked(columns).forEach { row ->
                val strip = LinearLayout(this@MainActivity).apply { weightSum = columns.toFloat() }
                row.forEach { symbol ->
                    strip.addView(label(symbol, 25, ink).apply {
                        gravity = Gravity.CENTER
                        setOnClickListener {
                            if (page?.chat == id && canSend(id)) draft.insert(symbol)
                        }
                    }, LinearLayout.LayoutParams(0, dp(46), 1f))
                }
                addView(strip, fill, wrap)
            }
            val bar = LinearLayout(this@MainActivity)
            if (client.state.value.selected?.kind != ChatKind.SECRET) bar.addView(action("收藏贴纸") {
                sheet.dismiss(); if (canSend(id)) stickers(id)
            }, flex())
            bar.addView(action("完成", true) { sheet.dismiss() }, flex())
            addView(bar, fill, wrap)
        }
    }

    private fun attachments(id: Long) {
        if (!canSend(id) || pick != null) return
        composerSheet { sheet ->
            addView(label(ui("发送附件（最多 %d MiB）").format(AttachmentPicker.LIMIT_MIB), 15, ink, true).apply { pad(10, 8) })
            val strip = LinearLayout(this@MainActivity)
            fun option(title: String, icon: String, color: Int, kind: MediaKind) {
                val item = column().apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    pad(0, 8)
                    addView(label(icon, 25, Color.WHITE, true).apply {
                        gravity = Gravity.CENTER; background = round(color, 26)
                    }, dp(52), dp(52))
                    addView(label(ui(title), 13, ink).apply { pad(0, 6) })
                    setOnClickListener {
                        sheet.dismiss()
                        if (canSend(id) && pick == null) chooseFile(id, kind)
                    }
                }
                strip.addView(item, flex())
            }
            option("相册", "▧", 0xff438fea.toInt(), MediaKind.PHOTO)
            option("文档", "▤", 0xff7467da.toInt(), MediaKind.DOCUMENT)
            option("音频", "♫", 0xffee745e.toInt(), MediaKind.AUDIO)
            option("语音", "≋", 0xff27ae84.toInt(), MediaKind.VOICE)
            addView(strip, fill, wrap)
            addView(label(ui("相册可混选图片和视频，最多 10 项"), 13, muted).apply { pad(10, 6) })
        }
    }

    private fun chooseFile(id: Long, kind: MediaKind) {
        requestCode = (requestCode + 1) % 65535
        pick = Pick(id, kind, requestCode)
        try {
            startActivityForResult(AttachmentPicker.intent(kind, id != 0L && kind != MediaKind.VOICE), requestCode)
        } catch (_: Exception) {
            cancelPick()
            Toast.makeText(this, ui("无法打开系统文件选择器"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun stickers(id: Long) {
        val rows = Rows<FavoriteSticker>({ it.fileId.toLong() }) { sticker, recycled ->
            (recycled as? TextView ?: label("", 24, ink).apply { pad(24, 12) }).apply {
                text = sticker.emoji.ifBlank { ui("贴纸") }
            }
        }
        val picker = MaterialAlertDialogBuilder(this).setTitle(ui("收藏贴纸（暂无可选项）"))
            .setAdapter(rows) { _, index ->
                val sticker = rows.items.getOrNull(index) ?: return@setAdapter
                if (canSend(id) && sticker in client.state.value.stickers) client.sendSticker(id, sticker)
            }.setNegativeButton(ui("取消"), null).create()
        dialog = picker
        val refresh: (List<FavoriteSticker>) -> Unit = { items ->
            if (rows.items != items) {
                rows.replace(items)
                picker.setTitle(if (items.isEmpty()) ui("收藏贴纸（暂无可选项）") else ui("发送收藏贴纸"))
            }
        }
        updateStickers = refresh
        picker.setOnDismissListener { if (updateStickers === refresh) updateStickers = null }
        refresh(client.state.value.stickers)
        picker.show()
        client.loadStickers()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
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
        fun valid() = pick === target && if (target.chat != 0L) canSend(target.chat) else client.state.value.let {
            it.account == memory.account && it.panel in setOf(Panel.SETTINGS, Panel.PROFILE) && it.profile != null && it.selected == null
        }
        if (resultCode != RESULT_OK || uris.isEmpty() || !valid() || uris.size > limit || uris.any { it.scheme != "content" }) {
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
                    update(client.state.value)
                }
            }
            update(client.state.value)
        }
        if (target.chat == 0L) return submit("")
        composerSheet { sheet ->
            val previews = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            sheet.setOnDismissListener {
                previews.cancel()
                if (pick === target && copying == null) cancelPick()
            }
            val strip = LinearLayout(this@MainActivity)
            uris.forEachIndexed { i, uri ->
                val frame = FrameLayout(this@MainActivity).apply { background = round(sky, 12); clipToOutline = true }
                val image = ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                frame.addView(image, fill, fill)
                val name = label("${i + 1}", 13, Color.WHITE).line().apply { pad(6, 3); background = round(0x88000000.toInt(), 8) }
                frame.addView(name, FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.START))
                strip.addView(frame, LinearLayout.LayoutParams(dp(134), dp(134)).apply { marginEnd = dp(4) })
                previews.launch {
                    val title = withContext(Dispatchers.IO) {
                        runCatching {
                            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                        }.getOrNull()
                    }
                    name.text = "${i + 1}  " + (title ?: ui("附件"))
                    if (Build.VERSION.SDK_INT >= 29 && target.kind == MediaKind.PHOTO) {
                        image.setImageBitmap(withContext(Dispatchers.IO) {
                            runCatching { contentResolver.loadThumbnail(uri, android.util.Size(320, 320), null) }.getOrNull()
                        })
                    }
                }
            }
            addView(HorizontalScrollView(this@MainActivity).apply { addView(strip) }, fill, wrap)
            val caption = input("添加说明…").apply { maxLines = 4; filters = arrayOf(android.text.InputFilter.LengthFilter(1024)) }
            addView(caption, fill, wrap)
            addView(action("发送", true) {
                submit(caption.text.toString()); sheet.dismiss()
            }.apply { text = ui("发送") + "  (${uris.size})" }, fill, wrap)
        }
    }

    private fun groupProfile(chat: Chat, jump: (Long) -> Unit, tag: String? = null) {
        if (closeProfile != null || (tag == null && chat.kind !in setOf(ChatKind.PRIVATE, ChatKind.GROUP, ChatKind.CHANNEL))) return
        hideKeyboard()
        val account = client.state.value.account
        val sheet = FrameLayout(this)
        fun close() {
            hideKeyboard()
            pages.removeView(sheet)
            root.visibility = View.VISIBLE
            closeProfile = null
        }
        closeProfile = ::close
        root.visibility = View.INVISIBLE
        val thumbs = appearance.getBoolean("thumbnails", true) && !appearance.getBoolean("power", false)
        sheet.addView(composed {
            PeerProfile(client, pictures, account, chat, tag, thumbs, ::close,
                onJump = { close(); jump(it) },
                onMedia = { viewMedia(this, client, chat.id, it) },
                onBot = { close(); openBotApp(chat.id, it.userId, it.menuUrl, it.name.ifBlank { chat.title }) },
                onMenu = { close(); chatMenu(chat.id, jump) })
        }, fill, fill)
        pages.addView(sheet, fill, fill)
        sheet.enter(x = 24)
    }

    private fun chatSearch(chatId: Long, jump: (Long) -> Unit) {
        if (closeProfile != null) return
        hideKeyboard()
        val account = client.state.value.account
        val sheet = column().apply { setBackgroundColor(white) }
        fun current() = sheet.parent === pages && client.state.value.let { it.account == account && it.selected?.id == chatId }
        fun close() {
            hideKeyboard()
            pages.removeView(sheet)
            root.visibility = View.VISIBLE
            closeProfile = null
            refreshProfile = null
        }
        closeProfile = ::close
        root.visibility = View.INVISIBLE
        pages.addView(sheet, fill, fill)
        val (box, field) = searchBox("搜索消息")
        val header = LinearLayout(this).apply {
            setBackgroundColor(toolbarColor); gravity = Gravity.CENTER_VERTICAL
            addView(tool(R.drawable.ic_menu_revert, ui("返回")) { close() })
        }
        header.addView(box, flex().apply { rightMargin = dp(10) })
        sheet.addView(header, fill, dp(56))
        val list = listView()
        val hint = label(ui("输入关键词搜索聊天记录"), 15, muted).apply {
            gravity = Gravity.CENTER
            pad(12, 24)
        }
        val body = FrameLayout(this).apply {
            addView(list, FrameLayout.LayoutParams(fill, fill))
            addView(hint, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER))
        }
        val rows = Rows<Message>({ it.id }) { m, recycled ->
            val row = recycled as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                pad(14, 10)
                addView(label("", 15, ink).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                addView(label("", 13, subtle).line())
            }
            val title = row.getChildAt(0) as TextView
            val meta = row.getChildAt(1) as TextView
            val preview = m.bubbleContent().text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                ?: m.attachment?.let { a -> a.name.ifBlank { ui("媒体") } } ?: ui("消息")
            title.text = preview
            val stamp = DateFormat.format("yyyy-MM-dd HH:mm", Date(m.date * 1000L)).toString()
            meta.text = listOf(m.sender, stamp).filter { it.isNotBlank() }.joinToString(" · ")
            row.setOnClickListener { if (current()) { close(); jump(m.id) } }
            row
        }
        list.adapter = rows
        sheet.addView(body, weight())
        var seq = 0
        var pending: Runnable? = null
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        fun search(term: String) {
            val mine = ++seq
            if (term.isBlank()) {
                rows.replace(emptyList()); hint.text = ui("输入关键词搜索聊天记录"); hint.visibility = View.VISIBLE
                return
            }
            hint.text = ui("正在搜索…"); hint.visibility = View.VISIBLE
            client.searchChatMessages(chatId, term, 0L) { found, _ ->
                runOnUiThread {
                    if (!current() || mine != seq) return@runOnUiThread
                    rows.replace(found)
                    hint.text = ui("没有匹配的消息")
                    hint.visibility = if (found.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable) {
                pending?.let(handler::removeCallbacks)
                val term = s.toString().trim()
                val run = Runnable { if (current()) search(term) }
                pending = run
                handler.postDelayed(run, 300L)
            }
        })
        field.requestFocus()
        field.post {
            if (field.isAttachedToWindow && field.hasFocus()) {
                getSystemService(InputMethodManager::class.java)?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
            }
        }
        sheet.enter(x = 24)
    }

    private fun pinnedList(chatId: Long, jump: (Long) -> Unit, onSelect: (Message) -> Unit = {}) {
        if (closeProfile != null) return
        hideKeyboard()
        val account = client.state.value.account
        val sheet = column().apply { setBackgroundColor(white) }
        fun current() = sheet.parent === pages && client.state.value.let { it.account == account && it.selected?.id == chatId }
        fun close() {
            hideKeyboard()
            pages.removeView(sheet)
            root.visibility = View.VISIBLE
            closeProfile = null
            refreshProfile = null
        }
        val title = label(ui("置顶消息"), 18, headerInk, true).line()
        val header = LinearLayout(this).apply {
            setBackgroundColor(toolbarColor); gravity = Gravity.CENTER_VERTICAL
            addView(tool(R.drawable.ic_menu_revert, ui("返回")) { close() })
            addView(title, flex())
        }
        sheet.addView(header, fill, dp(56))
        val list = listView()
        val empty = label(ui("暂无置顶消息"), 15, muted).apply {
            gravity = Gravity.CENTER; pad(12, 24)
        }
        fun kindName(kind: MediaKind): String = ui(when (kind) {
            MediaKind.PHOTO -> "图片"
            MediaKind.VIDEO -> "视频"
            MediaKind.AUDIO -> "音频"
            MediaKind.VOICE -> "语音"
            MediaKind.DOCUMENT -> "文件"
            MediaKind.STICKER -> "贴纸"
        })
        fun kindColor(kind: MediaKind): Int = when (kind) {
            MediaKind.PHOTO -> 0xff3d8fd6.toInt()
            MediaKind.VIDEO -> 0xff5b6b7c.toInt()
            MediaKind.AUDIO -> 0xffee745e.toInt()
            MediaKind.VOICE -> 0xff27ae84.toInt()
            MediaKind.DOCUMENT -> 0xff7467da.toInt()
            MediaKind.STICKER -> 0xffd05a9a.toInt()
        }
        fun durationText(seconds: Int): String {
            val s = seconds.coerceAtLeast(0)
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
            else "%d:%02d".format(s / 60, s % 60)
        }
        val rows = Rows<Message>({ it.id }) { m, recycled ->
            val row = recycled as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; pad(12, 8)
                addView(FrameLayout(this@MainActivity).apply {
                    clipToOutline = true
                    addView(pictures.Picture(this@MainActivity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }, FrameLayout.LayoutParams(fill, fill))
                    addView(label("", 22, Color.WHITE, true).apply {
                        gravity = Gravity.CENTER
                        tag = "symbol"
                    }, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER))
                    addView(label("", 10, Color.WHITE, true).apply {
                        gravity = Gravity.CENTER
                        pad(4, 1)
                        background = round(0x99000000.toInt(), 8)
                        tag = "kind"
                    }, FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                        bottomMargin = dp(3)
                    })
                }, dp(58), dp(58))
                addView(column().apply {
                    pad(12, 0)
                    addView(label("", 15, ink).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                    addView(label("", 13, subtle).line())
                }, flex())
                addView(label(ui("取消置顶"), 13, blue, true).apply { pad(10, 10) })
            }
            val thumbBox = row.getChildAt(0) as FrameLayout
            val picture = thumbBox.getChildAt(0) as Pictures.Picture
            val symbol = thumbBox.findViewWithTag<TextView>("symbol")
            val kindBadge = thumbBox.findViewWithTag<TextView>("kind")
            val lines = row.getChildAt(1) as LinearLayout
            val a = m.attachment
            val caption = m.bubbleContent().text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            val preview = caption ?: when (a?.kind) {
                MediaKind.DOCUMENT -> a.name.ifBlank { ui("文件") }
                MediaKind.AUDIO -> a.name.ifBlank { ui("音频") }
                MediaKind.PHOTO -> ui("图片")
                MediaKind.VIDEO -> ui("视频")
                MediaKind.VOICE -> ui("语音")
                MediaKind.STICKER -> ui("贴纸")
                null -> ui("消息")
            }
            (lines.getChildAt(0) as TextView).text = preview
            val stamp = DateFormat.format("yyyy-MM-dd HH:mm", Date(m.date * 1000L)).toString()
            val meta = ArrayList<String>()
            if (a != null) {
                meta += kindName(a.kind)
                if (a.kind == MediaKind.DOCUMENT && a.name.isNotBlank() && a.name != preview) meta += a.name
                if (a.duration > 0 && a.kind in setOf(MediaKind.VIDEO, MediaKind.AUDIO, MediaKind.VOICE)) meta += durationText(a.duration)
                if (a.bytes > 0) meta += Formatter.formatShortFileSize(this@MainActivity, a.bytes)
            }
            if (m.sender.isNotBlank()) meta += m.sender
            meta += stamp
            (lines.getChildAt(1) as TextView).text = meta.joinToString(" · ")
            if (a == null) {
                thumbBox.visibility = View.GONE
            } else {
                thumbBox.visibility = View.VISIBLE
                thumbBox.background = round(kindColor(a.kind), 14)
                val showThumb = !a.spoiler && a.previewId > 0
                picture.visibility = if (showThumb) View.VISIBLE else View.GONE
                picture.bind(if (showThumb) a.previewId else 0, 160)
                symbol.visibility = if (showThumb) View.GONE else View.VISIBLE
                symbol.text = when (a.kind) {
                    MediaKind.PHOTO -> "▧"
                    MediaKind.VIDEO -> "▶"
                    MediaKind.AUDIO -> "♫"
                    MediaKind.VOICE -> "≋"
                    MediaKind.DOCUMENT -> "▤"
                    MediaKind.STICKER -> "◈"
                }
                kindBadge.text = kindName(a.kind)
            }
            row.setOnClickListener {
                if (current()) {
                    onSelect(m)
                    close()
                    jump(m.pinTargetId.takeIf { it != 0L } ?: m.id)
                }
            }
            (row.getChildAt(2) as TextView).setOnClickListener {
                if (current()) client.pinMessage(chatId, m.id, false)
            }
            row
        }
        val body = FrameLayout(this).apply {
            addView(list, FrameLayout.LayoutParams(fill, fill))
            addView(empty, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER))
        }
        sheet.addView(body, weight())
        list.adapter = rows
        list.emptyView = empty
        closeProfile = ::close
        root.visibility = View.INVISIBLE
        pages.addView(sheet, fill, fill)
        refreshProfile = { s ->
            if (current()) {
                val items = s.pinnedMessages
                rows.replace(items)
                title.text = ui("置顶消息") + if (items.isEmpty()) "" else " (${items.size})"
            }
        }
        refreshProfile?.invoke(client.state.value)
        sheet.enter(x = 24)
    }

    private fun openBotApp(chatId: Long, botUserId: Long, rawUrl: String, title: String) {
        val s = client.state.value
        if (s.auth != Auth.READY || s.selected?.id != chatId) return
        val account = s.account
        client.openBotWebApp(chatId, botUserId, rawUrl) { launchId, url ->
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    if (launchId > 0L) client.closeWebApp(launchId)
                    return@runOnUiThread
                }
                val now = client.state.value
                val ok = now.auth == Auth.READY && now.account == account && now.selected?.id == chatId
                if (!ok || (launchId > 0L && !url.startsWith("http", true))) {
                    if (launchId > 0L) client.closeWebApp(launchId)
                    return@runOnUiThread
                }
                if (launchId > 0L) showWebApp(title, launchId, url)
                else if (url.isNotBlank()) openUrl(url)
            }
        }
    }

    private fun showWebApp(title: String, launchId: Long, url: String) {
        if (closeProfile != null) {
            if (launchId > 0L) client.closeWebApp(launchId)
            return
        }
        if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) {
            if (launchId > 0L) client.closeWebApp(launchId)
            return
        }
        hideKeyboard()
        val sheet = column().apply { setBackgroundColor(white) }
        var closed = false
        var web: WebView? = null
        fun close() {
            if (closed) return
            closed = true
            hideKeyboard()
            web?.let { view ->
                (view.parent as? ViewGroup)?.removeView(view)
                view.stopLoading()
                view.loadUrl("about:blank")
                view.destroy()
            }
            web = null
            pages.removeView(sheet)
            root.visibility = View.VISIBLE
            closeProfile = null
            refreshProfile = null
            if (launchId > 0L) client.closeWebApp(launchId)
        }
        closeProfile = ::close
        val header = LinearLayout(this).apply {
            setBackgroundColor(toolbarColor); gravity = Gravity.CENTER_VERTICAL
            addView(tool(R.drawable.ic_menu_revert, ui("返回")) { close() })
            addView(label(title.ifBlank { ui("机器人页面") }, 18, headerInk, true).line(), flex())
        }
        sheet.addView(header, fill, dp(56))
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE
        }
        sheet.addView(progress, fill, dp(3))
        val view = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mediaPlaybackRequiresUserGesture = false
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    progress.visibility = View.GONE
                }
                override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                    val target = request?.url?.toString().orEmpty()
                    return !(target.startsWith("http://", true) || target.startsWith("https://", true))
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progress.progress = newProgress
                    progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                }
            }
            loadUrl(url)
        }
        web = view
        sheet.addView(view, weight())
        root.visibility = View.INVISIBLE
        pages.addView(sheet, fill, fill)
        sheet.enter(x = 0)
    }



    private fun messageMenu(id: Long, message: Message) {
        val actions = linkedMapOf<String, () -> Unit>()
        val content = message.bubbleContent()
        actions[ui("回复")] = { messageInput(id, message, false) }
        actions[ui("转发")] = { forwardTo(id, message.id) }
        if (content.text.isNotBlank()) {
            actions[ui("复制文本")] = {
                getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                    ClipData.newPlainText(message.sender.ifBlank { ui("消息") }, content.text))
                Toast.makeText(this, ui("已复制文本"), Toast.LENGTH_SHORT).show()
            }
        }
        message.attachment?.let { item ->
            actions[ui("保存到本地")] = { saveAttachment(id, message, item) }
            if (message.shareable && item.path.isBlank() && !item.downloading) {
                actions[ui("下载")] = {
                    val now = client.state.value
                    if (now.selected?.id == id && now.messages.any { it.id == message.id && it.shareable && it.attachment?.fileId == item.fileId })
                        client.download(item.fileId)
                }
            }
        }
        if (message.outgoing && message.editableText) {
            actions[ui("编辑")] = { messageInput(id, message, true) }
        }
        val chat = client.state.value.selected
        if (chat?.kind != null && chat.kind != ChatKind.SECRET && message.id > 0) {
            val pinned = client.state.value.pinnedMessages.any { it.id == message.id }
            actions[if (pinned) ui("取消置顶") else ui("置顶")] = {
                if (!pinned) getSharedPreferences("display", MODE_PRIVATE).edit().remove("pin_$id").apply()
                client.pinMessage(id, message.id, !pinned)
            }
        }
        val private = chat?.kind == ChatKind.PRIVATE || chat?.kind == ChatKind.SECRET
        val label = if (private) ui("仅为我删除") else ui("删除")
        actions[label] = {
            val title = if (private) ui("仅为我删除这条消息？") else ui("删除这条消息？")
            dialog = MaterialAlertDialogBuilder(this).setTitle(title)
                .setPositiveButton(label) { _, _ ->
                    if (client.state.value.selected?.id == id) client.delete(id, message.id)
                }.setNegativeButton(ui("取消"), null).show()
        }
        actionSheet(ui("消息操作"), actions.keys.toList(), actions.size - 1) { actions.values.elementAt(it)() }
    }

    private fun messageInput(id: Long, message: Message, editing: Boolean) {
        val field = input(if (editing) "编辑消息" else "输入回复…").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 6
            if (editing) {
                setText(message.text)
                setSelection(length())
            }
        }
        val editor = MaterialAlertDialogBuilder(this).setTitle(if (editing) ui("编辑消息") else ui("回复消息"))
            .setView(field).setNegativeButton(ui("取消"), null)
            .setPositiveButton(if (editing) ui("保存") else ui("发送"), null).show()
        dialog = editor
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = field.text.toString()
            when {
                text.isBlank() -> field.error = ui("请输入消息内容")
                !canSend(id) || pick != null -> field.error = ui("暂时无法提交，请稍后重试")
                else -> {
                    if (editing) client.edit(id, message.id, text) else client.reply(id, message.id, text)
                    editor.dismiss()
                }
            }
        }
    }

    private fun forwardTo(id: Long, messageId: Long) {
        val targets = client.state.value.chats.filter { it.id != id && it.kind != ChatKind.SECRET }
        if (targets.isEmpty()) {
            Toast.makeText(this, ui("列表中没有其他会话"), Toast.LENGTH_SHORT).show()
            return
        }
        dialog = MaterialAlertDialogBuilder(this).setTitle(ui("转发到"))
            .setItems(targets.map { it.displayTitle() }.toTypedArray()) { _, index ->
                val target = targets[index]
                if (canSend(id) && pick == null && client.state.value.chats.any { it.id == target.id }) {
                    client.forward(id, messageId, target.id)
                } else Toast.makeText(this, ui("暂时无法转发，请重试"), Toast.LENGTH_SHORT).show()
            }.setNegativeButton("取消", null).show()
    }

    private fun sendCommand(id: Long, account: Int, conversationId: Long, command: String) {
        if (canSend(id) && pick == null && copying == null)
            client.sendCommand(account, conversationId, id, command)
    }

    private fun chatMenu(chatId: Long, jump: (Long) -> Unit) {
        val state = client.state.value
        val chat = state.selected?.takeIf { it.id == chatId } ?: return
        val muted = chat.isMuted(state.mutedScopes)
        val items = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        items += ui(if (muted) "取消静音" else "静音"); actions += { client.muteChat(chat, !muted) }
        items += ui("搜索"); actions += { chatSearch(chatId, jump) }
        items += ui("清空历史记录"); actions += { clearHistoryDialog(chat) }
        if (chat.canReport) { items += ui("举报"); actions += { reportChatFlow(chat) } }
        items += ui("删除并屏蔽"); actions += { deleteChatDialog(chat) }
        actionSheet(chat.title.ifBlank { ui("会话操作") }, items, destructive = items.size - 1) { index -> actions[index]() }
    }

    private fun clearHistoryDialog(chat: Chat) {
        fun apply(revoke: Boolean) {
            MaterialAlertDialogBuilder(this).setTitle(ui("清空历史记录？"))
                .setMessage(ui("将删除此会话中的全部消息，且无法恢复。"))
                .setNegativeButton(ui("取消"), null)
                .setPositiveButton(ui("清空")) { _, _ -> client.clearHistory(chat, revoke) }.show()
        }
        if (chat.canDeleteForAll) {
            actionSheet(ui("清空历史记录"), listOf(ui("仅在我的设备上删除"), ui("为所有人删除")), 0) { index ->
                apply(index == 1)
            }
        } else apply(false)
    }

    private fun deleteChatDialog(chat: Chat) {
        MaterialAlertDialogBuilder(this).setTitle(ui("删除并屏蔽？"))
            .setMessage(ui(if (chat.kind == ChatKind.PRIVATE)
                "删除此会话并屏蔽该用户，对方将无法再向你发送消息。" else "删除此会话并屏蔽该来源，不再接收其消息。"))
            .setNegativeButton(ui("取消"), null)
            .setPositiveButton(ui("删除并屏蔽")) { _, _ -> client.deleteChat(chat, true) }.show()
    }

    private fun reportChatFlow(chat: Chat) {
        fun submit(optionId: String, text: String, selected: List<Long>) {
            client.reportChat(chat.id, selected, optionId, text) { result ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    when (result.type) {
                        "reportChatResultOk" ->
                            Toast.makeText(this, ui("已提交举报"), Toast.LENGTH_SHORT).show()
                        "reportChatResultOptionRequired" -> {
                            val opts = result.optJSONArray("options") ?: return@runOnUiThread
                            val labels = mutableListOf<String>()
                            val ids = mutableListOf<String>()
                            for (i in 0 until opts.length()) {
                                val o = opts.optJSONObject(i) ?: continue
                                labels.add(o.optString("text"))
                                ids.add(o.optString("id"))
                            }
                            if (labels.isNotEmpty()) actionSheet(ui(result.optString("title").ifBlank { "举报" }), labels) { index ->
                                submit(ids[index], text, selected)
                            }
                        }
                        "reportChatResultTextRequired" -> {
                            val option = result.optString("option_id")
                            val input = EditText(this).apply { hint = ui("补充说明（可选）") }
                            MaterialAlertDialogBuilder(this).setTitle(ui("举报")).setView(input)
                                .setNegativeButton(ui("取消"), null)
                                .setPositiveButton(ui("提交")) { _, _ ->
                                    submit(option, input.text?.toString().orEmpty(), selected)
                                }.show()
                        }
                        "reportChatResultMessagesRequired" -> {
                            val messages = client.state.value.messages.takeLast(50)
                            if (messages.isEmpty()) {
                                Toast.makeText(this, ui("暂无可举报的消息"), Toast.LENGTH_SHORT).show()
                                return@runOnUiThread
                            }
                            val labels = messages.map { m ->
                                val body = m.bubbleContent().text.ifBlank { m.text }.ifBlank { m.attachment?.name.orEmpty() }
                                (m.sender.ifBlank { ui("消息") } + "：" + body).replace('\n', ' ').take(90)
                            }
                            val checked = BooleanArray(messages.size)
                            MaterialAlertDialogBuilder(this).setTitle(ui("选择要举报的消息"))
                                .setMultiChoiceItems(labels.toTypedArray(), checked) { _, i, v -> checked[i] = v }
                                .setNegativeButton(ui("取消"), null)
                                .setPositiveButton(ui("举报")) { _, _ ->
                                    val ids = messages.filterIndexed { idx, _ -> checked[idx] }.map { it.id }
                                    if (ids.isEmpty()) Toast.makeText(this, ui("请选择至少一条消息"), Toast.LENGTH_SHORT).show()
                                    else submit(optionId, text, ids)
                                }.show()
                        }
                        else -> Toast.makeText(this, result.errorMessage() ?: ui("举报失败"), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        submit("", "", emptyList())
    }

    private fun conversation(id: Long) {
        val jumpToMessage: (Long) -> Unit = { client.jumpToMessage(id, it) }
        fun endSecret() {
            dialog = MaterialAlertDialogBuilder(this).setTitle(ui("结束秘密聊天？"))
                .setMessage(ui("双方将无法在此会话继续发送消息。"))
                .setNegativeButton(ui("取消"), null).setPositiveButton(ui("结束")) { _, _ -> client.closeSecret(id) }.show()
        }
        root.addView(composed {
            ConversationBar(client, id, pictures, ::goBack, ::viewImage,
                { groupProfile(it, jumpToMessage) }, { chatMenu(id, jumpToMessage) }, ::endSecret)
        }, fill, wrap)
        val pinHeading = label(ui("置顶消息"), 12, blue, true)
        val pinText = label("", 14, ink).line()
        val pinThumb = FrameLayout(this).apply {
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(10) }
            addView(pictures.Picture(this@MainActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }, FrameLayout.LayoutParams(fill, fill))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_chat_pin)
                setColorFilter(Color.WHITE)
                tag = "pinicon"
                setPadding(dp(7), dp(7), dp(7), dp(7))
            }, FrameLayout.LayoutParams(fill, fill))
            addView(label("", 15, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                tag = "symbol"
            }, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER))
        }
        var pinnedIndex = 0
        fun pinKindColor(kind: MediaKind): Int = when (kind) {
            MediaKind.PHOTO -> 0xff3d8fd6.toInt()
            MediaKind.VIDEO -> 0xff5b6b7c.toInt()
            MediaKind.AUDIO -> 0xffee745e.toInt()
            MediaKind.VOICE -> 0xff27ae84.toInt()
            MediaKind.DOCUMENT -> 0xff7467da.toInt()
            MediaKind.STICKER -> 0xffd05a9a.toInt()
        }
        fun effectivePinned(state: Screen): List<Message> {
            val selected = state.selected
            if (selected?.id != id || selected.kind == ChatKind.SECRET) return emptyList()
            val items = state.pinnedMessages
            val hidden = getSharedPreferences("display", MODE_PRIVATE).getLong("pin_$id", 0L)
            return if (items.size == 1 && items[0].id == hidden) emptyList() else items
        }
        val pinListButton = MaterialButton(this).apply {
            text = ui("列表")
            textSize = 13f
            isAllCaps = false
            minWidth = 0; minimumWidth = 0
            minHeight = 0; minimumHeight = 0
            insetTop = 0; insetBottom = 0
            setPadding(dp(14), 0, dp(14), 0)
            cornerRadius = dp(16)
            backgroundTintList = android.content.res.ColorStateList.valueOf(blue)
            setTextColor(white)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(wrap, dp(32)).apply { marginEnd = dp(4) }
            contentDescription = ui("全部置顶消息")
            visibility = View.GONE
        }
        val pinClose = label("×", 22, muted).apply {
            gravity = Gravity.CENTER
            pad(12, 4)
            contentDescription = ui("取消置顶")
        }
        val pinBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(NeroStyle.tint(sky))
            pad(12, 8)
            addView(View(this@MainActivity).apply {
                setBackgroundColor(blue)
                layoutParams = LinearLayout.LayoutParams(dp(3), dp(32)).apply { marginEnd = dp(8) }
            })
            addView(pinThumb)
            addView(column().apply {
                addView(pinHeading)
                addView(pinText)
            }, flex())
            addView(pinListButton)
            addView(pinClose)
        }
        fun renderPinned(state: Screen) {
            val pinned = effectivePinned(state)
            pinBanner.visibility = if (pinned.isEmpty()) View.GONE else View.VISIBLE
            if (pinned.isEmpty()) {
                pinnedIndex = 0
                return
            }
            pinnedIndex = pinnedIndex.coerceIn(0, pinned.lastIndex)
            val pin = pinned[pinnedIndex]
            pinHeading.text = if (pinned.size > 1) ui("置顶消息") + " · " + (pinnedIndex + 1) + "/" + pinned.size else ui("置顶消息")
            pinListButton.visibility = if (pinned.size > 1) View.VISIBLE else View.GONE
            pinClose.visibility = if (pinned.size > 1) View.GONE else View.VISIBLE
            val target = if (pin.pinTargetId != 0L) state.messages.firstOrNull { it.id == pin.pinTargetId } else null
            val source = target ?: pin
            val content = source.bubbleContent()
            val pa = source.attachment
            val showThumb = pa != null && !pa.spoiler && pa.previewId > 0
            val pinPicture = pinThumb.getChildAt(0) as Pictures.Picture
            val pinIcon = pinThumb.findViewWithTag<ImageView>("pinicon")
            val pinSymbol = pinThumb.findViewWithTag<TextView>("symbol")
            pinThumb.background = round(if (pa != null) pinKindColor(pa.kind) else blue, 8)
            pinPicture.visibility = if (showThumb) View.VISIBLE else View.GONE
            pinPicture.bind(if (showThumb) pa.previewId else 0, 80)
            pinIcon.visibility = if (pa == null) View.VISIBLE else View.GONE
            pinSymbol.visibility = if (pa != null && !showThumb) View.VISIBLE else View.GONE
            pinSymbol.text = when (pa?.kind) {
                MediaKind.PHOTO -> "▧"
                MediaKind.VIDEO -> "▶"
                MediaKind.AUDIO -> "♫"
                MediaKind.VOICE -> "≋"
                MediaKind.DOCUMENT -> "▤"
                MediaKind.STICKER -> "◈"
                else -> ""
            }
            val preview = content.text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                ?: source.attachment?.let { a ->
                    a.name.ifBlank {
                        when (a.kind) {
                            MediaKind.PHOTO -> ui("图片")
                            MediaKind.VIDEO -> ui("视频")
                            MediaKind.AUDIO -> ui("音频")
                            MediaKind.VOICE -> ui("语音")
                            MediaKind.STICKER -> ui("贴纸")
                            else -> ui("附件")
                        }
                    }
                } ?: ui("置顶消息")
            pinText.setTextIfChanged(preview.take(120))
        }
        pinListButton.setOnClickListener {
            pinnedList(id, jumpToMessage) { m ->
                val index = effectivePinned(client.state.value).indexOfFirst { it.id == m.id }
                if (index >= 0) {
                    pinnedIndex = index
                    renderPinned(client.state.value)
                }
            }
        }
        pinClose.setOnClickListener {
            val items = effectivePinned(client.state.value)
            val pin = items.getOrNull(pinnedIndex.coerceIn(0, items.lastIndex.coerceAtLeast(0))) ?: return@setOnClickListener
            dialog = MaterialAlertDialogBuilder(this@MainActivity).setTitle(ui("取消置顶"))
                .setMessage(ui("从置顶消息中移除这条消息？"))
                .setPositiveButton(ui("移除")) { _, _ ->
                    getSharedPreferences("display", MODE_PRIVATE).edit().putLong("pin_$id", pin.id).apply()
                    client.pinMessage(id, pin.id, false)
                    renderPinned(client.state.value)
                }.setNegativeButton(ui("取消"), null).show()
        }
        pinBanner.visibility = View.GONE
        root.addView(pinBanner, fill, wrap)
        var lastTyping = 0L
        val draft = MessageDraft(memory.drafts[id].orEmpty()) { text ->
            if (text.isEmpty()) memory.drafts.remove(id) else memory.drafts[id] = text
            val now = System.currentTimeMillis()
            if (text.isNotEmpty() && canSend(id) && now - lastTyping > 1500L) {
                lastTyping = now
                client.typing(id)
            }
        }
        var visible = emptySet<Long>()
        pinBanner.setOnClickListener {
            val state = client.state.value
            val items = effectivePinned(state)
            if (items.isEmpty()) return@setOnClickListener
            pinnedIndex = pinnedIndex.coerceIn(0, items.lastIndex)
            val currentTarget = items[pinnedIndex].pinTargetId.takeIf { it != 0L } ?: items[pinnedIndex].id

            if (currentTarget in visible) pinnedIndex = (pinnedIndex + 1) % items.size
            val pin = items[pinnedIndex]
            jumpToMessage(pin.pinTargetId.takeIf { it != 0L } ?: pin.id)
            renderPinned(state)
        }
        root.addView(composed {
            ConversationTimeline(client, id, { collection != null && closeImage == null && closeProfile == null },
                visible = { ids ->
                    visible = ids
                    val state = client.state.value
                    val index = effectivePinned(state).indexOfFirst { it.id in ids || it.pinTargetId in ids }
                    if (index >= 0 && index != pinnedIndex) {
                        pinnedIndex = index
                        renderPinned(state)
                    }
                }, open = { ad ->
                    client.clickSponsored(id, ad.id, false)
                    if (ad.sponsorUrl.isNotBlank()) openUrl(ad.sponsorUrl)
                }, report = { reportAdFlow(0, id, it.id, 0) }) { group, timestamps, highlight ->
                androidx.compose.ui.viewinterop.AndroidView(factory = { MessageRow() }, update = { row ->
                    row.bind(id, group, timestamps, { tag ->
                        client.state.value.selected?.takeIf { it.id == id }?.let { groupProfile(it, jumpToMessage, tag) }
                    }) { msg -> if (canSend(id)) draft.mention(msg.senderUsername) }
                    if (highlight != 0L) row.flash(highlight)
                }, modifier = androidx.compose.ui.Modifier.fillMaxWidth())
            }
        }, weight())
        val preparing = androidx.compose.runtime.mutableStateOf(copying != null)
        fun chooseCommand() {
            val state = client.state.value
            val items = state.botCommands
            if (state.auth == Auth.READY && state.selected?.id == id && items.isNotEmpty()) {
                val labels = items.map { listOf(it.text, it.description).filter(String::isNotBlank).joinToString("  ·  ") }
                dialog = MaterialAlertDialogBuilder(this).setTitle(ui("机器人命令"))
                    .setItems(labels.toTypedArray()) { _, index ->
                        val item = items[index]
                        if (item in client.state.value.botCommands)
                            sendCommand(id, state.account, state.conversationId, item.text)
                    }.setNegativeButton(ui("取消"), null).show()
            }
        }
        fun botMenu() {
            val state = client.state.value
            val bot = state.bot?.takeIf { state.auth == Auth.READY && state.selected?.id == id }
            if (bot != null && (bot.menuUrl.isNotBlank() || bot.hasMainWebApp))
                openBotApp(id, bot.userId, bot.menuUrl, bot.name)
            else chooseCommand()
        }
        fun submitMessage() {
            val s = client.state.value
            val text = draft.value.text
            if (canSend(id) && pick == null && text.isNotBlank()) {
                memory.pending = Pending(id, s.sentCount, text)
                client.send(text)
            }
        }
        root.addView(composed {
            val state = client.state.collectAsStateWithLifecycle().value
            val chat = state.selected?.takeIf { it.id == id } ?: return@composed
            if (chat.kind == ChatKind.CHANNEL && !chat.canSend) ChannelMute(client, id)
            else MessageComposer(state, draft, preparing.value, { emojis(id, draft) }, { attachments(id) },
                ::chooseCommand, ::botMenu, ::submitMessage)
        }, fill, wrap)
        update = { s ->
            preparing.value = copying != null
            renderPinned(s)
            if (id !in memory.drafts && draft.value.text.isNotEmpty()) draft.edit(androidx.compose.ui.text.input.TextFieldValue())

        }
    }



    private fun TextView.fitsWithStamp(width: Int, reserve: Int): Boolean =
        !text.contains('\n') && android.text.Layout.getDesiredWidth(text, paint) + reserve <= width

    private inner class AlbumView : LinearLayout(this@MainActivity) {
        private val forward = label("", 12, muted, true).line().apply { pad(8, 0) }
        private val sender = label("", 13, blue, true).apply { pad(8, 3) }
        private val reply = label("", 13, muted).line().apply { pad(8, 3) }
        private val above = column()
        private val below = column()
        private val grid = FrameLayout(context).apply {
            background = round(subtle, (bubbleRadius - 3).coerceAtLeast(3))
            clipToOutline = true
        }
        private val stamp = label("", 11, muted).line().apply { pad(6, 2) }
        private val stampOverlayBg = round(0x77000000, 10)
        private var stampOverlay = false
        private val layer = FrameLayout(context).apply { addView(grid, fill, wrap) }
        init {
            orientation = VERTICAL
            pad(3, 3)
            addView(sender)
            addView(forward)
            addView(reply)
            addView(above, fill, wrap)
            addView(layer, fill, wrap)
            addView(below, fill, wrap)
        }
        fun bind(chatId: Long, group: List<Message>, timestamps: Boolean, width: Int,
                 search: (String) -> Unit, mention: (Message) -> Unit) {
            val first = group.first()
            val state = client.state.value
            forward.setTextIfChanged(if (first.forwardFrom.isNotBlank()) ui("转发自 ") + first.forwardFrom else "")
            forward.visibility = if (first.forwardFrom.isNotBlank()) VISIBLE else GONE
            val hasOrigin = first.forwardChatId != 0L || first.forwardUserId != 0L
            forward.isClickable = hasOrigin
            forward.setOnClickListener(if (hasOrigin) OnClickListener {
                closeProfile?.invoke()
                client.openForward(first.forwardChatId, first.forwardMessageId, first.forwardUserId)
            } else null)
            sender.setTextIfChanged(first.sender)
            sender.visibility = if (!first.outgoing && first.sender.isNotBlank()) VISIBLE else GONE
            sender.setOnClickListener(if (first.senderUsername.isNotBlank() && state.selected?.kind == ChatKind.GROUP)
                OnClickListener { mention(first) } else null)
            reply.visibility = if (first.replyId != 0L) VISIBLE else GONE
            reply.setTextIfChanged("回复消息 #${first.replyId}")
            val tiles = albumTiles(group.map { it.attachment!! }, width - paddingLeft - paddingRight, dp(2))
            val gridHeight = tiles.maxOf { it.y + it.height }
            val gridParams = grid.layoutParams
            if (gridParams.height != gridHeight) {
                gridParams.height = gridHeight
                grid.requestLayout()
            }
            while (grid.childCount > group.size) grid.removeViewAt(grid.childCount - 1)
            (stamp.parent as? ViewGroup)?.removeView(stamp)
            var aboveCount = 0
            var belowCount = 0
            group.forEachIndexed { i, message ->
                val tile = tiles[i]
                val cell = grid.getChildAt(i) as? AlbumCell ?: AlbumCell().also { grid.addView(it) }
                val cellParams = cell.layoutParams as? FrameLayout.LayoutParams
                if (cellParams == null || cellParams.width != tile.width || cellParams.height != tile.height ||
                    cellParams.leftMargin != tile.x || cellParams.topMargin != tile.y ||
                    cellParams.gravity != (Gravity.TOP or Gravity.LEFT)) {
                    val params = cellParams ?: FrameLayout.LayoutParams(tile.width, tile.height)
                    params.width = tile.width
                    params.height = tile.height
                    params.leftMargin = tile.x
                    params.topMargin = tile.y
                    params.gravity = Gravity.TOP or Gravity.LEFT
                    if (cellParams == null) cell.layoutParams = params else cell.requestLayout()
                }
                cell.bind(chatId, message)
                val content = message.bubbleContent()
                if (content.text.isNotBlank()) {
                    val parent = if (message.captionAbove) above else below
                    val index = if (message.captionAbove) aboveCount++ else belowCount++
                    val caption = parent.getChildAt(index) as? TextView ?: label("", sizes[fontIndex], ink).apply {
                        pad(8, 4)
                        setLinkTextColor(blue)
                    }.also { parent.addView(it, fill, wrap) }
                    caption.setOnLongClickListener { messageMenu(chatId, message); true }
                    caption.bindLinks(content) {
                        when {
                            it.isCommand -> sendCommand(chatId, state.account, state.conversationId, it.url)
                            it.isTag -> search(it.url)
                            else -> client.openMention(chatId, it)
                        }
                    }
                }
            }
            while (above.childCount > aboveCount) above.removeViewAt(above.childCount - 1)
            while (below.childCount > belowCount) below.removeViewAt(below.childCount - 1)
            val overlay = below.childCount == 0
            val status = group.map { it.status }.filter { it.isNotBlank() }.distinct().joinToString(" ")
            val time = if (timestamps) DateFormat.format("HH:mm", Date(group.last().date * 1000L)) else ""
            val edit = if (group.any { it.edited }) ui("已编辑") else ""
            val stampText = listOf(edit, time.toString(), status).filter { it.isNotBlank() }.joinToString("  ")
            stamp.setTextIfChanged(stampText)
            stamp.visibility = if (stampText.isEmpty()) GONE else VISIBLE
            stamp.setTextColor(if (overlay) Color.WHITE else muted)
            if (overlay != stampOverlay) {
                stampOverlay = overlay
                stamp.background = if (overlay) stampOverlayBg else null
            }
            if (overlay) layer.addView(stamp, FrameLayout.LayoutParams(wrap, wrap, Gravity.END or Gravity.BOTTOM).apply {
                marginEnd = dp(5); bottomMargin = dp(4)
            }) else {
                val last = below.getChildAt(belowCount - 1) as TextView
                stamp.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
                val inline = stampText.isNotEmpty() && last.fitsWithStamp(width - paddingLeft - paddingRight,
                    last.paddingLeft + last.paddingRight + stamp.measuredWidth)
                below.addView(stamp, LinearLayout.LayoutParams(wrap, wrap).apply {
                    gravity = Gravity.END
                    if (inline) topMargin = -stamp.measuredHeight
                })
            }
        }
    }

    private inner class AlbumCell : FrameLayout(this@MainActivity) {
        private val picture = pictures.Picture(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private var placeholder = 0
        private val play = ImageView(this@MainActivity).apply {
            setImageResource(R.drawable.ic_media_play)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(7), dp(7), dp(7), dp(7))
            background = round(0x77000000, 15)
            contentDescription = ui("播放")
        }
        private val badge = label("", 12, Color.WHITE).line().apply {
            pad(5, 1); background = round(0x77000000, 10)
        }
        init {
            setBackgroundColor(0xff29323b.toInt())
            addView(picture, fill, fill)
            addView(play, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
            addView(badge, FrameLayout.LayoutParams(wrap, wrap, Gravity.START or Gravity.TOP).apply {
                marginStart = dp(4); topMargin = dp(4)
            })
        }
        fun bind(chatId: Long, message: Message) {
            val a = message.attachment!!
            val video = a.kind == MediaKind.VIDEO
            val thumb = if (a.spoiler || appearance.getBoolean("power", false) ||
                !appearance.getBoolean("thumbnails", true)) 0 else a.previewId
            val desiredPlaceholder = if (thumb == 0) { if (video) 2 else 1 } else 0
            picture.bind(thumb, 640) {
                if (!video) {
                    placeholder = 1
                    picture.setImageResource(R.drawable.ic_menu_gallery)
                }
            }
            if (placeholder != desiredPlaceholder) {
                placeholder = desiredPlaceholder
                when (desiredPlaceholder) {
                    1 -> picture.setImageResource(R.drawable.ic_menu_gallery)
                    2 -> picture.setImageDrawable(null)
                }
            }
            play.visibility = if (video) VISIBLE else GONE
            val badgeText = when {
                a.downloading && a.bytes > 0 -> "${(100.0 * a.downloaded / a.bytes).toInt().coerceIn(0, 100)}%"
                video && a.duration > 0 -> "%d:%02d".format(a.duration / 60, a.duration % 60)
                else -> ""
            }
            badge.setTextIfChanged(badgeText)
            badge.visibility = if (badgeText.isEmpty()) GONE else VISIBLE
            val description = if (video) ui("播放") else ui("图片")
            if (contentDescription?.toString() != description) contentDescription = description
            setOnLongClickListener { messageMenu(chatId, message); true }
            setOnClickListener {
                if (message.selfDestruct) client.openContent(chatId, message.id)
                viewMedia(this@MainActivity, client, chatId, message)
            }
        }
    }

    private inner class MessageRow : LinearLayout(this@MainActivity) {
        private val card = column()
        private val keyboard = column()
        private var keyboardKey: Any? = null
        private val incomingBg = round(white, bubbleRadius)
        private val outgoingBg = round(ice, bubbleRadius)
        private var flashAnimator: ValueAnimator? = null
        private var flashingView: View? = null
        private var boundGroup: List<Message> = emptyList()
        fun targetView(messageId: Long): View? {
            if (card.getChildAt(0) is AlbumView) return card.getChildAt(0)
            val index = boundGroup.indexOfFirst { it.id == messageId }
            if (index < 0) return null
            return card.getChildAt(index)
        }
        fun flash(messageId: Long) {
            cancelFlash()
            val target = targetView(messageId) ?: card
            val overlay = round(if (dark) 0x66ffd54f else 0x552f95d0, bubbleRadius)
            target.foreground = overlay
            flashingView = target
            flashAnimator = ValueAnimator.ofInt(255, 0).apply {
                duration = 1500L
                startDelay = 450L
                addUpdateListener { overlay.alpha = it.animatedValue as Int }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (flashingView === target) flashingView?.foreground = null
                        if (flashAnimator === animation) flashAnimator = null
                    }
                })
                start()
            }
        }
        private fun cancelFlash() {
            flashAnimator?.cancel()
            flashAnimator = null
            flashingView?.foreground = null
            flashingView = null
        }
        init {
            orientation = VERTICAL
            addView(card, wrap, wrap)
            addView(keyboard, wrap, wrap)
        }
        fun bind(chatId: Long, group: List<Message>, timestamps: Boolean, search: (String) -> Unit, mention: (Message) -> Unit) {
            cancelFlash()
            boundGroup = group
            if (alpha != 1f || translationY != 0f) {
                animate().cancel(); translationY = 0f; alpha = 1f
            }
            val first = group.first()
            val multi = group.size > 1
            val content = if (!multi) first.bubbleContent() else null
            val clear = content != null && content.isBareAttachment() &&
                (first.attachment?.kind == MediaKind.STICKER || first.attachment?.roundVideo == true)
            gravity = if (first.outgoing) Gravity.END else Gravity.START
            setPaddingRelative(if (first.outgoing) dp(42) else 0, dp(4), if (first.outgoing) 0 else dp(42), 0)
            val background = if (clear) null else if (first.outgoing) outgoingBg else incomingBg
            if (card.background !== background) card.background = background
            card.widthIfChanged(if (multi) dp(minOf(320, (resources.configuration.screenWidthDp - 60).coerceAtLeast(120))) else wrap)
            val visualAlbum = group.isVisualAlbum()
            if (visualAlbum != (card.getChildAt(0) is AlbumView)) card.removeAllViews()
            if (visualAlbum) {
                val album = card.getChildAt(0) as? AlbumView ?: AlbumView().also { card.addView(it, fill, wrap) }
                album.bind(chatId, group, timestamps, card.layoutParams.width, search, mention)
                bindKeyboard(chatId, group)
                return
            }
            while (card.childCount > group.size) card.removeViewAt(card.childCount - 1)
            group.forEachIndexed { index, message ->
                val part = card.getChildAt(index) as? Bubble ?: Bubble().also { card.addView(it, wrap, wrap) }
                part.widthIfChanged(if (multi) fill else wrap)
                part.bind(chatId, message, timestamps, index > 0, index < group.lastIndex, search) { mention(message) }
            }
            bindKeyboard(chatId, group)
        }

        private fun bindKeyboard(chatId: Long, group: List<Message>) {
            val entries = group.filter { it.buttons.isNotEmpty() }
            val key = Pair(chatId, entries.map { it.id to it.buttons })
            if (keyboardKey == key) return
            keyboardKey = key
            keyboard.removeAllViews()
            if (entries.isEmpty()) {
                keyboard.visibility = GONE
                return
            }
            keyboard.visibility = VISIBLE
            val rowWidth = dp(minOf(300, (resources.configuration.screenWidthDp - 60).coerceAtLeast(140)))
            entries.forEach { message ->
                message.buttons.forEach { buttons ->
                    if (buttons.isEmpty()) return@forEach
                    val row = LinearLayout(this@MainActivity).apply { orientation = HORIZONTAL }
                    keyboard.addView(row, LinearLayout.LayoutParams(rowWidth, wrap).apply { topMargin = dp(4) })
                    buttons.forEach { button ->
                        val view = MaterialButton(this@MainActivity).apply {
                            text = button.text
                            textSize = 14f
                            isAllCaps = false
                            minWidth = 0
                            minimumWidth = 0
                            minimumHeight = 0
                            setSingleLine()
                            ellipsize = TextUtils.TruncateAt.END
                            cornerRadius = dp(9)
                            backgroundTintList = android.content.res.ColorStateList.valueOf(NeroStyle.tint(sky))
                            setTextColor(blue)
                            insetTop = 0
                            insetBottom = 0
                            pad(4, 0)
                            elevation = 0f
                            setOnClickListener { pressButton(chatId, message, button) }
                        }
                        row.addView(view, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                            marginStart = dp(2); marginEnd = dp(2)
                        })
                    }
                }
            }
        }
    }

    private inner class Bubble : LinearLayout(this@MainActivity) {
        private val forward = label("", 12, muted, true).line()
        private val sender = label("", 13, blue, true)
        private val reply = label("", 13, muted).line()
        private val body = label("", sizes[fontIndex], ink).apply {
            setHorizontallyScrolling(false)
            maxLines = Int.MAX_VALUE
            ellipsize = null
            setLinkTextColor(blue)
        }

        private val previewBg = GradientDrawable()
        private var previewStyle = Int.MIN_VALUE
        private var placeholder = 0
        private val preview = pictures.Picture(this@MainActivity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
        }
        private val media = label("", 15, blue, true).apply { pad(0, 10) }
        private val docThumb = pictures.Picture(this@MainActivity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            visibility = View.GONE
        }
        private val docTitle = label("", 14, ink, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        private val docMeta = label("", 12, muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        private val docAction = label("", 14, blue, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        private val docInfo = column().apply {
            pad(10, 0)
            addView(docTitle)
            addView(docMeta)
            addView(docAction)
            visibility = View.GONE
        }
        private val badge = label("", 12, Color.WHITE).apply { pad(6, 2); background = round(0x77000000, 10) }
        private val stampOverlayBg = round(0x66000000, 10)
        private var stampOverlay = true
        private val stamp = label("", 11, Color.WHITE).apply {
            pad(6, 1)
            background = stampOverlayBg
            setSingleLine()
        }
        private var measuredStampText: String? = null
        private var measuredStampWidth = 0
        private var measuredStampHeight = 0
        private val play = label("▶", 21, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = round(0x77000000, 24)
        }
        private val visual = FrameLayout(this@MainActivity).apply {
            addView(preview, fill, fill)
            addView(play, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
            addView(badge, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.START).apply { topMargin = dp(6); marginStart = dp(6) })
        }
        private val audioPlay = label("▶", 17, white).apply {
            gravity = Gravity.CENTER
            background = round(blue, 22)
        }
        private val info = LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(audioPlay, dp(44), dp(44))
            addView(docThumb, dp(52), dp(52))
            addView(media, flex())
            addView(docInfo, flex())
            setOnClickListener { if (docInfo.visibility == View.VISIBLE) docInfo.performClick() else media.performClick() }
        }
        private val audioProgress = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(blue)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(if (dark) 0x33ffffff else 0x22000000)
            visibility = View.GONE
        }
        private var audioKey: PlaybackKey? = null
        private var audioDurationMs = 0L
        private val audioTick = object : Runnable {
            override fun run() {
                if (!isAttachedToWindow || audioKey == null) return
                syncAudio()
                postDelayed(this, 400L)
            }
        }
        init { audioPlay.setOnClickListener { media.performClick() } }
        private val box = column().apply {
            pad(11, 6)
            addView(sender)
            addView(forward)
            addView(reply)
            addView(visual)
            addView(info)
            addView(audioProgress, LinearLayout.LayoutParams(fill, dp(3)).apply { topMargin = dp(2) })
            addView(body)
        }
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            removeCallbacks(audioTick)
            if (audioKey != null) {
                syncAudio()
                postDelayed(audioTick, 250L)
            }
        }
        override fun onDetachedFromWindow() {
            removeCallbacks(audioTick)
            super.onDetachedFromWindow()
        }
        private fun syncAudio() {
            val key = audioKey
            val player = (application as NeroApp).transfers.player
            if (key == null || player.key != key) {
                audioProgress.visibility = View.GONE
                return
            }
            audioProgress.visibility = View.VISIBLE
            val engine = player.engine ?: return
            val duration = engine.duration.takeIf { it > 0 } ?: audioDurationMs
            val progress = if (duration > 0)
                (engine.currentPosition * 1000L / duration).coerceIn(0L, 1000L).toInt() else 0
            if (audioProgress.progress != progress) audioProgress.progress = progress
        }
        private val layer = FrameLayout(this@MainActivity).apply {
            addView(box, wrap, wrap)
            addView(stamp, FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.RIGHT).apply {
                rightMargin = dp(5); bottomMargin = dp(3)
            })
        }
        init { addView(layer, wrap, wrap) }
        fun bind(chatId: Long, m: Message, timestamps: Boolean, joinedTop: Boolean, joinedBottom: Boolean, searchTag: (String) -> Unit, mention: () -> Unit) {
            if (alpha != 1f || translationY != 0f) {
                animate().cancel()
                translationY = 0f
                alpha = 1f
            }
            val secret = client.state.value.selected?.kind == ChatKind.SECRET
            val menu = View.OnLongClickListener {
                if (!secret) messageMenu(chatId, m)
                true
            }
            box.setOnLongClickListener(menu)
            body.setOnLongClickListener(menu)
            media.setOnLongClickListener(menu)
            reply.visibility = if (joinedTop || m.replyId == 0L) View.GONE else View.VISIBLE
            reply.setTextIfChanged("回复消息 #${m.replyId}")
            val baseContent = m.bubbleContent()
            val pinService = m.pinTargetId != 0L
            val pinnedTarget = if (pinService)
                client.state.value.messages.firstOrNull { it.id == m.pinTargetId } else null
            val base = if (pinService) {
                val actor = m.sender.takeIf { it.isNotBlank() } ?: ui("有人")
                val summary = pinnedTarget?.bubbleContent()?.let { target ->
                    target.text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                        ?: target.attachment?.let { a -> a.name.ifBlank { ui("消息") } }
                }
                m.copy(text = actor + " " + ui("置顶了消息") + if (summary.isNullOrBlank()) "" else "\n" + summary,
                    links = emptyList(), attachment = null)
            } else baseContent
            val destructLabel = when {
                !m.selfDestruct -> ""
                m.selfDestructImmediately -> ui("阅后即焚 · 打开后销毁")
                m.selfDestructTime > 0 -> ui("阅后即焚 · ${m.selfDestructTime} 秒后销毁")
                else -> ui("阅后即焚")
            }
            val content = if (destructLabel.isBlank()) base else base.copy(
                text = listOf(base.text, destructLabel).filter { it.isNotBlank() }.joinToString("\n"))
            val bare = content.isBareAttachment()
            val compact = bare && when (m.attachment?.kind) {
                MediaKind.PHOTO, MediaKind.VIDEO, MediaKind.STICKER -> true
                else -> false
            }
            val inset = if (compact) 3 else 11
            val boxPadH = dp(inset)
            box.paddingIfChanged(boxPadH, dp(if (joinedTop) 1 else if (compact) 3 else 7),
                boxPadH, dp(if (joinedBottom) 1 else if (compact) 3 else 7))
            val layerWidth = if (joinedTop || joinedBottom) fill else wrap
            layer.widthIfChanged(layerWidth)
            box.widthIfChanged(layerWidth)
            forward.setTextIfChanged(if (m.forwardFrom.isNotBlank()) ui("转发自 ") + m.forwardFrom else "")
            forward.visibility = if (m.forwardFrom.isNotBlank()) View.VISIBLE else View.GONE
            val hasOrigin = m.forwardChatId != 0L || m.forwardUserId != 0L
            forward.isClickable = hasOrigin
            forward.setOnClickListener(if (hasOrigin) OnClickListener {
                closeProfile?.invoke()
                client.openForward(m.forwardChatId, m.forwardMessageId, m.forwardUserId)
            } else null)
            sender.visibility = if (!joinedTop && !m.outgoing && m.sender.isNotBlank()) View.VISIBLE else View.GONE
            sender.setTextIfChanged(m.sender)
            sender.setOnClickListener(null)
            sender.isClickable = false
            if (m.senderUsername.isNotBlank() && client.state.value.selected?.kind == ChatKind.GROUP) {
                sender.setOnClickListener { mention() }
            }
            val a = m.attachment
            val photo = a?.takeIf { it.kind == MediaKind.PHOTO }
            val video = a?.kind == MediaKind.VIDEO
            val audio = a?.kind == MediaKind.AUDIO || a?.kind == MediaKind.VOICE
            audioKey = if (audio && a != null && a.fileId > 0)
                PlaybackKey(client.state.value.account, chatId, m.id, a.fileId) else null
            audioDurationMs = (a?.duration ?: 0) * 1000L
            audioProgress.visibility = View.GONE
            removeCallbacks(audioTick)
            if (audioKey != null) {
                syncAudio()
                if (isAttachedToWindow) postDelayed(audioTick, 250L)
            }
            val side = minOf(resources.configuration.screenWidthDp, resources.configuration.screenHeightDp).coerceAtLeast(160)
            val size = if (video) a.videoSize(side, resources.configuration.smallestScreenWidthDp >= 600) else 234 to 176
            val available = (resources.configuration.screenWidthDp - 60 - 2 * inset).coerceAtLeast(90)
            val widthDp = minOf(size.first, if (joinedTop || joinedBottom) minOf(320 - 2 * inset, available) else available)
            val visualW = dp(widthDp)
            val visualH = dp(size.second * widthDp / size.first)
            val visualParams = visual.layoutParams as? LinearLayout.LayoutParams
            if (visualParams == null) {
                visual.layoutParams = LinearLayout.LayoutParams(visualW, visualH).apply { gravity = Gravity.CENTER_HORIZONTAL }
            } else if (visualParams.width != visualW || visualParams.height != visualH ||
                visualParams.gravity != Gravity.CENTER_HORIZONTAL) {
                visualParams.width = visualW
                visualParams.height = visualH
                visualParams.gravity = Gravity.CENTER_HORIZONTAL
                visual.requestLayout()
            }
            play.visibility = if (video) View.VISIBLE else View.GONE
            val previewRadius = if (a?.roundVideo == true) size.first else (bubbleRadius - 3).coerceAtLeast(6)
            val style = if (a?.kind == MediaKind.STICKER && bare) -1 else (if (video) 10000 else 0) + previewRadius
            if (style != previewStyle) {
                previewStyle = style
                if (style == -1) preview.background = null
                else {
                    previewBg.setColor(if (video) 0xff29323b.toInt() else subtle)
                    previewBg.cornerRadius = dp(previewRadius).toFloat()
                    if (preview.background !== previewBg) preview.background = previewBg
                }
            }
            val document = a?.kind == MediaKind.DOCUMENT
            val thumb = m.attachment?.takeUnless { it.spoiler || appearance.getBoolean("power", false) || !appearance.getBoolean("thumbnails", true) }?.previewId ?: 0
            audioPlay.visibility = if (audio || (document && thumb == 0)) View.VISIBLE else View.GONE
            audioPlay.setTextIfChanged(if (!document) "▶" else when {
                a.path.isNotBlank() -> "↗"
                a.downloading -> "…"
                else -> "↓"
            })
            audioPlay.setOnLongClickListener(menu)
            info.setOnLongClickListener(menu)
            docInfo.setOnLongClickListener(menu)
            docThumb.setOnLongClickListener(menu)
            docThumb.visibility = if (document && thumb > 0) View.VISIBLE else View.GONE
            docThumb.bind(if (document) thumb else 0, 160)
            docInfo.visibility = if (document) View.VISIBLE else View.GONE
            badge.visibility = View.GONE
            info.visibility = if (a == null || photo != null || video) View.GONE else View.VISIBLE
            val infoWidth = if (joinedTop || joinedBottom) fill else when {
                document -> dp(minOf(320, available))
                audio -> dp(minOf(262, side - 80))
                else -> wrap
            }
            val infoHeight = if (audio) dp(if (a?.kind == MediaKind.VOICE) 56 else 68) else wrap
            info.sizeIfChanged(infoWidth, infoHeight)
            val minHeight = if (document) dp(58) else 0
            if (info.minimumHeight != minHeight) info.minimumHeight = minHeight
            val mediaLines = if (audio) 2 else 1
            if (media.maxLines != mediaLines) media.maxLines = mediaLines
            media.ellipsize = TextUtils.TruncateAt.END
            val mediaPadX = dp(if (audio) 7 else 0)
            val mediaPadY = dp(if (audio) 0 else 5)
            media.paddingIfChanged(mediaPadX, mediaPadY, mediaPadX, mediaPadY)
            media.visibility = if (info.visibility == View.VISIBLE && document != true) View.VISIBLE else View.GONE
            media.setOnClickListener(null)
            visual.visibility = if (video || photo != null || (!audio && !document && thumb > 0)) View.VISIBLE else View.GONE
            preview.visibility = View.VISIBLE
            val previewDescription = when { video -> ui("播放"); photo != null -> ui("图片"); else -> null }
            if (preview.contentDescription?.toString() != previewDescription) preview.contentDescription = previewDescription
            val desiredPlaceholder = when {
                thumb == 0 -> if (photo != null) 1 else 2
                audio -> 2
                else -> 0
            }
            preview.bind(if (audio || document) 0 else thumb, 640) {
                if (photo != null) {
                    placeholder = 1
                    preview.setImageResource(R.drawable.ic_menu_gallery)
                }
            }
            if (placeholder != desiredPlaceholder) {
                placeholder = desiredPlaceholder
                when (desiredPlaceholder) {
                    1 -> preview.setImageResource(R.drawable.ic_menu_gallery)
                    2 -> preview.setImageDrawable(null)
                }
            }
            preview.setOnLongClickListener(menu)
            preview.setOnClickListener {
                if (m.selfDestruct) client.openContent(chatId, m.id)
                if (photo != null) viewPhoto(this@MainActivity, client, chatId, m) else media.performClick()
            }
            m.attachment?.takeUnless { it.kind == MediaKind.PHOTO }?.let { a ->
                val file = a.kind == MediaKind.DOCUMENT || a.kind == MediaKind.STICKER
                val progress = if (a.path.isNotBlank() || !a.downloading) "" else if (a.bytes > 0)
                    (100.0 * a.downloaded / a.bytes).toInt().coerceIn(0, 100).toString() + "%" else ui("下载中…")
                val description = when (a.kind) {
                    MediaKind.VIDEO -> ui("▶ 视频")
                    MediaKind.AUDIO -> ui("♫ 音频")
                    MediaKind.VOICE -> ui("语音")
                    else -> ui("附件")
                }
                val duration = if (a.duration > 0) " %d:%02d".format(a.duration / 60, a.duration % 60) else ""
                val size = if (a.bytes > 0) Formatter.formatFileSize(context, a.bytes) else ""
                val detail = listOf(duration.trim(), size, progress).filter { it.isNotBlank() }.joinToString(" · ")
                if (video && detail.isNotEmpty()) { badge.setTextIfChanged(detail); badge.visibility = View.VISIBLE }
                if (document) {
                    docTitle.setTextIfChanged(a.name.ifBlank { description })
                    docMeta.setTextIfChanged(detail.ifBlank { ui("文件") })
                    docAction.setTextIfChanged(when {
                        a.path.isNotBlank() -> ui("使用其它应用打开...")
                        a.downloading -> ui("下载中…")
                        else -> ui("下载")
                    })
                    docAction.setTextColor(if (a.path.isNotBlank()) blue else muted)
                    docInfo.setOnClickListener {
                        if (a.path.isNotBlank()) openAttachment(this@MainActivity, a)
                        else if (!a.downloading) client.download(a.fileId)
                    }
                    docThumb.setOnClickListener { docInfo.performClick() }
                }
                val mediaText = if (file) {
                    val icon = if (a.path.isNotBlank()) "↗" else if (a.downloading) "…" else "↓"
                    if (media.maxLines != 3) media.maxLines = 3
                    (if (document) "" else "$icon  ") + a.name.ifBlank { description } + if (detail.isEmpty()) "" else "\n$detail"
                } else if (a.kind == MediaKind.AUDIO || a.kind == MediaKind.VOICE) {
                    val title = a.name.ifBlank { if (a.kind == MediaKind.VOICE) ui("语音") else ui("音频") }
                    title + if (detail.isEmpty()) "" else "\n$detail"
                } else duration.trim().ifBlank { description }
                media.setTextIfChanged(mediaText)
                media.setOnClickListener {
                    if (!file) collection?.let {
                        if (m.selfDestruct) client.openContent(chatId, m.id)
                        playMedia(this@MainActivity, client, chatId, m)
                    }
                    else if (a.path.isNotBlank()) openAttachment(this@MainActivity, a)
                    else if (!a.downloading) client.download(a.fileId)
                }
            }
            val above = m.captionAbove && visual.visibility == View.VISIBLE
            if ((box.indexOfChild(body) < box.indexOfChild(visual)) != above) {
                box.removeView(body)
                box.addView(body, if (above) box.indexOfChild(visual) else box.childCount)
            }
            val bodyMaxWidth = if (video && !joinedTop && !joinedBottom) dp(size.first) else Int.MAX_VALUE
            if (body.maxWidth != bodyMaxWidth) body.maxWidth = bodyMaxWidth
            body.visibility = if (content.text.isBlank()) View.GONE else View.VISIBLE
            val state = client.state.value
            val account = state.account
            val conversationId = state.conversationId
            body.bindLinks(content) {
                when {
                    it.isCommand -> sendCommand(chatId, account, conversationId, it.url)
                    it.isTag -> searchTag(it.url)
                    else -> client.openMention(chatId, it)
                }
            }
            body.setOnClickListener(if (pinService && m.pinTargetId != 0L) View.OnClickListener {
                client.jumpToMessage(chatId, m.pinTargetId)
            } else null)
            val overlay = visual.visibility == View.VISIBLE && (above || body.visibility != View.VISIBLE) && info.visibility != View.VISIBLE
            if (overlay != stampOverlay) {
                stampOverlay = overlay
                stamp.background = if (overlay) stampOverlayBg else null
            }
            stamp.setTextColor(if (overlay) Color.WHITE else muted)
            val stampText = if (joinedBottom) "" else listOf(
                if (m.edited) ui("已编辑") else "",
                if (timestamps) DateFormat.format("HH:mm", Date(m.date * 1000L)).toString() else "",
                m.status).filter { it.isNotBlank() }.joinToString("  ")
            val textEnd = !above && body.visibility == View.VISIBLE
            val caption = textEnd && a != null
            stamp.setTextIfChanged(stampText)
            stamp.visibility = if (stampText.isBlank()) View.GONE else View.VISIBLE
            val reserve = if (stamp.visibility == View.VISIBLE) {
                if (measuredStampText != stampText) {
                    stamp.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
                    measuredStampText = stampText
                    measuredStampWidth = stamp.measuredWidth
                    measuredStampHeight = stamp.measuredHeight
                }
                measuredStampWidth + dp(4)
            } else 0
            val captionWidth = when {
                visual.visibility == View.VISIBLE -> visualW
                infoWidth > 0 -> infoWidth
                else -> dp(available)
            }
            val inline = caption && reserve > 0 && body.fitsWithStamp(captionWidth, reserve)
            body.paddingIfChanged(0, if (caption) dp(4) else 0, if (textEnd && (!caption || inline)) reserve else 0,
                if (inline) 0 else if (caption && reserve > 0) measuredStampHeight + dp(3) else if (above) dp(4) else 0)
            media.paddingIfChanged(if (audio || document) dp(9) else 0, 0, if (!textEnd && !above) reserve + dp(5) else 0, 0)
        }
    }

    private class Rows<T>(val id: (T) -> Long, val bind: (T, View?) -> View) : BaseAdapter() {
        var items = emptyList<T>()
            private set
        fun replace(data: List<T>, refresh: Boolean = false) {
            if (!refresh && (items === data || items == data)) return
            items = data
            notifyDataSetChanged()
        }
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = id(items[position])
        override fun hasStableIds() = true
        override fun getView(position: Int, convertView: View?, parent: ViewGroup) = bind(items[position], convertView)
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
    private fun View.pad(x: Int, y: Int) = setPadding(dp(x), dp(y), dp(x), dp(y))
    private fun View.widthIfChanged(width: Int) {
        val params = layoutParams ?: return
        if (params.width != width) {
            params.width = width
            requestLayout()
        }
    }
    private fun View.sizeIfChanged(width: Int, height: Int) {
        val params = layoutParams ?: return
        if (params.width != width || params.height != height) {
            params.width = width
            params.height = height
            requestLayout()
        }
    }
    private fun View.paddingIfChanged(left: Int, top: Int, right: Int, bottom: Int) {
        if (paddingLeft != left || paddingTop != top || paddingRight != right || paddingBottom != bottom)
            setPadding(left, top, right, bottom)
    }
    private fun TextView.setTextIfChanged(value: CharSequence?) {
        if (!TextUtils.equals(text, value)) text = value
    }
    private fun weight() = LinearLayout.LayoutParams(fill, 0, 1f)
    private fun flex() = LinearLayout.LayoutParams(0, wrap, 1f)
    private fun round(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun listView() = ListView(this).apply {
        setBackgroundColor(white)
        divider = android.graphics.drawable.InsetDrawable(android.graphics.drawable.ColorDrawable(
            if (dark) 0x14ffffff else 0x0d000000), dp(if (compact) 68 else 78), 0, 0, 0)
        dividerHeight = 1
        clipToPadding = false
        isVerticalScrollBarEnabled = false
    }
    private fun label(value: String, size: Int, color: Int, bold: Boolean = false) = MaterialTextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }
    private fun TextView.line() = apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END }
    private fun action(value: String, primary: Boolean = false, click: () -> Unit) = MaterialButton(this).apply {
        text = ui(value)
        textSize = 15f
        minWidth = 0
        minimumWidth = 0
        minimumHeight = dp(48)
        isAllCaps = false
        cornerRadius = dp(24)
        backgroundTintList = android.content.res.ColorStateList.valueOf(if (primary) blue else NeroStyle.tint(sky))
        setTextColor(if (primary) white else blue)
        pad(15, 10)
        setOnClickListener { click() }
    }
    private fun View.available(enabled: Boolean) {
        isEnabled = enabled
        alpha = if (enabled) 1f else 0.55f
    }
    private fun searchBox(placeholder: String, initial: String = ""): Pair<LinearLayout, EditText> {
        val field = EditText(this).apply {
            hint = ui(placeholder)
            textSize = 16f
            setTextColor(ink)
            setHintTextColor(muted)
            background = null
            setSingleLine()
            setText(initial)
            setSelection(length())
            isSaveEnabled = false
            pad(4, 0)
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_menu_search)
            setColorFilter(muted)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val clear = label("×", 20, muted).apply {
            gravity = Gravity.CENTER
            pad(8, 0)
            contentDescription = ui("清除")
            visibility = if (initial.isNotEmpty()) View.VISIBLE else View.GONE
            setOnClickListener {
                field.setText("")
                field.requestFocus()
            }
        }
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable) {
                clear.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
            }
        })
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(42)
            setPadding(dp(10), 0, dp(4), 0)
            background = GradientDrawable().apply {
                setColor(if (dark) 0xff16222f.toInt() else 0xfff4faff.toInt())
                cornerRadius = dp(21).toFloat()
                setStroke(dp(1), if (dark) 0x33ffffff else 0x1a096db0)
            }
            addView(icon, dp(30), dp(30))
            addView(field, flex())
            addView(clear, dp(36), dp(40))
        }
        return box to field
    }

    private fun input(placeholder: String) = EditText(this).apply {
        hint = ui(placeholder)
        textSize = 16f
        setTextColor(ink)
        setHintTextColor(muted)
        background = round(sky, 16)
        minimumHeight = dp(48)
        isSaveEnabled = false
        pad(14, 11)
    }
}

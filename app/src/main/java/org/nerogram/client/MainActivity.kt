package org.nerogram.client

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.textview.MaterialTextView
import org.telegram.ui.Components.NeroStyle
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import kotlinx.coroutines.*
import java.util.Date

class MainActivity : Activity() {
    private val client by lazy { (application as NeroApp).client }
    private val appearance by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }
    private val sizes = intArrayOf(14, 16, 18, 20, 22)
    private val fontIndex by lazy { appearance.getInt("size", 1).coerceIn(sizes.indices) }

    override fun attachBaseContext(base: android.content.Context) {
        val mode = when (base.getSharedPreferences("appearance", MODE_PRIVATE).getInt("theme", 0)) {
            1 -> android.content.res.Configuration.UI_MODE_NIGHT_NO
            2 -> android.content.res.Configuration.UI_MODE_NIGHT_YES
            else -> 0
        }
        if (mode == 0) super.attachBaseContext(base) else {
            val config = android.content.res.Configuration().apply { uiMode = mode }
            super.attachBaseContext(base.createConfigurationContext(config))
        }
    }

    private val dark by lazy { resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES }
    private val sky by lazy { if (dark) 0xff101418.toInt() else 0xfff7f9ff.toInt() }
    private val white by lazy { if (dark) 0xff1c2025.toInt() else Color.WHITE }
    private val ink by lazy { if (dark) 0xffe1e3e9.toInt() else 0xff191c20.toInt() }
    private val muted by lazy { if (dark) 0xffc1c7ce.toInt() else 0xff41484e.toInt() }
    private val blue by lazy { NeroStyle.accent(sky) }
    private val ice by lazy {
        when (appearance.getInt("palette", 0)) {
            1 -> if (dark) 0xff174e45.toInt() else 0xffc1efdf.toInt()
            2 -> if (dark) 0xff493766.toInt() else 0xffe9dcff.toInt()
            else -> NeroStyle.outgoing(sky)
        }
    }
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
    private var unregisterBack: (() -> Unit)? = null
    private var dialog: AlertDialog? = null

    // Never retain a picker result or a copy job across Activity instances.
    private data class Pick(val chat: Long, val kind: MediaKind, val request: Int)
    private var searchJob: Job? = null
    private var requestCode = 1000
    private var pick: Pick? = null
    private var copying: Job? = null
    private var updateStickers: ((List<FavoriteSticker>) -> Unit)? = null

    private data class Pending(val id: Long, val count: Long, val text: String)
    private class Memory(val account: Int) {
        val drafts = mutableMapOf<Long, String>()
        var pending: Pending? = null
        var listAnchor: Pair<Long, Int>? = null
    }
    private lateinit var memory: Memory
    override fun onRetainNonConfigurationInstance(): Any = memory

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        memory = lastNonConfigurationInstance as? Memory ?: Memory(client.state.value.account)
        root = column().apply { setBackgroundColor(sky) }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = sky
        window.navigationBarColor = sky
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or
                    WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                insets
            }
        }
        setContentView(root)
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
        (application as NeroApp).notices.start()
        collection = CoroutineScope(Dispatchers.Default).launch {
            val job = coroutineContext.job
            client.state.collect {
                runOnUiThread { if (job.isActive) render(client.state.value) }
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
        cancelPick()
        unregisterBack?.invoke()
        dialog?.dismiss()
        searchJob?.cancel()
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (page?.canGoBack == true || returnAccount() != null) goBack() else super.onBackPressed()
    }

    private fun goBack() {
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

    private fun render(s: Screen) {
        val id = s.selected?.id.takeIf { s.auth == Auth.READY }
        val key = Page(s.account, s.loginPage, s.panel, id)
        if (memory.account != s.account) memory = Memory(s.account)
        if (page != key) {
            searchJob?.cancel()
            cancelPick()
            if (memory.pending?.id != id) memory.pending = null
            if (page != null || key.panel != Panel.SEARCH || id != null) hideKeyboard()
            dialog?.dismiss()
            dialog = null
            updateStickers = null
            unregisterBack?.invoke()
            unregisterBack = null
            if (Build.VERSION.SDK_INT >= 33 && (key.canGoBack || returnAccount() != null)) {
                val callback = OnBackInvokedCallback { goBack() }
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
                unregisterBack = { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback) }
            }
            page = key
            root.removeAllViews()
            root.setBackgroundColor(if (s.auth == Auth.READY) sky else white)
            if (s.selected?.kind == ChatKind.SECRET) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            error = label("", 14, 0xff952e3e.toInt()).apply {
                setBackgroundColor(0xffffe7ec.toInt())
                pad(16, 12)
                setOnClickListener { client.dismissError() }
            }
            root.addView(error, fill, wrap)
            if (s.auth != Auth.READY) {
                memory = Memory(s.account)
                login(key.auth, s.account)
            } else if (id != null) conversation(id) else when (s.panel) {
                Panel.CHATS -> chats()
                Panel.CONTACTS -> contacts()
                Panel.SEARCH -> chats(s.query)
                Panel.SETTINGS -> settings(s.account)
            }
            if (s.auth == Auth.READY && id == null && s.panel != Panel.SEARCH) navigation(s.panel)
        }
        error.visibility = if (s.error.isNullOrBlank()) View.GONE else View.VISIBLE
        error.text = s.error.orEmpty() + "　·　点此关闭"
        memory.pending?.let { p ->
            if (s.sentCount > p.count) {
                if (memory.drafts[p.id] == p.text) memory.drafts.remove(p.id)
                memory.pending = null
            } else if (!s.sending && s.error != null) memory.pending = null
        }
        update(s)
        updateStickers?.invoke(s.stickers)
    }

    private val accountPrefs by lazy { getSharedPreferences("display", MODE_PRIVATE) }
    private fun returnAccount(): Int? {
        val state = client.state.value
        if (state.auth == Auth.READY || state.auth == Auth.STARTING || state.auth == Auth.CLOSED) return null
        val others = accountPrefs.accounts().filter { it.slot != state.account }
        return (others.find { it.slot == accountPrefs.getInt("previousAccount", 0) } ?: others.firstOrNull())?.slot
    }

    private fun accountMenu(current: Int, accounts: List<AccountInfo>) = column().apply {
        fun switch(slot: Int, title: String) {
            dialog = MaterialAlertDialogBuilder(this@MainActivity).setTitle(title)
                .setMessage("当前账号会暂时离线，未发送的本地草稿会清除。")
                .setNegativeButton("取消", null).setPositiveButton("继续") { _, _ ->
                    val now = client.state.value
                    if (now.account == current && now.auth == Auth.READY) {
                        accountPrefs.edit().putInt("previousAccount", current).apply()
                        client.switchAccount(slot)
                    }
                }.show()
        }
        for (info in accounts.sortedByDescending { it.slot == current }) {
            val item = LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL; pad(10, 10)
                background = round(white, 14)
            }
            val bitmap = if (info.avatar.isEmpty()) null else runCatching {
                val bytes = android.util.Base64.decode(info.avatar, android.util.Base64.DEFAULT)
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
            val icon = if (bitmap == null) label(info.title.substring(0, info.title.offsetByCodePoints(0, 1)), 18, blue, true).apply {
                gravity = Gravity.CENTER; background = round(ice, 22)
            } else ImageView(this@MainActivity).apply {
                background = round(ice, 22); clipToOutline = true; scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(bitmap)
            }
            item.addView(icon, dp(44), dp(44))
            item.addView(column().apply {
                pad(12, 0)
                addView(label(info.title, 16, ink, true).line())
                if (info.phone.isNotEmpty() && info.phone != info.title) addView(label(info.phone, 14, muted))
            }, flex())
            if (info.slot == current) item.addView(label("当前", 14, blue))
            else item.setOnClickListener { switch(info.slot, "切换到 "+info.title+"？") }
            addView(item, fill, wrap)
        }
        accounts.freeAccount(current)?.let { slot ->
            addView(action("＋ 添加账号") { switch(slot, "添加账号？") }, fill, wrap)
        }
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
        if (auth.canEditPhone || returnAccount() != null) bar().addView(action(if (auth.canEditPhone) "‹ 修改号码" else "‹ 返回") { goBack() })
        val frame = FrameLayout(this)
        root.addView(frame, weight())
        val body = column().apply {
            gravity = Gravity.CENTER
            val side = dp(if (auth == Auth.PHONE) 16 else 28)
            setPadding(side, dp(32), side, dp(96))
        }
        val scroll = ScrollView(this).apply { isFillViewport = auth == Auth.PHONE; addView(body, fill, wrap) }
        frame.addView(scroll, FrameLayout.LayoutParams(minOf(dp(460), resources.displayMetrics.widthPixels), fill, Gravity.CENTER_HORIZONTAL))
        body.addView(label(title, if (auth == Auth.PHONE) 18 else 20, ink, true).apply { gravity = Gravity.CENTER })
        body.addView(label(prompt, if (auth == Auth.PHONE) 14 else 15, muted).apply {
            gravity = Gravity.CENTER
            if (auth == Auth.PHONE) setPadding(dp(16), dp(8), dp(16), 0) else pad(0, 12)
        })
        val hint = label("", 14, blue).apply { pad(0, 6); gravity = Gravity.CENTER }
        body.addView(hint)
        val type = when (auth) {
            Auth.PHONE -> InputType.TYPE_CLASS_PHONE
            Auth.EMAIL -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            Auth.CODE, Auth.EMAIL_CODE -> InputType.TYPE_CLASS_NUMBER
            Auth.PASSWORD -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else -> null
        }
        if (type == null) {
            if (auth == Auth.STARTING) body.addView(ProgressBar(this))
            update = { hint.text = it.hint }
            return
        }
        fun outline() = round(white, 10).apply { setStroke(dp(1), muted) }
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = outline()
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        val field = input(when (auth) {
            Auth.PHONE -> "手机号码"
            Auth.EMAIL -> "邮箱地址"
            Auth.PASSWORD -> "云密码"
            else -> "验证码"
        }).apply {
            setSingleLine()
            inputType = type
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        field.background = null
        field.minimumHeight = dp(56)
        var prefix = ""
        if (auth == Auth.PHONE) {
            val countries = assets.open("countries.txt").bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() }.map { DialCountry.parse(it) }.toList().sortedBy { it.english }
            }
            val border = if (dark) 0xff64717d.toInt() else 0xffb6bec6.toInt()
            fun outlined(title: String, content: LinearLayout, gap: Int): View.OnFocusChangeListener {
                val caption = label(title, 12, muted).apply { setBackgroundColor(white); pad(4, 0) }
                val box = FrameLayout(this).apply {
                    addView(content, FrameLayout.LayoutParams(fill, dp(58)).apply { topMargin = dp(9) })
                    addView(caption, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.START).apply {
                        marginStart = dp(12)
                    })
                }
                body.addView(box, LinearLayout.LayoutParams(fill, wrap).apply { topMargin = dp(gap) })
                fun highlight(active: Boolean) {
                    content.background = round(white, 10).apply {
                        setStroke(dp(if (active) 2 else 1), if (active) blue else border)
                    }
                    caption.setTextColor(if (active) blue else muted)
                }
                highlight(false)
                return View.OnFocusChangeListener { _, focused -> highlight(focused) }
            }
            val country = label("", 16, ink).apply { gravity = Gravity.CENTER_VERTICAL; line() }
            val code = input("区号").apply {
                contentDescription = "国家或地区区号"
                background = null
                setSingleLine()
                inputType = InputType.TYPE_CLASS_NUMBER
                filters = arrayOf(android.text.InputFilter.LengthFilter(4))
                imeOptions = EditorInfo.IME_ACTION_NEXT
                setSelectAllOnFocus(true)
                pad(4, 0)
            }
            var preferred = java.util.Locale.getDefault().country
            fun display(c: DialCountry?) {
                prefix = c?.code.orEmpty()
                country.text = c?.name ?: "请选择国家或地区"
                field.hint = c?.pattern?.takeIf { it.isNotBlank() } ?: "手机号码"
            }
            fun choose(c: DialCountry) {
                preferred = c.iso
                if (code.text.toString() != c.code) code.setText(c.code)
                display(c)
            }
            fun EditText.onEdit(change: (String) -> Unit) {
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: android.text.Editable?) = change(s.toString())
                })
            }
            code.onEdit { display(countries.forCode(it, preferred)) }
            field.onEdit { raw ->
                if (raw.trimStart().startsWith('+')) {
                    countries.splitPhone(raw, preferred)?.let { (region, national) ->
                        choose(region)
                        field.setText(national)
                        field.setSelection(field.length())
                    }
                }
            }
            choose(countries.find { it.iso == preferred } ?: countries.first { it.iso == "CN" })
            field.setText(client.state.value.phone)
            field.setSelection(field.length())
            val pick = View.OnClickListener {
                val content = column().apply { pad(18, 10) }
                val search = input("搜索国家、地区或区号").apply { setSingleLine() }
                val list = ListView(this)
                content.addView(search, fill, wrap)
                content.addView(list, weight())
                val picker = MaterialAlertDialogBuilder(this).setTitle("选择国家或地区")
                    .setView(content).setNegativeButton("取消", null).show()
                dialog = picker
                fun filter(q: String) {
                    val choices = countries.filter { it.matches(q.trim()) }
                    list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, choices)
                    list.setOnItemClickListener { _, _, index, _ ->
                        choose(choices[index]); picker.dismiss(); field.requestFocus()
                    }
                }
                search.onEdit(::filter)
                filter("")
            }
            val region = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                pad(16, 0)
                isFocusable = true
                setOnClickListener(pick)
                addView(country, flex())
                addView(label("›", 24, muted).apply { gravity = Gravity.CENTER }, dp(24), wrap)
            }
            region.onFocusChangeListener = outlined("国家或地区", region, 15)
            row.orientation = LinearLayout.HORIZONTAL
            row.pad(16, 0)
            row.addView(label("+", 16, ink))
            code.pad(0, 0)
            code.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            row.addView(code, dp(46), dp(48))
            row.addView(View(this).apply { setBackgroundColor(border) },
                LinearLayout.LayoutParams(dp(1), dp(20)).apply { leftMargin = dp(4); rightMargin = dp(12) })
            val focus = outlined("手机号码", row, 13)
            code.onFocusChangeListener = focus
            field.onFocusChangeListener = focus
            code.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_NEXT) field.requestFocus() else false
            }
            field.pad(0, 0)
            field.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            field.contentDescription = "手机号码，不含区号"
        }
        row.addView(field, flex())
        if (auth != Auth.PHONE) body.addView(row, LinearLayout.LayoutParams(fill, wrap).apply { topMargin = dp(16) })
        fun submit(value: String) {
            val state = client.state.value
            if (!state.busy && state.account == account && state.loginPage == auth) client.authenticate(value)
        }
        val next = action("→", true) {
            val raw = field.text.toString()
            val value = if (auth == Auth.PASSWORD) raw else raw.trim()
            if (value.isEmpty()) field.error = "请先填写此项"
            else if (auth == Auth.PHONE) {
                val number = if (prefix.isEmpty() || value.startsWith('+')) null else phoneNumber(prefix, value)
                if (number == null) field.error = if (prefix.isEmpty()) "请检查国家或地区区号" else "请检查手机号码"
                else dialog = MaterialAlertDialogBuilder(this).setTitle("手机号码正确吗？")
                    .setMessage(number).setNegativeButton("编辑", null)
                    .setPositiveButton("确认") { _, _ -> submit(number) }.show()
            } else submit(value)
        }.apply {
            contentDescription = "下一步"; textSize = 26f; pad(0, 0)
            insetTop = 0; insetBottom = 0; cornerRadius = dp(28)
        }
        frame.addView(next, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(20); bottomMargin = dp(20)
        })
        field.setOnEditorActionListener { _, code, _ ->
            if (code == EditorInfo.IME_ACTION_DONE) { next.performClick(); true } else false
        }
        val resend = if (auth == Auth.CODE || auth == Auth.EMAIL_CODE) {
            action("重新获取验证码") { client.resendCode() }.also { body.addView(it, fill, wrap) }
        } else null
        var lastCode: LoginCode? = null
        val tick = object : Runnable {
            override fun run() {
                val state = client.state.value
                if (resend == null || resend.parent !== body || frame.parent !== root || state.account != account || state.loginPage != auth || collection == null) return
                val code = state.loginCode ?: return
                val left = code.secondsLeft()
                resend.available(!state.busy && left == 0L && code.next.isNotEmpty())
                resend.text = when {
                    code.next.isEmpty() -> "Telegram 暂未提供重发方式"
                    left > 0 -> "${left} 秒后可重新获取"
                    else -> "重新获取（${code.next}）"
                }
                if (left > 0) resend.postDelayed(this, 1000)
            }
        }
        update = {
            hint.text = if (it.editingPhone) "确认原号码可继续验证，也可修改号码。" else it.hint
            if (resend != null) {
                val code = it.loginCode
                if (code != null && code != lastCode) {
                    if (lastCode != null && !it.busy && it.error == null) field.text.clear()
                    lastCode = code
                    field.inputType = if (code.numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
                    field.hint = if (code.length > 0) "${code.length} 位验证码" else "验证码"
                }
                resend.removeCallbacks(tick)
                tick.run()
            }
            hint.visibility = if (hint.text.isBlank()) View.GONE else View.VISIBLE
            next.available(!it.busy)
            next.text = if (it.busy) "…" else "→"
        }
    }

    private fun navigation(current: Panel) {
        val nav = BottomNavigationView(this)
        val panels = listOf(Panel.CHATS, Panel.CONTACTS, Panel.SETTINGS)
        nav.menu.add(0, 1, 0, "消息").setIcon(R.drawable.ic_chats)
        nav.menu.add(0, 2, 1, "联系人").setIcon(R.drawable.ic_people)
        nav.menu.add(0, 3, 2, "设置").setIcon(R.drawable.ic_settings)
        nav.selectedItemId = panels.indexOf(current) + 1
        nav.setOnItemSelectedListener { item ->
            val next = panels[item.itemId - 1]
            if (next != current) client.showPanel(next)
            true
        }
        root.addView(nav, fill, wrap)
    }

    private fun panelBar(title: String) {
        val header = bar()
        header.addView(action("‹ 返回") { goBack() })
        header.addView(label(title, 20, ink, true).apply { pad(12, 0) }, flex())
    }

    private fun Person.handle() = if (username.isBlank()) "" else "@" + username.removePrefix("@")

    private fun contacts() {
        panelBar("联系人")
        root.addView(label("长按联系人可开启秘密聊天", 14, muted).apply { pad(16, 8) })
        val rows = Rows<Person>({ it.id }) { person, recycled ->
            val row = recycled as? ChatRow ?: ChatRow()
            row.bind(person.id, person.name.ifBlank { "未命名联系人" }, person.handle(), 0)
            row
        }
        val list = listView().apply { adapter = rows }
        list.setOnItemClickListener { _, _, position, _ ->
            rows.items.getOrNull(position)?.let { client.openPerson(it) }
        }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val person = rows.items.getOrNull(position) ?: return@setOnItemLongClickListener false
            dialog = MaterialAlertDialogBuilder(this).setTitle("与 "+person.name+" 开启秘密聊天？")
                .setMessage("仅本机可用，不同步到其他设备。目前只支持文字，不支持阅后即焚。")
                .setNegativeButton("取消", null).setPositiveButton("开启") { _, _ -> client.startSecret(person) }.show()
            true
        }
        val empty = label("", 16, muted).apply { gravity = Gravity.CENTER }
        root.addView(empty, weight())
        root.addView(list, weight())
        list.emptyView = empty
        update = { s ->
            empty.text = if (s.searching) "正在获取联系人…" else "暂无联系人"
            if (rows.items != s.people) rows.replace(s.people)
        }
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
        val first = if (editName) field("名字", s.firstName) else field("个人简介", me.bio)
        val last = if (editName) field("姓氏（可选）", s.lastName) else null
        val editor = MaterialAlertDialogBuilder(this).setTitle(if (editName) "编辑姓名" else "编辑简介")
            .setView(fields).setNegativeButton("取消", null).setPositiveButton("保存", null).show()
        dialog = editor
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = first.text.toString().trim()
            val family = last?.text?.toString()?.trim().orEmpty()
            val now = client.state.value
            when {
                now.account != s.account || now.profile?.id != me.id -> editor.dismiss()
                editName && (value.isBlank() || value.codePointCount(0, value.length) > 64) -> first.error = "请输入 1 至 64 个字符"
                editName && family.codePointCount(0, family.length) > 64 -> last?.error = "姓氏最多 64 个字符"
                !editName && ('\n' in value || '\r' in value) -> first.error = "简介不能换行"
                else -> {
                    if (editName) client.changeName(value, family) else client.changeBio(value)
                    editor.dismiss()
                }
            }
        }
    }

    private fun settings(account: Int) {
        panelBar("个人资料与设置")
        val body = column().apply { pad(16, 8) }
        root.addView(ScrollView(this).apply { addView(body, fill, wrap) }, weight())
        val name = label("", 21, ink, true)
        val username = label("", 15, blue).apply { pad(0, 8) }
        val bio = label("", 15, muted)
        body.addView(column().apply {
            background = round(white, 20)
            pad(18, 16)
            addView(name)
            addView(username)
            addView(bio)
        }, fill, wrap)
        val rename = action("编辑姓名") { editProfile(true) }
        val editBio = action("编辑简介") { editProfile(false) }
        body.addView(LinearLayout(this).apply {
            addView(rename, flex())
            addView(editBio, flex())
        }, fill, wrap)
        val accountList = column()
        body.addView(accountList, fill, wrap)
        var shownAccounts: List<AccountInfo>? = null
        fun section(title: String) {
            body.addView(label(title, 14, blue, true).apply { pad(4, 14) })
        }
        section("聊天显示")
        fun choice(key: String, title: String, items: Array<String>, index: Int) {
            body.addView(action("$title：${items[index]}") {
                dialog = MaterialAlertDialogBuilder(this).setTitle(title)
                    .setSingleChoiceItems(items, index) { picker, selected ->
                        picker.dismiss()
                        if (selected != index) {
                            appearance.edit().putInt(key, selected).apply()
                            recreate()
                        }
                    }.setNegativeButton("取消", null).show()
            }, fill, wrap)
        }
        choice("theme", "主题", arrayOf("跟随系统", "浅色", "深色"), appearance.getInt("theme", 0).coerceIn(0, 2))
        choice("size", "消息字号", sizes.map { "$it sp" }.toTypedArray(), fontIndex)
        choice("palette", "发出消息配色", arrayOf("天蓝", "青绿", "紫罗兰"), appearance.getInt("palette", 0).coerceIn(0, 2))
        choice("radius", "气泡圆角", arrayOf("标准", "小圆角", "大圆角"), appearance.getInt("radius", 0).coerceIn(0, 2))
        choice("density", "列表间距", arrayOf("舒适", "紧凑"), appearance.getInt("density", 0).coerceIn(0, 1))
        fun toggle(title: String) = MaterialSwitch(this).apply {
            text = title
            textSize = 16f
            setTextColor(ink)
            switchPadding = dp(12)
            pad(4, 16)
            body.addView(this, fill, wrap)
        }
        val previews = toggle("聊天列表显示消息预览")
        val timestamps = toggle("会话气泡显示时间")
        var binding = false
        val save = CompoundButton.OnCheckedChangeListener { _, _ ->
            if (!binding) client.preferences(previews.isChecked, timestamps.isChecked)
        }
        previews.setOnCheckedChangeListener(save)
        timestamps.setOnCheckedChangeListener(save)
        section("数据与存储")
        val cache = label("", 16, ink, true).apply { pad(0, 16) }
        body.addView(cache)
        body.addView(action("刷新缓存用量") { client.storage(false) }, fill, wrap)
        body.addView(action("清理媒体缓存") {
            dialog = MaterialAlertDialogBuilder(this).setTitle("清理当前账号的媒体缓存？")
                .setMessage("仅清理 TDLib 下载缓存，不删除原文件或发送副本。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清理") { _, _ ->
                    if (client.state.value.account == account) client.storage(true)
                }.show()
        }, fill, wrap)
        section("账号安全")
        val refresh = action("查看登录设备") { client.devices() }
        body.addView(refresh, fill, wrap)
        val devices = column()
        body.addView(devices, fill, wrap)
        var displayed: List<Device>? = null
        body.addView(action("注销") {
            dialog = MaterialAlertDialogBuilder(this)
                .setTitle("注销登录？").setMessage("将退出当前账号并清除本机未发送的草稿。")
                .setNegativeButton("取消", null).setPositiveButton("注销") { _, _ -> client.logout() }.show()
        }, fill, wrap)
        update = { s ->
            val me = s.profile
            val accounts = accountPrefs.accounts().map { info ->
                if (info.slot == account && me != null) info.copy(name = me.name) else info
            }
            if (accounts != shownAccounts) {
                shownAccounts = accounts
                accountList.removeAllViews()
                accountList.addView(accountMenu(account, accounts), fill, wrap)
            }
            rename.available(me != null && !s.searching && !s.savingProfile)
            editBio.available(s.bioLoaded && !s.savingProfile)
            refresh.available(!s.loadingDevices)
            refresh.text = when {
                s.loadingDevices -> "正在处理…"
                s.devices == null -> "查看登录设备"
                else -> "刷新登录设备"
            }
            if (displayed != s.devices) {
                displayed = s.devices
                devices.removeAllViews()
                for (device in s.devices.orEmpty()) {
                    val title = device.name.ifBlank { "未知设备" }
                    val date = DateFormat.format("yyyy-MM-dd HH:mm", device.active * 1000L)
                    devices.addView(label(title + if (device.current) " · 当前设备" else "", 16, ink, true).apply { pad(4, 8) })
                    devices.addView(label("${device.app} · 最近活跃 $date", 14, muted))
                    if (!device.current) devices.addView(action("退出此设备") {
                        dialog = MaterialAlertDialogBuilder(this).setTitle("退出 $title？")
                            .setMessage("该设备需要重新登录。不会退出当前设备。")
                            .setNegativeButton("取消", null).setPositiveButton("退出") { _, _ ->
                                if (client.state.value.account == account) client.terminate(device)
                            }.show()
                    }, fill, wrap)
                }
            }
            name.text = me?.name?.ifBlank { "未设置姓名" } ?: "正在获取个人资料…"
            username.text = me?.handle()?.ifBlank { "未设置用户名" }
            bio.text = me?.bio?.ifBlank { "暂无简介" }
            binding = true
            previews.isChecked = s.previews
            timestamps.isChecked = s.timestamps
            binding = false
            val usage = s.cacheBytes?.let { Formatter.formatFileSize(this, it) } ?: "未知"
            cache.text = "TDLib 媒体下载缓存：$usage"
        }
        client.storage(false)
    }

    private fun searchBar(query: String) {
        val header = bar()
        header.addView(action("‹ 返回") { goBack() })
        val field = input("搜索本地和公开聊天").apply {
            background = round(white, 16)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setText(query)
            setSelection(length())
            setOnEditorActionListener { _, code, _ ->
                if (code == EditorInfo.IME_ACTION_SEARCH) { hideKeyboard(); true } else false
            }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable) {
                    searchJob?.cancel()
                    val term = s.toString()
                    if (term.isBlank()) client.search("") else searchJob = CoroutineScope(Dispatchers.Default).launch {
                        kotlinx.coroutines.delay(300)
                        client.search(term)
                    }
                }
            })
        }
        header.addView(field, flex().apply { leftMargin = dp(8) })
        field.requestFocus()
        if (query.isEmpty()) field.post {
            if (field.isAttachedToWindow && field.hasFocus()) {
                getSystemService(InputMethodManager::class.java)?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun Chat.prefix() = (if (pinned) "[置顶] " else "") + when (kind) {
        ChatKind.PRIVATE -> ""
        ChatKind.SECRET -> "[秘密聊天] "
        ChatKind.GROUP -> "[群组] "
        ChatKind.CHANNEL -> "[频道] "
    }

    private fun Chat.displayTitle() = prefix() + title.ifBlank { "未命名会话" }

    private fun chats(query: String? = null) {
        val search = query != null
        if (query != null) searchBar(query) else {
            val header = bar()
            header.addView(cat(44))
            header.addView(label("消息", 23, ink, true).apply { pad(10, 0) }, flex())
            header.addView(action("搜索") { client.showPanel(Panel.SEARCH) })
        }
        var previews = false
        val rows = Rows<Chat>({ it.id }) { chat, recycled ->
            val row = recycled as? ChatRow ?: ChatRow()
            val detail = if (previews) chat.preview.ifBlank { "暂无消息" } else ""
            row.bind(chat.id, chat.title.ifBlank { "未命名会话" }, detail, chat.unread, chat.prefix())
            row
        }
        val list = listView()
        val more = action("加载更多会话") { client.loadChats() }
        if (!search) list.addFooterView(more, null, false)
        list.adapter = rows
        list.setOnItemClickListener { _, _, position, _ ->
            rows.items.getOrNull(position)?.let { chat ->
                if (search) hideKeyboard() else rows.items.getOrNull(list.firstVisiblePosition)?.let {
                    memory.listAnchor = it.id to ((list.getChildAt(0)?.top ?: 0) - list.paddingTop)
                }
                client.open(chat)
            }
        }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val chat = rows.items.getOrNull(position) ?: return@setOnItemLongClickListener false
            val option = if (chat.pinned) "取消置顶" else "置顶"
            dialog = MaterialAlertDialogBuilder(this).setTitle(chat.displayTitle())
                .setItems(arrayOf(option)) { _, _ -> client.pin(chat.id, !chat.pinned) }
                .setNegativeButton("取消", null).show()
            true
        }
        val empty = label("还没有会话  ฅ^•ﻌ•^ฅ", 16, muted).apply { gravity = Gravity.CENTER; pad(12, 24) }
        root.addView(empty, fill, wrap)
        root.addView(list, weight())
        update = { s ->
            val data = if (search) s.results else s.chats
            empty.visibility = if (data.isEmpty() || (search && s.searching)) View.VISIBLE else View.GONE
            empty.text = when {
                search && s.query.isBlank() -> "输入名称或用户名，搜索本地和公开聊天"
                search && s.searching -> "正在搜索…"
                search -> "没有找到相关聊天"
                s.busy -> "正在获取会话…"
                else -> "还没有会话  ฅ^•ﻌ•^ฅ"
            }
            if (!search) {
                more.text = when { s.busy -> "加载中…"; data.isEmpty() -> "刷新会话"; else -> "加载更多会话" }
                more.available(!s.busy)
            }
            if (rows.items != data || previews != s.previews) {
                previews = s.previews
                rows.replace(data)
                if (!search && data.isNotEmpty()) memory.listAnchor?.let { (id, top) ->
                    val index = data.indexOfFirst { it.id == id }
                    if (index >= 0) list.setSelectionFromTop(index, top)
                    memory.listAnchor = null
                }
            }
        }
    }

    private inner class ChatRow : LinearLayout(this@MainActivity) {
        private val avatar = label("", 19, blue, true).apply { gravity = Gravity.CENTER }
        private val title = label("", 17, ink, true).line()
        private val preview = label("", 14, muted).line()
        private val badge = label("", 12, white, true).apply { background = round(blue, 16); pad(8, 4) }
        init {
            gravity = Gravity.CENTER_VERTICAL
            background = round(white, 18)
            pad(14, if (compact) 6 else 13)
            val side = dp(if (compact) 38 else 48)
            addView(avatar, side, side)
            addView(column().apply {
                pad(12, 0)
                addView(title)
                addView(preview.apply { setPadding(0, dp(4), 0, 0) })
            }, flex())
            addView(badge)
        }
        fun bind(id: Long, titleText: String, detail: String, unread: Int, prefix: String = "") {
            avatar.background = round(if (id % 2L == 0L) ice else NeroStyle.tint(sky), 24)
            val name = titleText.trim().ifEmpty { "?" }
            avatar.text = name.substring(0, name.offsetByCodePoints(0, 1))
            title.text = prefix + name
            preview.text = detail
            preview.visibility = if (detail.isEmpty()) View.GONE else View.VISIBLE
            badge.visibility = if (unread > 0) View.VISIBLE else View.GONE
            badge.text = if (unread > 99) "99+" else unread.toString()
        }
    }

    private fun cancelPick() {
        pick = null
        copying?.cancel()
        copying = null
    }

    private fun canSend(id: Long): Boolean {
        val s = client.state.value
        return !isFinishing && !isDestroyed && !isChangingConfigurations && page?.chat == id &&
            s.auth == Auth.READY && s.selected?.id == id && !s.sending && memory.pending == null &&
            (s.selected.kind != ChatKind.SECRET || s.selected.secretState == SecretState.READY)
    }

    private fun attachments(id: Long) {
        if (!canSend(id) || pick != null) return
        hideKeyboard()
        val kinds = listOf(MediaKind.PHOTO, MediaKind.VIDEO, MediaKind.VOICE, MediaKind.DOCUMENT, MediaKind.STICKER)
        dialog = MaterialAlertDialogBuilder(this).setTitle("发送附件（最多 ${AttachmentPicker.LIMIT_MIB} MiB）")
            .setItems(arrayOf("照片", "视频", "语音（OGG Opus）", "文档", "收藏贴纸")) { _, index ->
                if (!canSend(id) || pick != null) return@setItems
                val kind = kinds[index]
                if (kind == MediaKind.STICKER) {
                    stickers(id)
                } else {
                    requestCode = (requestCode + 1) % 65535
                    pick = Pick(id, kind, requestCode)
                    try {
                        startActivityForResult(AttachmentPicker.intent(kind), requestCode)
                    } catch (_: Exception) {
                        cancelPick()
                        Toast.makeText(this, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show()
                    }
                }
            }.show()
    }

    private fun stickers(id: Long) {
        val rows = Rows<FavoriteSticker>({ it.fileId.toLong() }) { sticker, recycled ->
            (recycled as? TextView ?: label("", 24, ink).apply { pad(24, 12) }).apply {
                text = sticker.emoji.ifBlank { "贴纸" }
            }
        }
        val picker = MaterialAlertDialogBuilder(this).setTitle("收藏贴纸（暂无可选项）")
            .setAdapter(rows) { _, index ->
                val sticker = rows.items.getOrNull(index) ?: return@setAdapter
                if (canSend(id) && sticker in client.state.value.stickers) client.sendSticker(id, sticker)
            }.setNegativeButton("取消", null).create()
        dialog = picker
        val refresh: (List<FavoriteSticker>) -> Unit = { items ->
            if (rows.items != items) {
                rows.replace(items)
                picker.setTitle(if (items.isEmpty()) "收藏贴纸（暂无可选项）" else "发送收藏贴纸")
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
        val target = pick ?: return
        if (target.request != requestCode || copying != null) return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || !canSend(target.chat)) {
            cancelPick()
            return
        }
        copying = CoroutineScope(Dispatchers.IO).launch {
            val file = try {
                AttachmentPicker.prepare(applicationContext, uri, target.kind)
            } catch (_: Exception) {
                ensureActive()
                null
            }
            runOnUiThread {
                if (pick !== target) return@runOnUiThread
                copying = null
                pick = null
                if (!canSend(target.chat) || collection == null) {
                    if (collection != null) render(client.state.value)
                    return@runOnUiThread
                }
                if (file == null) {
                    Toast.makeText(this@MainActivity, "无法读取附件，请检查格式和大小", Toast.LENGTH_LONG).show()
                } else {
                    client.sendFile(target.chat, target.kind, file.path, file.width, file.height, file.duration)
                }
                update(client.state.value)
            }
        }
        update(client.state.value)
    }

    private fun membership(chat: Chat) {
        val type = when (chat.kind) {
            ChatKind.PRIVATE, ChatKind.SECRET -> return
            ChatKind.GROUP -> "群组"
            ChatKind.CHANNEL -> "频道"
        }
        val options = arrayOf("加入", "退出")
        dialog = MaterialAlertDialogBuilder(this).setTitle(chat.displayTitle())
            .setItems(options) { _, index ->
                val verb = options[index]
                dialog = MaterialAlertDialogBuilder(this).setTitle("确认$verb$type？")
                    .setMessage(chat.title.ifBlank { "未命名会话" })
                    .setPositiveButton(verb) { _, _ ->
                        if (client.state.value.selected?.id == chat.id) client.membership(chat.id, index == 0)
                    }.setNegativeButton("取消", null).show()
            }.setNegativeButton("取消", null).show()
    }

    private fun messageMenu(id: Long, message: Message) {
        val actions = linkedMapOf<String, () -> Unit>()
        actions["回复"] = { messageInput(id, message, false) }
        actions["转发"] = { forwardTo(id, message.id) }
        if (message.outgoing && message.editableText) {
            actions["编辑"] = { messageInput(id, message, true) }
        }
        actions["删除（仅为我删除）"] = {
            dialog = MaterialAlertDialogBuilder(this).setTitle("仅为我删除这条消息？")
                .setMessage("只从你的聊天记录中删除，其他人仍可看到。这不是撤回。")
                .setPositiveButton("仅为我删除") { _, _ ->
                    if (client.state.value.selected?.id == id) client.delete(id, message.id)
                }.setNegativeButton("取消", null).show()
        }
        dialog = MaterialAlertDialogBuilder(this).setTitle("消息操作")
            .setItems(actions.keys.toTypedArray()) { _, index -> actions.values.elementAt(index)() }
            .setNegativeButton("取消", null).show()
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
        val editor = MaterialAlertDialogBuilder(this).setTitle(if (editing) "编辑消息" else "回复消息")
            .setView(field).setNegativeButton("取消", null)
            .setPositiveButton(if (editing) "保存" else "发送", null).show()
        dialog = editor
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = field.text.toString()
            when {
                text.isBlank() -> field.error = "请输入消息内容"
                !canSend(id) || pick != null -> field.error = "暂时无法提交，请稍后重试"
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
            Toast.makeText(this, "列表中没有其他会话", Toast.LENGTH_SHORT).show()
            return
        }
        dialog = MaterialAlertDialogBuilder(this).setTitle("转发到")
            .setItems(targets.map { it.displayTitle() }.toTypedArray()) { _, index ->
                val target = targets[index]
                if (canSend(id) && pick == null && client.state.value.chats.any { it.id == target.id }) {
                    client.forward(id, messageId, target.id)
                } else Toast.makeText(this, "暂时无法转发，请重试", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("取消", null).show()
    }

    private fun conversation(id: Long) {
        val header = bar()
        header.addView(action("‹ 返回") { goBack() })
        val title = label("", 18, ink, true).line().apply { pad(10, 0) }
        header.addView(title, flex())
        val icon = cat(36)
        header.addView(icon)
        val members = action("加入/退出") {
            client.state.value.selected?.takeIf { it.id == id }?.let { membership(it) }
        }
        header.addView(members)
        val close = action("结束") {
            dialog = MaterialAlertDialogBuilder(this).setTitle("结束秘密聊天？")
                .setMessage("双方将无法在此会话继续发送消息。")
                .setNegativeButton("取消", null).setPositiveButton("结束") { _, _ -> client.closeSecret(id) }.show()
        }
        header.addView(close)
        val older = action("查看更早消息") { client.loadOlder() }
        root.addView(older, fill, wrap)
        val field = input("写消息…")
        var timestamps = false
        val rows = Rows<Message>({ it.id }) { msg, recycled ->
            val row = recycled as? Bubble ?: Bubble()
            row.bind(id, msg, timestamps) {
                if (canSend(id)) {
                    field.append(mentionSuffix(field.text, msg.senderUsername))
                    field.requestFocus()
                    getSystemService(InputMethodManager::class.java)?.showSoftInput(field, 0)
                }
            }
            row
        }
        val list = listView().apply {
            isStackFromBottom = true
            transcriptMode = AbsListView.TRANSCRIPT_MODE_NORMAL
            adapter = rows
        }
        val empty = label("", 16, muted).apply { gravity = Gravity.CENTER }
        root.addView(empty, weight())
        root.addView(list, weight())
        list.emptyView = empty
        val composer = bar().apply { setBackgroundColor(white) }
        field.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 5
            setText(memory.drafts[id].orEmpty())
            setSelection(length())
        }
        val attach = action("＋") { attachments(id) }.apply { contentDescription = "发送附件或收藏贴纸" }
        composer.addView(attach, LinearLayout.LayoutParams(wrap, wrap).apply { rightMargin = dp(8) })
        composer.addView(field, flex())
        val send = action("发送", true) {
            val s = client.state.value
            val text = field.text.toString()
            if (canSend(id) && pick == null && text.isNotBlank()) {
                memory.pending = Pending(id, s.sentCount, text)
                client.send(text)
            }
        }
        composer.addView(send, LinearLayout.LayoutParams(wrap, wrap).apply { leftMargin = dp(8) })
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable) {
                if (s.isEmpty()) memory.drafts.remove(id) else memory.drafts[id] = s.toString()
                send.available(s.isNotBlank() && canSend(id) && copying == null)
            }
        })
        update = { s ->
            val secret = s.selected?.kind == ChatKind.SECRET
            val ready = !secret || s.selected.secretState == SecretState.READY
            close.visibility = if (secret && s.selected.secretState != SecretState.CLOSED) View.VISIBLE else View.GONE
            attach.visibility = if (secret) View.GONE else View.VISIBLE
            field.isEnabled = ready
            field.hint = when {
                ready -> "写消息…"
                s.selected.secretState == SecretState.CLOSED -> "秘密聊天已结束"
                else -> "等待对方接受…"
            }
            if (secret) field.imeOptions = field.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            title.text = s.selected?.displayTitle()
            members.visibility = when (s.selected?.kind) {
                ChatKind.GROUP, ChatKind.CHANNEL -> View.VISIBLE
                else -> View.GONE
            }
            icon.visibility = if (secret || members.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            older.visibility = if (s.hasOlder || s.loadingHistory) View.VISIBLE else View.GONE
            older.text = if (s.loadingHistory) "正在加载…" else "查看更早消息"
            older.available(!s.loadingHistory)
            empty.text = if (s.loadingHistory) "正在读取消息…" else "打个招呼吧  ฅ^•ﻌ•^ฅ"
            if (id !in memory.drafts && field.length() > 0) field.text.clear()
            attach.available(!s.sending && copying == null)
            attach.text = if (copying != null) "…" else "＋"
            send.available(ready && !s.sending && copying == null && field.text.isNotBlank())
            send.text = if (s.sending) "发送中" else "发送"
            if (rows.items != s.messages || timestamps != s.timestamps) {
                timestamps = s.timestamps
                val index = list.firstVisiblePosition
                val anchor = rows.items.getOrNull(index)?.id
                val top = list.getChildAt(0)?.top ?: 0
                val first = rows.items.isEmpty()
                val prepend = !first && rows.items.first().id != s.messages.firstOrNull()?.id
                rows.replace(s.messages)
                if (first) list.setSelection(rows.count - 1)
                else if (prepend && anchor != null) {
                    val pos = s.messages.indexOfFirst { it.id == anchor }
                    if (pos >= 0) list.setSelectionFromTop(pos, top)
                }
            }
        }
    }

    private inner class Bubble : LinearLayout(this@MainActivity) {
        private val sender = label("", 13, blue, true)
        private val reply = label("", 13, muted).line()
        private val body = label("", sizes[fontIndex], ink).apply { setTextIsSelectable(true) }
        private val media = label("", 15, blue, true).apply { pad(0, 10) }
        private val stamp = label("", 11, muted).apply { gravity = Gravity.END; setPadding(0, dp(4), 0, 0) }
        private val box = column().apply {
            pad(13, 9)
            addView(sender)
            addView(reply)
            addView(media)
            addView(body)
            addView(stamp)
        }
        init { addView(box, wrap, wrap) }
        fun bind(chatId: Long, m: Message, timestamps: Boolean, mention: () -> Unit) {
            val secret = client.state.value.selected?.kind == ChatKind.SECRET
            body.setTextIsSelectable(!secret)
            val menu = View.OnLongClickListener {
                if (!secret) messageMenu(chatId, m)
                true
            }
            box.setOnLongClickListener(menu)
            body.setOnLongClickListener(menu)
            media.setOnLongClickListener(menu)
            reply.visibility = if (m.replyId == 0L) View.GONE else View.VISIBLE
            reply.text = "回复消息 #${m.replyId}"
            gravity = if (m.outgoing) Gravity.END else Gravity.START
            setPaddingRelative(if (m.outgoing) dp(42) else 0, 0, if (m.outgoing) 0 else dp(42), 0)
            box.background = round(if (m.outgoing) ice else white, bubbleRadius)
            sender.visibility = if (!m.outgoing && m.sender.isNotBlank()) View.VISIBLE else View.GONE
            sender.text = m.sender
            sender.setOnClickListener(null)
            sender.isClickable = false
            if (m.senderUsername.isNotBlank() && client.state.value.selected?.kind == ChatKind.GROUP) {
                sender.setOnClickListener { mention() }
            }
            media.visibility = if (m.attachment == null) View.GONE else View.VISIBLE
            media.setOnClickListener(null)
            m.attachment?.let { a ->
                val state = when {
                    a.path.isNotBlank() -> "打开"
                    a.downloading -> "下载中…"
                    else -> "下载"
                }
                media.text = "${a.name.ifBlank { "附件" }} · $state"
                media.setOnClickListener {
                    if (a.path.isNotBlank()) openAttachment(this@MainActivity, a)
                    else if (!a.downloading) client.download(a.fileId)
                }
            }
            body.visibility = if (m.text.isEmpty()) View.GONE else View.VISIBLE
            body.text = m.text
            stamp.text = if (timestamps) {
                (DateFormat.format("MM/dd HH:mm", Date(m.date * 1000L)).toString() + "  " + m.status).trimEnd()
            } else m.status
            stamp.visibility = if (stamp.text.isBlank()) View.GONE else View.VISIBLE
        }
    }

    private class Rows<T>(val id: (T) -> Long, val bind: (T, View?) -> View) : BaseAdapter() {
        var items = emptyList<T>()
            private set
        fun replace(data: List<T>) { items = data; notifyDataSetChanged() }
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = id(items[position])
        override fun hasStableIds() = true
        override fun getView(position: Int, convertView: View?, parent: ViewGroup) = bind(items[position], convertView)
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
    private fun View.pad(x: Int, y: Int) = setPadding(dp(x), dp(y), dp(x), dp(y))
    private fun weight() = LinearLayout.LayoutParams(fill, 0, 1f)
    private fun flex() = LinearLayout.LayoutParams(0, wrap, 1f)
    private fun round(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun bar() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        pad(12, 9)
        root.addView(this, fill, wrap)
    }
    private fun cat(size: Int) = ImageView(this).apply {
        setImageResource(R.drawable.nero_cat)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }
    private fun listView() = ListView(this).apply {
        divider = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        dividerHeight = dp(8)
        clipToPadding = false
        pad(12, 8)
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
        text = value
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
    private fun input(placeholder: String) = EditText(this).apply {
        hint = placeholder
        textSize = 16f
        setTextColor(ink)
        setHintTextColor(muted)
        background = round(sky, 16)
        minimumHeight = dp(48)
        isSaveEnabled = false
        pad(14, 11)
    }
}

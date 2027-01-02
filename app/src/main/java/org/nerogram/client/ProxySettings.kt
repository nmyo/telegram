package org.nerogram.client

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import org.nerogram.client.ui.settings.SettingsSection
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal enum class ManualProtocol(val label: String, val tdType: String) {
    SOCKS5("SOCKS5", "proxyTypeSocks5"), HTTP("HTTP", "proxyTypeHttp"),
    MT_PROXY("MTProxy", "proxyTypeMtproto")
}

internal fun socks5(host: String, port: String, user: String, password: String) =
    manualNode(ManualProtocol.SOCKS5, host, port, user, password)?.native

internal fun manualNode(protocol: ManualProtocol, host: String, port: String, user: String, password: String,
                        secret: String = ""): ProxyNode? {
    val server = host.trim()
    if (server.isEmpty() || server.any { it.isWhitespace() || it in "/@?#" }) return null
    val number = port.trim().toIntOrNull()
    if (number == null || number !in 1..65535) return null
    val type = if (protocol == ManualProtocol.MT_PROXY) {
        if (secret.isBlank()) return null
        td(protocol.tdType, "secret" to secret.trim())
    } else {
        if (user.toByteArray().size > 255 || password.toByteArray().size > 255) return null
        td(protocol.tdType, "username" to user, "password" to password).apply {
            if (protocol == ManualProtocol.HTTP) put("http_only", false)
        }
    }
    return ProxyNode(protocol.label, native = td("proxy", "server" to server, "port" to number, "type" to type))
}

internal fun needsSubscriptionRefresh(url: String, loadedUrl: String, empty: Boolean): Boolean =
    url.isNotBlank() && (url.trim() != loadedUrl || empty)

internal fun proxySave(id: Int, proxy: JSONObject, enabled: Boolean): JSONObject =
    td(if (id == 0) "addProxy" else "editProxy", "proxy" to proxy, "enable" to enabled,
        "comment" to "NeroGram").apply { if (id != 0) put("proxy_id", id) }

// Native proxies stay in TDLib; Mihomo profiles are encrypted separately.
@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun Activity.ProxyScreen(client: Client, account: Int, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val mihomo = (application as NeroApp).mihomo
    var imported by remember { mutableStateOf(false) }
    var loadedUrl by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var nodes by remember { mutableStateOf(emptyList<ProxyNode>()) }
    var index by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var editable by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(false) }
    var id by remember { mutableIntStateOf(0) }
    var manual by remember { mutableStateOf(ManualProtocol.SOCKS5) }
    var secret by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(ui("正在读取代理…")) }

    suspend fun request(query: JSONObject): JSONObject? {
        val reply = CompletableDeferred<JSONObject>()
        client.proxy(account, query) { reply.complete(it) }
        val response = withTimeoutOrNull(15000) { reply.await() }
        if (response == null) status = ui("代理请求超时，请重试")
        return response
    }

    LaunchedEffect(Unit) {
        val reply = request(td("getProxies")) ?: return@LaunchedEffect
        val list = reply.optJSONArray("proxies")
        if (list == null) {
            editable = false
            status = ui("读取代理失败，请重新打开")
            return@LaunchedEffect
        }
        val profile = try { withContext(Dispatchers.IO) { mihomo.load(account) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = ui("读取代理失败，请重新打开"); return@LaunchedEffect }
        imported = profile.imported
        nodes = profile.nodes
        index = profile.index
        loadedUrl = profile.url.trim()
        url = loadedUrl
        editable = true
        status = ""
        val saved = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            .firstOrNull { it.optString("comment") == "NeroGram" } ?: return@LaunchedEffect
        id = saved.optInt("id")
        enabled = saved.optBoolean("is_enabled")
        if (imported) return@LaunchedEffect
        val proxy = saved.optJSONObject("proxy") ?: return@LaunchedEffect
        val type = proxy.optJSONObject("type") ?: return@LaunchedEffect
        manual = ManualProtocol.entries.firstOrNull { it.tdType == type.type } ?: return@LaunchedEffect
        secret = type.optString("secret")
        host = proxy.optString("server")
        port = proxy.optString("port")
        user = type.optString("username")
        password = type.optString("password")
    }

    suspend fun refresh(remote: Boolean): Boolean {
        status = ui("正在导入…")
        val address = url.trim()
        val previous = nodes.getOrNull(index)
        val list = try {
            withContext(Dispatchers.IO) { if (remote) subscription(address) else parseNodeLinks(input) }
        } catch (e: CancellationException) { throw e }
        catch (_: LinkageError) {
            status = ui("导入失败，请检查订阅或节点格式")
            return false
        }
        catch (_: Exception) {
            status = ui("导入失败，请检查订阅或节点格式")
            return false
        }
        index = list.indexOfFirst { it.label == previous?.label && it.protocol == previous.protocol }.coerceAtLeast(0)
        nodes = list
        if (remote) {
            loadedUrl = address
            url = address
        } else {
            input = ""
            url = loadedUrl
        }
        status = ui("已导入，保存后生效") + " · " + list.size
        return true
    }

    fun importNodes(remote: Boolean) {
        if (!editable) return
        editable = false
        scope.launch {
            try { refresh(remote) } finally { editable = true }
        }
    }

    fun submit(test: Boolean) {
        if (!editable) return
        editable = false
        saving = !test
        scope.launch {
            var process: Process? = null
            try {
                if (imported && needsSubscriptionRefresh(url, loadedUrl, nodes.isEmpty()) && !refresh(true)) return@launch
                val node = if (imported) nodes.getOrNull(index) else manualNode(manual, host, port, user, password, secret)
                val outbound = node?.outbound
                val direct = node?.native
                if (direct == null && outbound == null && (test || enabled || !imported)) {
                    status = ui(if (imported) "请先导入节点" else "请检查服务器、端口（1–65535）和认证信息")
                    return@launch
                }
                status = ui(if (test) "正在测试 Telegram 连接…" else "正在保存…")
                val bridge = if (outbound != null && (enabled || test)) withContext(Dispatchers.IO) {
                    mihomo.bridge().also { process = mihomo.start(outbound, it) }
                } else null
                val proxy = direct ?: bridge
                if (test) {
                    val reply = request(td("pingProxy", "proxy" to requireNotNull(proxy))) ?: return@launch
                    status = if (reply.type == "seconds") ui("连接成功") + " · " +
                        (reply.optDouble("seconds") * 1000).toLong() + " ms" else ui("连接失败，请检查代理配置")
                } else {
                    val query = if (proxy == null) td("disableProxy") else proxySave(id, proxy, enabled)
                    val reply = request(query) ?: return@launch
                    if (reply.type == "ok" || reply.type == "addedProxy") {
                        withContext(Dispatchers.IO) {
                            mihomo.save(account, ProxyProfile(if (imported) url.trim() else loadedUrl, nodes, index, imported, bridge), process)
                            process = null
                        }
                        dismiss()
                        Toast.makeText(this@ProxyScreen, ui("已保存"), Toast.LENGTH_SHORT).show()
                    } else status = ui("保存失败，请检查代理配置")
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = ui("不支持的节点或 Mihomo 启动失败") }
            finally { process?.destroy(); editable = true; saving = false }
        }
    }

    BackHandler { if (!saving) dismiss() }
    val selected = nodes.getOrNull(index)
    val protocol = if (imported) selected?.protocol else manual.label
    Column(Modifier.fillMaxSize().imePadding()) {
        TopAppBar(title = { Text(ui("代理设置")) }, navigationIcon = {
            IconButton(dismiss, enabled = !saving) { Icon(painterResource(R.drawable.ic_menu_revert), ui("返回")) }
        }, actions = { TextButton({ submit(false) }, enabled = editable) { Text(ui("保存")) } })
        Box(Modifier.weight(1f)) {
            CompositionLocalProvider(LocalSaveableStateRegistry provides null, LocalAutofillManager provides null) {
                InterceptPlatformTextInput(interceptor = { request, next ->
                    next.startInputMethod(object : PlatformTextInputMethodRequest by request {
                        override fun createInputConnection(outAttributes: EditorInfo) =
                            request.createInputConnection(outAttributes).also {
                                outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                            }
                    })
                }) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        SettingsSection {
                            Row(Modifier.fillMaxWidth().toggleable(enabled, enabled = editable, role = Role.Switch,
                                onValueChange = { enabled = it }).padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(ui("启用代理"), style = MaterialTheme.typography.titleMedium)
                                    Text(if (protocol == null) ui("请先导入节点") else ui("协议类型") + " · " + protocol,
                                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                                }
                                Switch(enabled, onCheckedChange = null, enabled = editable)
                            }
                        }
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            listOf("手动配置", "订阅或链接").forEachIndexed { i, title ->
                                SegmentedButton(selected = imported == (i == 1), enabled = editable,
                                    onClick = { imported = i == 1; status = "" },
                                    shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(ui(title)) }
                            }
                        }
                        if (imported) {
                            if (nodes.isNotEmpty()) SettingsSection(ui("代理节点") + " · " + nodes.size) {
                                val scroll = androidx.compose.foundation.lazy.rememberLazyListState(index.coerceIn(nodes.indices))
                                LaunchedEffect(nodes, index) { if (scroll.layoutInfo.visibleItemsInfo.none { it.index == index }) scroll.scrollToItem(index) }
                                androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 280.dp).selectableGroup(), state = scroll) {
                                    items(nodes.size) { i ->
                                        val node = nodes[i]
                                        Row(Modifier.fillMaxWidth().selectable(i == index, enabled = editable, role = Role.RadioButton) {
                                            index = i; status = ""
                                        }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            RadioButton(i == index, onClick = null, enabled = editable)
                                            Text(node.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                                                Text(node.protocol, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                    }
                                }
                            }
                            SettingsSection(ui("订阅与导入")) {
                                Column(Modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.End) {
                                    ProxyField(ui("订阅地址（HTTPS）"), url, editable, KeyboardType.Uri) { url = it; status = "" }
                                    TextButton({ importNodes(true) }, enabled = editable && url.isNotBlank()) { Text(ui("更新订阅")) }
                                    ProxyField(ui("节点链接"), input, editable, KeyboardType.Password) { input = it }
                                    TextButton({ importNodes(false) }, enabled = editable && input.isNotBlank()) { Text(ui("导入节点")) }
                                }
                            }
                        } else SettingsSection(ui("协议类型")) {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    ManualProtocol.entries.forEachIndexed { i, option ->
                                        SegmentedButton(selected = manual == option, enabled = editable,
                                            onClick = {
                                                if (manual != option) {
                                                    manual = option
                                                    user = ""; password = ""; secret = ""; status = ""
                                                }
                                            }, shape = SegmentedButtonDefaults.itemShape(i, ManualProtocol.entries.size),
                                            icon = {}) { Text(option.label) }
                                    }
                                }
                                ProxyField(ui("服务器"), host, editable, KeyboardType.Uri) { host = it; status = "" }
                                ProxyField(ui("端口"), port, editable, KeyboardType.Number) { port = it; status = "" }
                                if (manual == ManualProtocol.MT_PROXY) {
                                    ProxyField(ui("密钥"), secret, editable, KeyboardType.Password) { secret = it; status = "" }
                                } else {
                                    ProxyField(ui("用户名（可选）"), user, editable, KeyboardType.Text) { user = it; status = "" }
                                    ProxyField(ui("密码（可选）"), password, editable, KeyboardType.Password) { password = it; status = "" }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!editable && status.isNotBlank() && saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(status.ifEmpty { if (imported) selected?.label.orEmpty() else manual.label },
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 3, overflow = TextOverflow.Ellipsis)
            FilledTonalButton({ submit(true) }, enabled = editable) { Text(ui("测试连接")) }
        }
    }
}

@Composable
private fun ProxyField(label: String, value: String, editable: Boolean, type: KeyboardType, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), enabled = editable, singleLine = true,
        label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false),
        visualTransformation = if (type == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None)
}

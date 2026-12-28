package org.nerogram.client

import android.app.Activity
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal fun socks5(host: String, port: String, user: String, password: String): JSONObject? {
    val server = host.trim()
    val number = port.trim().toIntOrNull() ?: return null
    if (number !in 1..65535 || server.isEmpty() || server.any { it.isWhitespace() || it in "/@?#" } ||
        user.toByteArray().size > 255 || password.toByteArray().size > 255) return null
    return td("proxy", "server" to server, "port" to number,
        "type" to td("proxyTypeSocks5", "username" to user, "password" to password))
}

internal fun proxySave(id: Int, proxy: JSONObject, enabled: Boolean): JSONObject =
    td(if (id == 0) "addProxy" else "editProxy", "proxy" to proxy, "enable" to enabled,
        "comment" to "NeroGram").apply { if (id != 0) put("proxy_id", id) }

// TDLib owns the per-account proxy and credentials; never duplicate them in app preferences.
internal fun Activity.proxySettings(client: Client, account: Int): Popup = { dismiss ->
    key(client, account) { ProxyDialog(client, account, dismiss) }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Activity.ProxyDialog(client: Client, account: Int, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var editable by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(false) }
    var id by remember { mutableIntStateOf(0) }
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
        editable = response != null || query.type == "pingProxy"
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
        status = ""
        val saved = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            .firstOrNull { it.optString("comment") == "NeroGram" } ?: return@LaunchedEffect
        val proxy = saved.optJSONObject("proxy") ?: return@LaunchedEffect
        val type = proxy.optJSONObject("type") ?: return@LaunchedEffect
        if (type.type != "proxyTypeSocks5") return@LaunchedEffect
        id = saved.optInt("id")
        enabled = saved.optBoolean("is_enabled")
        host = proxy.optString("server")
        port = proxy.optString("port")
        user = type.optString("username")
        password = type.optString("password")
    }

    fun submit(test: Boolean) {
        if (!editable) return
        val proxy = socks5(host, port, user, password)
        if (proxy == null) {
            status = ui("请检查服务器、端口（1–65535）和认证信息")
            return
        }
        editable = false
        scope.launch {
            if (test) {
                status = ui("正在测试 Telegram 连接…")
                val reply = request(td("pingProxy", "proxy" to proxy)) ?: return@launch
                status = if (reply.type == "seconds") ui("连接成功") + " · " +
                    (reply.optDouble("seconds") * 1000).toLong() + " ms" else ui("连接失败，请检查代理配置")
            } else {
                status = ui("正在保存…")
                val reply = request(proxySave(id, proxy, enabled)) ?: return@launch
                if (reply.type == "ok" || reply.type == "addedProxy") {
                    dismiss()
                    Toast.makeText(this@ProxyDialog, ui("已保存"), Toast.LENGTH_SHORT).show()
                } else status = ui("保存失败，请检查代理配置")
            }
        }
    }

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("SOCKS5") },
        text = {
            CompositionLocalProvider(LocalSaveableStateRegistry provides null, LocalAutofillManager provides null) {
                InterceptPlatformTextInput(interceptor = { request, next ->
                    next.startInputMethod(object : PlatformTextInputMethodRequest by request {
                        override fun createInputConnection(outAttributes: EditorInfo) =
                            request.createInputConnection(outAttributes).also {
                                outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                            }
                    })
                }) {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth().toggleable(enabled, enabled = editable, role = Role.Switch,
                            onValueChange = { enabled = it }), verticalAlignment = Alignment.CenterVertically) {
                            Text(ui("启用代理"), Modifier.weight(1f))
                            Switch(enabled, onCheckedChange = null, enabled = editable)
                        }
                        ProxyField(ui("服务器"), host, editable, KeyboardType.Uri) { host = it }
                        ProxyField(ui("端口"), port, editable, KeyboardType.Number) { port = it }
                        ProxyField(ui("用户名（可选）"), user, editable, KeyboardType.Text) { user = it }
                        ProxyField(ui("密码（可选）"), password, editable, KeyboardType.Password) { password = it }
                        Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { submit(true) }, enabled = editable) { Text(ui("测试连接")) }
            TextButton(onClick = dismiss) { Text(ui("取消")) }
        },
        confirmButton = { TextButton(onClick = { submit(false) }, enabled = editable) { Text(ui("保存")) } }
    )
}

@Composable
private fun ProxyField(label: String, value: String, editable: Boolean, type: KeyboardType, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), enabled = editable, singleLine = true,
        label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false),
        visualTransformation = if (type == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None)
}

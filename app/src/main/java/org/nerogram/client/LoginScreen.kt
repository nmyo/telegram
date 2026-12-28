package org.nerogram.client

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
internal fun LoginScreen(client: Client, account: Int, auth: Auth, title: String, prompt: String,
    back: (() -> Unit)?, proxy: () -> Unit) {
    val state by client.state.collectAsStateWithLifecycle()
    if (state.account != account || state.loginPage != auth) return
    val ctx = LocalContext.current
    val phone = auth == Auth.PHONE
    Surface(Modifier.fillMaxSize()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                if (back != null) TextButton(back) { Text(ctx.ui(if (auth.canEditPhone) "修改号码" else "返回")) }
                Spacer(Modifier.weight(1f))
                if (phone || auth.canEditPhone) TextButton(proxy) { Text(ctx.ui("代理设置")) }
            }
            Column(Modifier.weight(1f).widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                if (phone) Image(painterResource(R.drawable.nero_cat), null, Modifier.size(64.dp))
                Text(ctx.ui(title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Text(ctx.ui(prompt), textAlign = TextAlign.Center)
                Text(ctx.ui("NeroGram 是使用 Telegram API 的非官方客户端，未经 Telegram 官方背书。"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center)
                val hint = when {
                    state.busy -> ctx.ui(state.connection.title ?: if (phone) "正在请求验证码…" else "正在验证…")
                    state.editingPhone -> ctx.ui("确认原号码可继续验证，也可修改号码。")
                    else -> state.hint
                }
                if (hint.isNotBlank()) Text(hint, color = MaterialTheme.colorScheme.primary)
                when (auth) {
                    Auth.STARTING -> CircularProgressIndicator()
                    Auth.CLOSED, Auth.UNSUPPORTED, Auth.READY -> Unit
                    else -> PrivateInput { LoginFields(state, auth, client) }
                }
            }
        }
    }
}

@Composable
private fun LoginFields(state: Screen, auth: Auth, client: Client) {
    val ctx = LocalContext.current
    val phone = auth == Auth.PHONE
    val code = state.loginCode.takeIf { auth == Auth.CODE || auth == Auth.EMAIL_CODE }
    val countries = remember {
        if (!phone) emptyList() else ctx.assets.open("countries.txt").bufferedReader().useLines { lines ->
            lines.filter(String::isNotBlank).map(DialCountry::parse).toList().sortedBy { it.english }
        }
    }
    val initial = remember { if (state.editingPhone) countries.splitPhone(state.phone, Locale.getDefault().country) else null }
    var preferred by remember { mutableStateOf(initial?.first?.iso ?: Locale.getDefault().country) }
    var prefix by remember { mutableStateOf(initial?.first?.code.orEmpty()) }
    val region = countries.forCode(prefix, preferred)
    var picking by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // Keep passwords and one-time codes out of saved instance state.
    var input by remember(code) { mutableStateOf(initial?.second.orEmpty()) }
    val focus = remember { FocusRequester() }
    fun submit(value: String) {
        val current = client.state.value
        if (!current.busy && current.account == state.account && current.loginPage == auth) client.authenticate(value)
    }
    fun next() {
        if (state.busy) return
        val value = if (auth == Auth.PASSWORD) input else input.trim()
        when {
            value.isEmpty() -> error = "请先填写此项"
            !phone -> submit(value)
            region == null -> error = "请检查国家或地区区号"
            value.startsWith('+') -> error = "请检查手机号码"
            else -> { confirm = phoneNumber(prefix, value); if (confirm == null) error = "请检查手机号码" }
        }
    }
    if (phone) {
        OutlinedButton({ picking = true }, Modifier.fillMaxWidth(), enabled = !state.busy) {
            Text(region?.name ?: ctx.ui("请选择国家或地区"))
        }
        if (picking) CountryPicker(countries, { picking = false }) {
            preferred = it.iso; prefix = it.code; picking = false; error = null; focus.requestFocus()
        }
        confirm?.let { number ->
            AlertDialog(onDismissRequest = { confirm = null }, title = { Text(ctx.ui("手机号码正确吗？")) },
                text = { Text(number) }, confirmButton = {
                    TextButton({ confirm = null; submit(number) }) { Text(ctx.ui("确认")) }
                }, dismissButton = { TextButton({ confirm = null }) { Text(ctx.ui("编辑")) } })
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (phone) OutlinedTextField(prefix, {
            val split = countries.splitPhone(it, preferred)
            if (split != null) {
                preferred = split.first.iso; prefix = split.first.code; input = split.second; focus.requestFocus()
            } else prefix = it.filter { digit -> digit in '0'..'9' }.take(4)
            error = null
        }, Modifier.width(96.dp), label = { Text(ctx.ui("区号")) }, prefix = { Text("+") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next))
        val label = when (auth) {
            Auth.PHONE -> "手机号码"
            Auth.EMAIL -> "邮箱地址"
            Auth.PASSWORD -> "云密码"
            else -> "验证码"
        }
        OutlinedTextField(input, { raw ->
            error = null
            val split = if (phone && raw.trimStart().startsWith('+')) countries.splitPhone(raw, preferred) else null
            if (split != null) { preferred = split.first.iso; prefix = split.first.code }
            input = split?.second ?: raw
        }, Modifier.weight(1f).focusRequester(focus), label = { Text(ctx.ui(label)) }, singleLine = true,
            placeholder = { Text(if (phone) region?.pattern.orEmpty() else if (code != null && code.length > 0) "${code.length} 位验证码" else "") },
            isError = error != null, visualTransformation = if (auth == Auth.PASSWORD) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done, keyboardType = when {
                phone -> KeyboardType.Phone
                auth == Auth.EMAIL -> KeyboardType.Email
                auth == Auth.PASSWORD -> KeyboardType.Password
                code?.numeric != false -> KeyboardType.Number
                else -> KeyboardType.Text
            }), keyboardActions = KeyboardActions(onDone = { next() }))
    }
    error?.let { Text(ctx.ui(it), color = MaterialTheme.colorScheme.error) }
    Button(::next, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !state.busy) {
        if (state.busy) CircularProgressIndicator(Modifier.size(24.dp)) else Text(ctx.ui("下一步"))
    }
    if (code != null) {
        var left by remember(code) { mutableLongStateOf(code.secondsLeft()) }
        LaunchedEffect(code) { while (left > 0) { delay(1000); left = code.secondsLeft() } }
        TextButton({ client.resendCode() }, enabled = !state.busy && left == 0L && code.next.isNotEmpty()) {
            Text(when {
                code.next.isEmpty() -> ctx.ui("Telegram 暂未提供重发方式")
                left > 0 -> "$left 秒后可重新获取"
                else -> "重新获取（${code.next}）"
            })
        }
    }
}

@Composable
private fun CountryPicker(countries: List<DialCountry>, dismiss: () -> Unit, choose: (DialCountry) -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text(ctx.ui("选择国家或地区")) }, text = {
        Column {
            OutlinedTextField(query, { query = it }, label = { Text(ctx.ui("搜索国家、地区或区号")) }, singleLine = true)
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(countries.filter { it.matches(query.trim()) }) { country ->
                    ListItem(headlineContent = { Text(country.toString()) }, modifier = Modifier.clickable { choose(country) })
                }
            }
        }
    }, confirmButton = { TextButton(dismiss) { Text(ctx.ui("取消")) } })
}

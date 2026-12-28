package org.nerogram.client

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

@Composable
internal fun ProfilePhone(client: Client, account: Int, number: String, enabled: Boolean) {
    val ctx = LocalContext.current
    var open by remember(account) { mutableStateOf(false) }
    ProfileField("手机号码", number, enabled) { open = true }
    if (!open) return
    val scope = rememberCoroutineScope()
    var phone by remember { mutableStateOf("+") }
    var code by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val valid = if (sent) code.isNotBlank() else phone != number && phone.matches(Regex("[+][1-9][0-9]{5,14}"))
    AlertDialog(onDismissRequest = { if (!busy) open = false }, title = { Text(ctx.ui("更换手机号")) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(phone, { phone = "+" + it.filter { c -> c in '0'..'9' }.take(15) },
                enabled = !busy && !sent, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                label = { Text(ctx.ui("新号码（含国际区号）")) })
            if (sent) {
                Text(ctx.ui("请输入新号码收到的验证码，确认后将更换此账号的登录号码。"))
                OutlinedTextField(code, { code = it }, enabled = !busy, singleLine = true, label = { Text(ctx.ui("验证码")) })
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }, dismissButton = { TextButton({ open = false }, enabled = !busy) { Text(ctx.ui("取消")) } }, confirmButton = {
        TextButton({
            busy = true
            error = ""
            scope.launch {
                val reply = CompletableDeferred<JSONObject>()
                val query = if (sent) td("checkPhoneNumberCode", "code" to code.trim()) else
                    td("sendPhoneNumberCode", "phone_number" to phone, "type" to td("phoneNumberCodeTypeChange"))
                client.setting(account, query) { reply.complete(it) }
                val result = withTimeoutOrNull(30000) { reply.await() }
                busy = false
                when (result?.type) {
                    "authenticationCodeInfo" -> sent = true
                    "ok" -> open = false
                    else -> error = result?.optString("message")?.takeIf { it.isNotBlank() } ?: ctx.ui("请重试")
                }
            }
        }, enabled = enabled && valid && !busy) { Text(ctx.ui(if (sent) "确认" else "发送验证码")) }
    })
}

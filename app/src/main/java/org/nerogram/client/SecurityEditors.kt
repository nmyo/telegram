package org.nerogram.client

import android.app.Activity
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

@Composable
internal fun SecretField(label: String, value: String, numeric: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, { if (!numeric || it.length <= 6 && it.all { c -> c in '0'..'9' }) change(it) },
        Modifier.fillMaxWidth(), label = { Text(LocalContext.current.ui(label)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation())
}

internal suspend fun Client.securityRequest(account: Int, query: JSONObject): JSONObject {
    val reply = CompletableDeferred<JSONObject>()
    setting(account, query) { reply.complete(it) }
    return withTimeoutOrNull(30000) { reply.await() } ?: td("error", "code" to 408)
}

@Composable
internal fun SecurityDialog(title: String, action: String, dismiss: () -> Unit, valid: Boolean,
    submit: suspend () -> String?, body: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(ctx.ui(title)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!busy) body() else LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(ctx.ui(it), color = MaterialTheme.colorScheme.error) }
            }
        }, dismissButton = { if (action != "解锁") TextButton(dismiss, enabled = !busy) { Text(ctx.ui("取消")) } }, confirmButton = {
            TextButton(enabled = valid && !busy, onClick = {
                busy = true
                scope.launch { try { error = submit() } finally { busy = false } }
            }) { Text(ctx.ui(action)) }
        })
}

@Composable
internal fun PasswordEditor(client: Client, account: Int, enabled: Boolean, dismiss: () -> Unit, saved: () -> Unit) {
    var old by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    val problem = when {
        password.isBlank() -> null
        password == old -> "新密码不能与当前密码相同"
        repeat.isNotEmpty() && password != repeat -> "两次输入的密码不一致"
        hint.contains(password, true) -> "提示不能包含新密码"
        else -> null
    }
    SecurityDialog(if (enabled) "修改密码" else "设置密码", "保存", dismiss,
        (!enabled || old.isNotEmpty()) && password.isNotBlank() && password == repeat && problem == null, {
            val result = client.securityRequest(account, td("setPassword", "old_password" to old, "new_password" to password,
                "new_hint" to hint, "set_recovery_email_address" to false, "new_recovery_email_address" to ""))
            if (result.type == "passwordState" && result.optBoolean("has_password")) {
                Toast.makeText(ctx, ctx.ui("已保存"), Toast.LENGTH_SHORT).show()
                saved(); null
            } else result.errorMessage() ?: "请重试"
        }) {
        if (enabled) SecretField("当前密码", old) { old = it }
        SecretField("新密码", password) { password = it }
        SecretField("确认新密码", repeat) { repeat = it }
        OutlinedTextField(hint, { hint = it }, label = { Text(ctx.ui("密码提示（可选）")) }, singleLine = true)
        problem?.let { Text(ctx.ui(it), color = MaterialTheme.colorScheme.error) }
    }
}

internal fun passkeyRegistration(json: String): JSONObject {
    val response = JSONObject(json).getJSONObject("response")
    val decoder = Base64.getUrlDecoder()
    val data = decoder.decode(response.getString("clientDataJSON")).toString(Charsets.UTF_8)
    val attestation = decoder.decode(response.getString("attestationObject"))
    require(JSONObject(data).getString("type") == "webauthn.create" && attestation.isNotEmpty())
    return td("addLoginPasskey", "client_data" to data, "attestation_object" to Base64.getEncoder().encodeToString(attestation))
}

@Composable
internal fun PasskeyEditor(host: Activity, client: Client, account: Int, keys: JSONArray, dismiss: () -> Unit, saved: () -> Unit) {
    SecurityDialog("通行密钥", "添加通行密钥", dismiss, true, submit@{
        val params = client.securityRequest(account, td("getPasskeyParameters"))
        if (params.type != "text") return@submit params.errorMessage() ?: "请重试"
        try {
            val json = JSONObject(params.getString("text"))
            val request = CreatePublicKeyCredentialRequest((json.optJSONObject("publicKey") ?: json).toString())
            val result = CredentialManager.create(host).createCredential(host, request) as? CreatePublicKeyCredentialResponse
                ?: return@submit "请重试"
            val reply = client.securityRequest(account, passkeyRegistration(result.registrationResponseJson))
            if (reply.type == "passkey") {
                Toast.makeText(host, host.ui("已保存"), Toast.LENGTH_SHORT).show()
                saved(); null
            } else reply.errorMessage() ?: "请重试"
        } catch (_: CreateCredentialCancellationException) { null }
          catch (_: CreateCredentialException) { "无法创建通行密钥，请检查屏幕锁、凭据提供方和应用授权" }
          catch (_: IllegalArgumentException) { "通行密钥数据无效" }
          catch (_: org.json.JSONException) { "通行密钥数据无效" }
    }) {
        if (keys.length() == 0) Text(host.ui("未设置"))
        for (i in 0 until keys.length()) Text(keys.optJSONObject(i)?.optString("name").orEmpty().ifBlank { host.ui("通行密钥") })
    }
}

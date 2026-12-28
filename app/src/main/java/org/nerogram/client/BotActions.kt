package org.nerogram.client

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay

internal class BotActions(val host: MainActivity, val client: Client, val show: (Popup) -> Unit) {
    private val active get() = !host.isFinishing && !host.isDestroyed

    private fun notice(message: String) {
        show { dismiss ->
            LaunchedEffect(message) {
                delay(2000)
                dismiss()
            }
            Box(Modifier.fillMaxSize().navigationBarsPadding().padding(16.dp), Alignment.BottomCenter) {
                Snackbar { Text(message) }
            }
        }
    }

    fun reportAdFlow(kind: Int, chatId: Long, messageId: Long, uniqueId: Long) {
        fun send(option: String) {
            client.reportAd(kind, chatId, messageId, uniqueId, option) { result ->
                host.runOnUiThread {
                    if (!active) return@runOnUiThread
                    when (result.type) {
                        "reportSponsoredResultOk" -> notice(host.ui("已提交举报"))
                        "reportSponsoredResultFailed" -> notice(host.ui("广告已过期或不存在"))
                        "reportSponsoredResultOptionRequired" -> {
                            val options = result.optJSONArray("options") ?: return@runOnUiThread
                            val choices = (0 until options.length()).mapNotNull { index ->
                                val item = options.optJSONObject(index) ?: return@mapNotNull null
                                item.optString("text") to item.optString("id")
                            }
                            if (choices.isEmpty()) return@runOnUiThread
                            show { dismiss ->
                                AlertDialog(
                                    onDismissRequest = dismiss,
                                    title = { Text(host.ui(result.optString("title").ifBlank { "举报广告" })) },
                                    text = {
                                        Column(Modifier.verticalScroll(rememberScrollState())) {
                                            choices.forEach { (label, id) ->
                                                Text(label, Modifier.fillMaxWidth().clickable {
                                                    dismiss()
                                                    send(id)
                                                }.padding(vertical = 14.dp))
                                            }
                                        }
                                    },
                                    confirmButton = { TextButton(onClick = dismiss) { Text(host.ui("取消")) } }
                                )
                            }
                        }
                        else -> notice(result.errorMessage() ?: host.ui("举报失败"))
                    }
                }
            }
        }
        send("")
    }

    fun openUrl(url: String) {
        launchUrl(url)
    }

    private fun launchUrl(url: String, title: String = ""): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        if (title.isNotBlank()) intent.putExtra(Intent.EXTRA_TITLE, title)
        host.startActivity(intent)
    }.onFailure { notice(host.ui("无法打开链接")) }.isSuccess

    fun pressButton(chatId: Long, message: Message, button: MessageButton) {
        when (button.kind) {
            ButtonKind.CALLBACK, ButtonKind.CALLBACK_PASSWORD -> {
                val state = client.state.value
                if (state.auth != Auth.READY || state.selected?.id != chatId) return
                if (button.kind == ButtonKind.CALLBACK_PASSWORD) {
                    show { dismiss ->
                        var password by remember { mutableStateOf("") }
                        AlertDialog(
                            onDismissRequest = dismiss,
                            title = { Text(host.ui("输入密码")) },
                            text = {
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = { password = it },
                                    label = { Text(host.ui("密码")) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    visualTransformation = PasswordVisualTransformation()
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    dismiss()
                                    val now = client.state.value
                                    if (now.account == state.account && now.conversationId == state.conversationId) {
                                        sendCallback(chatId, message.id, button.value, password)
                                    }
                                }) { Text(host.ui("确定")) }
                            },
                            dismissButton = { TextButton(onClick = dismiss) { Text(host.ui("取消")) } }
                        )
                    }
                } else sendCallback(chatId, message.id, button.value, null)
            }
            ButtonKind.URL -> if (button.value.isNotBlank()) openUrl(button.value)
            ButtonKind.WEB_APP -> {
                val selected = client.state.value.selected?.takeIf { it.id == chatId }
                val bot = message.viaBotId.takeIf { it > 0 }
                    ?: selected?.peerId?.takeIf { it > 0 }
                    ?: selected?.id?.takeIf { selected.kind == ChatKind.PRIVATE }
                    ?: message.senderId.takeIf { it > 0 }
                if (button.value.isNotBlank() || bot != null && bot > 0) {
                    openBotApp(chatId, bot ?: 0L, button.value, selected?.title.orEmpty())
                } else notice(host.ui("无法打开此按钮"))
            }
            ButtonKind.COPY -> {
                val copied = runCatching {
                    checkNotNull(host.getSystemService(ClipboardManager::class.java))
                        .setPrimaryClip(ClipData.newPlainText("text", button.value))
                }.isSuccess
                notice(host.ui(if (copied) "已复制" else "复制失败"))
            }
            else -> notice(host.ui("暂不支持此按钮"))
        }
    }

    private fun sendCallback(chatId: Long, messageId: Long, data: String, password: String?) {
        val state = client.state.value
        if (state.auth != Auth.READY || state.selected?.id != chatId) return
        client.callbackQuery(state.account, state.conversationId, chatId, messageId, data, password) { text, alert, url ->
            host.runOnUiThread {
                if (!active) return@runOnUiThread
                if (!url.isNullOrBlank()) openUrl(url)
                if (text.isNotBlank()) {
                    if (alert) show { dismiss ->
                        AlertDialog(
                            onDismissRequest = dismiss,
                            text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
                            confirmButton = { TextButton(onClick = dismiss) { Text(host.ui("确定")) } }
                        )
                    } else notice(text)
                }
            }
        }
    }

    fun openBotApp(chatId: Long, botUserId: Long, rawUrl: String, title: String) {
        val state = client.state.value
        if (state.auth != Auth.READY || state.selected?.id != chatId) return
        val account = state.account
        client.openBotWebApp(chatId, botUserId, rawUrl) { launchId, url ->
            host.runOnUiThread {
                val now = client.state.value
                if (!active || now.auth != Auth.READY || now.account != account || now.selected?.id != chatId) {
                    if (launchId > 0L) client.closeWebApp(launchId)
                    return@runOnUiThread
                }
                if (launchId <= 0L) {
                    if (url.isNotBlank()) openUrl(url)
                    return@runOnUiThread
                }
                if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) {
                    client.closeWebApp(launchId)
                    return@runOnUiThread
                }

                // Register before launching: addObserver can synchronously replay ON_RESUME.
                var launched = false
                lateinit var observer: LifecycleEventObserver
                fun close() {
                    host.lifecycle.removeObserver(observer)
                    client.closeWebApp(launchId)
                }
                observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> {
                            val current = client.state.value
                            if (launched || !active || current.auth != Auth.READY ||
                                current.account != account || current.selected?.id != chatId
                            ) {
                                close()
                            } else {
                                launched = true
                                if (!launchUrl(url, title.ifBlank { host.ui("机器人页面") })) close()
                            }
                        }
                        Lifecycle.Event.ON_DESTROY -> close()
                        else -> Unit
                    }
                }
                host.lifecycle.addObserver(observer)
            }
        }
    }
}

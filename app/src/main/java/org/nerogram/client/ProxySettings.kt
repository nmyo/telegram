package org.nerogram.client

import android.app.Activity
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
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
internal fun Activity.proxySettings(client: Client, account: Int): AlertDialog {
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val inset = (24 * resources.displayMetrics.density).toInt()
        setPadding(inset, 0, inset, 0)
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }
    val enabled = MaterialSwitch(this).apply { text = ui("启用代理"); isSaveEnabled = false }
    form.addView(enabled)
    fun field(title: String, type: Int) = EditText(this).apply {
        hint = ui(title)
        setSingleLine()
        inputType = type
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        isSaveEnabled = false
        form.addView(this)
    }
    val host = field("服务器", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
    val port = field("端口", InputType.TYPE_CLASS_NUMBER)
    val user = field("用户名（可选）", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    val password = field("密码（可选）", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
    val status = TextView(this).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    form.addView(status)
    val dialog = MaterialAlertDialogBuilder(this).setTitle("SOCKS5")
        .setView(ScrollView(this).apply { addView(form) })
        .setNegativeButton(ui("取消"), null).setNeutralButton(ui("测试连接"), null)
        .setPositiveButton(ui("保存"), null).show()
    val test = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
    val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    val controls = listOf(enabled, host, port, user, password, test, save)
    var id = 0
    var revision = 0
    fun send(query: JSONObject, message: String, result: (JSONObject) -> Unit) {
        controls.forEach { it.isEnabled = false }
        status.text = ui(message)
        val current = ++revision
        val timeout = Runnable {
            if (dialog.isShowing && current == revision) {
                revision++
                status.text = ui("代理请求超时，请重试")
                if (query.type == "pingProxy") controls.forEach { it.isEnabled = true }
            }
        }
        status.postDelayed(timeout, 15000)
        client.proxy(account, query) { reply -> runOnUiThread {
            status.removeCallbacks(timeout)
            if (!dialog.isShowing || current != revision) return@runOnUiThread
            controls.forEach { it.isEnabled = true }
            result(reply)
        } }
    }
    fun read(): JSONObject? {
        val value = socks5(host.text.toString(), port.text.toString(), user.text.toString(), password.text.toString())
        if (value == null) status.text = ui("请检查服务器、端口（1–65535）和认证信息")
        return value
    }
    test.setOnClickListener {
        val proxy = read() ?: return@setOnClickListener
        send(td("pingProxy", "proxy" to proxy), "正在测试 Telegram 连接…") {
            status.text = if (it.type == "seconds") ui("连接成功") + " · " +
                (it.optDouble("seconds") * 1000).toLong() + " ms" else ui("连接失败，请检查代理配置")
        }
    }
    save.setOnClickListener {
        val proxy = read() ?: return@setOnClickListener
        send(proxySave(id, proxy, enabled.isChecked), "正在保存…") {
            if (it.type == "ok" || it.type == "addedProxy") {
                dialog.dismiss()
                Toast.makeText(this, ui("已保存"), Toast.LENGTH_SHORT).show()
            } else status.text = ui("保存失败，请检查代理配置")
        }
    }
    send(td("getProxies"), "正在读取代理…") { reply ->
        val list = reply.optJSONArray("proxies")
        if (list == null) {
            controls.forEach { it.isEnabled = false }
            status.text = ui("读取代理失败，请重新打开")
            return@send
        }
        status.text = ""
        val saved = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            .firstOrNull { it.optString("comment") == "NeroGram" } ?: return@send
        val proxy = saved.optJSONObject("proxy") ?: return@send
        val type = proxy.optJSONObject("type") ?: return@send
        if (type.type != "proxyTypeSocks5") return@send
        id = saved.optInt("id")
        enabled.isChecked = saved.optBoolean("is_enabled")
        host.setText(proxy.optString("server"))
        port.setText(proxy.optString("port"))
        user.setText(type.optString("username"))
        password.setText(type.optString("password"))
    }
    return dialog
}

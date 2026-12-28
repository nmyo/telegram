package org.nerogram.client

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

internal class AppLock(context: Context) {
    private val prefs = context.getSharedPreferences("local_lock", Context.MODE_PRIVATE)
    var enabled by mutableStateOf(prefs.contains("verifier"))
        private set
    var locked by mutableStateOf(enabled)
        private set
    fun background() { locked = enabled }

    private fun verifier(pin: String): ByteArray {
        val alias = "nerogram.app.lock"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN).build())
            generateKey()
        }
        return Mac.getInstance("HmacSHA256").run { init(key); doFinal(pin.toByteArray()) }
    }

    @Synchronized
    private fun update(pin: String, replacement: String?): String? {
        val now = System.currentTimeMillis()
        if (prefs.getLong("retry", 0) > now) return "操作过于频繁，请稍后重试"
        val stored = prefs.getString("verifier", null)
        if (stored != null && !MessageDigest.isEqual(Base64.decode(stored, Base64.NO_WRAP), verifier(pin))) {
            val attempts = prefs.getInt("attempts", 0) + 1
            prefs.edit().putInt("attempts", attempts).putLong("retry", if (attempts >= 5) now + 30000 else 0).commit()
            return "锁定码不正确"
        }
        val edit = prefs.edit().remove("attempts").remove("retry")
        if (replacement != null) {
            if (replacement.isEmpty()) edit.remove("verifier") else {
                require(replacement.matches(Regex("[0-9]{6}")))
                edit.putString("verifier", Base64.encodeToString(verifier(replacement), Base64.NO_WRAP))
            }
        }
        return if (edit.commit()) null else "请重试"
    }

    suspend fun check(pin: String, replacement: String? = null): String? {
        val error = withContext(Dispatchers.IO) {
            runCatching { update(pin, replacement) }.getOrElse { "请重试" }
        }
        enabled = prefs.contains("verifier")
        if (error == null && replacement == null) locked = false
        return error
    }
}

@Composable
internal fun LockPrompt(lock: AppLock, dismiss: (() -> Unit)? = null) {
    val unlock = dismiss == null
    var disable by remember { mutableStateOf(false) }
    var old by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    val context = LocalContext.current
    if (unlock) BackHandler { (context as? android.app.Activity)?.moveTaskToBack(true) }
    SecurityDialog("锁定码", when { unlock -> "解锁"; disable -> "关闭锁定码"; else -> "保存" }, dismiss ?: {},
        (!lock.enabled || old.length == 6) && (unlock || disable || pin.length == 6 && pin == repeat), {
            val error = lock.check(old, when { unlock -> null; disable -> ""; else -> pin })
            if (error == null) dismiss?.invoke() else old = ""
            error
        }) {
        if (lock.enabled) SecretField("当前锁定码", old, true) { old = it }
        if (!unlock) {
            Text(context.ui("离开应用后自动锁定，仅在本机生效。"))
            if (!disable) {
                SecretField("新锁定码（6 位数字）", pin, true) { pin = it }
                SecretField("确认锁定码", repeat, true) { repeat = it }
                if (repeat.length == 6 && repeat != pin) Text(context.ui("锁定码不一致"), color = MaterialTheme.colorScheme.error)
            }
            if (lock.enabled) TextButton({ disable = !disable }) {
                Text(context.ui(if (disable) "修改锁定码" else "关闭锁定码"))
            }
        }
    }
}

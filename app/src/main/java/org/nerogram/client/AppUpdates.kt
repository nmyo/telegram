package org.nerogram.client

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import org.drinkless.tdlib.JsonClient
import java.net.HttpURLConnection
import java.net.URL

private const val RELEASES = "https://github.com/nmyo/telegram/releases"
internal data class Release(val version: String, val download: String) {
    fun newerThan(current: String): Boolean {
        val installed = current.substringBefore('-').split('.').map(String::toInt)
        val latest = version.split('.').map(String::toInt)
        val first = latest.indices.firstOrNull { latest[it] != installed[it] } ?: return false
        return latest[first] > installed[first]
    }
}

internal fun parseRelease(json: JSONObject): Release {
    require(!json.optBoolean("draft") && !json.optBoolean("prerelease"))
    val tag = json.getString("tag_name")
    require(tag.matches(Regex("nerogram-v[0-9]{1,9}([.][0-9]{1,9}){2}")))
    val url = "$RELEASES/download/$tag/$tag.apk"
    val assets = json.getJSONArray("assets")
    require((0 until assets.length()).any { assets.getJSONObject(it).optString("browser_download_url") == url })
    return Release(tag.removePrefix("nerogram-v"), url)
}

private suspend fun latestRelease() = withContext(Dispatchers.IO) {
    val connection = URL("https://api.github.com/repos/nmyo/telegram/releases/latest").openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 8000
        connection.readTimeout = 10000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "NeroGram/${BuildConfig.VERSION_NAME}")
        if (connection.responseCode in listOf(403, 429)) return@withContext latestFromRedirect()
        if (connection.responseCode != 200) throw java.io.IOException("HTTP ${connection.responseCode}")
        connection.inputStream.bufferedReader().use { parseRelease(JSONObject(it.readText())) }
    } finally { connection.disconnect() }
}

// The public API rate limit is shared by all clients behind the same NAT.
private fun latestFromRedirect(): Release {
    val connection = URL("$RELEASES/latest").openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 8000
        connection.readTimeout = 10000
        check(connection.responseCode in 301..303)
        val location = connection.getHeaderField("Location") ?: error("Missing release URL")
        val tag = location.removePrefix("$RELEASES/tag/")
        require(tag.matches(Regex("nerogram-v[0-9]{1,9}([.][0-9]{1,9}){2}")))
        return Release(tag.removePrefix("nerogram-v"), location)
    } finally { connection.disconnect() }
}

internal fun parseTdVersion(cmake: String): String = requireNotNull(
    Regex("""(?m)^project\(TDLib\s+VERSION\s+(\d+\.\d+\.\d+)\s""").find(cmake)
).groupValues[1]

private suspend fun upstreamTdVersion() = withContext(Dispatchers.IO) {
    val connection = URL("https://raw.githubusercontent.com/tdlib/td/master/CMakeLists.txt").openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 8000
        connection.readTimeout = 10000
        check(connection.responseCode == 200)
        connection.inputStream.bufferedReader().use { parseTdVersion(it.readText()) }
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { null }
    finally { connection.disconnect() }
}

@Composable
internal fun CheckUpdates() {
    val ctx = LocalContext.current
    val browser = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Release?>(null) }
    var failed by remember { mutableStateOf(false) }
    var noBrowser by remember { mutableStateOf(false) }
    val core = remember {
        val response = JsonClient.execute(td("getOption", "name" to "version").toString())
        response?.let { JSONObject(it).optString("value") }.orEmpty().ifBlank { "—" }
    }
    val revision = remember {
        val response = JsonClient.execute(td("getOption", "name" to "commit_hash").toString())
        response?.let { JSONObject(it).optString("value") }?.takeIf { it.matches(Regex("[a-f0-9]{40}")) }
    }
    var upstream by remember { mutableStateOf<String?>(null) }
    val current = BuildConfig.VERSION_NAME
    OutlinedButton({
        busy = true
        scope.launch {
            val latestCore = async { upstreamTdVersion() }
            try { result = latestRelease() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (BuildConfig.DEBUG) android.util.Log.w("NeroUpdates", e.javaClass.simpleName + " " + e.message?.takeIf { it.startsWith("HTTP ") }.orEmpty())
                failed = true
            }
            finally { upstream = latestCore.await(); busy = false }
        }
    }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
        Text(ctx.ui(if (busy) "正在检查更新…" else "检查更新") + " · v$current · TDLib $core")
    }
    if (!busy && (failed || result != null)) {
        val update = result?.takeIf { it.newerThan(current) }
        fun dismiss() { result = null; failed = false; noBrowser = false }
        AlertDialog(onDismissRequest = ::dismiss,
            title = { Text(ctx.ui(when { failed -> "检查更新失败"; update != null -> "发现新版本"; else -> "没有可用更新" })) },
            text = { Text(when {
                noBrowser -> ctx.ui("无法打开浏览器") + "\n$RELEASES/latest"
                failed -> ctx.ui("无法从 GitHub 获取版本信息，请稍后重试或查看发布页。")
                else -> ctx.ui("当前版本") + "：$current\nGitHub：${result?.version}"
            } + "\n\nTDLib · " + ctx.ui("当前版本") + "：$core\n" +
                (revision?.let { "Git: $it\n" } ?: "") +
                ctx.ui("官方最新版本") + "：" + (upstream ?: ctx.ui("获取失败")) +
                "\n" + ctx.ui("核心随应用一起更新")) },
            confirmButton = { TextButton({
                try { browser.openUri(update?.download ?: "$RELEASES/latest"); dismiss() }
                catch (_: IllegalArgumentException) { noBrowser = true }
            }) { Text(ctx.ui(if (update?.download?.endsWith(".apk") != true) "查看发布页" else "下载更新")) } },
            dismissButton = { TextButton(::dismiss) { Text(ctx.ui("关闭")) } })
    }
}

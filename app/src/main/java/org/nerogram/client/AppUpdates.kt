package org.nerogram.client

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
        return Release(tag.removePrefix("nerogram-v"), "$RELEASES/download/$tag/$tag.apk")
    } finally { connection.disconnect() }
}

internal fun expectedDigest(line: String, name: String): String {
    val parts = line.trim().split(Regex("\\s+"))
    require(parts.size == 2 && parts[1] == name && parts[0].matches(Regex("[a-fA-F0-9]{64}")))
    return parts[0].lowercase()
}

private fun <T> fetch(url: String, read: (HttpURLConnection) -> T): T {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10000
        connection.readTimeout = 30000
        connection.setRequestProperty("Accept-Encoding", "identity")
        check(connection.responseCode == 200 && connection.url.protocol == "https")
        return read(connection)
    } finally { connection.disconnect() }
}

private val downloadLock = Mutex()
private suspend fun downloadApk(cache: File, release: Release, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
    downloadLock.withLock {
        val name = release.download.substringAfterLast('/')
        val expected = fetch(release.download + ".sha256") { connection ->
            connection.inputStream.bufferedReader().use { expectedDigest(it.readLine(), name) }
        }
        val dir = cache.resolve("updates").apply { mkdirs() }
        val target = dir.resolve(name)
        val partial = dir.resolve("download.part")
        val digest = MessageDigest.getInstance("SHA-256")
        fetch(release.download) { connection ->
            val size = connection.contentLengthLong
            require(size in 1..256L * 1024 * 1024)
            partial.outputStream().use { out ->
                connection.inputStream.use { input ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        check(total <= size)
                        out.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        progress((total * 100 / size).toInt())
                    }
                    check(total == size)
                }
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == expected)
        check(partial.renameTo(target))
        target
    }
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
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Release?>(null) }
    var failed by remember { mutableStateOf(false) }
    var download by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var apk by remember { mutableStateOf<File?>(null) }
    var problem by remember { mutableStateOf("") }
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
        fun dismiss() {
            download?.cancel()
            download = null
            result = null
            failed = false
            apk = null
            problem = ""
        }
        AlertDialog(onDismissRequest = ::dismiss,
            title = { Text(ctx.ui(when { failed -> "检查更新失败"; update != null -> "发现新版本"; else -> "没有可用更新" })) },
            text = { Text(when {
                problem.isNotEmpty() -> ctx.ui(problem)
                download != null -> ctx.ui("正在下载更新…") + " $progress%"
                failed -> ctx.ui("无法从 GitHub 获取版本信息，请稍后重试。")
                else -> ctx.ui("当前版本") + "：$current\nGitHub：${result?.version}"
            } + "\n\nTDLib · " + ctx.ui("当前版本") + "：$core\n" +
                (revision?.let { "Git: $it\n" } ?: "") +
                ctx.ui("官方最新版本") + "：" + (upstream ?: ctx.ui("获取失败")) +
                "\n" + ctx.ui("核心随应用一起更新")) },
            confirmButton = {
                if (update != null && download == null) TextButton({
                    problem = ""
                    val file = apk
                    if (file == null) {
                        progress = 0
                        download = scope.launch {
                            try { apk = downloadApk(ctx.cacheDir, update) { progress = it } }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { problem = "下载或校验失败，请重试" }
                            finally { if (isActive) download = null }
                        }
                    } else try {
                        if (!ctx.packageManager.canRequestPackageInstalls()) {
                            problem = "请允许安装未知应用，返回后点击安装更新"
                            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                android.net.Uri.parse("package:${ctx.packageName}")))
                        } else {
                            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".updates", file)
                            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }
                    } catch (_: Exception) { problem = "无法启动安装程序" }
                }) { Text(ctx.ui(if (apk == null) "下载更新" else "安装更新")) }
            },
            dismissButton = { TextButton(::dismiss) { Text(ctx.ui(if (download == null) "关闭" else "取消")) } })
    }
}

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
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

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

private class TemporaryResponse(code: Int) : java.io.IOException("HTTP $code")

private suspend fun <T> retryUpdate(block: suspend () -> T): T {
    try { return block() }
    catch (e: java.io.IOException) {
        if (e is javax.net.ssl.SSLException || e is java.net.ProtocolException) throw e
        delay(650)
        return block()
    }
}

internal suspend fun latestRelease(http: OkHttpClient) = withContext(Dispatchers.IO) {
    val bounded = http.newBuilder().callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
    retryUpdate { checkRelease(bounded) }
}

private suspend fun checkRelease(http: OkHttpClient): Release {
    val request = Request.Builder().url("https://api.github.com/repos/nmyo/telegram/releases/latest")
        .header("Accept", "application/vnd.github+json").header("User-Agent", "NeroGram/${BuildConfig.VERSION_NAME}").build()
    try {
        http.newCall(request).execute().use { response ->
            if (response.code == 200) return parseRelease(JSONObject(response.body!!.string()))
            if (response.code !in listOf(403, 404, 408, 429) && response.code !in 500..599)
                error("HTTP "+response.code)
        }
    } catch (e: java.io.IOException) {
        if (e is javax.net.ssl.SSLException) throw e
        currentCoroutineContext().ensureActive()
    }
    // The API can return a transient 404 or time out even when the release page works.
    val fallback = http.newBuilder().followRedirects(false).build()
    return fallback.newCall(Request.Builder().url("$RELEASES/latest").build()).execute().use { response ->
        if (response.code == 408 || response.code in 500..599) throw TemporaryResponse(response.code)
        check(response.code in 301..303 || response.code == 307 || response.code == 308)
        val location = requireNotNull(response.request.url.resolve(requireNotNull(response.header("Location")))).toString()
        require(location.startsWith("$RELEASES/tag/"))
        val tag = location.removePrefix("$RELEASES/tag/")
        require(tag.matches(Regex("nerogram-v[0-9]{1,9}([.][0-9]{1,9}){2}")))
        Release(tag.removePrefix("nerogram-v"), "$RELEASES/download/$tag/$tag.apk")
    }
}

internal fun expectedDigest(line: String, name: String): String {
    val parts = line.trim().split(Regex("\\s+"))
    require(parts.size == 2 && parts[1] == name && parts[0].matches(Regex("[a-fA-F0-9]{64}")))
    return parts[0].lowercase()
}

private suspend fun <T> OkHttpClient.fetch(url: String, read: (ResponseBody) -> T): T {
    val request = Request.Builder().url(url).header("Accept-Encoding", "identity").build()
    return retryUpdate {
        newCall(request).execute().use { response ->
            if (response.code == 408 || response.code in 500..599) throw TemporaryResponse(response.code)
            check(response.code == 200 && response.request.url.isHttps)
            read(requireNotNull(response.body))
        }
    }
}

private val downloadLock = Mutex()
private suspend fun downloadApk(http: OkHttpClient, ctx: android.content.Context, release: Release, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
    downloadLock.withLock {
        val name = release.download.substringAfterLast('/')
        val expected = http.fetch(release.download + ".sha256") { connection ->
            connection.byteStream().bufferedReader().use { expectedDigest(it.readLine(), name) }
        }
        val dir = ctx.cacheDir.resolve("updates").apply { mkdirs() }
        val target = dir.resolve(name)
        val partial = dir.resolve("download.part.apk")
        val digest = http.fetch(release.download) { connection ->
            val attempt = MessageDigest.getInstance("SHA-256")
            val size = connection.contentLength()
            require(size in 1..256L * 1024 * 1024)
            partial.outputStream().use { out ->
                connection.byteStream().use { input ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        check(total <= size)
                        out.write(buffer, 0, n)
                        attempt.update(buffer, 0, n)
                        progress((total * 100 / size).toInt())
                    }
                    if (total != size) throw java.io.EOFException()
                }
            }
            attempt
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == expected)
        ensureActive()
        ctx.verifyUpdate(partial, release.version)
        ensureActive()
        check(partial.renameTo(target))
        target
    }
}

internal fun parseTdVersion(cmake: String): String = requireNotNull(
    Regex("""(?m)^project\(TDLib\s+VERSION\s+(\d+\.\d+\.\d+)\s""").find(cmake)
).groupValues[1]

private suspend fun upstreamTdVersion(http: OkHttpClient) = withContext(Dispatchers.IO) {
    try {
        http.fetch("https://raw.githubusercontent.com/tdlib/td/master/CMakeLists.txt") { parseTdVersion(it.string()) }
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { null }
}

@Composable
internal fun CheckUpdates(client: Client, account: Int) = key(account) { UpdatePanel(client, account) }

@Composable
private fun UpdatePanel(client: Client, account: Int) {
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
    var route by remember { mutableStateOf("") }
    suspend fun transport(): OkHttpClient {
        route = ""
        return updateTransport(client, account) { proxy ->
            route = when (proxy?.getJSONObject("type")?.type) {
                null -> ctx.ui("系统网络（未启用内置代理）")
                "proxyTypeMtproto" -> "MTProxy"
                "proxyTypeSocks5" -> (ctx.applicationContext as NeroApp).mihomo.bridgeProtocol(account, proxy)
                    ?.let { "Mihomo · $it" } ?: "SOCKS5"
                else -> ctx.ui("其他代理（不支持）")
            }
        }
    }
    OutlinedButton({
        busy = true
        scope.launch {
            problem = ""
            upstream = null
            try {
                val http = transport()
                val latestCore = async { upstreamTdVersion(http) }
                result = latestRelease(http)
                upstream = latestCore.await()
            } catch (_: TelegramOnlyProxy) {
                problem = "MTProxy 不支持 GitHub，请切换至 Mihomo 或 SOCKS5 后重试。"
                failed = true
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (BuildConfig.DEBUG) android.util.Log.w("NeroUpdates", e.javaClass.simpleName + " " + e.message?.takeIf { it.startsWith("HTTP ") }.orEmpty())
                failed = true
            }
            finally { busy = false }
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
                "\n" + ctx.ui("核心随应用一起更新") +
                (if (route.isEmpty()) "" else "\n" + ctx.ui("更新线路") + "：$route") +
                (if (apk == null) "" else "\n" + ctx.ui("已核对摘要、包名、版本和签名"))) },
            confirmButton = {
                if (update != null && download == null) TextButton({
                    problem = ""
                    val file = apk
                    if (file == null) {
                        progress = 0
                        download = scope.launch {
                            try {
                                val http = transport().newBuilder()
                                    .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()
                                apk = downloadApk(http, ctx, update) { progress = it }
                            } catch (_: TelegramOnlyProxy) {
                                problem = "MTProxy 不支持 GitHub，请切换至 Mihomo 或 SOCKS5 后重试。"
                            }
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

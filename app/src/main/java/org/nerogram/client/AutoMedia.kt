package org.nerogram.client

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.nerogram.client.ui.settings.SettingsSection
import kotlin.math.roundToInt

private const val MB = 1048576L
private val networks = mapOf("Mobile" to "使用移动数据时", "WiFi" to "使用 Wi-Fi 时", "MobileRoaming" to "漫游时")
private val levels = listOf("低", "中", "高")

internal data class AutoMedia(val level: Int, val enabled: Boolean = true, val photos: Boolean = true,
                              val videos: Boolean = level > 0, val files: Boolean = level > 0,
                              val stories: Boolean = level > 0) {
    val videoLimit get() = if (!videos) 0L else (if (level == 2) 15 else 10) * MB
    val fileLimit get() = if (!files) 0L else (if (level == 2) 3 else 1) * MB
    fun accepts(a: Attachment): Boolean {
        if (a.fileId <= 0 || a.downloading || a.path.isNotBlank() || a.spoiler) return false
        if (a.kind == MediaKind.VOICE) return true
        if (!enabled) return false
        return when (a.kind) {
            MediaKind.PHOTO -> photos && a.bytes <= 10 * MB
            MediaKind.VIDEO -> a.bytes in 1..videoLimit
            MediaKind.AUDIO, MediaKind.DOCUMENT -> a.bytes in 1..fileLimit
            else -> false
        }
    }
    fun query(route: String) = td("setAutoDownloadSettings", "type" to td("networkType$route"),
        "settings" to td("autoDownloadSettings", "is_auto_download_enabled" to enabled,
            "max_photo_file_size" to if (photos) 10 * MB else 0L, "max_video_file_size" to videoLimit,
            "max_other_file_size" to fileLimit, "preload_stories" to stories,
            "preload_large_videos" to false, "preload_next_audio" to false, "video_upload_bitrate" to 0,
            "use_less_data_for_calls" to false))
    fun save(prefs: SharedPreferences, key: String) {
        prefs.edit().putInt(key, level).putBoolean("$key-enabled", enabled).putBoolean("$key-photos", photos)
            .putBoolean("$key-videos", videos).putBoolean("$key-files", files).putBoolean("$key-stories", stories).apply()
    }
}

private fun SharedPreferences.policy(account: Int, route: String): AutoMedia {
    val key = "media-$account-$route"
    val level = getInt(key, when (route) { "WiFi" -> 2; "Mobile" -> 1; else -> 0 }).coerceIn(0, 2)
    return AutoMedia(level, getBoolean("$key-enabled", getBoolean("thumbs-$route", true)),
        getBoolean("$key-photos", true), getBoolean("$key-videos", level > 0),
        getBoolean("$key-files", level > 0), getBoolean("$key-stories", level > 0))
}

internal fun Context.autoMedia(account: Int): AutoMedia {
    val app = applicationContext as NeroApp
    val route = app.network.route.kind
    if (route !in networks || app.notices.powerSaving) return AutoMedia(0, enabled = false)
    return getSharedPreferences("appearance", 0).policy(account, route)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadOptions(client: Client) {
    val ctx = LocalContext.current
    val account = client.state.value.account
    val prefs = ctx.getSharedPreferences("appearance", 0)
    val colors = MaterialTheme.colorScheme
    var selected by rememberSaveable(account) { mutableStateOf<String?>(null) }
    SettingsSection(ctx.ui("自动下载媒体")) {
        for ((route, label) in networks) key(account, route) {
            var policy by remember { mutableStateOf(prefs.policy(account, route)) }
            fun update(next: AutoMedia) {
                policy = next
                next.save(prefs, "media-$account-$route")
                client.setting(account, next.query(route)) {}
            }
            Entry(ctx.ui(label), ctx.ui(if (policy.enabled) levels[policy.level] else "已关闭"),
                trailing = { Switch(policy.enabled, { update(policy.copy(enabled = it)) }) }) { selected = route }
            if (selected == route) Dialog({ selected = null }, DialogProperties(usePlatformDefaultWidth = false)) {
                Scaffold(topBar = { TopAppBar(title = { Text(ctx.ui(label)) }, navigationIcon = {
                    IconButton({ selected = null }) { Icon(painterResource(R.drawable.ic_menu_revert), ctx.ui("返回")) }
                }) }) { padding ->
                    Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsSection {
                            Entry(ctx.ui("自动下载媒体文件"), trailing = { Switch(policy.enabled, null) }) {
                                update(policy.copy(enabled = !policy.enabled))
                            }
                        }
                        if (policy.enabled) {
                            SettingsSection(ctx.ui("流量使用情况")) {
                                Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                                    Slider(policy.level.toFloat(), { value ->
                                        val level = value.roundToInt()
                                        if (level != policy.level) update(AutoMedia(level))
                                    }, steps = 1, valueRange = 0f..2f,
                                        thumb = { Box(Modifier.size(20.dp).background(colors.primary, CircleShape)) })
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        levels.forEachIndexed { i, name -> Text(ctx.ui(name), Modifier.clickable { update(AutoMedia(i)) },
                                            color = if (policy.level == i) colors.primary else colors.onSurfaceVariant) }
                                    }
                                }
                            }
                            SettingsSection(ctx.ui("媒体文件类型")) {
                                @Composable fun option(name: String, checked: Boolean, limit: Long, toggle: () -> Unit) {
                                    val text = when {
                                        !checked -> ctx.ui("已关闭")
                                        limit > 0 -> ctx.ui("在所有聊天中最大 %.1f MB").format(limit.toDouble() / MB)
                                        name == "动态" -> ctx.ui("已开启")
                                        else -> ctx.ui("在所有聊天中开启")
                                    }
                                    Entry(ctx.ui(name), text, trailing = { Switch(checked, null) }, click = toggle)
                                }
                                option("图片", policy.photos, 0) { update(policy.copy(photos = !policy.photos)) }
                                option("视频", policy.videos, policy.videoLimit) { update(policy.copy(videos = !policy.videos)) }
                                option("文件", policy.files, policy.fileLimit) { update(policy.copy(files = !policy.files)) }
                                option("动态", policy.stories, 0) { update(policy.copy(stories = !policy.stories)) }
                            }
                        }
                        Text(ctx.ui("语音消息占用流量很少，始终自动下载。"), Modifier.padding(horizontal = 12.dp),
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

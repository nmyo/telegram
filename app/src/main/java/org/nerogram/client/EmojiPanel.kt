package org.nerogram.client

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val groups = mapOf(
    "笑脸" to "😀 😃 😄 😁 😆 😅 😂 🤣 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😋 😜 🤪 🤗 🤔 🤫 🤭 😎 🥳 😏 😒 😔 🥺 😢 😭 😤 😡 🤯 😱 😴 🤤 😷 😳 🥲 🥹 🫠 🫡 🤩 🤓 🥸 😵 😬 🙄 😮 😐 🤨 😶 😪 🤒 😈 👻 🤖",
    "手势" to "🤝 👍 👎 👏 🙌 👋 💪 🙏 🤞 👌 ✌️ 🤟 🫶 👊 ✊ 🤘 🤙 👈 👉 👆 👇 🖐️ ✍️ 👀",
    "动物" to "😺 🐶 🐼 🐱 🐭 🐹 🐰 🦊 🐻 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐥 🦆 🦉 🐧 🐝 🦋 🐢 🐠 🐬 🐳 🦀 🦄",
    "食物" to "☕ 🍰 🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🍒 🍑 🥭 🍍 🍅 🥑 🍔 🍟 🍕 🍜 🍣 🍙 🥟 🍦 🍪 🍫 🍿 🍵 🍺 🧋",
    "符号" to "❤️ 🧡 💛 💚 💙 💜 💔 💕 🔥 🎉 🎁 🌹 ✨ ⭐ 🌙 ☀️ 🍀 🚀 ✅ 💯 💗 🤍 🖤 💖 🌈 ⚡ ❄️ 🌊 🌸 🌻 🎂 🎈 🎵 🎮 ⚽ ❓ ❗ ❌ ⭕ ⚠️"
).mapValues { it.value.split(' ').distinct() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EmojiSheet(close: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        content()
    }
}

@Composable
internal fun EmojiPanel(state: Screen, draft: MessageDraft, pictures: Pictures, client: Client, sendGif: (SavedGif) -> Unit,
    valid: () -> Boolean, send: (FavoriteSticker) -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val secret = state.selected?.kind == ChatKind.SECRET
    var tab by remember(secret) { mutableIntStateOf(0) }
    var query by remember(tab) { mutableStateOf("") }
    var category by remember { mutableStateOf("全部") }
    val height = (LocalConfiguration.current.screenHeightDp * .36f).dp.coerceIn(204.dp, 380.dp)
    Surface(color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth().height(height)) {
        Column(Modifier.padding(horizontal = 8.dp)) {
            if (tab == 0 && query.isBlank()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf("全部") + groups.keys).forEach { name ->
                    item { FilterChip(category == name, { category = name }, { Text(ctx.ui(name)) }, shape = CircleShape) }
                }
            }
            PrivateInput(secret) {
                BasicTextField(query, { query = it }, Modifier.fillMaxWidth().height(48.dp), singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary)) { field ->
                    Row(Modifier.fillMaxWidth().background(colors.surfaceContainerHighest, CircleShape).padding(start = 14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(painterResource(R.drawable.ic_menu_search), null, Modifier.size(20.dp), colors.onSurfaceVariant)
                        Box(Modifier.weight(1f)) {
                            if (query.isEmpty()) Text(ctx.ui("搜索"), color = colors.onSurfaceVariant)
                            field()
                        }
                        if (query.isNotEmpty()) IconButton({ query = "" }, Modifier.semantics { contentDescription = ctx.ui("清除搜索") }) { Icon(painterResource(R.drawable.ic_audio_close), null) }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val term = query.trim()
                if (tab == 1) {
                    LaunchedEffect(Unit) { client.loadSavedGifs() }
                    val matches = state.savedGifs.filter { it.name.contains(term, ignoreCase = true) }
                    if (matches.isEmpty()) Text(ctx.ui(if (term.isEmpty()) "暂无已保存的 GIF" else "没有匹配项"))
                    else LazyVerticalGrid(GridCells.Fixed(3)) {
                        items(matches, key = { it.fileId }) { gif ->
                            val label = gif.name.ifBlank { "GIF" }
                            val cell = Modifier.aspectRatio(1.3f).padding(2.dp)
                                .clickable(role = Role.Button, onClickLabel = ctx.ui("发送")) { sendGif(gif) }
                                .semantics { contentDescription = label }
                            if (gif.thumbnail > 0) Picture(pictures, state.account, gif.thumbnail, 320, cell) { Text(label) }
                            else Box(cell, contentAlignment = Alignment.Center) { Text(label, maxLines = 2) }
                        }
                    }
                } else if (tab == 2) {
                    LaunchedEffect(Unit) { client.loadStickers() }
                    val matches = state.stickers.filter { it.emoji.contains(term) }
                    if (matches.isEmpty()) Text(ctx.ui(if (term.isEmpty()) "暂无收藏贴纸" else "没有匹配项"))
                    else LazyVerticalGrid(GridCells.Fixed(5)) {
                        items(matches, key = { it.fileId }) { sticker ->
                            val label = sticker.emoji.ifBlank { ctx.ui("贴纸") }
                            Picture(pictures, state.account, sticker.fileId, 160, Modifier.aspectRatio(1f)
                                .clickable(role = Role.Button, onClickLabel = ctx.ui("发送收藏贴纸")) { send(sticker) }
                                .semantics { contentDescription = label }.padding(4.dp), crop = false) { Text(label) }
                        }
                    }
                } else {
                    val symbols = groups.flatMap { (name, values) ->
                        when {
                            term.isEmpty() -> if (category == "全部" || category == name) values else emptyList()
                            ctx.ui(name).contains(term, true) -> values
                            else -> values.filter { term.contains(it) || it.contains(term) }
                        }
                    }
                    if (symbols.isEmpty()) Text(ctx.ui("没有匹配项"))
                    else key(category, term) {
                        LazyVerticalGrid(GridCells.Adaptive(48.dp)) {
                            items(symbols) { symbol ->
                                Box(Modifier.height(48.dp).clickable(role = Role.Button) {
                                    if (valid()) draft.insert(symbol)
                                }, contentAlignment = Alignment.Center) { Text(symbol, fontSize = 26.sp) }
                            }
                        }
                    }
                }
            }
            if (!secret) Box(Modifier.align(Alignment.CenterHorizontally), contentAlignment = Alignment.Center) {
                Box(Modifier.matchParentSize().padding(vertical = 6.dp)
                    .background(colors.surfaceContainerHighest, CircleShape))
                Row(Modifier.selectableGroup().padding(horizontal = 2.dp)) {
                    listOf("表情", "GIF", "贴纸").forEachIndexed { index, title ->
                        val active = tab == index
                        Box(Modifier.widthIn(min = 68.dp).heightIn(min = 48.dp)
                            .selectable(selected = active, role = Role.Tab, indication = androidx.compose.foundation.LocalIndication.current,
                                interactionSource = null, onClick = { tab = index }),
                            contentAlignment = Alignment.Center) {
                            Box(Modifier.matchParentSize().padding(vertical = 8.dp)
                                .background(actionColor(if (active) colors.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent), CircleShape))
                            Text(ctx.ui(title), Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

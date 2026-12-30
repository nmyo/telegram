package org.nerogram.client

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun PrivateInput(enabled: Boolean = true, content: @Composable () -> Unit) {
    if (!enabled) return content()
    androidx.compose.ui.platform.InterceptPlatformTextInput(interceptor = { request, next ->
        next.startInputMethod { info ->
            val connection = request.createInputConnection(info)
            info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            connection
        }
    }, content = content)
}

internal class MessageDraft(initial: String, private val changed: (String) -> Unit) {
    var value by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
        private set
    var focusRequested by mutableStateOf(false)
    fun edit(next: TextFieldValue) {
        if (next.text != value.text) changed(next.text)
        value = next
    }
    fun insert(symbol: String) {
        val range = value.selection
        edit(TextFieldValue(value.text.replaceRange(range.min, range.max, symbol), TextRange(range.min + symbol.length)))
    }
    fun mention(username: String) {
        val text = value.text + mentionSuffix(value.text, username)
        edit(TextFieldValue(text, TextRange(text.length)))
        focusRequested = true
    }
}

@Composable
internal fun MessageComposer(state: Screen, draft: MessageDraft, copying: Boolean, expanded: Boolean, emoji: () -> Unit,
    attach: () -> Unit, commands: () -> Unit, menu: () -> Unit, send: () -> Unit) {
    val chat = state.selected ?: return
    val secret = chat.kind == ChatKind.SECRET
    val ready = !secret || chat.secretState == SecretState.READY
    val enabled = ready && !state.sending && !copying
    val active = enabled && (state.forwarding != null || draft.value.text.isNotBlank())
    val bot = state.bot?.takeIf { chat.kind == ChatKind.PRIVATE }
    val hasMenu = bot != null && (bot.menuUrl.isNotBlank() || bot.hasMainWebApp)
    val ctx = LocalContext.current
    val enter = ctx.getSharedPreferences("appearance", 0).getBoolean("enterSend", false)
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().padding(vertical = 6.dp).background(colors.surfaceContainerHigh, MaterialTheme.shapes.extraLarge))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton({
                emoji()
                if (expanded) draft.focusRequested = true
            }, enabled = ready) {
                Icon(painterResource(if (expanded) R.drawable.ic_keyboard else R.drawable.ic_chat_smile),
                    ctx.ui(if (expanded) "键盘" else "表情"), Modifier.size(22.dp), tint = colors.onSurfaceVariant)
            }
            if (hasMenu || state.botCommands.isNotEmpty()) {
                val label = if (hasMenu) bot?.menuText?.ifBlank { null } ?: ctx.ui("菜单") else ctx.ui("命令")
                Box(Modifier.sizeIn(minWidth = 48.dp, maxWidth = 72.dp, minHeight = 48.dp)
                    .combinedClickable(enabled = enabled, onLongClick = commands, onClick = if (hasMenu) menu else commands),
                    contentAlignment = Alignment.Center) {
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary)
                }
            }
            PrivateInput(secret) {
                BasicTextField(draft.value, draft::edit, Modifier.weight(1f).focusRequester(focus)
                    .onFocusChanged { if (it.isFocused && expanded) emoji() }, enabled = ready, maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = {
                        if (enter && active) send()
                    }),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences,
                        imeAction = if (enter) ImeAction.Send else ImeAction.Default)) { field ->
                    Box(Modifier.heightIn(min = 48.dp).padding(vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                        if (draft.value.text.isEmpty()) Text(ctx.ui(when {
                            ready -> "写消息…"
                            chat.secretState == SecretState.CLOSED -> "秘密聊天已结束"
                            else -> "等待对方接受…"
                        }), color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        field()
                    }
                }
            }
            if (state.forwarding == null) IconButton({
                keyboard?.hide()
                attach()
            }, enabled = enabled, colors = IconButtonDefaults.iconButtonColors(contentColor = colors.onSurfaceVariant)) {
                Icon(painterResource(R.drawable.ic_chat_clip), ctx.ui(if (copying) "正在准备附件" else "附件"),
                    Modifier.size(25.dp).rotate(40f))
            }

            IconButton(send, enabled = active) {
                Box(Modifier.size(30.dp).background(actionColor(if (active) colors.primary else colors.surfaceContainerHighest), CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_menu_send), ctx.ui(if (state.sending) "发送中" else "发送"),
                        Modifier.size(18.dp), tint = actionColor(if (active) colors.onPrimary else colors.onSurfaceVariant))
                }
            }
        }
    }
    LaunchedEffect(draft.focusRequested) {
        if (draft.focusRequested) {
            focus.requestFocus()
            keyboard?.show()
            draft.focusRequested = false
        }
    }
}

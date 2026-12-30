package org.nerogram.client

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ReplyPanel(message: Message, close: () -> Unit, send: (String) -> Unit) {
    val context = LocalContext.current
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    var text by remember(message.id) { mutableStateOf("") }
    Surface(Modifier.fillMaxWidth().pageEntrance(message.id, popup = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(context.ui("回复") + " · " + message.text.ifBlank { message.sender }, Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary)
                TextButton(close) { Text(context.ui("取消")) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                PrivateInput(message.selfDestruct || !message.shareable) {
                    OutlinedTextField(text, { text = it }, Modifier.weight(1f).focusRequester(focus),
                        placeholder = { Text(context.ui("输入回复…")) }, maxLines = 4, shape = MaterialTheme.shapes.extraLarge)
                }
                FilledTonalButton({ send(text) }, Modifier.padding(start = 6.dp), enabled = text.isNotBlank()) {
                    Text(context.ui("发送"))
                }
            }
        }
    }
    LaunchedEffect(message.id) { focus.requestFocus() }
}

package org.nerogram.client

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

internal fun Set<Long>.toggleMessages(ids: List<Long>): Set<Long> = when {
    containsAll(ids) -> this - ids.toSet()
    else -> this + ids
}

@Composable
internal fun SelectionMark(checked: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier.size(23.dp)) {
        val r = size.width / 2
        drawCircle(if (checked) Color(0xff55b848) else Color(0x55000000))
        drawCircle(Color.White, r - 1.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()))
        if (checked) {
            val joint = Offset(r * .85f, r * 1.33f)
            drawLine(Color.White, Offset(r * .48f, r), joint, 2.dp.toPx(), StrokeCap.Round)
            drawLine(Color.White, joint, Offset(r * 1.52f, r * .66f), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
internal fun SelectionBar(count: Int, cancel: () -> Unit, forward: (() -> Unit)?, delete: () -> Unit, more: (() -> Unit)?) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(cancel) { Icon(painterResource(R.drawable.ic_audio_close), ctx.ui("取消")) }
        Surface(Modifier.weight(1f), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Text(ctx.ui("已选择 %d 项").format(count), Modifier.padding(14.dp, 12.dp), maxLines = 1, style = MaterialTheme.typography.titleMedium)
        }
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row {
                if (forward != null) IconButton(forward) { Icon(painterResource(R.drawable.ic_forward_selection), ctx.ui("转发")) }
                IconButton(delete) { Icon(painterResource(R.drawable.ic_menu_delete), ctx.ui("删除"), Modifier.size(23.dp)) }
                if (more != null) IconButton(more) { Icon(painterResource(R.drawable.ic_chat_menu), ctx.ui("更多")) }
            }
        }
    }
}

@Composable
internal fun SelectionFooter(reply: (() -> Unit)?, forward: (() -> Unit)?) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton({ reply?.invoke() }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = reply != null) {
            Text(ctx.ui("回复")); Spacer(Modifier.width(8.dp)); Icon(painterResource(R.drawable.ic_reply_selection), null)
        }
        FilledTonalButton({ forward?.invoke() }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = forward != null) {
            Icon(painterResource(R.drawable.ic_forward_selection), null); Spacer(Modifier.width(8.dp)); Text(ctx.ui("转发"))
        }
    }
}

@Composable
internal fun Reactions(client: Client, chat: Long, message: Long, finish: () -> Unit) {
    var options by remember(chat, message) { mutableStateOf(emptyList<String>()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(chat, message) { client.reactionOptions(chat, message) { scope.launch { options = it } } }
    if (options.isEmpty()) return
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
            options.forEach { emoji -> IconButton({ client.react(chat, message, emoji); finish() }) { Text(emoji, fontSize = 24.sp) } }
        }
    }
}

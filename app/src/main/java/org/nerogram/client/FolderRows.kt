package org.nerogram.client

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

@Composable
internal fun FolderRows(folders: List<ChatFolder>, move: (List<ChatFolder>) -> Unit, edit: (ChatFolder) -> Unit) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val height = with(LocalDensity.current) { 56.dp.toPx() }
    val save by rememberUpdatedState(move)
    var from by remember(folders) { mutableIntStateOf(-1) }
    var delta by remember(folders) { mutableFloatStateOf(0f) }
    fun target() = from + (delta / height).roundToInt()
    fun commit(index: Int, to: Int) {
        if (index != to && index in folders.indices && to in folders.indices)
            save(folders.toMutableList().apply { add(to, removeAt(index)) })
    }
    folders.forEachIndexed { i, folder ->
        fun start() {
            from = i
            delta = 0f
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        fun finish() { if (from == i) { commit(i, target()); from = -1 } }
        fun drag(y: Float) {
            if (from == i) delta = (delta + y).coerceIn(-i * height, (folders.lastIndex - i) * height)
        }
        val active = from == i
        Row(Modifier.fillMaxWidth().height(56.dp).zIndex(if (active) 1f else 0f)
            .graphicsLayer { translationY = when {
                from < 0 -> 0f
                active -> delta
                i in (from + 1)..target() -> -height
                i in target() until from -> height
                else -> 0f
            } }.background(if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .pointerInput(folders, i, height) {
                detectDragGesturesAfterLongPress({ start() }, ::finish, { from = -1 }) { change, amount ->
                    change.consume(); drag(amount.y)
                }
            }.semantics {
                customActions = buildList {
                    if (i > 0) add(CustomAccessibilityAction(ctx.ui("上移")) { commit(i, i - 1); true })
                    if (i < folders.lastIndex) add(CustomAccessibilityAction(ctx.ui("下移")) { commit(i, i + 1); true })
                }
            }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).fillMaxHeight().clickable(folder.id != 0) { edit(folder) }.padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart) {
                Text(if (folder.id == 0) ctx.ui("全部") else folder.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(painterResource(R.drawable.ic_menu_sort_by_size), ctx.ui("拖动排序"),
                Modifier.size(56.dp).pointerInput(folders, i, height) {
                    detectDragGestures({ start() }, ::finish, { from = -1 }) { change, amount ->
                        change.consume(); drag(amount.y)
                    }
                }.padding(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

package org.nerogram.client

import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.round
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.roundToInt

private class FolderDrag(val from: Int, val width: Int, val origin: Int, val grab: Float) {
    var viewportLeft = 0f
    var translation by mutableFloatStateOf(0f)
    var target by mutableIntStateOf(from)

    fun place(scroll: Int, starts: List<Int>, contentWidth: Int) {
        val left = (viewportLeft + scroll).coerceIn(0f, (contentWidth - width).toFloat())
        translation = left - origin
        target = folderDropIndex(from, left, width, starts.lastIndex) { i ->
            (starts[i] + starts[i + 1]) / 2f
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun FolderStrip(folders: List<ChatFolder>, selected: Int, motionEnabled: Boolean,
                         onSelect: (Int) -> Unit, onMove: ((Int, Int) -> Unit)? = null, onMenu: ((ChatFolder, FolderAction) -> Unit)? = null,
                         unread: (Int) -> Boolean = { false },
                         swipePosition: () -> Float? = { null }) {
    val colors = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val scroll = rememberScrollState()
    val move by rememberUpdatedState(onMove)
    var popup by remember(folders) { mutableStateOf<Int?>(null) }
    var reordering by remember { mutableStateOf(false) }
    var originInWindow by remember { mutableStateOf(IntOffset.Zero) }
    BackHandler(reordering) { reordering = false }
    val widths = remember(folders) { mutableStateListOf<Int>().apply { repeat(folders.size) { add(0) } } }
    val inset = with(LocalDensity.current) { 6.dp.roundToPx() }
    val edge = with(LocalDensity.current) { 32.dp.toPx() }
    val starts = widths.runningFold(inset) { x, width -> x + width }
    val contentWidth = starts.last() + inset
    var viewport by remember { mutableIntStateOf(0) }
    var drag by remember(folders) { mutableStateOf<FolderDrag?>(null) }
    val selectedIndex = folders.indexOfFirst { it.id == selected }.coerceAtLeast(0)
    val position = remember(folders) { Animatable(selectedIndex.toFloat()) }
    val preview by rememberUpdatedState(swipePosition)
    val target by rememberUpdatedState(selectedIndex)
    val ready = viewport > 0 && widths.isNotEmpty() && widths.all { it > 0 }
    fun edgeAt(offset: Int): Float {
        val value = position.value.coerceIn(0f, folders.lastIndex.toFloat())
        val i = value.toInt()
        val next = (i + 1).coerceAtMost(folders.lastIndex)
        return starts[i + offset] + (starts[next + offset] - starts[i + offset]) * (value - i)
    }
    LaunchedEffect(folders, starts, viewport, motionEnabled) {
        if (!ready) return@LaunchedEffect
        fun center() {
            val x = ((edgeAt(0) + edgeAt(1) - viewport) / 2f).roundToInt()
                .coerceIn(0, (contentWidth - viewport).coerceAtLeast(0))
            scroll.dispatchRawDelta((x - scroll.value).toFloat())
        }
        var initial = true
        snapshotFlow { target to preview() }.collectLatest { (index, swipe) ->
            val goal = if (motionEnabled && swipe != null) swipe else index.toFloat()
            if (initial || !motionEnabled || swipe != null) {
                position.snapTo(goal)
                center()
            } else {
                position.animateTo(goal, tween(245)) { center() }
            }
            initial = false
        }
    }

    LaunchedEffect(drag, starts, viewport) {
        val active = drag ?: return@LaunchedEffect
        scroll.scroll(MutatePriority.PreventUserInput) {
            while (drag === active) {
                withFrameNanos {
                    val center = active.viewportLeft + active.width / 2f
                    val delta = when {
                        center < edge -> -inset
                        center > viewport - edge -> inset
                        else -> 0
                    }
                    if (delta != 0) scrollBy(delta.toFloat())
                    active.place(scroll.value, starts, contentWidth)
                }
            }
        }
    }

    if (reordering) Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(LocalContext.current.ui("重新排序"), Modifier.weight(1f))
        TextButton({ reordering = false }) { Text(LocalContext.current.ui("完成")) }
    }
    Box(Modifier.fillMaxWidth().height(48.dp).background(colors.surface)
        .onGloballyPositioned { originInWindow = it.positionOnScreen().round() }
        .onSizeChanged { viewport = it.width }
        .pointerInput(folders, starts, viewport, onMove != null, reordering) {
            if (onMove == null || !ready) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val x = down.position.x + scroll.value
                val from = folders.indices.firstOrNull { x >= starts[it] && x < starts[it + 1] }
                    ?: return@awaitEachGesture
                val press = if (reordering) down else awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                if (press.id != down.id || currentEvent.changes.size != 1) return@awaitEachGesture
                val origin = starts[from]
                val active = FolderDrag(from, widths[from], origin, press.position.x + scroll.value - origin)
                active.viewportLeft = press.position.x - active.grab
                var moved = false
                try {
                    if (!reordering) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    // Intercept before the scrollable row and selectable tabs once the hold succeeds.
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pointer = event.changes.singleOrNull()
                        if (pointer == null || pointer.id != down.id || pointer.isConsumed) {
                            event.changes.forEach { it.consume() }
                            break
                        }
                        pointer.consume()
                        if (!moved && (pointer.position - press.position).getDistance() > viewConfiguration.touchSlop) {
                            moved = true
                            drag = active
                        }
                        if (!moved) {
                            if (pointer.pressed) continue
                            if (!reordering && onMenu != null) popup = from
                            break
                        }
                        active.viewportLeft = pointer.position.x - active.grab
                        active.place(scroll.value, starts, contentWidth)
                        if (!pointer.pressed) {
                            if (active.target != from) move?.invoke(from, active.target)
                            break
                        }
                    }
                } finally {
                    drag = null
                }
            }
        }) {
        popup?.let { index ->
            val item = folders[index]
            FolderPopup(item, originInWindow + IntOffset(starts[index] - scroll.value, 0), widths[index], unread(item.id),
                motionEnabled, { popup = null }) { action ->
                if (action == FolderAction.REORDER) reordering = true else onMenu?.invoke(item, action)
            }
        }
        key(folders) { FolderTabs(folders, selected, motionEnabled, drag, widths, onSelect, position,
            Modifier.horizontalScroll(scroll).selectableGroup().drawBehind {
            val pad = 13.dp.toPx()
            val line = 3.dp.toPx()
            val width = edgeAt(1) - edgeAt(0) - 2 * pad
            if (drag == null && width > 0f) drawRoundRect(colors.primary,
                Offset(edgeAt(0) + pad, size.height - line), Size(width, line), CornerRadius(2.dp.toPx()))
            }.padding(horizontal = 6.dp))
        }
    }
}

@Composable
private fun FolderTabs(folders: List<ChatFolder>, selected: Int, motionEnabled: Boolean,
                       drag: FolderDrag?, widths: MutableList<Int>, onSelect: (Int) -> Unit,
                       position: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, modifier: Modifier) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Row(modifier) {
        folders.forEachIndexed { index, folder ->
            key(folder.id) {
                val active = drag
                val raised = active?.from == index
                val offset = when {
                    active == null -> 0f
                    index in active.target until active.from -> active.width.toFloat()
                    index in (active.from + 1)..active.target -> -active.width.toFloat()
                    else -> 0f
                }
                val shift by animateFloatAsState(offset, tween(250), label = "folderShift")
                val chosen = folder.id == selected
                Box(Modifier.height(46.dp).onSizeChanged { widths[index] = it.width }
                    .zIndex(if (raised) 1f else 0f)
                    .graphicsLayer {
                        translationX = when {
                            raised -> active?.translation ?: 0f
                            active == null || !motionEnabled -> offset
                            else -> shift
                        }
                        shadowElevation = if (raised) 5.dp.toPx() else 0f
                        shape = RoundedCornerShape(12.dp)
                    }
                    .then(if (raised) Modifier.background(colors.secondaryContainer, RoundedCornerShape(12.dp)) else Modifier)
                    .selectable(chosen, role = Role.Tab) { onSelect(folder.id) }
                    .padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    Text(if (folder.id == 0) context.ui("全部") else folder.title,
                        color = lerp(colors.onSurfaceVariant, colors.primary, (1f - abs(position.value - index)).coerceIn(0f, 1f)),
                        fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}

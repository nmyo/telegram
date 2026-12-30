package org.nerogram.client

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.node.requireView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch

@Composable
internal fun actionColor(target: Color): Color {
    if (!LocalContext.current.motionEnabled()) return target
    return animateColorAsState(target, tween(165), label = "actionColor").value
}

@Composable
internal fun ActionMotion(content: @Composable () -> Unit) {
    val base = LocalIndication.current as? IndicationNodeFactory
    if (base == null || base is PressIndication) content()
    else CompositionLocalProvider(LocalIndication provides remember(base) { PressIndication(base) }, content = content)
}

// Material buttons own their ripple; ordinary click targets inherit it from the theme.
internal data class PressIndication(val ripple: IndicationNodeFactory?) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PressNode(interactionSource, ripple?.create(interactionSource))
}

private class PressNode(private val source: InteractionSource, ripple: DelegatableNode?) :
    DelegatingNode(), DrawModifierNode {
    init { if (ripple != null) delegate(ripple) }
    private val depth = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            depth.snapTo(0f)
            var current: PressInteraction.Press? = null
            source.interactions.filterIsInstance<PressInteraction>().collectLatest { event ->
                when (event) {
                    is PressInteraction.Press -> {
                        if (!requireView().context.motionEnabled()) return@collectLatest
                        current = event
                        depth.animateTo(1f, tween(85))
                    }
                    is PressInteraction.Release -> if (event.press === current) {
                        current = null
                        // A tap in a scrolling list may emit press and release in the same frame.
                        if (depth.value < .55f) depth.animateTo(.55f, tween(40))
                        depth.animateTo(0f, tween(175, easing = LinearOutSlowInEasing))
                    }
                    is PressInteraction.Cancel -> {
                        current = null
                        depth.animateTo(0f, tween(90))
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        if (depth.value == 0f) return drawContent()
        val inset = minOf(.055f, 3f.dp.toPx() / size.maxDimension.coerceAtLeast(1f))
        scale(1f - inset * depth.value) { this@draw.drawContent() }
    }
}

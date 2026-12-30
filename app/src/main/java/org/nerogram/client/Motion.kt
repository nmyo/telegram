package org.nerogram.client

import android.app.Activity
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext

@Composable
internal fun Modifier.panelSize() = if (LocalContext.current.motionEnabled())
    animateContentSize(tween(170, easing = LinearOutSlowInEasing)) else this

internal fun motionRate(rates: List<Float>) = rates.filter { it in 60f..120.01f }.maxOrNull() ?: 0f

@Suppress("DEPRECATION")
internal fun Activity.applyMotionRate() {
    val display = windowManager.defaultDisplay
    val current = display.mode
    val preferred = if (motionEnabled()) motionRate(display.supportedModes.filter {
        it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
    }.map { it.refreshRate }) else 0f
    val params = window.attributes
    if (params.preferredRefreshRate != preferred) {
        params.preferredRefreshRate = preferred
        window.attributes = params
    }
}

internal fun routeOrder(panel: Panel, chat: Long?, path: String?): Int = when {
    chat != null -> 100
    panel == Panel.SEARCH -> 90
    panel == Panel.SETTINGS && path != null -> 10 + path.count { it == '/' }
    panel == Panel.PROFILE -> 2
    panel == Panel.SETTINGS -> 1
    else -> 0
}

@Composable
internal fun Modifier.pageEntrance(route: Any?, popup: Boolean = false, direction: Int = 1): Modifier {
    if (!LocalContext.current.motionEnabled()) return this
    val progress = remember(route) { Animatable(0f) }
    LaunchedEffect(progress) {
        progress.animateTo(1f, tween(if (popup) 165 else 235, easing = LinearOutSlowInEasing))
    }
    return graphicsLayer {
        val fraction = progress.value
        if (popup) {
            transformOrigin = TransformOrigin.Center
            scaleX = .92f + .08f * fraction
            scaleY = scaleX
            translationY = 5f * density * (1f - fraction)
        } else translationX = direction * 16f * density * (1f - fraction)
        alpha = fraction
    }
}

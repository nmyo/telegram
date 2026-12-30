package org.nerogram.client

import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape

private val pressOnly = PressIndication(null)

@Composable
internal fun pressSource() = remember { MutableInteractionSource() }

internal fun Modifier.pressMotion(source: MutableInteractionSource) = indication(source, pressOnly)

@Composable
internal fun FilterChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
    enabled: Boolean = true, shape: Shape = FilterChipDefaults.shape) {
    val source = pressSource()
    androidx.compose.material3.FilterChip(selected, onClick, label, Modifier.pressMotion(source),
        enabled = enabled, shape = shape, interactionSource = source)
}

@Composable
internal fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    shape: Shape = ButtonDefaults.textShape,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    androidx.compose.material3.TextButton(onClick, modifier.indication(source, pressOnly), enabled,
        shape = shape, contentPadding = contentPadding, colors = colors, interactionSource = source, content = content)
}

@Composable
internal fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    shape: Shape = ButtonDefaults.shape,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    androidx.compose.material3.Button(onClick, modifier.indication(source, pressOnly), enabled,
        shape = shape, contentPadding = contentPadding, colors = colors, interactionSource = source, content = content)
}

@Composable
internal fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    shape: Shape = ButtonDefaults.outlinedShape,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    androidx.compose.material3.OutlinedButton(onClick, modifier.indication(source, pressOnly), enabled,
        shape = shape, contentPadding = contentPadding, colors = colors, interactionSource = source, content = content)
}

@Composable
internal fun FilledTonalButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
    shape: Shape = ButtonDefaults.filledTonalShape,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    androidx.compose.material3.FilledTonalButton(onClick, modifier.indication(source, pressOnly), enabled,
        shape = shape, contentPadding = contentPadding, colors = colors, interactionSource = source, content = content)
}

@Composable
internal fun IconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    androidx.compose.material3.IconButton(onClick, modifier.indication(source, pressOnly), enabled,
        colors = colors, interactionSource = source, content = content)
}

@Composable
internal fun FilledIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.filledIconButtonColors(),
    content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    androidx.compose.material3.FilledIconButton(onClick, modifier.indication(source, pressOnly), enabled,
        colors = colors, interactionSource = source, content = content)
}

@Composable
internal fun FilledTonalIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.filledTonalIconButtonColors(),
    content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    androidx.compose.material3.FilledTonalIconButton(onClick, modifier.indication(source, pressOnly), enabled,
        colors = colors, interactionSource = source, content = content)
}

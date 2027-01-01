package org.nerogram.client.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.telegram.ui.Components.NeroStyle

/** Brand fallback used when Material You dynamic colors are unavailable. */
private fun brandScheme(dark: Boolean, palette: Int) = run {
    val sky = if (dark) 0xff101923.toInt() else 0xfff2f9ff.toInt()
    val surface = if (dark) 0xff192531.toInt() else 0xffffffff.toInt()
    val ink = if (dark) 0xffedf3fa.toInt() else 0xff17283a.toInt()
    val muted = if (dark) 0xffbdcddd.toInt() else 0xff475f75.toInt()
    val accent = NeroStyle.accent(sky)
    val ice = when (palette) {
        1 -> if (dark) 0xff20483f.toInt() else 0xffd2f3e6.toInt()
        2 -> if (dark) 0xff41365d.toInt() else 0xffebe3fc.toInt()
        else -> NeroStyle.outgoing(sky)
    }
    val tint = NeroStyle.tint(sky)
    if (dark) darkColorScheme(
        primary = Color(accent),
        onPrimary = Color(surface),
        primaryContainer = Color(0xff20364a),
        onPrimaryContainer = Color(ink),
        secondary = Color(accent),
        onSecondary = Color(surface),
        secondaryContainer = Color(ice),
        onSecondaryContainer = Color(ink),
        background = Color(sky),
        onBackground = Color(ink),
        surface = Color(surface),
        onSurface = Color(ink),
        surfaceTint = Color(accent),
        surfaceContainerLowest = Color(sky),
        surfaceContainerLow = Color(surface),
        surfaceContainer = Color(0xff1e2e3d),
        surfaceContainerHigh = Color(0xff26394a),
        surfaceContainerHighest = Color(0xff304558),
        surfaceVariant = Color(tint),
        onSurfaceVariant = Color(muted),
        outline = Color(muted),
        outlineVariant = Color(0xff33485a),
        error = Color(0xffff8989),
        onError = Color(0xff3b0909),
        errorContainer = Color(0xff5f1d1d),
        onErrorContainer = Color(0xffffdad6)
    ) else lightColorScheme(
        primary = Color(accent),
        onPrimary = Color(0xffffffff),
        primaryContainer = Color(0xffe3f3ff),
        onPrimaryContainer = Color(ink),
        secondary = Color(accent),
        onSecondary = Color(0xffffffff),
        secondaryContainer = Color(ice),
        onSecondaryContainer = Color(ink),
        background = Color(sky),
        onBackground = Color(ink),
        surface = Color(surface),
        onSurface = Color(ink),
        surfaceTint = Color(accent),
        surfaceContainerLowest = Color(surface),
        surfaceContainerLow = Color(sky),
        surfaceContainer = Color(0xffebf4fc),
        surfaceContainerHigh = Color(0xffe3eef8),
        surfaceContainerHighest = Color(0xffdbe7f2),
        surfaceVariant = Color(tint),
        onSurfaceVariant = Color(muted),
        outline = Color(muted),
        outlineVariant = Color(0xffd7e3ed),
        error = Color(0xffc53535),
        onError = Color(0xffffffff),
        errorContainer = Color(0xffffe7ec),
        onErrorContainer = Color(0xff6b1520)
    )
}

private val NeroTypography = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 21.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp)
)

/** Shared dimensions for migrated Compose screens. */
object NeroDimens {
    val ScreenHorizontal = 16.dp
    val SectionVertical = 8.dp
    val RowHorizontal = 12.dp
    val RowVertical = 9.dp
    val RowVerticalCompact = 6.dp
    val Avatar = 54.dp
    val AvatarCompact = 44.dp
    val AvatarGap = 12.dp
    val TitleGap = 4.dp
    val DividerStart = 78.dp
    val DividerEnd = 12.dp
    val ListBottom = 12.dp
    val ErrorHorizontal = 16.dp
    val ErrorVertical = 12.dp
}

private val NeroShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(17.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

/**
 * Compose counterpart of the existing appearance preferences. Dynamic color is
 * enabled by default on Android 12+ and can be disabled via the appearance
 * preference so migration stays opt-out compatible.
 */
@Composable
fun NeroTheme(
    darkTheme: Boolean? = null,
    palette: Int? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val appearance = remember(context) {
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    }
    val dark = darkTheme ?: when (appearance.getInt("theme", 0)) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    var monet by remember(appearance) { mutableStateOf(appearance.getBoolean("dynamicColors", true)) }
    DisposableEffect(appearance) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == "dynamicColors") monet = prefs.getBoolean(key, true)
        }
        appearance.registerOnSharedPreferenceChangeListener(listener)
        onDispose { appearance.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val dynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && monet
    val colors = when {
        dynamicColor -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        else -> brandScheme(dark, palette ?: appearance.getInt("palette", 0))
    }
    MaterialTheme(colorScheme = colors, typography = NeroTypography, shapes = NeroShapes) {
        org.nerogram.client.ActionMotion(content)
    }
}

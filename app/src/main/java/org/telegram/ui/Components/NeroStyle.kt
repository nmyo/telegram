package org.telegram.ui.Components

/** Resolve against the actual surface, including per-chat themes and previews. */
object NeroStyle {
    private fun dark(surface: Int): Boolean {
        val red = surface ushr 16 and 255
        val green = surface ushr 8 and 255
        val blue = surface and 255
        return 299 * red + 587 * green + 114 * blue < 140000
    }

    @JvmStatic fun accent(surface: Int): Int =
        if (dark(surface)) 0xFF83C9FF.toInt() else 0xFF17679F.toInt()

    @JvmStatic fun tint(surface: Int): Int =
        if (dark(surface)) 0xFF243D53.toInt() else 0xFFE6F1FA.toInt()

    @JvmStatic fun outgoing(surface: Int): Int =
        if (dark(surface)) 0xFF244762.toInt() else 0xFFD4EBFF.toInt()
}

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
        if (dark(surface)) 0xFF9BD8FF.toInt() else 0xFF176697.toInt()

    @JvmStatic fun tint(surface: Int): Int =
        if (dark(surface)) 0xFF223B50.toInt() else 0xFFEAF6FF.toInt()

    @JvmStatic fun outgoing(surface: Int): Int =
        if (dark(surface)) 0xFF254E6B.toInt() else 0xFFD5EEFF.toInt()
}

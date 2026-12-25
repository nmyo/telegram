package org.nerogram.client

import kotlin.math.roundToInt

internal data class AlbumTile(val x: Int, val y: Int, val width: Int, val height: Int)

internal fun List<Message>.isVisualAlbum() = size > 1 && all {
    it.attachment?.let { a -> !a.roundVideo && (a.kind == MediaKind.PHOTO || a.kind == MediaKind.VIDEO) } == true
}

// Preserve TDLib order. Give a portrait lead the left side, or a landscape lead a full row.
internal fun albumTiles(items: List<Attachment>, width: Int, gap: Int): List<AlbumTile> {
    require(items.size >= 2)
    val ratios = items.map { a ->
        if (a.width > 0 && a.height > 0) (a.width.toFloat() / a.height).coerceIn(0.6f, 2f) else 1f
    }
    val n = items.size
    val tiles = ArrayList<AlbumTile>(n)
    if (n in 3..4 && ratios.first() < 0.9f) {
        val height = if (n == 3) width else width * 6 / 5
        val left = (width - gap) * 3 / 5
        tiles.add(AlbumTile(0, 0, left, height))
        for (i in 0 until n - 1) {
            val y = (height + gap) * i / (n - 1)
            val bottom = (height + gap) * (i + 1) / (n - 1) - gap
            tiles.add(AlbumTile(left + gap, y, width - left - gap, bottom - y))
        }
        return tiles
    }
    var y = 0
    while (tiles.size < n) {
        val start = tiles.size
        val remaining = n - start
        val count = when {
            n == 2 && ratios.all { it >= 1.5f } -> 1
            start == 0 && (n == 3 || n == 4 && ratios.first() >= 1.4f) -> 1
            remaining <= 3 -> remaining
            remaining % 3 == 0 -> 3
            else -> 2
        }
        val available = width - gap * (count - 1)
        val weights = ratios.subList(start, start + count).map { it.coerceIn(0.8f, 1.45f) }
        val sum = weights.sum()
        val height = if (count == 1) (width / ratios[start]).roundToInt().coerceAtMost(width * 2 / 3)
            else (available / sum).roundToInt().coerceIn(width / 4, width * 2 / 3)
        var x = 0
        for ((i, weight) in weights.withIndex()) {
            val w = if (i == count - 1) width - x else (available * weight / sum).roundToInt()
            tiles.add(AlbumTile(x, y, w, height))
            x += w + gap
        }
        y += height + gap
    }
    return tiles
}

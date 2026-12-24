package org.telegram.ui.Components

import android.view.View

/** Shared by attachment captions and the media preview. Count code points, not UTF-16 units. */
class CaptionCounter {
    var count = 0
        private set
    var limit = 0
    val remaining: Int get() = limit - count
    val displayValue: Int get() = remaining.coerceAtLeast(-9999)
    val isOverLimit: Boolean get() = remaining < 0

    fun update(text: CharSequence, limit: Int) {
        count = Character.codePointCount(text, 0, text.length)
        this.limit = limit
    }

    fun shouldShow(): Boolean = limit > 0 && remaining <= 100

    fun updateVisibility(view: View) {
        val show = shouldShow()
        if (!show && view.visibility != View.VISIBLE) return
        val animator = view.animate()
        animator.setListener(null).cancel()
        if (show && view.visibility != View.VISIBLE) {
            view.visibility = View.VISIBLE
            view.alpha = 0f
            view.scaleX = 0.5f
            view.scaleY = 0.5f
        }
        val scale = if (show) 1f else 0.5f
        animator.alpha(if (show) 1f else 0f).scaleX(scale).scaleY(scale).setDuration(100)
            .withEndAction { if (!show) view.visibility = View.GONE }.start()
    }
}

package org.telegram.ui.Cells

import android.content.Context
import android.graphics.PorterDuff
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.ui.ActionBar.Theme

/** Material 3 list-item styling using the active Telegram theme and native Android views. */
class MaterialSettingsRow(
    context: Context,
    private val resourcesProvider: Theme.ResourcesProvider?,
) : LinearLayout(context), Theme.Colorable {
    private val rtl = LocaleController.isRTL
    private val leadingGravity = if (rtl) Gravity.RIGHT else Gravity.LEFT
    private val trailingGravity = if (rtl) Gravity.LEFT else Gravity.RIGHT
    private val leadingIcon = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val headline = TextView(context).apply {
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        setTextSize(16f)
        gravity = leadingGravity
    }
    private val supportingText = TextView(context).apply {
        setTextSize(14f)
        gravity = leadingGravity
    }
    private val trailingText = TextView(context).apply {
        setTextSize(14f)
        gravity = trailingGravity
    }
    private var tintLeadingIcon = false
    private var actionColorKey: Int? = null

    init {
        // Child order below already accounts for Telegram’s selected language.
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16f), dp(8f), dp(16f), dp(8f))

        val textColumn = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(headline, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(supportingText, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        val leadingParams = LayoutParams(dp(24f), dp(24f)).apply {
            if (rtl) leftMargin = dp(16f) else rightMargin = dp(16f)
        }
        val textParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        val trailingParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            if (rtl) rightMargin = dp(12f) else leftMargin = dp(12f)
        }
        // Telegram mirrors this UI using its app language rather than Android's supportsRtl.
        if (rtl) {
            addView(trailingText, trailingParams)
            addView(textColumn, textParams)
            addView(leadingIcon, leadingParams)
        } else {
            addView(leadingIcon, leadingParams)
            addView(textColumn, textParams)
            addView(trailingText, trailingParams)
        }
    }

    fun bind(icon: Int, tintIcon: Boolean, title: CharSequence?, subtitle: CharSequence?, value: CharSequence?) {
        bindContent(icon, tintIcon, title, subtitle, value, null)
    }

    fun bindAction(icon: Int, title: CharSequence, colorKey: Int) {
        bindContent(icon, true, title, null, null, colorKey)
    }

    private fun bindContent(icon: Int, tintIcon: Boolean, title: CharSequence?, subtitle: CharSequence?, value: CharSequence?, colorKey: Int?) {
        actionColorKey = colorKey
        tintLeadingIcon = tintIcon
        leadingIcon.setImageResource(icon)
        leadingIcon.visibility = if (icon == 0) View.GONE else View.VISIBLE
        headline.text = title
        supportingText.text = subtitle
        supportingText.visibility = if (subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE
        trailingText.text = value
        trailingText.visibility = if (value.isNullOrEmpty()) View.GONE else View.VISIBLE
        minimumHeight = dp(if (subtitle.isNullOrEmpty()) 56f else 72f)
        updateColors()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = View.MeasureSpec.getMode(widthMeasureSpec)
        val width = View.MeasureSpec.getSize(widthMeasureSpec)
        val maxTrailingWidth = if (widthMode == View.MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE
        } else {
            (width - paddingLeft - paddingRight).coerceAtLeast(0) / 3
        }
        if (trailingText.maxWidth != maxTrailingWidth) trailingText.maxWidth = maxTrailingWidth
        // Keep the entire list row as the tap target, even when its labels are short.
        val rowWidth = if (widthMode == View.MeasureSpec.AT_MOST) {
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        } else {
            widthMeasureSpec
        }
        super.onMeasure(rowWidth, heightMeasureSpec)
    }

    override fun updateColors() {
        val secondary = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider)
        val primary = Theme.getColor(actionColorKey ?: Theme.key_windowBackgroundWhiteBlackText, resourcesProvider)
        headline.setTextColor(primary)
        supportingText.setTextColor(secondary)
        trailingText.setTextColor(secondary)
        if (tintLeadingIcon) {
            leadingIcon.setColorFilter(if (actionColorKey == null) secondary else primary, PorterDuff.Mode.SRC_IN)
        } else {
            leadingIcon.clearColorFilter()
        }
    }

    override fun addColorKeys(colors: HashSet<Int>) {
        actionColorKey?.let { colors.add(it) }
        colors.add(Theme.key_windowBackgroundWhiteBlackText)
        colors.add(Theme.key_windowBackgroundWhiteGrayText)
    }
}

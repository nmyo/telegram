package org.nerogram.client

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.graphics.Typeface
import android.text.style.StyleSpan
import android.text.style.StrikethroughSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.URI
import kotlin.math.abs

internal val publicHandle = Regex("@[a-zA-Z][a-zA-Z0-9_]{0,31}")
internal val botCommand = Regex("/[a-zA-Z0-9_]{1,32}(?:" + publicHandle.pattern + ")?")
internal val MessageLink.isCommand get() = !hidden && userId == 0L && botCommand.matches(url)
private val bareCommand = Regex("""(?<![^\s(（\[【，。！？、：])""" + botCommand.pattern +
    """(?=$|[\s.,;:!?，。；：！？、)）\]】])""")
private val bareMention = Regex("(?<![a-zA-Z0-9_@./+%-])" + publicHandle.pattern + "(?![a-zA-Z0-9_])")

private val hashtag = Regex("""#[\p{L}\p{M}\p{N}_]+""")
private val bareTag = Regex("""(?<![\p{L}\p{M}\p{N}_/#])""" + hashtag.pattern)
internal val MessageLink.isTag get() = !hidden && userId == 0L && hashtag.matches(url)

private val webLink = Regex(
    """(?<![\w.@:/+-])(?:https?://|(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}\b)[^\s<>"“”‘’，。！？；、（）]*""",
    RegexOption.IGNORE_CASE
)

private fun webUrl(raw: String): String? {
    if (raw.any { it.isWhitespace() || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) return null
    val explicit = raw.startsWith("https://", true) || raw.startsWith("http://", true)
    if (!explicit && "://" in raw) return null
    val url = if (explicit) raw else "https://$raw"
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val host = uri.host ?: return null
    if (uri.rawUserInfo != null || uri.port !in -1..65535 || uri.rawAuthority.endsWith(':')) return null
    if (!explicit && '.' !in host) return null
    return url
}

data class MessageStyle(val start: Int, val end: Int, val type: String)

internal fun JSONObject.messageStyles(body: String): List<MessageStyle> {
    val formatted = optJSONObject(if (type == "messageText") "text" else "caption") ?: return emptyList()
    val text = formatted.optString("text")
    val entities = formatted.optJSONArray("entities") ?: return emptyList()
    if (text.isEmpty() || !body.endsWith(text)) return emptyList()
    val base = body.length - text.length
    return buildList {
        for (i in 0 until entities.length()) {
            val entity = entities.optJSONObject(i) ?: continue
            val start = entity.optInt("offset", -1)
            val length = entity.optInt("length")
            if (start !in text.indices || length !in 1..(text.length - start)) continue
            val kind = entity.optJSONObject("type")?.type ?: continue
            when (kind) {
                "textEntityTypeBold", "textEntityTypeItalic", "textEntityTypeUnderline", "textEntityTypeStrikethrough",
                "textEntityTypeCode", "textEntityTypePre", "textEntityTypePreCode" ->
                    add(MessageStyle(base + start, base + start + length, kind))
            }
        }
    }
}

internal fun JSONObject.messageLinks(body: String): List<MessageLink> {
    val plain = type == "messageText"
    val formatted = optJSONObject(if (plain) "text" else "caption") ?: return emptyList()
    val text = formatted.optString("text")
    if (text.isBlank() || !body.endsWith(text)) return emptyList()
    val base = body.length - text.length
    val links = mutableListOf<MessageLink>()
    // Reserve explicit ranges even when the target is unsafe: never activate the label instead.
    val reserved = BooleanArray(text.length)
    fun add(start: Int, end: Int, target: String, hidden: Boolean) {
        if ((start until end).any { reserved[it] }) return
        reserved.fill(true, start, end)
        val url = webUrl(target) ?: return
        links.add(MessageLink(base + start, base + end, url, hidden))
    }
    val commands = mutableListOf<IntRange>()
    val entities = formatted.optJSONArray("entities")
    if (entities != null) for (i in 0 until entities.length()) {
        val entity = entities.optJSONObject(i) ?: continue
        val kind = entity.optJSONObject("type") ?: continue
        val hidden = kind.type == "textEntityTypeTextUrl"
        val mention = kind.type == "textEntityTypeMention" || kind.type == "textEntityTypeMentionName"
        val tag = kind.type == "textEntityTypeHashtag"
        if (!hidden && !mention && !tag && kind.type != "textEntityTypeBotCommand" && kind.type !in listOf("textEntityTypeUrl", "textEntityTypeCode", "textEntityTypePre", "textEntityTypePreCode")) continue
        // TDLib and Kotlin both count UTF-16 code units.
        val start = entity.optString("offset").toIntOrNull() ?: continue
        val length = entity.optString("length").toIntOrNull() ?: continue
        if (start !in text.indices || length !in 1..(text.length - start)) continue
        val end = start + length
        if (text[start].isLowSurrogate() || text[end - 1].isHighSurrogate()) continue
        if (kind.type == "textEntityTypeBotCommand") {
            commands.add(start until end)
            continue
        }
        if (tag || kind.type in listOf("textEntityTypeCode", "textEntityTypePre", "textEntityTypePreCode")) {
            if ((start until end).any { reserved[it] }) continue
            reserved.fill(true, start, end)
            val value = text.substring(start, end)
            if (tag && hashtag.matches(value)) links.add(MessageLink(base + start, base + end, value))
            continue
        }
        if (mention) {
            if ((start until end).any { reserved[it] }) continue
            reserved.fill(true, start, end)
            val label = text.substring(start, end)
            val id = kind.optLong("user_id")
            if (kind.type == "textEntityTypeMentionName" && id > 0)
                links.add(MessageLink(base + start, base + end, "", userId = id))
            else if (kind.type == "textEntityTypeMention" && publicHandle.matches(label))
                links.add(MessageLink(base + start, base + end, label))
            continue
        }
        add(start, end, if (hidden) kind.optString("url") else text.substring(start, end), hidden)
    }
    for (match in webLink.findAll(text)) {
        val raw = match.value.trimEnd('.', ',', '!', '?', ';', ':', ')', ']', '}', '\'')
        val start = match.range.first
        add(start, start + raw.length, raw, false)
    }
    // URL and code ranges take precedence regardless of entity order.
    for (range in commands) {
        if (range.any { reserved[it] }) continue
        reserved.fill(true, range.first, range.last + 1)
        val value = text.substring(range)
        if (botCommand.matches(value)) links.add(MessageLink(base + range.first, base + range.last + 1, value))
    }
    for (match in bareCommand.findAll(text)) {
        if (match.range.none { reserved[it] }) links.add(MessageLink(base + match.range.first,
            base + match.range.last + 1, match.value))
    }
    for (match in bareTag.findAll(text)) {
        if (match.range.none { reserved[it] }) links.add(MessageLink(base + match.range.first,
            base + match.range.last + 1, match.value))
    }
    for (match in bareMention.findAll(text)) {
        if (match.range.none { reserved[it] }) links.add(MessageLink(base + match.range.first,
            base + match.range.last + 1, match.value))
    }
    return links.sortedBy { it.start }
}

private class WebSpan(private val link: MessageLink, private val mention: (MessageLink) -> Unit) : ClickableSpan() {
    override fun onClick(widget: View) {
        val view = widget as TextView
        val context = view.context
        fun open() {
            if ((view.text as? Spanned)?.getSpanStart(this) != link.start) return
            if (link.isCommand || link.isTag || link.userId > 0 || publicHandle.matches(link.url)) return mention(link)
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link.url)).addCategory(Intent.CATEGORY_BROWSABLE)
            runCatching { context.startActivity(intent) }.onFailure {
                Toast.makeText(context, "无法打开链接", Toast.LENGTH_SHORT).show()
            }
        }
        if (link.hidden) AlertDialog.Builder(context).setMessage(link.url)
            .setNegativeButton(context.ui("取消"), null)
            .setPositiveButton(context.ui("打开")) { _, _ -> open() }.show()
        else open()
    }
}

private fun TextView.linkAt(event: MotionEvent): WebSpan? {
    val layout = layout ?: return null
    val x = event.x - totalPaddingLeft + scrollX
    val y = event.y - totalPaddingTop + scrollY
    if (y < 0 || y >= layout.height) return null
    val line = layout.getLineForVertical(y.toInt())
    if (x < layout.getLineLeft(line) || x >= layout.getLineRight(line)) return null
    val offset = layout.getOffsetForHorizontal(line, x)
    val spans = text as? Spanned ?: return null
    return spans.getSpans(offset, offset, WebSpan::class.java).firstOrNull {
        val start = spans.getSpanStart(it)
        val end = spans.getSpanEnd(it)
        offset in start until end || (offset == end && x < layout.getPrimaryHorizontal(end))
    }
}

// Apply after bubbleContent strips the synthetic chat-list preview header.
internal fun Message.isBareAttachment() = attachment != null && text.isBlank()

internal fun Message.bubbleContent(): Message {
    if (attachment == null) return this
    val header = text.substringBefore('\n')
    if (!header.startsWith('[')) return this
    if (text == header) return copy(text = "", links = emptyList(), styles = emptyList())
    val prefix = header + "\n"
    return copy(text = text.drop(prefix.length), styles = styles.map {
        it.copy(start = it.start - prefix.length, end = it.end - prefix.length)
    }, links = links.map {
        it.copy(start = it.start - prefix.length, end = it.end - prefix.length)
    })
}

internal fun TextView.bindLinks(m: Message, mention: (MessageLink) -> Unit) {
    setOnTouchListener(null)
    // Selectable TextViews can dispatch spans themselves on UP, including after a drag.
    linksClickable = false
    if (m.links.isEmpty() && m.styles.isEmpty()) {
        text = m.text
        return
    }
    val styled = SpannableString(m.text)
    for (style in m.styles) {
        if (style.start < 0 || style.end <= style.start || style.end > styled.length) continue
        val span = when (style.type) {
            "textEntityTypeBold" -> StyleSpan(Typeface.BOLD)
            "textEntityTypeItalic" -> StyleSpan(Typeface.ITALIC)
            "textEntityTypeUnderline" -> UnderlineSpan()
            "textEntityTypeStrikethrough" -> StrikethroughSpan()
            else -> TypefaceSpan("monospace")
        }
        styled.setSpan(span, style.start, style.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    for (link in m.links) {
        if (link.start < 0 || link.end <= link.start || link.end > styled.length) continue
        if (!link.isCommand && !link.isTag && link.userId <= 0 && !publicHandle.matches(link.url) && webUrl(link.url) != link.url) continue
        styled.setSpan(WebSpan(link, mention), link.start, link.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    text = styled
    if (m.links.isEmpty()) return
    val slop = ViewConfiguration.get(context).scaledTouchSlop
    var down: WebSpan? = null
    var x = 0f
    var y = 0f
    setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x = event.x
                y = event.y
                down = if (hasSelection()) null else linkAt(event)
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (abs(event.x - x) > slop || abs(event.y - y) > slop) down = null
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val hit = down
                    down = null
                    if (hit != null && event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout() &&
                        !hasSelection() && hit === linkAt(event)) hit.onClick(this)
                }
            }
            else -> down = null
        }
        false // Keep TextView's selection, long-press menu and parent scrolling intact.
    }
}

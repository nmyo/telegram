package org.nerogram.client

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextDecoration
import org.json.JSONObject
import java.net.URI

@Composable
internal fun LinkConfirmation(url: String, cancel: () -> Unit, open: () -> Unit) {
    val ctx = LocalContext.current
    val uri = remember(url) { URI(url) }
    val colors = MaterialTheme.colorScheme
    androidx.compose.ui.window.Dialog(onDismissRequest = cancel) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(R.drawable.ic_open_in_new), null, tint = colors.primary)
                    Text(ctx.ui("打开链接"), style = MaterialTheme.typography.titleLarge)
                }
                Surface(shape = MaterialTheme.shapes.large, color = colors.surface) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 216.dp).verticalScroll(rememberScrollState()).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(uri.rawAuthority, style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr))
                        if (uri.scheme.equals("http", true)) Text(ctx.ui("此链接未使用 HTTPS"), color = colors.error)
                        Text(url, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(cancel, Modifier.weight(1f)) { Text(ctx.ui("取消")) }
                    Button(open, Modifier.weight(1f)) { Text(ctx.ui("打开")) }
                }
            }
        }
    }
}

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

internal fun webUrl(raw: String): String? {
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

internal fun JSONObject.editSource(): String? = if (type == "messageText")
    optJSONObject("text")?.takeIf { (it.optJSONArray("entities")?.length() ?: 0) > 0 }?.toString() else null

internal fun Message.markdownForEdit(): String {
    val source = editSource ?: return text
    val query = td("getMarkdownText", "text" to JSONObject(source))
    val result = org.drinkless.tdlib.JsonClient.execute(query.toString()) ?: return text
    return JSONObject(result).takeIf { it.type == "formattedText" }?.optString("text") ?: text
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
                "textEntityTypeSpoiler", "textEntityTypeBlockQuote", "textEntityTypeExpandableBlockQuote",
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

private fun TextLayoutResult.linkAt(point: Offset, links: List<MessageLink>): MessageLink? {
    if (point.y < 0 || point.y >= size.height) return null
    val line = getLineForVerticalPosition(point.y)
    if (point.x < getLineLeft(line) || point.x >= getLineRight(line)) return null
    val offset = getOffsetForPosition(point)
    // The closest cursor can be just past the glyph, including in RTL runs.
    for (i in offset downTo offset - 1) {
        if (i in layoutInput.text.indices && getBoundingBox(i).contains(point))
            return links.firstOrNull { i in it.start until it.end }
    }
    return null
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

@Composable
internal fun MessageText(m: Message, style: TextStyle, modifier: Modifier = Modifier, mention: (MessageLink) -> Unit) {
    val context = LocalContext.current
    val accent = MaterialTheme.colorScheme.primary
    var revealed by remember(m.id, m.text, m.styles) { mutableStateOf(false) }
    val spoilers = remember(m.styles, m.text, revealed) {
        if (revealed) emptyList() else m.styles.filter { it.type == "textEntityTypeSpoiler" &&
            it.start >= 0 && it.end in (it.start + 1)..m.text.length }.map { MessageLink(it.start, it.end, "") }
    }
    val links = remember(m.text, m.links, spoilers) {
        spoilers + m.links.filter { link -> spoilers.none { it.start < link.end && it.end > link.start } }.filter { it.start >= 0 && it.end > it.start && it.end <= m.text.length &&
            (it.isCommand || it.isTag || it.userId > 0 || publicHandle.matches(it.url) || webUrl(it.url) == it.url) }
    }
    val text = remember(m.text, m.styles, links, accent) {
        buildAnnotatedString {
            append(m.text)
            for (s in m.styles) {
                if (s.start < 0 || s.end <= s.start || s.end > length) continue
                val span = when (s.type) {
                    "textEntityTypeBold" -> SpanStyle(fontWeight = FontWeight.Bold)
                    "textEntityTypeItalic" -> SpanStyle(fontStyle = FontStyle.Italic)
                    "textEntityTypeUnderline" -> SpanStyle(textDecoration = TextDecoration.Underline)
                    "textEntityTypeStrikethrough" -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                    "textEntityTypeSpoiler" -> continue
                    "textEntityTypeBlockQuote", "textEntityTypeExpandableBlockQuote" ->
                        SpanStyle(color = accent, background = accent.copy(alpha = .12f))
                    else -> SpanStyle(fontFamily = FontFamily.Monospace)
                }
                addStyle(span, s.start, s.end)
            }
            for (link in links) {
                val span = if (link in spoilers) SpanStyle(color = accent, background = accent)
                    else SpanStyle(color = accent, textDecoration = TextDecoration.Underline)
                addStyle(span, link.start, link.end)
            }
        }
    }
    if (links.isEmpty()) {
        Text(text, modifier, style = style)
        return
    }
    var pending by remember(m.id, text, links) { mutableStateOf<MessageLink?>(null) }
    fun open(link: MessageLink) {
        if (m.sponsored != null || link.isCommand || link.isTag || link.userId > 0 || publicHandle.matches(link.url)) return mention(link)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link.url)).addCategory(Intent.CATEGORY_BROWSABLE)
        runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, context.ui("无法打开链接"), Toast.LENGTH_SHORT).show()
        }
    }
    val activate by rememberUpdatedState<(MessageLink) -> Unit>({ if (it in spoilers) revealed = true else if (it.hidden) pending = it else open(it) })
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    // Leave down and moves to the bubble's long press and the scrolling parent.
    Text(text, modifier.semantics {
        customActions = links.map { link ->
            CustomAccessibilityAction(if (link in spoilers) context.ui("显示剧透") else m.text.substring(link.start, link.end)) { activate(link); true }
        }
    }.pointerInput(m.id, text, links) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val hit = layout?.linkAt(down.position, links) ?: return@awaitEachGesture
            while (true) {
                val change = awaitPointerEvent().changes.singleOrNull() ?: break
                if (change.id != down.id || change.isConsumed ||
                    (change.position - down.position).getDistance() > viewConfiguration.touchSlop ||
                    change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) break
                if (!change.pressed) {
                    if (layout?.linkAt(change.position, links) === hit) {
                        change.consume()
                        activate(hit)
                    }
                    break
                }
                if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
            }
        }
    }, style = style, onTextLayout = { layout = it })
    pending?.let { link ->
        LinkConfirmation(link.url, { pending = null }) { pending = null; open(link) }
    }
}

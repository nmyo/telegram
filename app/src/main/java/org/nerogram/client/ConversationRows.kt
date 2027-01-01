package org.nerogram.client

internal fun Screen.timelineRows(): List<List<Message>> {
    val base = messages.conversationRows()
    val grouped = if (selected?.kind == ChatKind.CHANNEL && sponsoredAtLatest && sponsoredMessages.isNotEmpty())
        insertSponsored(base, sponsoredMessages, sponsoredMessagesBetween) else base
    return insertUnreadDivider(grouped, unreadAnchor, unreadCount)
}

private fun insertUnreadDivider(rows: List<List<Message>>, anchor: Long, unreadCount: Int): List<List<Message>> {
    if (rows.isEmpty() || unreadCount <= 0 && anchor <= 0) return rows
    var index = -1
    if (anchor > 0) {
        index = rows.indexOfFirst { group -> group.any { !it.transportOutgoing && it.sponsored == null && it.id > anchor } }
    } else if (unreadCount > 0) {
        var remaining = unreadCount
        for (i in rows.indices.reversed()) {
            val incoming = rows[i].count { !it.transportOutgoing && it.sponsored == null }
            if (incoming > 0) {
                remaining -= incoming
                if (remaining <= 0) { index = i; break }
            }
        }
    }
    if (index < 0) return rows
    val divider = Message(id = -2_000_000_000_000L, text = "未读消息", outgoing = false, date = 0, unreadDivider = true)
    return rows.toMutableList().also { it.add(index, listOf(divider)) }
}

private fun insertSponsored(rows: List<List<Message>>, ads: List<SponsoredMessage>, between: Int): List<List<Message>> {
    if (rows.isEmpty()) return rows
    val usable = ads.filter { it.id != 0L }
    if (usable.isEmpty()) return rows
    val selected = if (between <= 0) usable.take(1) else usable
    val at = sortedMapOf<Int, MutableList<Message>>()
    selected.forEachIndexed { index, ad ->
        val pos = if (between <= 0) rows.size else rows.size - index * between
        if (pos < 0) return@forEachIndexed
        at.getOrPut(pos) { mutableListOf() } += Message(
            id = -1_000_000_000_000L - index,
            text = ad.text,
            outgoing = false,
            date = 0,
            sender = ad.title,
            sponsored = ad
        )
    }
    val out = ArrayList<List<Message>>(rows.size + at.size)
    for (i in 0..rows.size) {
        at[i]?.forEach { out.add(listOf(it)) }
        if (i < rows.size) out.add(rows[i])
    }
    return out
}

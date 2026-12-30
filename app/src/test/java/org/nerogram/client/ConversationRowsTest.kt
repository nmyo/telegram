package org.nerogram.client

import org.junit.Assert.*
import org.junit.Test

class ConversationRowsTest {
    private val first = Message(1, "first", false, 1)
    private val album = listOf(first.copy(id = 2, albumId = 7), first.copy(id = 3, albumId = 7))
    private val channel = Screen(selected = Chat(8, "news", "", 2, 0, ChatKind.CHANNEL),
        messages = listOf(first) + album, sponsoredMessages = listOf(SponsoredMessage(99, "ad", "example")))

    @Test fun forwardedAlbumKeepsOneBubbleAndShowsTheChannelAboveTheOrigin() {
        val forwarded = album.map { it.copy(outgoing = true, forwardFrom = "source") }
        assertEquals(listOf(forwarded), forwarded.conversationRows())
        val next = forwarded.map { it.copy(id = it.id + 2, albumId = 8) }
        assertEquals(listOf(forwarded, next), (forwarded + next).conversationRows())
        assertEquals("news", forwarded.first().senderHeading(channel.selected!!))
        assertEquals("", forwarded.first().senderHeading(channel.selected!!.copy(kind = ChatKind.PRIVATE)))
        assertEquals("", forwarded.first().copy(forwardFrom = "").senderHeading(channel.selected!!))
    }

    @Test fun remainingTimeUsesPreviewPositionAndDoesNotGoNegative() {
        assertEquals("--:--", remainingClock(0, 1000))
        assertEquals("-1:00:01", remainingClock(3602000, 1000))
        assertEquals("-0:30", remainingClock(90000, 60000))
        assertEquals("-0:00", remainingClock(90000, 90001))
    }

    @Test fun unreadCountCountsMessagesWithoutSplittingAlbumOrCountingAds() {
        val rows = channel.copy(unreadCount = 2).timelineRows()
        assertEquals(listOf(first), rows.first())
        assertTrue(rows[1].single().unreadDivider)
        assertEquals(album, rows[2])
        assertEquals(99L, rows.last().single().sponsored?.id)
    }

    @Test fun anchorSkipsOutgoingAndHistoryExcludesLatestAds() {
        val outgoing = first.copy(id = 4, outgoing = true)
        val incoming = first.copy(id = 5)
        val rows = channel.copy(messages = channel.messages + outgoing + incoming,
            unreadAnchor = 3, unreadCount = 1, sponsoredAtLatest = false).timelineRows()
        assertEquals(listOf(outgoing), rows[2])
        assertTrue(rows[3].single().unreadDivider)
        assertEquals(listOf(incoming), rows.last())
    }
}

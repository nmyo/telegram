package org.nerogram.client

import kotlinx.coroutines.async

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionTest {
    @Test fun folderPreviewFollowsFingerAndStopsAtAdjacentTab() {
        assertEquals(1.25f, folderSwipePosition(1, 4, -100f, 400), .001f)
        assertEquals(.75f, folderSwipePosition(1, 4, 100f, 400), .001f)
        assertEquals(2f, folderSwipePosition(1, 4, -900f, 400), .001f)
        assertEquals(0f, folderSwipePosition(0, 4, 90f, 400), .001f)
        assertEquals(3f, folderSwipePosition(3, 4, -90f, 400), .001f)
    }

    @Test fun forwardedBubblesStayLeftWithoutChangingSendOwnership() {
        val timeline = Timeline()
        val own = msg(1).put("is_outgoing", true)
        assertTrue(timeline.message(own).alignAsSent)
        assertFalse(timeline.message(msg(2)).alignAsSent)
        for (origin in listOf(td("messageOriginChannel", "chat_id" to -1001), td("messageOriginChat", "chat_id" to -1002),
            td("messageOriginHiddenUser", "sender_name" to "Alice"), td("messageOriginUser", "sender_user_id" to 12))) {
            val forwarded = timeline.message(own.put("forward_info", td("messageForwardInfo", "origin" to origin)))
            assertFalse(forwarded.outgoing)
            assertTrue(forwarded.transportOutgoing)
            assertFalse(forwarded.editableText)
            assertNull(forwarded.editSource)
            assertFalse(forwarded.alignAsSent)
        }
    }

    @Test fun linkTargetsSingleMessageAndDoesNotCopyErrors() {
        var link: String? = null
        client.messageLink(-100123, 42) { link = it }
        val query = wire.last()
        assertEquals("getMessageLink", query.type)
        assertEquals(-100123L, query.getLong("chat_id"))
        assertEquals(42L, query.getLong("message_id"))
        assertFalse(query.getBoolean("for_album"))
        reply(query, td("messageLink", "link" to "https://t.me/example/42"))
        assertEquals("https://t.me/example/42", link)
        client.messageLink(-100123, 43) { link = it }
        reply(wire.last(), td("error", "code" to 400))
        assertNull(link)
    }

    @Test fun badgeUsesMainUnmutedTotalEvenBeforeChatPagesArrive() {
        fun count(list: String, n: Int) = client.receive(td("updateUnreadMessageCount",
            "chat_list" to td(list), "unread_count" to n + 8, "unread_unmuted_count" to n))
        count("chatListMain", 102)
        auth("Ready")
        count("chatListArchive", 22)
        count("chatListFolder", 1)
        assertEquals(102, client.screen.notificationCount)
        count("chatListMain", 0)
        assertEquals(0, client.screen.notificationCount)
    }

    private val wire = mutableListOf<JSONObject>()
    private val client = Session({ td("setTdlibParameters") }) { wire.add(it) }
    private fun auth(step: String) = client.receive(td("updateAuthorizationState",
        "authorization_state" to td("authorizationState$step")))
    private fun reply(query: JSONObject, response: JSONObject) =
        client.receive(response.put("@extra", query.getString("@extra")))
    private fun position(order: String) = td("chatPosition", "order" to order, "list" to td("chatListMain"))
    private fun chat(id: Long, order: String) = client.receive(td("updateNewChat", "chat" to td("chat",
        "id" to id, "title" to "chat$id", "positions" to JSONArray().put(position(order)))))
    private fun msg(id: Long, chat: Long = 1) = td("message", "id" to id, "chat_id" to chat,
        "content" to td("messageText", "text" to td("formattedText", "text" to "m$id")))

    @Test fun sponsoredImpressionsRequireExplicitVisibilityAndUseTypedIds() {
        auth("Ready"); chat(1, "10"); client.showPanel(Panel.SEARCH); client.search("test")
        reply(wire.last { it.type == "getSearchSponsoredChats" }, td("sponsoredChats", "chats" to JSONArray().put(
            td("sponsoredChat", "unique_id" to 91L, "chat_id" to 1))))
        assertFalse(wire.any { it.type == "viewSponsoredChat" })
        client.viewSponsoredChat(92)
        assertFalse(wire.any { it.type == "viewSponsoredChat" })
        client.viewSponsoredChat(91)
        client.reportAd(1, 0, 0, 91, "") {}
        client.openSponsoredChat(91, 1)
        for (op in listOf("viewSponsoredChat", "reportSponsoredChat", "openSponsoredChat"))
            assertEquals(91L, wire.single { it.type == op }.getLong("sponsored_chat_unique_id"))
        client.viewVideoAd(92); client.clickVideoAd(92, ""); client.reportAd(2, 0, 0, 92, "") {}
        for (op in listOf("view", "click", "report"))
            assertEquals(92L, wire.single { it.type == op + "VideoMessageAdvertisement" }.getLong("advertisement_unique_id"))
    }

    @Test fun protectedPhotoHasNoPublicPreviewOrGalleryEntry() {
        val content = td("messagePhoto", "is_secret" to true, "photo" to td("photo", "sizes" to JSONArray().put(
            td("photoSize", "width" to 90, "height" to 90, "photo" to td("file", "id" to 7)))))
        val message = Timeline().message(msg(10).put("content", content).put("can_be_saved", true)
            .put("self_destruct_type", td("messageSelfDestructTypeImmediately")))
        assertNull(content.attachment())
        assertTrue(message.selfDestructImmediately); assertFalse(message.shareable)
        assertEquals(7, message.attachment?.fileId); assertEquals(0, message.attachment?.previewId)
        assertTrue(message.attachment!!.spoiler)
        val state = Screen(auth = Auth.READY, messages = listOf(message), selected = Chat(1, "chat", "", 0, 1))
        assertNull(state.viewableMedia(state.account, 1, 10))
    }

    @Test fun typingOmitsAbsentTopicAndContentOpeningIsExplicit() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.single())
        client.typing(1)
        assertFalse(wire.last { it.type == "sendChatAction" }.has("topic_id"))
        client.openContent(2, 10); client.openContent(1, -1)
        assertFalse(wire.any { it.type == "openMessageContent" })
        client.openContent(1, 10)
        assertEquals(10L, wire.single { it.type == "openMessageContent" }.getLong("message_id"))
    }

    @Test fun receiptsFollowOutboxIndependentlyOfUnreadCounts() {
        auth("Ready")
        val last = msg(10).put("is_outgoing", true)
        client.receive(td("updateNewChat", "chat" to td("chat", "id" to 1, "title" to "test",
            "last_message" to last, "last_read_outbox_message_id" to 9, "unread_count" to 12,
            "positions" to JSONArray().put(position("10")))))
        val chat = client.screen.chats.single()
        assertEquals("✓", chat.receipt()); assertEquals("✓✓", chat.receipt(9))
        client.open(chat)
        client.receive(td("updateChatReadOutbox", "chat_id" to 1, "last_read_outbox_message_id" to 10))
        assertEquals("✓✓", client.screen.selected!!.receipt())
        assertEquals(12, client.screen.chats.single().unread)
        client.receive(td("updateChatLastMessage", "chat_id" to 1, "last_message" to msg(11),
            "positions" to JSONArray().put(position("11"))))
        assertEquals("", client.screen.chats.single().receipt())
        assertEquals("", chat.copy(kind = ChatKind.CHANNEL).receipt())
    }

    @Test fun rejectedTextRestoresOnlyThatRequest() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.single())
        val failed = mutableListOf<String>()
        client.send("a") { failed.add("a") }; client.send("b") { failed.add("b") }
        val requests = wire.filter { it.type == "sendMessage" }
        reply(requests.last(), msg(2)); reply(requests.first(), td("error", "code" to 400))
        assertEquals(listOf("a"), failed); assertEquals(1L, client.screen.sentCount)
    }

    @Test fun markdownEntitiesSurviveSendAndEditUpdates() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.single())
        fun formatted(kind: String) = td("formattedText", "text" to "😀hello", "entities" to JSONArray().put(
            td("textEntity", "offset" to 2, "length" to 5, "type" to td(kind))))
        client.parseMarkdown = {
            assertEquals("😀||hello||", it.getString("text"))
            formatted("textEntityTypeSpoiler")
        }
        client.send("😀||hello||")
        val request = wire.last { it.type == "sendMessage" }
        val content = td("messageText", "text" to request.getJSONObject("input_message_content").getJSONObject("text"))
        reply(request, msg(7).put("is_outgoing", true).put("content", content))
        val sent = client.screen.messages.single()
        assertEquals(MessageStyle(2, 7, "textEntityTypeSpoiler"), sent.styles.single())
        assertNotNull(sent.editSource)
        client.receive(td("updateMessageContent", "chat_id" to 1, "message_id" to 7,
            "new_content" to td("messageText", "text" to formatted("textEntityTypeBlockQuote"))))
        val updated = client.screen.messages.single()
        assertEquals("textEntityTypeBlockQuote", updated.styles.single().type)
        assertTrue(updated.editSource!!.contains("textEntityTypeBlockQuote"))
    }

    @Test fun textBurstDoesNotWaitForPreviousTdlibResponse() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.single())
        client.send("one"); client.send("two")
        val requests = wire.filter { it.type == "sendMessage" }
        assertEquals(2, requests.size)
        reply(requests.last(), msg(2)); reply(requests.first(), msg(1))
        assertEquals(listOf(1L, 2L), client.screen.messages.map { it.id })
    }

    @Test fun botAvatarArrivesAfterChatAndCanBeRemoved() {
        auth("Ready")
        chat(7, "10")
        val bot = td("user", "id" to 7, "type" to td("userTypeBot"))
        fun update() = client.receive(td("updateUser", "user" to bot))
        bot.put("profile_photo", td("profilePhoto", "big" to td("file", "id" to 22)))
        update()
        assertEquals(Portrait(22, 22), client.screen.chats.single().avatar)
        bot.remove("profile_photo")
        update()
        assertNull(client.screen.chats.single().avatar)
    }

    @Test fun botAvatarAvailableBeforeChatDoesNotOverrideChatPhoto() {
        val timeline = Timeline()
        val photo = td("profilePhoto", "small" to td("file", "id" to 17))
        timeline.readUser(td("user", "id" to 5, "type" to td("userTypeBot"), "profile_photo" to photo))
        val raw = td("chat", "id" to 5, "title" to "Bot", "type" to td("chatTypePrivate", "user_id" to 5))
        assertEquals(17, timeline.readChat(raw).avatar?.small)
        raw.put("photo", td("chatPhotoInfo", "small" to td("file", "id" to 21)))
        assertEquals(21, timeline.readChat(raw).avatar?.small)
    }

    @Test fun sharedLinksKeepTargetAndConfirmationAndExcludeCommands() {
        val hidden = MessageLink(0, 2, "https://example.org", hidden = true)
        val links = listOf(hidden, MessageLink(3, 4, "/go"), hidden, MessageLink(5, 6, "http://example.net"))
        assertEquals(listOf(hidden, links.last()), Message(1, "", false, 0, links = links).webLinks())
    }

    @Test fun returningFromNestedPagesReversesMotion() {
        val order = listOf(routeOrder(Panel.CHATS, null, null), routeOrder(Panel.SETTINGS, null, null),
            routeOrder(Panel.PROFILE, null, null), routeOrder(Panel.SETTINGS, null, "账号"),
            routeOrder(Panel.SETTINGS, null, "账号/设备"), routeOrder(Panel.SEARCH, null, null),
            routeOrder(Panel.CHATS, 42L, null))
        assertTrue(order.zipWithNext().all { (a, b) -> a < b })
    }

    @Test fun preferSupportedRatesUpTo120() {
        assertEquals(120f, motionRate(listOf(60f, 90f, 120f, 144f)))
        assertEquals(90f, motionRate(listOf(60f, 90f, 144f)))
        assertEquals(0f, motionRate(emptyList()))
    }

    @Test fun openingDoesNotForceReadUnseenMessagesButExplicitMarkDoes() {
        auth("Ready"); chat(1, "5")
        client.receive(td("updateChatReadInbox", "chat_id" to 1, "unread_count" to 3))
        val chat = client.screen.chats.first().copy(lastMessageId = 99, markedUnread = true)
        client.open(chat)
        assertTrue(wire.any { it.type == "toggleChatIsMarkedAsUnread" && !it.getBoolean("is_marked_as_unread") })
        assertFalse(wire.any { it.type == "viewMessages" })
        client.back()
        client.markChatRead(chat)
        assertEquals("[99]", wire.last().getJSONArray("message_ids").toString())
        assertTrue(wire.last().getBoolean("force_read"))
    }

    @Test fun editDateControlsMessageAndPinnedCopy() {
        val timeline = Timeline()
        val m = timeline.message(msg(3).put("edit_date", 4))
        assertTrue(m.edited)
        val initial = Screen(selected = timeline.readChat(td("chat", "id" to 1, "title" to "test")),
            messages = listOf(m), pinnedMessages = listOf(m))
        fun update(s: Screen, date: Int) = timeline.update(s, td("updateMessageEdited", "chat_id" to 1,
            "message_id" to 3, "edit_date" to date))
        val cleared = update(initial, 0)
        assertFalse(cleared.messages.single().edited)
        assertFalse(cleared.pinnedMessages.single().edited)
        assertTrue(update(cleared, 9).pinnedMessages.single().edited)
    }

    @Test fun onlyViewedMessagesAdvanceReadState() {
        auth("Ready"); chat(1, "5")
        client.receive(td("updateChatReadInbox", "chat_id" to 1, "unread_count" to 3))
        client.open(client.screen.chats.first())
        reply(wire.last(), td("messages", "messages" to JSONArray(listOf(msg(2), msg(1)))))
        client.receive(td("updateNewMessage", "message" to msg(3)))
        val page = client.screen.conversationId
        assertFalse(wire.any { it.type == "viewMessages" })
        client.viewed(1, page, 1, listOf(1L, 2L))
        val view = wire.last()
        assertEquals("viewMessages", view.type)
        assertEquals("[1,2]", view.getJSONArray("message_ids").toString())
        assertEquals("messageSourceChatHistory", view.getJSONObject("source").type)
        assertFalse(view.getBoolean("force_read"))
        client.receive(td("updateChatReadInbox", "chat_id" to 1, "unread_count" to 1))
        assertEquals(1, client.screen.chats.first().unread)
        client.viewed(1, page, 1, listOf(3L))
        client.receive(td("updateChatReadInbox", "chat_id" to 1, "unread_count" to 0))
        client.back()
        assertEquals(0, client.screen.chats.first().unread)
    }

    @Test fun staleViewsCannotClearManualUnread() {
        auth("Ready"); chat(1, "5")
        client.receive(td("updateChatIsMarkedAsUnread", "chat_id" to 1, "is_marked_as_unread" to true))
        val chat = client.screen.chats.first()
        client.open(chat)
        val old = client.screen.conversationId
        client.back(); client.open(chat)
        val page = client.screen.conversationId
        val count = wire.size
        client.viewed(1, old, 1, listOf(2L))
        client.viewed(2, page, 1, listOf(2L))
        client.viewed(1, page, 2, listOf(2L))
        client.viewed(1, page, 1, emptyList())
        assertEquals(count, wire.size)
        client.viewed(1, page, 1, listOf(2L))
        assertEquals("toggleChatIsMarkedAsUnread", wire.last().type)
        assertFalse(wire.last().getBoolean("is_marked_as_unread"))
    }

    @Test fun photoBubblesKeepOnlyOriginalCaptionAndMention() {
        val caption = td("formattedText", "text" to "😀 @test_user mail@example.com")
        val photo = td("messagePhoto", "caption" to caption)
        val msg = Timeline().message(msg(1).put("content", photo)).copy(attachment = Attachment(4, MediaKind.PHOTO, ""))
        val body = msg.bubbleContent()
        assertEquals(caption.getString("text"), body.text)
        assertEquals(MessageLink(3, 13, "@test_user"), body.links.single())
        assertEquals("", msg.copy(text = "[图片]").bubbleContent().text)
    }

    @Test fun commandsRespectUtf16CaptionsCodeAndUrls() {
        val text = "😀:/start /help@TestBot https://example.org/path /code /pre /hidden /bad/path /oops@"
        fun entity(token: String, kind: String) = td("textEntity", "offset" to text.indexOf(token),
            "length" to token.length, "type" to td("textEntityType$kind"))
        val entities = JSONArray().put(entity("/start", "BotCommand")).put(entity("/code", "BotCommand"))
            .put(entity("/code", "Code")).put(entity("/pre", "PreCode")).put(entity("/hidden", "TextUrl"))
        val content = td("messagePhoto", "caption" to td("formattedText", "text" to text, "entities" to entities))
        val body = "图片\n$text"
        val links = content.messageLinks(body)
        assertEquals(listOf("/start", "/help@TestBot", "https://example.org/path"), links.map { it.url })
        assertEquals(listOf("/start", "/help@TestBot"), links.filter { it.isCommand }.map { body.substring(it.start, it.end) })
    }

    private fun commands(name: String) = JSONArray().put(td("botCommand", "command" to name, "description" to "说明"))

    @Test fun privateCommandMenuAndTapsAreScopedAndPreserveDraft() {
        auth("Ready")
        client.receive(td("updateUser", "user" to td("user", "id" to 1, "type" to td("userTypeBot"))))
        val chat = Timeline().readChat(td("chat", "id" to 1, "title" to "bot", "type" to td("chatTypePrivate", "user_id" to 1)))
        client.open(chat)
        val stale = wire.last { it.type == "getUserFullInfo" }
        val previous = client.screen.conversationId
        client.open(chat)
        val info = td("userFullInfo", "bot_info" to td("botInfo", "commands" to commands("start")))
        reply(stale, info)
        assertTrue(client.screen.botCommands.isEmpty())
        reply(wire.last { it.type == "getUserFullInfo" }, info)
        assertEquals(listOf(BotCommand("/start", "说明")), client.screen.botCommands)
        val page = client.screen.conversationId
        val count = wire.size
        client.sendCommand(1, previous, 1, "/start")
        client.sendCommand(2, page, 1, "/start")
        client.sendCommand(1, page, 2, "/start")
        client.sendCommand(1, page, 1, "/start extra")
        assertEquals(count, wire.size)
        client.sendCommand(1, page, 1, "/start")
        assertEquals("sendMessage", wire.last().type)
        assertEquals("/start", wire.last().getJSONObject("input_message_content").getJSONObject("text").getString("text"))
        reply(wire.last(), msg(2))
        assertEquals(0L, client.screen.sentCount)
        fun update(id: Long) = client.receive(td("updateUserFullInfo", "user_id" to id,
            "user_full_info" to td("userFullInfo", "bot_info" to td("botInfo", "commands" to commands("help")))))
        update(2)
        assertEquals("/start", client.screen.botCommands.single().text)
        update(1)
        assertEquals("/help", client.screen.botCommands.single().text)
        client.back()
        assertTrue(client.screen.botCommands.isEmpty())
    }

    @Test fun groupCommandsUseBotHandlesAndRejectLateLookups() {
        auth("Ready")
        fun user(id: Int, name: String) = td("user", "id" to id, "usernames" to
            td("usernames", "active_usernames" to JSONArray().put(name)))
        client.receive(td("updateUser", "user" to user(7, "AlphaBot")))
        fun bot(id: Int) = td("botCommands", "bot_user_id" to id, "commands" to commands("help"))
        for (supergroup in listOf(false, true)) {
            val key = if (supergroup) "supergroup_id" else "basic_group_id"
            val kind = if (supergroup) "Supergroup" else "BasicGroup"
            client.open(Timeline().readChat(td("chat", "id" to -2, "title" to "group",
                "type" to td("chatType$kind", key to 42))))
            val query = wire.last { it.type == "get${kind}FullInfo" }
            assertEquals(42L, query.getLong(key))
            reply(query, td(if (supergroup) "supergroupFullInfo" else "basicGroupFullInfo",
                "bot_commands" to JSONArray().put(bot(7)).put(bot(8))))
            assertEquals("/help@AlphaBot", client.screen.botCommands.single().text)
            val lookup = wire.last()
            assertEquals("getUser", lookup.type)
            if (!supergroup) client.back()
            reply(lookup, user(8, "BetaBot"))
            if (!supergroup) assertTrue(client.screen.botCommands.isEmpty())
            else assertEquals(listOf("/help@AlphaBot", "/help@BetaBot"), client.screen.botCommands.map { it.text })
        }
    }

    @Test fun internalMentionsRespectEntitiesAndNavigation() {
        val entities = JSONArray().put(linkEntity(0, 3).put("type", td("textEntityTypeMentionName", "user_id" to 55)))
            .put(linkEntity(4, 5).put("type", td("textEntityTypeMention")))
        val content = td("messageText", "text" to td("formattedText", "text" to "Tom @user", "entities" to entities))
        val links = content.messageLinks("Tom @user")
        auth("Ready"); chat(1, "5"); client.open(client.screen.chats.first())
        client.openMention(1, links.first()); val first = wire.last()
        assertEquals(55L, first.getLong("user_id"))
        client.openMention(1, links.last()); val last = wire.last()
        assertEquals("user", last.getString("username"))
        reply(first, td("chat", "id" to 3, "title" to "stale"))
        assertEquals(1L, client.screen.selected?.id)
        reply(last, td("chat", "id" to 4, "title" to "target"))
        assertEquals(4L, client.screen.selected?.id)
    }

    @Test fun folderDragCrossesVariableWidthNeighboursInBothDirections() {
        val centers = listOf(30f, 110f, 180f, 240f)
        fun drop(x: Float) = folderDropIndex(1, x, 100, centers.size) { centers[it] }
        assertEquals(1, drop(60f))
        assertEquals(0, drop(29f))
        assertEquals(2, drop(81f))
        assertEquals(3, drop(170f))
        assertEquals(1, drop(60f))
    }

    @Test fun folderOrderIncludesMainAndNewFolders() {
        val folders = (0..3).map { ChatFolder(it, it.toString()) }
        assertEquals(listOf(2, 0, 1, 3), folders.inLocalOrder("2,9,0,1").map { it.id })
    }

    @Test fun privacyChangesKeepExplicitExceptions() {
        val exception = td("userPrivacySettingRuleRestrictUsers", "user_ids" to JSONArray().put(42))
        val rules = JSONArray().put(exception).put(td(privacyBases[1])).put(td(privacyBases[2]))
        val updated = rules.withPrivacyBase(privacyBases[0])
        assertEquals(2, updated.length()); assertSame(exception, updated.getJSONObject(0))
        assertEquals(privacyBases[0], updated.getJSONObject(1).type)
    }

    @Test fun chatHeaderTracksConnectionEvenBeforeAuthorizationAndOnReconnect() {
        fun state(name: String) = client.receive(td("updateConnectionState", "state" to td("connectionState$name")))
        assertEquals("连接中…", client.screen.connection.title)
        state("Updating")
        auth("Ready")
        assertEquals("刷新中…", client.screen.connection.title)
        state("Ready")
        assertNull(client.screen.connection.title)
        client.loadChats()
        assertEquals(Connection.READY, client.screen.connection)
        state("WaitingForNetwork"); assertEquals(Connection.WAITING, client.screen.connection)
        state("ConnectingToProxy"); assertEquals(Connection.PROXY, client.screen.connection)
        state("Connecting"); assertEquals(Connection.CONNECTING, client.screen.connection)
        state("Ready"); state("Unknown")
        assertNull(client.screen.connection.title)
    }

    @Test fun sparseDownloadsNeverUseTotalProgressAsReadableData() {
        val local = td("localFile", "path" to "/media", "download_offset" to 1024, "downloaded_prefix_size" to 512,
            "downloaded_size" to 7000)
        val file = td("file", "size" to 8192, "local" to local)
        assertNull(file.availableRange(0, 20))
        assertNull(file.availableRange(1536, 20))
        assertEquals(MediaRange("/media", 1536, 8192), file.availableRange(1200, 512))
        assertEquals(1300L, file.availableRange(1200, 100)?.end)
        local.put("is_downloading_completed", true)
        assertEquals(8192L, file.availableRange(0, 512)?.end)
    }

    @Test fun playbackFetchesRemainingMusicEvenAfterLeavingChat() {
        auth("Ready"); chat(1, "10")
        client.open(client.screen.chats.first())
        fun track(i: Int) = msg(i.toLong()).put("can_be_saved", true).put("content", td("messageAudio", "audio" to td("audio", "audio" to td("file", "id" to i))))
        client.receive(td("updateNewMessage", "message" to track(3)))
        val key = PlaybackKey(1, 1, 3, 3)
        client.playback(key)
        client.back()
        fun page(cursor: Long, next: Long, i: Int) {
            val query = wire.last { it.type == "searchChatMessages" && it.optJSONObject("filter")?.type == "searchMessagesFilterAudio" }
            assertEquals(cursor, query.getLong("from_message_id"))
            reply(query, td("foundChatMessages", "messages" to JSONArray().put(track(i)), "next_from_message_id" to next))
        }
        page(0, 2, 2); page(2, 0, 1)
        val docs = wire.last { it.optJSONObject("filter")?.type == "searchMessagesFilterDocument" }
        fun document(id: Long, name: String) = msg(id).put("can_be_saved", true).put("content",
            td("messageDocument", "document" to td("document", "file_name" to name, "document" to td("file", "id" to id))))
        reply(docs, td("foundChatMessages", "messages" to JSONArray().put(document(4, "music.mp3")).put(document(5, "text.pdf"))))
        assertEquals(listOf(1L, 2L, 3L, 4L), client.screen.audioQueue(key).map { it.id })
    }

    @Test fun backgroundQueueStaysBoundToSourceAcrossPagesUntilClosed() {
        auth("Ready"); chat(1, "10"); chat(2, "20")
        client.open(client.screen.chats.first { it.id == 1L })
        for (i in 1..3) {
            val audio = td("messageAudio", "audio" to td("audio", "audio" to td("file", "id" to i)))
            client.receive(td("updateNewMessage", "message" to msg(i.toLong()).put("content", audio).put("can_be_saved", true)))
        }
        val first = PlaybackKey(1, 1, 1, 1)
        client.playback(first)
        client.back()
        client.showPanel(Panel.SETTINGS)
        assertEquals(3, client.screen.audioQueue(first).size)
        client.showPanel(Panel.CHATS)
        client.open(client.screen.chats.first { it.id == 2L })
        val next = first.copy(message = 2, fileId = 2)
        assertEquals(next, client.screen.audioStep(first, 1, false))
        assertFalse(next.copy(chat = 2).valid(client.screen))
        client.playback(next)
        assertEquals(next, client.screen.activePlayback)
        client.receive(td("updateDeleteMessages", "chat_id" to 1L, "message_ids" to JSONArray().put(3)))
        assertNull(client.screen.audioStep(next, 1, false))
        client.jumpToPlayback(first)
        assertEquals(2L, client.screen.selected?.id)
        client.jumpToPlayback(next)
        assertEquals(1L, client.screen.selected?.id)
        val history = wire.last { it.type == "getChatHistory" }
        assertEquals(2L, history.getLong("from_message_id"))
        reply(history, td("messages", "messages" to JSONArray().put(msg(2))))
        assertEquals(2L, client.screen.jumpTarget)
        assertEquals(next, client.screen.activePlayback)
        client.playback(null)
        assertFalse(next.valid(client.screen))
        assertTrue(client.screen.playbackQueue.isEmpty())
    }

    @Test fun activePlaybackSurvivesLeavingChatButNotDeletion() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.first())
        val video = td("messageVideo", "video" to td("video", "video" to td("file", "id" to 10)))
        client.receive(td("updateNewMessage", "message" to msg(3).put("content", video).put("can_be_saved", true)))
        val key = PlaybackKey(1, 1, 3, 10)
        assertTrue(key.valid(client.screen))
        client.playback(key)
        val pending = kotlinx.coroutines.CompletableDeferred<MediaRange?>()
        client.mediaRange(key, 0, 65536, pending)
        val query = wire.last()
        client.back()
        reply(query, td("file", "id" to 10, "size" to 65536, "local" to td("localFile", "path" to "/media", "is_downloading_completed" to true)))
        assertEquals(MediaRange("/media", 65536, 65536), kotlinx.coroutines.runBlocking { pending.await() })
        assertTrue(key.valid(client.screen))
        client.receive(td("updateDeleteMessages", "chat_id" to 1L, "message_ids" to JSONArray().put(3)))
        assertFalse(key.valid(client.screen))
    }

    @Test fun streamWaitsForReconnectAndStopsOnAccountSwitch() = kotlinx.coroutines.runBlocking {
        val key = PlaybackKey(1, 1, 3, 10)
        val state = kotlinx.coroutines.flow.MutableStateFlow(Screen(auth = Auth.READY, activePlayback = key, connection = Connection.WAITING))
        val range = MediaRange("/media", 1024, 4096)
        var attempts = 0
        val read = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            readMediaRange(state, key) { if (++attempts == 1) null else range }
        }
        assertFalse(read.isCompleted)
        state.value = state.value.copy(connection = Connection.READY)
        assertEquals(range, kotlinx.coroutines.withTimeout(2000) { read.await() })
        assertEquals(2, attempts)
        state.value = state.value.copy(connection = Connection.CONNECTING)
        val stopped = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            readMediaRange(state, key) { attempts++; null }
        }
        state.value = Screen(account = 2, auth = Auth.READY)
        assertNull(kotlinx.coroutines.withTimeout(2000) { stopped.await() })
        assertEquals(3, attempts)
    }

    @Test fun mediaSeekRequestsBoundedBytesAndRejectsStaleReplies() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.first())
        val audio = td("messageAudio", "audio" to td("audio", "audio" to td("file", "id" to 10)))
        client.receive(td("updateNewMessage", "message" to msg(3).put("content", audio).put("can_be_saved", true)))
        val key = PlaybackKey(1, 1, 3, 10)
        val pending = kotlinx.coroutines.CompletableDeferred<MediaRange?>()
        client.mediaRange(key, 4000000000L, 65536, pending)
        val query = wire.last()
        assertEquals("downloadFile", query.type)
        assertEquals(4000000000L, query.getLong("offset"))
        assertEquals(65536, query.getInt("limit"))
        client.back()
        reply(query, td("file", "id" to 10, "size" to 4100000000L, "local" to td("localFile", "path" to "/media", "is_downloading_completed" to true)))
        assertTrue(pending.isCompleted)
        assertNull(kotlinx.coroutines.runBlocking { pending.await() })
    }

    @Test fun videoDimensionsFollowOrientationAndRoundNotes() {
        val item = Attachment(1, MediaKind.VIDEO, "", width = 1920, height = 1080)
        assertEquals(336 to 189, item.videoSize(400, false))
        assertEquals(214 to 380, item.copy(width = 1080, height = 1920).videoSize(400, false))
        assertEquals(240 to 240, item.copy(roundVideo = true).videoSize(400, false))
    }

    @Test fun attachmentFrameDependsOnRealCaptionNotPreviewOrFileName() {
        val file = Timeline().message(msg(1).put("can_be_saved", true).put("content",
            td("messageDocument", "document" to td("document", "file_name" to "report.pdf",
                "document" to td("file", "id" to 7)))))
        assertTrue(file.bubbleContent().isBareAttachment())
        assertTrue(file.copy(text = file.text + "\n  ").bubbleContent().isBareAttachment())
        assertFalse(file.copy(text = file.text + "\n说明").bubbleContent().isBareAttachment())
        assertFalse(file.copy(text = "", attachment = null).isBareAttachment())
    }

    @Test fun documentsShareOneConversationRowAcrossPagesAndProgressChanges() {
        fun doc(id: Long, album: String) = Timeline().message(msg(id).put("can_be_saved", true)
            .put("media_album_id", album).put("content", td("messageDocument", "document" to
                td("document", "file_name" to "$id.pdf", "document" to td("file", "id" to id)))))
        val a = doc(1, "9223372036854775806")
        val b = doc(2, "9223372036854775806")
        val page = listOf(b, doc(3, "7"), doc(4, "0"), doc(5, "0"))
        assertEquals(4, page.conversationRows().size)
        val rows = (listOf(a) + page).conversationRows()
        assertEquals(4, rows.size)
        assertEquals(listOf(1L, 2L), rows.first().map { it.id })
        assertEquals(0, rows.indexOfFirst { row -> row.any { it.id == b.id } })
        val changed = b.copy(attachment = b.attachment!!.copy(downloading = true))
        assertEquals(listOf(a, changed), listOf(a, changed).conversationRows().single())
        assertEquals(2, listOf(a, b.copy(outgoing = !a.outgoing)).conversationRows().size)
        assertEquals(3, listOf(a, page[1], b).conversationRows().size)
    }

    @Test fun videoCaptionAndAlbumFollowTelegramMetadataOnly() {
        fun video(id: Long, album: String) = Timeline().message(msg(id).put("can_be_saved", true)
            .put("media_album_id", album).put("content", td("messageVideo", "show_caption_above_media" to true,
                "video" to td("video", "video" to td("file", "id" to 5)),
                "caption" to td("formattedText", "text" to "第 1 行\n第 2 行"))))
        val album = "9223372036854775806"
        val first = video(1, album)
        assertTrue(first.captionAbove)
        assertEquals("第 1 行\n第 2 行", first.bubbleContent().text)
        assertTrue(first.sameAlbum(video(2, album)))
        assertFalse(first.sameAlbum(video(3, "7")))
        assertFalse(video(4, "0").sameAlbum(video(5, "0")))
        assertFalse(first.sameAlbum(Timeline().message(msg(6))))
    }

    @Test fun videoNotesAnimationsAndVoicePlayback() {
        val file = td("file", "id" to 5)
        val video = td("messageVideoNote", "video_note" to td("videoNote", "video" to file))
        assertEquals(5, video.attachment()?.fileId)
        val gif = td("messageAnimation", "animation" to td("animation", "animation" to file, "mime_type" to "video/mp4"))
        assertEquals(MediaKind.VIDEO, gif.attachment()?.kind)
        val voice = Message(3, "", false, 1, shareable = true, attachment = Attachment(5, MediaKind.VOICE, ""))
        val screen = Screen(auth = Auth.READY, selected = Chat(7, "", "", 0, 0), messages = listOf(voice))
        assertEquals(5, screen.playableMedia(1, 7, 3)?.fileId)
        assertNull(screen.playableMedia(2, 7, 3))
        assertNull(screen.copy(messages = listOf(voice.copy(shareable = false))).playableMedia(1, 7, 3))
    }

    @Test fun audioQueueChecksSourceAndSkipsOtherMedia() {
        fun song(id: Long, kind: MediaKind = MediaKind.AUDIO) = Message(id, "", false, 1,
            shareable = true, attachment = Attachment(id.toInt(), kind, ""))
        val screen = Screen(auth = Auth.READY, selected = Chat(7, "", "", 0, 0), messages = listOf(
            song(1), song(2, MediaKind.VOICE), song(3, MediaKind.VIDEO), song(4).copy(shareable = false),
            song(5).copy(selfDestruct = true), song(6)))
        val key = PlaybackKey(1, 7, 1, 1)
        val last = PlaybackKey(1, 7, 6, 6)
        assertEquals(last, screen.audioStep(key, 1, false))
        assertEquals(key, screen.audioStep(last, -1, false))
        assertNull(screen.audioStep(last, 1, false))
        assertEquals(key, screen.audioStep(last, 1, true))
        assertNull(screen.audioStep(key.copy(account = 2), 1, true))
        assertNull(screen.audioStep(key.copy(fileId = 2), 1, true))
    }

    @Test fun swipeVisuals() {
        fun clip(id: Long, kind: MediaKind = MediaKind.VIDEO) =
            Message(id, "", false, 1, shareable = true, attachment = Attachment(id.toInt(), kind, ""))
        val screen = Screen(auth = Auth.READY, selected = Chat(7, "", "", 0, 0), messages = listOf(
            clip(1, MediaKind.PHOTO), clip(2).copy(shareable = false), clip(3).copy(attachment = null),
            clip(4), clip(5).copy(attachment = Attachment(5, MediaKind.AUDIO, "")), clip(6, MediaKind.PHOTO)))
        val key = PlaybackKey(1, 7, 4, 4)
        assertEquals(clip(6, MediaKind.PHOTO), screen.adjacentVisual(key, true))
        assertEquals(clip(1, MediaKind.PHOTO), screen.adjacentVisual(key, false))
        assertNull(screen.adjacentVisual(key.copy(account = 2), false))
        assertNull(screen.adjacentVisual(key.copy(fileId = 9), true))
        assertNull(screen.adjacentVisual(PlaybackKey(1, 7, 6, 6), true))
        assertNull(screen.adjacentVisual(PlaybackKey(1, 7, 1, 1), false))
        assertEquals(4, screen.viewableMedia(1, 7, 4)?.fileId)
        assertEquals(1, screen.viewableMedia(1, 7, 1)?.fileId)
        assertNull(screen.viewableMedia(1, 7, 5))
        assertFalse(PlaybackKey(1, 7, 1, 1).valid(screen))
        assertTrue(PlaybackKey(1, 7, 4, 4).validVisual(screen))
    }

    @Test fun audioDocumentsAndMusicAreVisible() {
        val audio = td("messageAudio", "audio" to td("audio", "title" to "Song", "performer" to "Artist",
            "album_cover_thumbnail" to td("thumbnail", "file" to td("file", "id" to 18)),
            "audio" to td("file", "id" to 19, "size" to 12345)))
        assertEquals("Artist — Song", audio.attachment()?.name)
        assertEquals(18, audio.attachment()?.previewId)
        assertEquals(12345L, audio.attachment()?.bytes)
        for (name in listOf("song.MP3", "a.flac", "b.m4a")) {
            val doc = td("messageDocument", "document" to td("document", "file_name" to name,
                "document" to td("file", "id" to 88)))
            val result = Timeline().message(msg(2).put("content", doc).put("can_be_saved", true))
            assertEquals(MediaKind.AUDIO, result.attachment?.kind)
            assertEquals("[音频] $name", result.text)
        }
    }

    @Test fun cacheLimitIsGlobalOptInAndThrottled() {
        client.configure(2)
        auth("Ready")
        assertEquals(listOf(5, 10, 15, 0), CACHE_LIMITS)
        client.otherCache = { 3L shl 30 }
        client.trimCache()
        assertFalse(wire.any { it.type == "optimizeStorage" })
        client.cacheLimit(10)
        client.trimCache()
        val query = wire.single { it.type == "optimizeStorage" }
        assertEquals(7L shl 30, query.getLong("size"))
        assertEquals(300, query.getInt("immunity_delay"))
        reply(query, td("storageStatistics", "size" to 1024))
        client.trimCache()
        client.cacheLimit(0)
        client.trimCache()
        assertEquals(1, wire.count { it.type == "optimizeStorage" })
    }

    private fun linkEntity(offset: Int, length: Int, target: String? = null) = td("textEntity",
        "offset" to offset, "length" to length, "type" to if (target == null) td("textEntityTypeUrl")
            else td("textEntityTypeTextUrl", "url" to target))

    @Test fun messageLinksUseUtf16AndOffsetPhotoCaption() {
        val caption = td("formattedText", "text" to "😀查看 t.me/test", "entities" to JSONArray()
            .put(linkEntity(2, 2, "https://example.org/a")).put(linkEntity(5, 9)))
        val raw = msg(1).put("content", td("messagePhoto", "caption" to caption))
        val photo = Timeline().message(raw)
        assertEquals("[图片]\n😀查看 t.me/test", photo.text)
        assertEquals(listOf(MessageLink(7, 9, "https://example.org/a", true),
            MessageLink(10, 19, "https://t.me/test")), photo.links)
        assertTrue(Timeline().message(raw.put("self_destruct_type", td("messageSelfDestructTypeImmediately")), true).links.isEmpty())
    }

    @Test fun messageLinksReplaceHiddenTargetsOnEditAndClearOnPlainText() {
        val timeline = Timeline()
        fun content(url: String) = td("messageText", "text" to td("formattedText", "text" to "example.org",
            "entities" to JSONArray().put(linkEntity(0, 11, url))))
        val initial = timeline.message(msg(1).put("content", content("https://one.org")))
        assertEquals(MessageLink(0, 11, "https://one.org", true), initial.links.single())
        fun edit(screen: Screen, value: JSONObject) = timeline.update(screen, td("updateMessageContent",
            "chat_id" to 1, "message_id" to 1, "new_content" to value))
        val screen = Screen(selected = Chat(1, "", "", 0, 0), messages = listOf(initial))
        val edited = edit(screen, content("https://two.org"))
        assertEquals("https://two.org", edited.messages.single().links.single().url)
        assertTrue(edit(edited, msg(1).getJSONObject("content")).messages.single().links.isEmpty())
    }

    @Test fun messageLinksDetectWebAndTelegramWithoutEntities() {
        val text = "看 http://example.org/a?b=1，www.example.com 和 t.me/+abc。"
        val content = td("messageText", "text" to td("formattedText", "text" to text))
        val links = content.messageLinks(text)
        assertEquals(listOf("http://example.org/a?b=1", "https://www.example.com", "https://t.me/+abc"), links.map { it.url })
        assertEquals("t.me/+abc", text.substring(links.last().start, links.last().end))
    }

    @Test fun messageLinksRejectUnsafeTargetsAndInvalidRanges() {
        for (target in listOf("javascript:alert(1)", "intent://example.org", "file:///tmp/x", "content://example.org",
            "https://example.org@evil.org", "https://bad host", "https://example.org/\u202eabc", "")) {
            val content = td("messageText", "text" to td("formattedText", "text" to "example.org",
                "entities" to JSONArray().put(linkEntity(0, 11, target))))
            assertTrue(target, content.messageLinks("example.org").isEmpty())
        }
        val entities = JSONArray().put(linkEntity(-1, 2)).put(linkEntity(1, Int.MAX_VALUE))
            .put(linkEntity(0, 1, "https://example.org")).put(linkEntity(2, 0))
        val content = td("messageText", "text" to td("formattedText", "text" to "😀a", "entities" to entities))
        assertTrue(content.messageLinks("😀a").isEmpty())
    }

    @Test fun accountMenuUsesOnlySelfAndFindsAvailableDatabase() {
        val saved = mutableListOf<AccountInfo>()
        client.configure(2)
        client.identity = { saved.add(it) }
        auth("Ready")
        val user = td("user", "id" to 18, "first_name" to "测试", "phone_number" to "12345678",
            "profile_photo" to td("profilePhoto", "minithumbnail" to td("minithumbnail", "data" to "AQI=")))
        reply(wire.first { it.type == "getMe" }, user)
        val me = AccountInfo(2, "测试", "+12345678", "AQI=")
        assertEquals(me, saved.single())
        client.receive(td("updateUser", "user" to td("user", "id" to 19, "first_name" to "其他")))
        assertEquals(1, saved.size)
        assertEquals(1, saved.freeAccount(2))
        assertEquals(3, saved.freeAccount(1))
        assertNull(listOf(me, me.copy(slot = 3)).freeAccount(1))
    }

    @Test fun dialCodeSelectionAndInternationalPaste() {
        val countries = listOf("86;CN;China", "852;HK;Hong Kong", "1;CA;Canada", "1;US;USA", "1242;BS;Bahamas")
            .map { DialCountry.parse(it) }
        assertEquals("CN", countries.forCode("86", "US")?.iso)
        assertEquals("HK", countries.forCode("852", "CN")?.iso)
        assertNull(countries.forCode("85", "CN"))
        assertNull(countries.forCode("", "CN"))
        assertEquals("CA", countries.forCode("1", "CA")?.iso)
        assertEquals("US", countries.forCode("1", "CN")?.iso)
        assertEquals(countries.last() to "5550100", countries.splitPhone("+1 (242) 555-0100", "US"))
        assertEquals(countries.first() to "13800000000", countries.splitPhone("+86 138 0000 0000", "US"))
        assertNull(countries.splitPhone("+999123456", "US"))
    }

    @Test fun countrySearchAndPhoneEntry() {
        val country = DialCountry.parse("86;CN;China;XXX XXXX XXXX")
        assertTrue(country.matches("+86")); assertTrue(country.matches("china"))
        assertEquals("+8613800000000", phoneNumber(country.code, "138 0000 0000"))
        assertEquals("+12025550123", phoneNumber(country.code, "+1 (202) 555-0123"))
        assertNull(phoneNumber("86", "12+345"))
        assertNull(phoneNumber("86", "123456789012345"))
    }

    @Test fun reconnectTracksRouteNotJustType() {
        val wifi = Link(1L, "WiFi")
        assertNotEquals(wifi, Link(2L, "WiFi"))
        assertEquals("networkTypeNone", Link(null, "None").query().getJSONObject("type").type)
        assertEquals("networkTypeWiFi", wifi.query().getJSONObject("type").type)
    }

    @Test fun foregroundReminderSkipsOpenChatAndSilentUpdates() {
        val event = td("updateNotificationGroup", "chat_id" to 9L, "added_notifications" to
            JSONArray().put(td("notification", "type" to td("notificationTypeNewMessage"))))
        assertTrue(event.shouldRemind(null))
        assertFalse(event.shouldRemind(9L))
        assertFalse(event.put("notification_settings_chat_id", 0).put("notification_sound_id", 0).shouldRemind(null))
        assertFalse(td("updateCall").shouldRemind(null))
    }

    @Test fun inboxCounterFollowsServer() {
        auth("Ready"); chat(1, "1")
        for (count in listOf(3, 0)) {
            client.receive(td("updateChatReadInbox", "chat_id" to 1L, "unread_count" to count))
            assertEquals(count, client.screen.chats.single().unread)
        }
    }

    @Test fun albumsUseOneRequestAndKeepOrderAndCaption() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.first())
        val s = client.screen
        val photo = OutgoingFile(MediaKind.PHOTO, "/photo")
        val video = OutgoingFile(MediaKind.VIDEO, "/video")
        val count = wire.size
        client.sendFiles(s.account, s.conversationId, 1, List(11) { photo }, "")
        client.sendFiles(s.account, s.conversationId, 1, listOf(photo, video.copy(kind = MediaKind.AUDIO)), "")
        client.sendFiles(s.account, s.conversationId + 1, 1, listOf(photo, video), "")
        assertEquals(count, wire.size)
        client.sendFiles(s.account, s.conversationId, 1, listOf(photo, video), "hello")
        assertEquals(count + 1, wire.size)
        assertEquals("sendMessageAlbum", wire.last().type)
        val items = wire.last().getJSONArray("input_message_contents")
        assertEquals("inputMessagePhoto", items.getJSONObject(0).type)
        assertEquals("hello", items.getJSONObject(0).getJSONObject("caption").getString("text"))
        assertEquals("inputMessageVideo", items.getJSONObject(1).type)
        assertFalse(items.getJSONObject(1).has("caption"))
        reply(wire.last(), td("messages", "messages" to JSONArray().put(msg(1).put("media_album_id", "8"))
            .put(msg(2).put("media_album_id", "8"))))
        assertEquals(2, client.screen.messages.conversationRows().single().size)
        assertFalse(client.screen.sending)
    }

    @Test fun albumGeometryFitsAndDoesNotOverlap() {
        for (count in 2..10) for (width in listOf(60, 100, 180)) {
            val files = List(count) { Attachment(it, MediaKind.PHOTO, "", width = width, height = 100) }
            val tiles = albumTiles(files, 313, 2)
            assertEquals(count, tiles.size)
            assertEquals(313, tiles.maxOf { it.x + it.width })
            tiles.forEachIndexed { i, a ->
                assertTrue(a.width > 0 && a.height > 0 && a.x >= 0 && a.y >= 0)
                for (b in tiles.take(i)) assertTrue(a.x >= b.x + b.width + 2 || a.y >= b.y + b.height + 2)
            }
        }
    }

    @Test fun savedGifUsesPreviewForDisplayAndOriginalForSending() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.first())
        client.loadSavedGifs()
        assertEquals("getSavedAnimations", wire.last().type)
        val gif = td("animation", "animation" to td("file", "id" to 31), "duration" to 3,
            "thumbnail" to td("thumbnail", "file" to td("file", "id" to 32)))
        reply(wire.last(), td("animations", "animations" to JSONArray().put(gif).put(gif)))
        val saved = client.screen.savedGifs.single()
        assertEquals(32, saved.thumbnail)
        val count = wire.size
        client.sendGif(1, saved.copy(fileId = 99))
        assertEquals(count, wire.size)
        client.sendGif(1, saved)
        val body = wire.last().getJSONObject("input_message_content")
        assertEquals("inputMessageAnimation", body.type)
        assertEquals(31, body.getJSONObject("animation").getJSONObject("animation").getInt("id"))
    }

    @Test fun mediaUsesNestedInputsAndPreservesTextDraft() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.first())
        for ((kind, key) in listOf(MediaKind.PHOTO to "photo", MediaKind.VIDEO to "video",
            MediaKind.AUDIO to "audio", MediaKind.DOCUMENT to "document", MediaKind.VOICE to "voice_note")) {
            client.sendFiles(client.screen.account, client.screen.conversationId, 1, listOf(OutgoingFile(kind, "/example", 320, 240, 5)), "")
            val body = wire.last().getJSONObject("input_message_content")
            assertEquals("inputFileLocal", body.getJSONObject(key).getJSONObject(key).type)
            reply(wire.last(), msg(2))
        }
        client.loadStickers()
        reply(wire.last(), td("stickers", "stickers" to JSONArray().put(td("sticker", "sticker" to td("file", "id" to 22)))))
        client.sendSticker(1, client.screen.stickers.single())
        assertEquals(22, wire.last().getJSONObject("input_message_content").getJSONObject("sticker").getJSONObject("sticker").getInt("id"))
        assertEquals(0L, client.screen.sentCount)
        client.back()
        val count = wire.size
        client.sendFiles(client.screen.account, client.screen.conversationId, 1, listOf(OutgoingFile(MediaKind.PHOTO, "/example")), "")
        assertEquals(count, wire.size)
    }

    @Test fun downloadUsesLargestPhotoAndRespectsProtectedMessages() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.first())
        fun size(n: Int) = td("photoSize", "width" to n, "height" to n, "photo" to td("file", "id" to n))
        val photo = td("messagePhoto", "photo" to td("photo", "sizes" to JSONArray().put(size(50)).put(size(5))))
        for (id in 1L..2L) client.receive(td("updateNewMessage", "message" to msg(id)
            .put("content", photo).put("can_be_saved", id == 1L)))
        val protected = client.screen.messages.last()
        assertFalse(protected.shareable)
        assertEquals(50, protected.attachment?.fileId)
        assertEquals(0, protected.attachment?.previewId)
        assertTrue(protected.attachment!!.spoiler)
        assertEquals(50, client.screen.messages.first().attachment?.fileId)
        client.download(50)
        assertEquals("downloadFile", wire.last().type)
        client.receive(td("updateFile", "file" to td("file", "id" to 50, "local" to td("localFile", "is_downloading_active" to true))))
        assertTrue(client.screen.messages.first().attachment!!.downloading)
        reply(wire.last(), td("file", "id" to 50, "local" to td("localFile", "is_downloading_completed" to true, "path" to "/photo")))
        assertEquals("/photo", client.screen.messages.first().attachment?.path)
    }

    @Test fun albumCanBeSelectedAndToggledOneTileAtATime() {
        val album = listOf(3L, 4L)
        val both = emptySet<Long>().toggleMessages(album)
        assertEquals(setOf(3L, 4L), both)
        val partial = both.toggleMessages(listOf(3L))
        assertEquals(setOf(4L), partial)
        assertEquals(both, partial.toggleMessages(album))
        assertTrue(both.toggleMessages(album).isEmpty())
    }

    @Test fun togglingAlbumKeepsOtherBubblesSelected() {
        val album = listOf(10L, 11L, 12L)
        val other = setOf(9L)
        val all = other.toggleMessages(album)
        assertEquals(setOf(9L, 10L, 11L, 12L), all)
        val partial = all.toggleMessages(listOf(11L))
        assertEquals(setOf(9L, 10L, 12L), partial)
        assertEquals(all, partial.toggleMessages(album))
        assertEquals(other, all.toggleMessages(album))
    }

    @Test fun pendingForwardOnlySendsAfterConfirmationAndChecksCopyPermission() {
        auth("Ready"); chat(1, "10"); chat(2, "5"); chat(3, "4"); client.open(client.screen.chats.first())
        for (id in 4L..5L) client.receive(td("updateNewMessage", "message" to msg(id).put("can_be_saved", true)))
        client.prepareForward(client.screen.account, client.screen.conversationId, listOf(5, 4), 2)
        val draft = client.screen.forwarding!!
        assertEquals(2L, client.screen.selected!!.id)
        assertEquals(listOf(4L, 5L), draft.items.map { it.id })
        val changed = draft.copy(items = draft.items.take(1), copy = true, removeCaption = true)
        client.changeForward(draft, changed, 3)
        assertEquals(3L, client.screen.selected!!.id)
        client.sendForward(draft, "") { fail() }
        client.sendForward(changed, "") { fail() }
        reply(wire.last(), td("messageProperties", "can_be_forwarded" to true))
        assertFalse(client.screen.sending)
        assertTrue(wire.none { it.type == "forwardMessages" })
        client.sendForward(changed, "") { fail() }
        reply(wire.last(), td("messageProperties", "can_be_forwarded" to true, "can_be_copied" to true))
        val sent = wire.last()
        assertEquals("forwardMessages", sent.type)
        assertEquals(3L, sent.getLong("chat_id"))
        assertTrue(sent.getBoolean("send_copy") && sent.getBoolean("remove_caption"))
        assertEquals("[4]", sent.getJSONArray("message_ids").toString())
        reply(sent, td("messages", "messages" to JSONArray().put(msg(10, 3))))
        assertNull(client.screen.forwarding)
    }

    @Test fun forwardWithinSameChatKeepsHistoryAndRetriesOnlyMissingMessages() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.first())
        for (id in 4L..5L) client.receive(td("updateNewMessage", "message" to msg(id).put("can_be_saved", true)))
        val page = client.screen.conversationId
        client.prepareForward(client.screen.account, page, listOf(4, 5), 1)
        assertEquals(page, client.screen.conversationId)
        val draft = client.screen.forwarding!!
        var accepted = false
        client.sendForward(draft, "comment") { accepted = true }
        wire.takeLast(2).forEach { reply(it, td("messageProperties", "can_be_forwarded" to true)) }
        assertEquals("sendMessage", wire.last().type)
        reply(wire.last(), msg(6))
        assertTrue(accepted)
        assertEquals("forwardMessages", wire.last().type)
        val forwards = wire.takeLast(2)
        assertEquals(listOf("[4]", "[5]"), forwards.map { it.getJSONArray("message_ids").toString() })
        reply(forwards.last(), td("messages", "messages" to JSONArray().put(JSONObject.NULL)))
        assertTrue(client.screen.sending)
        reply(forwards.first(), td("messages", "messages" to JSONArray().put(msg(7))))
        assertEquals(listOf(5L), client.screen.forwarding!!.items.map { it.id })
        assertFalse(client.screen.sending)
    }

    @Test fun forwardByBubblePreservesAlbumsAndRetriesOnlyMissingTiles() {
        auth("Ready"); chat(1, "10"); chat(2, "5"); chat(3, "4"); client.open(client.screen.chats.first())
        val ids = (4L..8L).toList()
        for (id in ids) client.receive(td("updateNewMessage", "message" to msg(id).put("can_be_saved", true)
            .put("media_album_id", if (id == 8L) 0L else id / 2)))
        fun grant() = wire.takeLast(ids.size).forEach { reply(it, td("messageProperties", "can_be_forwarded" to true)) }
        val expected = listOf("[4,5]", "[6,7]", "[8]")
        val page = client.screen.conversationId
        client.forwardToMany(1, page, ids.reversed(), setOf(2, 3))
        grant()
        assertEquals(expected + expected, wire.filter { it.type == "forwardMessages" }.map { it.getJSONArray("message_ids").toString() })
        client.prepareForward(client.screen.account, page, ids.reversed(), 2)
        client.sendForward(client.screen.forwarding!!, "") { fail() }
        grant()
        val sent = wire.takeLast(3)
        assertEquals(expected, sent.map { it.getJSONArray("message_ids").toString() })
        reply(sent[2], td("messages", "messages" to JSONArray().put(msg(18, 2))))
        reply(sent[0], td("messages", "messages" to JSONArray().put(msg(14, 2)).put(JSONObject.NULL)))
        reply(sent[1], td("messages", "messages" to JSONArray().put(msg(16, 2)).put(msg(17, 2))))
        assertEquals(listOf(5L), client.screen.forwarding!!.items.map { it.id })
    }

    @Test fun cancelledForwardCannotBeSubmitted() {
        auth("Ready"); chat(1, "10"); chat(2, "5"); client.open(client.screen.chats.first())
        client.receive(td("updateNewMessage", "message" to msg(4).put("can_be_saved", true)))
        client.prepareForward(client.screen.account, client.screen.conversationId, listOf(4), 2)
        val draft = client.screen.forwarding!!
        client.changeForward(draft, null, 2)
        val before = wire.size
        client.sendForward(draft, "comment") { fail() }
        assertEquals(before, wire.size)
        assertNull(client.screen.forwarding)
    }

    @Test fun multiForwardChecksOncePerMessageAndPreservesPartialFailure() {
        auth("Ready"); chat(1, "10"); chat(2, "5"); chat(3, "4"); client.open(client.screen.chats.first())
        for (id in 4L..5L) client.receive(td("updateNewMessage", "message" to msg(id).put("can_be_saved", true)))
        val start = wire.size
        fun send(vararg targets: Long) = client.forwardToMany(1, client.screen.conversationId, listOf(5, 4, 5), targets.toSet())
        send(); send(1); send(2, 99)
        assertEquals(start, wire.size)
        send(2, 3)
        assertEquals(start + 2, wire.size)
        wire.takeLast(2).forEach { reply(it, td("messageProperties", "can_be_forwarded" to true)) }
        val sent = wire.takeLast(4)
        assertEquals(listOf(2L, 2L, 3L, 3L), sent.map { it.getLong("chat_id") })
        assertTrue(sent.all { it.type == "forwardMessages" })
        assertEquals(listOf("[4]", "[5]", "[4]", "[5]"), sent.map { it.getJSONArray("message_ids").toString() })
        reply(sent.first(), td("messages", "messages" to JSONArray().put(JSONObject.NULL)))
        sent.drop(1).forEach { reply(it, td("messages", "messages" to JSONArray().put(msg(5)))) }
        assertEquals("转发失败", client.screen.error)
    }

    @Test fun batchRequiresEveryPermissionAndCurrentConversation() {
        auth("Ready"); chat(1, "10"); chat(2, "5"); client.open(client.screen.chats.first())
        for (id in 3L..4L) client.receive(td("updateNewMessage", "message" to msg(id).put("can_be_saved", true)))
        val page = client.screen.conversationId
        fun forward() = client.selectedAction(1, page, listOf(4, 3, 4), 2)
        fun grant(allowed: Boolean) = td("messageProperties", "can_be_forwarded" to allowed)
        forward()
        wire.takeLast(2).forEachIndexed { i, q -> reply(q, grant(i == 0)) }
        assertTrue(wire.none { it.type == "forwardMessages" })
        forward()
        wire.takeLast(2).reversed().forEach { reply(it, grant(true)) }
        assertEquals(listOf("[3]", "[4]"), wire.takeLast(2).map { it.getJSONArray("message_ids").toString() })
        forward()
        val requests = wire.takeLast(2)
        client.back()
        requests.forEach { reply(it, grant(true)) }
        assertEquals(2, wire.count { it.type == "forwardMessages" })
    }

    @Test fun pollRejectsClosedDuplicateAndInvalidChoices() {
        auth("Ready"); chat(1, "10"); client.open(client.screen.chats.first())
        val options = JSONArray().put(td("pollOption")).put(td("pollOption"))
        val poll = td("poll", "id" to "123", "options" to options)
        client.receive(td("updateNewMessage", "message" to msg(3).put("content", td("messagePoll", "poll" to poll))))
        val ballot = client.screen.messages.last().poll!!
        assertFalse(ballot.accepts(listOf(0, 1)))
        assertFalse(ballot.copy(multiple = true).accepts(listOf(1, 1)))
        assertFalse(ballot.copy(enabled = false).accepts(listOf(1)))
        assertFalse(ballot.accepts(listOf(2)))
        client.vote(1, 3, ballot, listOf(1))
        assertEquals("setPollAnswer", wire.last().type)
        assertEquals("[1]", wire.last().getJSONArray("option_ids").toString())
    }

    @Test fun messageActionsCheckPermissionsAndIgnoreLateApproval() {
        auth("Ready"); chat(1, "10"); chat(2, "5"); client.open(client.screen.chats.first())
        client.receive(td("updateNewMessage", "message" to msg(4).put("is_outgoing", true)))
        fun allow(key: String) = reply(wire.last(), td("messageProperties", key to true))
        client.reply(1, 4, "ok"); allow("can_be_replied")
        assertEquals(4L, wire.last().getJSONObject("reply_to").getLong("message_id"))
        client.edit(1, 4, "changed"); allow("can_be_edited")
        assertEquals("editMessageText", wire.last().type)
        client.forward(1, 4, 2); allow("can_be_forwarded")
        assertEquals(2L, wire.last().getLong("chat_id"))
        client.delete(1, 4); allow("can_be_deleted_for_all_users")
        assertEquals("getMessageProperties", wire.last().type)
        client.delete(1, 4); allow("can_be_deleted_only_for_self")
        assertFalse(wire.last().getBoolean("revoke"))
        client.delete(1, 4); val pending = wire.last(); client.back()
        reply(pending, td("messageProperties", "can_be_deleted_only_for_self" to true))
        assertEquals("closeChat", wire.last().type)
    }

    @Test fun onlyConfirmedLeaveReturnsToChats() {
        auth("Ready")
        client.showPanel(Panel.SEARCH)
        val group = Chat(-10, "group", "", 0, 0, ChatKind.GROUP)
        client.open(group)
        client.membership(-10, false)
        reply(wire.last(), td("error", "code" to 400, "message" to "FAILED"))
        assertEquals(-10L, client.screen.selected?.id)
        client.membership(-10, false)
        val late = wire.last()
        client.back(); client.open(group)
        reply(late, td("ok"))
        assertEquals(-10L, client.screen.selected?.id)
        client.membership(-10, false)
        reply(wire.last(), td("ok"))
        assertNull(client.screen.selected)
        assertEquals(Panel.CHATS, client.screen.panel)
    }

    @Test fun photoCaptionKeepsLongTextLinkAndExactTags() {
        val title = "完整的可点击文字".repeat(40)
        val text = "😀$title\n#旅行 #旅行日记 https://example.org/#fragment"
        val entities = JSONArray().put(td("textEntity", "offset" to 2, "length" to title.length,
            "type" to td("textEntityTypeTextUrl", "url" to "https://example.org/")))
            .put(td("textEntity", "offset" to text.indexOf('#'), "length" to 3, "type" to td("textEntityTypeHashtag")))
        val content = td("messagePhoto", "caption" to td("formattedText", "text" to text, "entities" to entities))
        val m = Timeline().message(msg(1).put("content", content)).copy(attachment = Attachment(1, MediaKind.PHOTO, ""))
        val body = m.bubbleContent()
        assertEquals(text, body.text)
        assertEquals(title, body.links.first().let { body.text.substring(it.start, it.end) })
        assertEquals(listOf("#旅行", "#旅行日记"), body.links.filter { it.isTag }.map { it.url })
        assertTrue(SharedTab.ALL.accepts(m, "#旅行"))
        assertFalse(SharedTab.ALL.accepts(m, "#旅"))
        assertTrue(SharedTab.LINKS.accepts(m, "example.org"))
        assertTrue(SharedTab.MEDIA.accepts(m, ""))
        assertFalse(SharedTab.FILES.accepts(m, ""))
    }

    @Test fun channelMembershipAndPinNeverRevokeMessages() {
        auth("Ready")
        client.receive(td("updateNewChat", "chat" to td("chat", "id" to -10, "title" to "channel",
            "type" to td("chatTypeSupergroup", "is_channel" to true),
            "positions" to JSONArray().put(position("10").put("is_pinned", true)))))
        val chat = client.screen.chats.single()
        assertTrue(chat.pinned); assertEquals(ChatKind.CHANNEL, chat.kind)
        client.pin(-10, false); assertEquals("toggleChatIsPinned", wire.last().type)
        client.open(chat); client.membership(-10, true); assertEquals("joinChat", wire.last().type)
        client.receive(td("updateNewMessage", "message" to msg(5, -10)))
        client.delete(-10, 5); assertEquals("getMessageProperties", wire.last().type)
        reply(wire.last(), td("messageProperties", "can_be_deleted_for_all_users" to true))
        assertEquals("deleteMessages", wire.last().type)
        assertTrue(wire.last().getBoolean("revoke"))
        client.membership(-10, false); assertEquals("leaveChat", wire.last().type)
        reply(wire.last(), td("ok")); assertNull(client.screen.selected)
        assertEquals(Panel.CHATS, client.screen.panel)
    }

    @Test fun slotSwitchClosesWithoutLogoutAndDiscardsPendingData() {
        client.configure(2); auth("Ready"); chat(1, "1")
        assertEquals(2, client.screen.account)
        client.showPanel(Panel.SETTINGS); val pending = wire.last()
        client.switchAccount(4); assertNull(client.nextAccount)
        client.switchAccount(3); assertEquals("close", wire.last().type)
        reply(pending, td("user", "id" to 42)); auth("Ready")
        assertNull(client.screen.profile); assertTrue(client.screen.chats.isEmpty())
        auth("Closed"); assertFalse(client.loggingOut); assertEquals(3, client.nextAccount)
    }

    @Test fun ownStoriesUseCurrentProfileAndIgnoreLateArchiveResponses() {
        auth("Ready")
        client.showPanel(Panel.PROFILE)
        reply(wire.last(), td("user", "id" to 42L, "first_name" to "Test"))
        val account = client.screen.account
        var result = emptyList<ProfileStory>()
        client.ownStories(account, false, 0) { result = it.profileStories() }
        assertEquals("getChatPostedToChatPageStories", wire.last().type)
        assertEquals(42L, wire.last().getLong("chat_id"))
        val video = td("storyContentVideo", "video" to td("storyVideo", "video" to td("file", "id" to 11)))
        val photo = td("storyContentPhoto", "photo" to td("photo", "sizes" to JSONArray().put(
            td("photoSize", "photo" to td("file", "id" to 12)))))
        reply(wire.last(), td("stories", "stories" to JSONArray().put(td("story", "id" to 3, "content" to video))
            .put(td("story", "id" to 2, "content" to photo))))
        assertEquals(listOf(11, 12), result.map { it.media?.fileId })
        client.ownStories(account, true, 2) { error("late archive response") }
        val query = wire.last()
        assertEquals("getChatArchivedStories", query.type)
        assertEquals(2, query.getInt("from_story_id"))
        client.showPanel(Panel.CHATS)
        reply(query, td("stories"))
    }

    @Test fun storageStatisticsAreReadOnlyUntilClearRequested() {
        auth("Ready")
        client.showPanel(Panel.SETTINGS); client.storage(false)
        assertEquals("getStorageStatistics", wire.last().type)
        reply(wire.last(), td("storageStatistics", "size" to 5000000000L))
        assertEquals(5000000000L, client.screen.cacheBytes)
        client.storage(true); assertEquals("optimizeStorage", wire.last().type)
        assertEquals(6, wire.last().getJSONArray("file_types").length())
    }

    @Test fun burstPublishesOneSortedSnapshotAndKeepsLatestMessageTime() {
        auth("Ready")
        chat(1, "3")
        chat(2, "4")
        val before = client.screen.chats
        repeat(31) { n ->
            client.receive(td("updateChatReadInbox", "chat_id" to 1, "unread_count" to n + 1), deferChats = true)
            assertSame(before, client.screen.chats)
        }
        client.receive(td("updateChatLastMessage", "chat_id" to 1, "last_message" to msg(10).put("date", 12345),
            "positions" to JSONArray().put(position("5"))), deferChats = true)
        assertSame(before, client.screen.chats)
        client.flushChats()
        val published = client.screen.chats
        assertEquals(listOf(1L, 2L), published.map { it.id })
        assertEquals(31, published.first().unread)
        assertEquals(12345, published.first().lastDate)
        assertEquals("m10", published.first().preview)
        client.flushChats()
        assertSame(published, client.screen.chats)
    }

    @Test fun incrementalIndexMatchesFullSortAndSkipsInvisibleChanges() {
        auth("Ready")
        val expected = mutableMapOf<Long, Long>()
        val random = java.util.Random(17)
        repeat(500) {
            val id = random.nextInt(50).toLong() + 1
            val order = random.nextInt(12).toLong()
            if (expected.put(id, order) == null) chat(id, order.toString())
            else client.receive(td("updateChatPosition", "chat_id" to id, "position" to position(order.toString())))
            val sorted = expected.keys.filter { expected.getValue(it) > 0 }
                .sortedWith(compareByDescending<Long> { expected.getValue(it) }.thenByDescending { it })
            assertEquals(sorted, client.screen.chats.map { it.id })
        }
        val before = client.screen
        chat(999, "0")
        assertSame(before, client.screen)
        assertEquals(999L, Timeline().readChat(td("chat", "id" to 999, "title" to "hidden")).id)
    }

    private fun challenge(timeout: Int = 0, next: Boolean = true) {
        val info = td("authenticationCodeInfo", "phone_number" to "8612345678901", "timeout" to timeout,
            "type" to td("authenticationCodeTypeTelegramMessage", "length" to 5))
        if (next) info.put("next_type", td("authenticationCodeTypeSms"))
        client.receive(td("updateAuthorizationState", "authorization_state" to
            td("authorizationStateWaitCode", "code_info" to info)))
    }

    @Test fun resendRequiresServerPermissionAndAvoidsDuplicates() {
        challenge(next = false)
        client.resendCode()
        challenge(90)
        assertTrue(client.screen.hint.contains("Telegram"))
        val code = client.screen.loginCode!!
        assertEquals("短信", code.next)
        assertEquals(1L, code.secondsLeft(code.deadline - 1))
        assertEquals(0L, code.secondsLeft(code.deadline))
        client.resendCode()
        client.authenticate("123")
        assertTrue(wire.isEmpty())
        challenge()
        client.resendCode()
        client.resendCode()
        assertEquals("resendAuthenticationCode", wire.single().type)
        reply(wire.single(), td("error", "code" to 429))
        client.resendCode()
        assertEquals(1, wire.size)
    }

    @Test fun backEditsNumberWithoutLoggingOutOrRequestingAnotherCode() {
        challenge()
        client.back()
        assertEquals(Auth.PHONE, client.screen.loginPage)
        assertEquals("+8612345678901", client.screen.phone)
        client.authenticate(client.screen.phone)
        assertEquals(Auth.CODE, client.screen.loginPage)
        assertTrue(wire.isEmpty())
        client.back()
        client.authenticate("+123456789")
        assertEquals("+123456789", wire.single().getString("phone_number"))
        reply(wire.single(), td("error", "message" to "PHONE_NUMBER_INVALID"))
        assertEquals(Auth.PHONE, client.screen.loginPage)
        assertNull(client.screen.loginCode)
    }

    @Test fun backDuringCheckSurvivesLateErrorAndExpiredCodeCanBeRequestedAgain() {
        challenge()
        client.authenticate("12345")
        client.back()
        reply(wire.single(), td("error", "message" to "PHONE_CODE_INVALID"))
        assertEquals(Auth.PHONE, client.screen.loginPage)
        client.authenticate(client.screen.phone)
        client.authenticate("12345")
        reply(wire.last(), td("error", "message" to "PHONE_CODE_EXPIRED"))
        assertEquals(Auth.PHONE, client.screen.loginPage)
        client.authenticate(client.screen.phone)
        assertEquals("setAuthenticationPhoneNumber", wire.last().type)
    }

    @Test fun emailCodeAllowsReturnToPhone() {
        auth("WaitPhoneNumber")
        client.authenticate("+123456789")
        auth("WaitEmailAddress")
        auth("WaitEmailCode")
        client.back()
        assertEquals(Auth.PHONE, client.screen.loginPage)
        assertEquals("+123456789", client.screen.phone)
        client.authenticate(client.screen.phone)
        assertEquals(Auth.EMAIL_CODE, client.screen.loginPage)
    }

    @Test fun stalledLoginAllowsManualRetryAndIgnoresLateReply() {
        auth("WaitPhoneNumber")
        client.authenticate("+123456789")
        val first = wire.single()
        client.authenticate("+123456789")
        assertTrue(client.screen.busy)
        client.checkLoginTimeout(monotonicMs() + 60_000)
        assertFalse(client.screen.busy)
        assertNotNull(client.screen.error)
        assertEquals(1, wire.size)
        client.authenticate("+123456789")
        assertEquals(2, wire.size)
        reply(first, td("error", "code" to 400))
        assertTrue(client.screen.busy)
        assertNull(client.screen.error)
        auth("WaitCode")
        client.checkLoginTimeout(monotonicMs() + 120_000)
        assertEquals(Auth.CODE, client.screen.auth)
        assertNull(client.screen.error)
    }

    @Test fun loginTimeoutDoesNotAffectOtherRequests() {
        auth("WaitPhoneNumber")
        client.authenticate("+123456789")
        client.checkLoginTimeout(monotonicMs() + 1_000)
        assertTrue(client.screen.busy)
        reply(wire.last(), td("error", "message" to "PHONE_NUMBER_INVALID"))
        client.checkLoginTimeout(monotonicMs() + 60_000)
        assertEquals("请检查手机号和国家区号", client.screen.error)
        auth("Ready")
        client.checkLoginTimeout(monotonicMs() + 60_000)
        assertTrue(client.screen.busy)
    }

    @Test fun authTracksUpdatesNotLateReplies() {
        auth("WaitTdlibParameters")
        assertEquals("setTdlibParameters", wire.last().type)
        auth("WaitPhoneNumber")
        client.authenticate(" +123 ")
        val phone = wire.last()
        assertEquals("+123", phone.getString("phone_number"))
        auth("WaitCode")
        client.authenticate("12345")
        reply(phone, td("error", "code" to 400))
        assertTrue(client.screen.busy)
        reply(wire.last(), td("error", "message" to "PHONE_CODE_INVALID"))
        assertFalse(client.screen.busy)
        assertNotNull(client.screen.error)
        auth("WaitEmailCode")
        client.authenticate("123456")
        assertEquals("emailAddressAuthenticationCode", wire.last().getJSONObject("code").type)
        auth("WaitPassword")
        client.authenticate(" test ")
        assertEquals(" test ", wire.last().getString("password"))
        auth("Ready")
        assertEquals("loadChats", wire.last().type)
        reply(wire.last(), td("error", "code" to 404))
        assertNull(client.screen.error)
    }

    @Test fun folderActionsStayInScopeAndMuteAfterAllPages() {
        auth("Ready")
        val folder = td("chatFolderInfo", "id" to 7, "name" to td("chatFolderName", "text" to td("formattedText", "text" to "Work")))
        client.receive(td("updateChatFolders", "chat_folders" to JSONArray().put(folder)))
        val start = wire.size
        client.setting(1, td("getPasswordState")) { fail() }
        client.setting(1, td("deleteChatFolder", "chat_folder_id" to 0)) { fail() }
        client.muteFolder(2, 7)
        client.muteFolder(1, 0)
        assertEquals(start, wire.size)
        client.setting(1, td("getChatFolder", "chat_folder_id" to 7)) {}
        assertEquals("getChatFolder", wire.last().type)
        chat(1, "11"); chat(2, "12")
        client.muteFolder(1, 7)
        assertEquals("loadChats", wire.last().type)
        reply(wire.last(), td("ok"))
        assertEquals("loadChats", wire.last().type)
        val pos = position("22").put("list", td("chatListFolder", "chat_folder_id" to 7))
        client.receive(td("updateChatPosition", "chat_id" to 2, "position" to pos))
        reply(wire.last(), td("error", "code" to 404))
        assertEquals("setChatNotificationSettings", wire.last().type)
        assertEquals(2L, wire.last().getLong("chat_id"))
        reply(wire.last(), td("ok"))
        assertEquals(1, wire.count { it.type == "setChatNotificationSettings" })
        assertEquals(0, client.screen.folder)
    }

    @Test fun folderOrderPinAndPaginationAreIndependent() {
        auth("Ready")
        val main = wire.last()
        val folder = td("chatFolderInfo", "id" to 7, "name" to td("chatFolderName", "text" to td("formattedText", "text" to "工作")))
        client.receive(td("updateChatFolders", "chat_folders" to JSONArray().put(folder), "main_chat_list_position" to 1))
        assertEquals(listOf("工作", "全部"), client.screen.folders.map { it.title })
        fun place(n: Int) = position(n.toString()).put("list", td("chatListFolder", "chat_folder_id" to 7)).put("is_pinned", true)
        chat(1, "20"); chat(2, "0")
        client.receive(td("updateChatPosition", "chat_id" to 2, "position" to place(30)))
        client.selectFolder(7)
        val request = wire.last()
        assertEquals(7, request.getJSONObject("chat_list").getInt("chat_folder_id"))
        reply(main, td("error", "code" to 404))
        assertTrue(client.screen.busy)
        assertEquals(2L, client.screen.chats.single().id)
        assertTrue(client.screen.chats.single().pinned)
        reply(request, td("error", "code" to 404))
        client.loadChats()
        assertSame(request, wire.last())
        client.pin(2, false)
        assertEquals(7, wire.last().getJSONObject("chat_list").getInt("chat_folder_id"))
        client.receive(td("updateChatFolders", "chat_folders" to JSONArray()))
        assertEquals(0, client.screen.folder)
        assertEquals(1L, client.screen.chats.single().id)
    }

    @Test fun picturesAndPlayableMediaUseSeparatePreviewAndFileIds() {
        val video = td("messageVideo", "video" to td("video", "duration" to 62,
            "thumbnail" to td("thumbnail", "file" to td("file", "id" to 9)), "video" to td("file", "id" to 10)))
        assertEquals(9, video.attachment()?.previewId)
        assertEquals(10, video.attachment()?.fileId)
        assertTrue(video.put("has_spoiler", true).attachment()!!.spoiler)
        assertNull(video.put("is_secret", true).attachment())
        val audio = td("messageAudio", "audio" to td("audio", "audio" to td("file", "id" to 12)))
        assertEquals(MediaKind.AUDIO, audio.attachment()?.kind)
        fun size(n: Int) = td("photoSize", "width" to n, "height" to n, "photo" to td("file", "id" to n))
        val photo = td("messagePhoto", "photo" to td("photo", "sizes" to JSONArray().put(size(1280)).put(size(320)).put(size(90))))
        assertEquals(320, photo.attachment()?.previewId)
        assertEquals(1280, photo.attachment()?.fileId)
    }

    @Test fun resumeResendsTheSameRouteWithoutSimulatingOffline() {
        val link = Link(51, "WiFi")
        val resumed = link.copy(resume = 1)
        assertFalse(link == resumed)
        assertEquals("networkTypeWiFi", resumed.query().getJSONObject("type").type)
        assertEquals("networkTypeNone", Link(null, "None", 2).query().getJSONObject("type").type)
    }

    @Test fun switchingAccountsImmediatelyReleasesAllFileWaiters() {
        auth("Ready")
        val waiters = List(2) { kotlinx.coroutines.CompletableDeferred<String?>() }
        waiters.forEach { client.resolve(1, 77, 24, it) }
        val download = wire.last()
        client.switchAccount(2)
        assertTrue(waiters.all { it.isCompleted })
        reply(download, td("file", "local" to td("localFile", "path" to "old", "is_downloading_completed" to true)))
        kotlinx.coroutines.runBlocking { waiters.forEach { assertNull(it.await()) } }
    }

    @Test fun loggingOutReleasesDownloadsBeforeClosed() {
        auth("Ready")
        val result = kotlinx.coroutines.CompletableDeferred<String?>()
        client.resolve(1, 77, 24, result)
        auth("LoggingOut")
        assertTrue(result.isCompleted)
        kotlinx.coroutines.runBlocking { assertNull(result.await()) }
    }

    @Test fun concurrentDownloadsHoldServiceUntilLastReplyOrSwitch() {
        auth("Ready")
        val events = mutableListOf<Boolean>()
        client.downloadActivity = { events.add(it) }
        fun fetch(id: Int, priority: Int = 24): JSONObject {
            client.resolve(1, id, priority, kotlinx.coroutines.CompletableDeferred())
            return wire.last()
        }
        val thumb = fetch(10, 6)
        assertTrue(events.isEmpty())
        val first = fetch(11)
        val second = fetch(12)
        reply(first, td("error", "code" to 400))
        assertEquals(listOf(true), events)
        reply(second, td("file"))
        assertEquals(listOf(true, false), events)
        reply(thumb, td("file"))
        fetch(13)
        client.switchAccount(2)
        assertEquals(listOf(true, false, true, false), events)
    }

    @Test fun avatarUpdatesAndRequestsStayWithAccount() {
        auth("Ready"); chat(1, "12")
        val avatar = td("chatPhotoInfo", "small" to td("file", "id" to 11), "big" to td("file", "id" to 12))
        client.receive(td("updateChatPhoto", "chat_id" to 1, "photo" to avatar))
        assertEquals(Portrait(11, 12), client.screen.chats.single().avatar)
        val activity = mutableListOf<Boolean>()
        client.downloadActivity = { activity.add(it) }
        val a = kotlinx.coroutines.CompletableDeferred<String?>()
        val b = kotlinx.coroutines.CompletableDeferred<String?>()
        client.resolve(1, 11, 6, a); client.resolve(1, 11, 6, b)
        assertEquals(1, wire.count { it.type == "downloadFile" })
        reply(wire.last(), td("file", "local" to td("localFile", "is_downloading_completed" to true, "path" to "/avatar")))
        assertTrue(a.isCompleted && b.isCompleted)
        client.resolve(2, 11, 6, kotlinx.coroutines.CompletableDeferred())
        assertEquals(1, wire.count { it.type == "downloadFile" })
        val full = kotlinx.coroutines.CompletableDeferred<String?>()
        client.resolve(1, 12, picturePriority(AVATAR_EDGE), full)
        assertEquals(12, wire.last().getInt("file_id"))
        reply(wire.last(), td("error", "code" to 404))
        assertTrue(full.isCompleted)
        assertTrue(activity.isEmpty())
        assertEquals(24, picturePriority(2048))
        client.receive(td("updateChatPhoto", "chat_id" to 1))
        assertNull(client.screen.chats.single().avatar)
    }

    @Test fun unreadCountsKeepThreeDigitsAndCompactLargeValues() {
        assertEquals("", unreadLabel(0))
        assertEquals("8", unreadLabel(8))
        assertEquals("101", unreadLabel(101))
        assertEquals("999", unreadLabel(999))
        assertEquals("1K", unreadLabel(1000))
        assertEquals("1.2K", unreadLabel(1299))
        assertEquals("12K", unreadLabel(12345))
        assertEquals("1.5M", unreadLabel(1500000))
        assertEquals("2.1B", unreadLabel(Int.MAX_VALUE))
    }

    @Test fun timedMuteAndUnmutePreserveChatSettings() {
        auth("Ready")
        chat(1, "100")
        val target = client.screen.chats.single().copy(notificationSettings = td("chatNotificationSettings", "show_preview" to false))
        for (seconds in listOf(3600, 28800, Int.MAX_VALUE, 0)) {
            if (seconds == 0) client.muteChat(target, false) else client.muteChat(target, true, seconds)
            assertEquals("setChatNotificationSettings", wire.last().type)
            val settings = wire.last().getJSONObject("notification_settings")
            assertEquals(seconds, settings.getInt("mute_for"))
            assertFalse(settings.getBoolean("show_preview"))
        }
    }

    @Test fun unreadBadgeTracksManualMarkAndMuteOverrides() {
        auth("Ready")
        chat(1, "100")
        fun current() = client.screen.chats.single()
        fun muted() = current().isMuted(client.screen.mutedScopes)
        client.receive(td("updateChatIsMarkedAsUnread", "chat_id" to 1, "is_marked_as_unread" to true))
        assertTrue(current().markedUnread)
        assertFalse(muted())
        client.receive(td("updateScopeNotificationSettings", "scope" to td("notificationSettingsScopePrivateChats"),
            "notification_settings" to td("scopeNotificationSettings", "mute_for" to 60)))
        assertTrue(muted())
        client.receive(td("updateChatNotificationSettings", "chat_id" to 1,
            "notification_settings" to td("chatNotificationSettings", "mute_for" to 0)))
        assertFalse(muted())
        client.receive(td("updateChatNotificationSettings", "chat_id" to 1,
            "notification_settings" to td("chatNotificationSettings", "use_default_mute_for" to true)))
        assertTrue(muted())
        client.receive(td("updateChatIsMarkedAsUnread", "chat_id" to 1, "is_marked_as_unread" to false))
        assertFalse(current().markedUnread)
    }

    @Test fun socks5CanBeTestedBeforeLoginWithoutChangingTheRoute() {
        auth("WaitPhoneNumber")
        val proxy = socks5(" 10.0.2.2 ", "10808", "", "")!!
        var result = ""
        client.proxy(1, td("pingProxy", "proxy" to proxy)) { result = it.type }
        val ping = wire.single()
        assertEquals("pingProxy", ping.type)
        assertEquals("10.0.2.2", ping.getJSONObject("proxy").getString("server"))
        assertEquals("proxyTypeSocks5", proxy.getJSONObject("type").type)
        assertEquals(10808, proxy.getInt("port"))
        reply(ping, td("seconds", "seconds" to 0.12))
        assertEquals("seconds", result)
        assertFalse(client.screen.busy)
        assertNull(socks5("", "10808", "", ""))
        assertNull(socks5("https://example.org", "443", "", ""))
        assertNull(socks5("example.org", "65536", "", ""))
        assertNull(socks5("example.org", "0", "", ""))
    }

    @Test fun editingAnActiveProxyWithSwitchOffRequiresExplicitDisable() {
        auth("WaitPhoneNumber")
        val proxy = socks5("localhost", "10808", "", "")!!
        var result = ""
        client.proxy(1, proxySave(7, proxy, false)) { result = it.type }
        val edit = wire.single()
        assertEquals("editProxy", edit.type)
        assertEquals(7, edit.getInt("proxy_id"))
        reply(edit, td("addedProxy", "is_enabled" to true))
        assertEquals("disableProxy", wire.last().type)
        assertEquals("", result)
        reply(wire.last(), td("ok"))
        assertEquals("ok", result)
        client.proxy(1, proxySave(0, proxy, true)) { result = it.type }
        assertEquals("addProxy", wire.last().type)
        assertTrue(wire.last().getBoolean("enable"))
        reply(wire.last(), td("error"))
        assertEquals("error", result)
    }

    @Test fun activeProxyCanBeManagedFromHomeUntilDisabled() {
        fun option(id: Int) = client.receive(td("updateOption", "name" to "enabled_proxy_id",
            "value" to if (id == 0) td("optionValueEmpty") else td("optionValueInteger", "value" to id.toString())))
        option(7)
        auth("Ready")
        assertTrue(client.screen.proxyEnabled)
        client.proxy(1, td("getProxies")) { }
        assertEquals("getProxies", wire.last().type)
        option(0)
        assertFalse(client.screen.proxyEnabled)
        val size = wire.size
        client.proxy(1, td("getProxies")) { fail() }
        assertEquals(size, wire.size)
    }

    @Test fun proxyOperationsStayWithinAccountAndIgnoreStaleReplies() {
        auth("WaitPhoneNumber")
        client.proxy(2, td("getProxies")) { fail() }
        client.proxy(1, td("logOut")) { fail() }
        assertTrue(wire.isEmpty())
        client.proxy(1, td("getProxies")) { fail() }
        val load = wire.single()
        auth("Ready")
        reply(load, td("addedProxies"))
    }

    @Test fun passwordChangeRequiresCurrentSettingsAndCannotRemovePassword() {
        auth("Ready")
        val change = td("setPassword", "old_password" to "old", "new_password" to "new",
            "new_hint" to "", "set_recovery_email_address" to false, "new_recovery_email_address" to "")
        client.setting(1, change) { fail() }
        client.showPanel(Panel.SETTINGS)
        client.setting(2, change) { fail() }
        client.setting(1, JSONObject(change.toString()).put("new_password", "")) { fail() }
        assertFalse(wire.any { it.type == "setPassword" })
        var saved = false
        client.setting(1, change) { saved = it.optBoolean("has_password") }
        assertEquals("setPassword", wire.last().type)
        reply(wire.last(), td("passwordState", "has_password" to true))
        assertTrue(saved)
    }

    @Test fun remotePreferencesRequireCurrentAccountAndSettingsPage() {
        auth("Ready")
        val query = td("getUserPrivacySettingRules", "setting" to td("userPrivacySettingShowPhoneNumber"))
        var calls = 0
        client.setting(1, query) { calls++ }
        assertEquals("loadChats", wire.last().type)
        client.showPanel(Panel.SETTINGS)
        client.setting(2, query) { calls++ }
        assertEquals("getMe", wire.last().type)
        client.setting(1, query) { calls++ }
        val request = wire.last()
        assertEquals(query.type, request.type)
        client.back(); reply(request, td("userPrivacySettingRules"))
        assertEquals(0, calls)
    }

    @Test fun preservesFullPositionPrecisionAndFiltersArchive() {
        auth("Ready")
        chat(2, "9007199254740992")
        chat(1, "9007199254740993")
        assertEquals(listOf(1L, 2L), client.screen.chats.map { it.id })
        client.receive(td("updateChatPosition", "chat_id" to 1, "position" to position("0")))
        assertEquals(2L, client.screen.chats.single().id)
    }

    @Test fun sharedRowsIdentifyAllKindsAndKeepCaptions() {
        assertEquals(SharedTab.ALL, SharedTab.entries.first())
        for (kind in MediaKind.entries) {
            val row = Message(3, "[附件]\n说明", false, 1, attachment = Attachment(1, kind, "sample"))
            assertTrue(SharedTab.ALL.accepts(row, "SAMPLE"))
            assertEquals("sample · 说明", row.sharedTitle())
            assertEquals("sample", row.copy(text = "[附件]").sharedTitle())
            assertFalse(SharedTab.LINKS.accepts(row, ""))
        }
        assertEquals("普通消息", Message(4, "普通消息", false, 1).sharedTitle())
    }

    @Test fun allAttachmentTypesUseIndexedSearchWithoutChangingChatHistory() {
        auth("Ready")
        chat(1, "2")
        client.open(client.screen.chats.first())
        reply(wire.last(), td("messages", "messages" to JSONArray().put(msg(8))))
        val original = client.screen
        assertEquals(SharedIndex.entries.toSet(), SharedTab.ALL.indices.toSet())
        assertTrue(SharedIndex.MUSIC in SharedTab.AUDIO.indices)
        assertTrue(SharedIndex.VISUAL in SharedTab.MEDIA.indices)
        for (tab in SharedIndex.entries) {
            val filter = tab.filter
            var calls = 0
            client.loadShared(original.account, original.conversationId, 1, tab) { ok ->
                assertTrue(ok); calls++
            }
            val request = wire.last()
            assertEquals("searchChatMessages", request.type)
            assertEquals(filter, request.getJSONObject("filter").type)
            assertEquals("", request.getString("query"))
            reply(request, td("foundChatMessages", "messages" to JSONArray(), "next_from_message_id" to 0))
            assertEquals(1, calls)
            assertEquals(original.messages, client.screen.messages)
        }
    }

    @Test fun documentAlbumUsesMediaMetadataAndIndexedViewerWithoutHistory() {
        auth("Ready")
        chat(1, "2")
        client.open(client.screen.chats.first())
        val original = client.screen
        client.loadShared(original.account, original.conversationId, 1, SharedIndex.DOCUMENT) {}
        fun doc(id: Long, name: String, mime: String) = msg(id).put("can_be_saved", true).put("media_album_id", 10)
            .put("content", td("messageDocument", "document" to td("document", "file_name" to name,
                "mime_type" to mime, "document" to td("file", "id" to id.toInt()))))
        val docs = JSONArray().put(doc(3, "a.JPG", "application/octet-stream")).put(doc(4, "b", "image/png"))
            .put(doc(5, "c.mp4", "video/mp4")).put(doc(6, "d.pdf", "application/pdf"))
        reply(wire.last(), td("foundChatMessages", "messages" to docs))
        val s = client.screen
        assertEquals(original.messages, s.messages)
        assertEquals(listOf(3L, 4L, 5L), s.shared.values.filter { SharedTab.MEDIA.accepts(it, "") }.map { it.id })
        assertEquals(listOf(6L), s.shared.values.filter { SharedTab.FILES.accepts(it, "") }.map { it.id })
        assertEquals("PDF · application/pdf", s.shared.getValue(6L).attachment!!.formatLabel())
        assertEquals(5L, s.adjacentVisual(PlaybackKey(s.account, 1, 4, 4), true)?.id)
        client.back()
        assertTrue(client.screen.shared.isEmpty())
    }

    @Test fun searchJumpWaitsForHistoryAndUsesLatestSelection() {
        auth("Ready")
        chat(1, "2")
        client.open(client.screen.chats.first())
        client.jumpToMessage(1, 4)
        client.jumpToMessage(1, 2)
        reply(wire.last(), td("messages", "messages" to JSONArray().put(msg(8))))
        assertEquals(2L, wire.last().getLong("from_message_id"))
        reply(wire.last(), td("messages", "messages" to JSONArray().put(msg(2))))
        assertEquals(2L, client.screen.jumpTarget)
    }

    @Test fun earlierSearchReplyCannotReplaceLaterJump() {
        auth("Ready")
        chat(1, "2")
        client.open(client.screen.chats.first())
        reply(wire.last(), td("messages", "messages" to JSONArray().put(msg(8))))
        client.jumpToMessage(1, 4)
        val stale = wire.last()
        client.jumpToMessage(1, 8)
        reply(stale, td("messages", "messages" to JSONArray().put(msg(4))))
        assertEquals(8L, client.screen.jumpTarget)
        assertEquals(8L, client.screen.messages.single().id)
    }

    @Test fun historyStopsWhenOverlappingPagesStopAdvancing() {
        auth("Ready")
        chat(1, "2")
        client.open(client.screen.chats.first())
        reply(wire.last(), td("messages", "messages" to JSONArray().put(msg(8)).put(msg(6))))
        client.loadOlder()
        val pending = wire.size
        client.loadOlder()
        assertEquals(pending, wire.size)
        reply(wire.last(), td("messages", "messages" to JSONArray().put(msg(6)).put(msg(2))))
        assertTrue(client.screen.hasOlder)
        client.loadOlder()
        assertEquals(2L, wire.last().getLong("from_message_id"))
        reply(wire.last(), td("messages", "messages" to JSONArray().put(msg(2))))
        assertFalse(client.screen.hasOlder)
        val finished = wire.size
        client.loadOlder()
        assertEquals(finished, wire.size)
        assertEquals(listOf(2L, 6L, 8L), client.screen.messages.map { it.id })
    }

    @Test fun paginationDoesNotLeakAcrossChatsOrLoseNewMessages() {
        auth("Ready")
        chat(1, "2"); chat(2, "1")
        client.open(client.screen.chats.last())
        val stale = wire.last()
        client.open(client.screen.chats.first())
        val page = wire.last()
        reply(stale, td("messages", "messages" to JSONArray().put(msg(99, 2))))
        assertTrue(client.screen.loadingHistory)
        client.receive(td("updateNewMessage", "message" to msg(5)))
        reply(page, td("messages", "messages" to JSONArray().put(msg(5)).put(msg(3))))
        assertEquals(listOf(3L, 5L), client.screen.messages.map { it.id })
        client.loadOlder()
        assertEquals(3L, wire.last().getLong("from_message_id"))
        reply(wire.last(), td("messages", "messages" to JSONArray()))
        assertFalse(client.screen.hasOlder)
    }

    @Test fun panelsNeverRequestOrImportContacts() {
        auth("Ready")
        Panel.entries.forEach { client.showPanel(it) }
        assertFalse(wire.any { it.type in setOf("getContacts", "importContacts", "changeImportedContacts") })
    }

    @Test fun mentionUsesPublicHandleAndPreservesDraft() {
        assertEquals(" @alice ", mentionSuffix("hello", "alice"))
        assertEquals("@alice ", mentionSuffix("hello ", "alice"))
        assertEquals("", mentionSuffix("hello", ""))
    }

    @Test fun dialCodeDoesNotPreselectLocale() {
        val countries = listOf("86;CN;China", "1;CA;Canada", "1;US;USA").map(DialCountry::parse)
        assertNull(countries.forCode("", "CN"))
        assertNull(countries.forCode("8", "CN"))
        assertEquals("CN", countries.forCode("86", "US")?.iso)
        assertEquals("CA", countries.forCode("1", "CA")?.iso)
    }

    @Test fun messageSearchJumpsToExactChatAndPreservesPagesOnBack() {
        auth("Ready"); chat(1, "10"); chat(2, "5"); client.showPanel(Panel.SEARCH)
        fun request() = wire.last { it.type == "searchMessages" }
        fun page(next: String, vararg rows: JSONObject) = td("foundMessages",
            "messages" to JSONArray(rows.toList()), "next_offset" to next)
        client.search("old")
        val stale = request()
        client.search("needle")
        reply(request(), page("next", msg(7), msg(7, 2)))
        reply(stale, page("", msg(99)))
        client.moreSearchMessages()
        assertEquals("next", request().getString("offset"))
        reply(request(), page("", msg(7, 2), msg(6)))
        val hits = client.screen.messageResults
        assertEquals(listOf(1L to 7L, 2L to 7L, 1L to 6L), hits.map { it.chat.id to it.message.id })
        client.openForward(hits[1].chat.id, hits[1].message.id, 0L)
        val history = wire.last { it.type == "getChatHistory" }
        assertEquals(2L, history.getLong("chat_id"))
        assertEquals(7L, history.getLong("from_message_id"))
        reply(history, td("messages", "messages" to JSONArray().put(msg(7, 2))))
        assertEquals(7L, client.screen.jumpTarget)
        client.back()
        assertNull(client.screen.selected)
        assertEquals(Panel.SEARCH, client.screen.panel)
        assertEquals("needle", client.screen.query)
        assertEquals(hits, client.screen.messageResults)
        client.back()
        assertTrue(client.screen.messageResults.isEmpty())
    }

    @Test fun searchMergesInPriorityOrderAndRejectsStaleResults() {
        auth("Ready"); chat(1, "10"); chat(2, "0"); chat(3, "0")
        client.showPanel(Panel.SEARCH)
        client.search("old")
        val stale = wire.last()
        client.search("new")
        val (local, server, global) = wire.takeLast(3)
        fun ids(vararg ids: Int) = td("chats", "chat_ids" to JSONArray(ids.toList()))
        reply(global, ids(2)); reply(stale, ids(3)); reply(server, ids(2, 1)); reply(local, ids(1))
        assertEquals(listOf(1L, 2L), client.screen.results.map { it.id })
        assertFalse(client.screen.searching)
        client.search("")
        assertTrue(client.screen.results.isEmpty())
    }

    @Test fun profileAndPrivacySettingsSurviveAuthTransitionsWithoutKeepingAccountData() {
        client.preferences(false, false)
        auth("Ready")
        client.showPanel(Panel.SETTINGS)
        reply(wire.last(), td("user", "id" to 5, "first_name" to "Test",
            "usernames" to td("usernames", "active_usernames" to JSONArray().put("test"))))
        reply(wire.last(), td("userFullInfo", "bio" to td("formattedText", "text" to "about")))
        assertEquals(Person(5, "Test", "test", "about"), client.screen.profile)
        auth("LoggingOut")
        assertNull(client.screen.profile)
        assertFalse(client.screen.previews || client.screen.timestamps)
    }

    @Test fun secretTextRequiresReadyAndNeverFallsBackToCloud() {
        auth("Ready")
        client.receive(td("updateUser", "user" to td("user", "id" to 8, "first_name" to "Ada")))
        chat(8, "10")
        client.open(client.screen.chats.single().copy(kind = ChatKind.PRIVATE, peerId = 8))
        client.startSecret(client.screen.peer!!)
        assertEquals("createNewSecretChat", wire.last().type)
        reply(wire.last(), td("chat", "id" to 1, "title" to "Ada", "last_message" to msg(1),
            "type" to td("chatTypeSecret", "secret_chat_id" to 11)))
        assertEquals("", client.screen.selected!!.preview)
        val count = wire.size
        client.send("wait"); assertEquals(count, wire.size)
        fun state(name: String) = client.receive(td("updateSecretChat", "secret_chat" to
            td("secretChat", "id" to 11, "state" to td("secretChatState$name"))))
        state("Ready"); client.send("hello")
        assertEquals("sendMessage", wire.last().type)
        reply(wire.last(), msg(2).put("can_be_saved", true))
        assertFalse(client.screen.messages.single().shareable)
        client.closeSecret(1); assertEquals(11, wire.last().getInt("secret_chat_id"))
        state("Closed"); client.send("blocked")
        assertEquals("closeSecretChat", wire.last().type)
    }

    @Test fun officialSessionsFallBackToDeviceTypeAndDoNotAssumeCurrent() {
        auth("Ready"); client.showPanel(Panel.SETTINGS); client.devices()
        reply(wire.last(), td("sessions", "sessions" to JSONArray()
            .put(td("session", "id" to "99", "device_type" to td("sessionDeviceTypeIphone"), "is_official_application" to true))
            .put(td("session", "id" to "0", "device_model" to "Nerogram"))))
        val devices = client.screen.devices!!
        assertTrue(devices.first().current)
        assertFalse(devices.last().current)
        assertTrue(devices.last().official)
        assertEquals("iPhone", devices.last().name)
        assertEquals("Telegram", devices.last().app)
    }

    @Test fun passkeyRegistrationPreservesRawClientDataAndConvertsBinaryToTdlibBase64() {
        val raw = """{"type":"webauthn.create", "challenge":"example"}"""
        val data = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray())
        val query = passkeyRegistration("""{"response":{"clientDataJSON":"$data","attestationObject":"-_8"}}""")
        assertEquals("addLoginPasskey", query.type)
        assertEquals(raw, query.getString("client_data"))
        assertEquals("+/8=", query.getString("attestation_object"))
        auth("Ready"); client.showPanel(Panel.SETTINGS)
        client.setting(1, td("getPasskeyParameters")) {}
        assertEquals("getPasskeyParameters", wire.last().type)
        client.setting(1, query) {}
        assertEquals("addLoginPasskey", wire.last().type)
    }

    @Test fun deviceLoginRequiresSettingsMatchingAccountAndLoginQr() {
        auth("Ready")
        val link = "tg://login?token=" + "a".repeat(43)
        fun scan(account: Int, value: String) = client.setting(account, td("confirmQrCodeAuthentication", "link" to value)) {}
        scan(1, link)
        client.showPanel(Panel.SETTINGS)
        scan(2, link); scan(1, link + "&other=1"); scan(1, "https://example.org")
        assertTrue(wire.none { it.type == "confirmQrCodeAuthentication" })
        scan(1, link)
        assertEquals(link, wire.last().getString("link"))
        client.devices(); client.devices()
        assertEquals(1, wire.count { it.type == "getActiveSessions" })
        reply(wire.last(), td("sessions", "sessions" to JSONArray(), "inactive_session_ttl_days" to 90))
        assertEquals(90, client.screen.inactiveDays)
    }

    @Test fun whitespaceChangesReuseSearchRequests() {
        auth("Ready"); client.showPanel(Panel.SEARCH); client.search("test")
        val count = wire.size
        client.search(" test ")
        assertEquals(count, wire.size)
        assertTrue(client.screen.searching)
        client.search("test next")
        assertEquals(count + 5, wire.size)
    }

    @Test fun devicesProtectCurrentSessionAndKeep64BitIds() {
        auth("Ready"); client.showPanel(Panel.SETTINGS); client.devices()
        val id = "9223372036854775806"
        reply(wire.last(), td("sessions", "sessions" to JSONArray()
            .put(td("session", "id" to id, "is_current" to false))
            .put(td("session", "id" to "1", "is_current" to true))))
        val devices = client.screen.devices!!
        val count = wire.size
        client.terminate(devices.first()); client.terminate(devices.last().copy(id = 55))
        assertEquals(count, wire.size)
        client.terminate(devices.last())
        assertEquals(id, wire.last().getString("session_id"))
        reply(wire.last(), td("error", "code" to 400))
        assertEquals(devices, client.screen.devices)
        client.terminate(devices.last()); reply(wire.last(), td("ok"))
        assertTrue(client.screen.devices!!.single().current)
        client.devices(); val pending = wire.last(); client.back()
        reply(pending, td("sessions", "sessions" to JSONArray()))
        assertNull(client.screen.devices)
    }

    @Test fun profileChangesWaitForServerAndIgnoreStaleResults() {
        auth("Ready"); client.showPanel(Panel.SETTINGS)
        reply(wire.last(), td("user", "id" to 1, "first_name" to "Ada"))
        reply(wire.last(), td("userFullInfo"))
        val count = wire.size
        client.changeName(" ", "X"); client.changeBio("a\nb")
        assertEquals(count, wire.size)
        client.changeName(" Ann ", "Lee")
        assertEquals("Ada", client.screen.profile!!.name)
        reply(wire.last(), td("ok")); assertEquals("Ann Lee", client.screen.profile!!.name)
        client.changeBio("hello"); reply(wire.last(), td("error", "code" to 400))
        assertEquals("", client.screen.profile!!.bio)
        client.changeBio("hello"); reply(wire.last(), td("ok"))
        assertEquals("hello", client.screen.profile!!.bio)
        client.changeBio("late"); val pending = wire.last(); client.back()
        reply(pending, td("ok")); assertNull(client.screen.profile)
    }

    @Test fun sendReplaceEditDeleteAndLogout() {
        auth("Ready"); chat(1, "1"); client.open(client.screen.chats.first())
        client.send("hello")
        assertEquals("sendMessage", wire.last().type)
        reply(wire.last(), msg(10))
        client.receive(td("updateMessageSendSucceeded", "old_message_id" to 10, "message" to msg(11)))
        assertEquals(11L, client.screen.messages.single().id)
        client.receive(td("updateMessageContent", "chat_id" to 1, "message_id" to 11,
            "new_content" to msg(12).getJSONObject("content")))
        assertEquals("m12", client.screen.messages.single().text)
        client.receive(td("updateDeleteMessages", "chat_id" to 1, "message_ids" to JSONArray().put(11)))
        assertTrue(client.screen.messages.isEmpty())
        client.logout(); assertEquals("logOut", wire.last().type)
        auth("LoggingOut"); auth("Closed")
        assertTrue(client.screen.chats.isEmpty() && client.loggingOut)
    }

    private fun inlineKeyboard() = td("replyMarkupInlineKeyboard", "rows" to JSONArray()
        .put(JSONArray().put(td("inlineKeyboardButton", "text" to "打开", "type" to
            td("inlineKeyboardButtonTypeCallback", "data" to "YWJj")))
            .put(td("inlineKeyboardButton", "text" to "网页", "type" to
                td("inlineKeyboardButtonTypeUrl", "url" to "https://example.org"))))
        .put(JSONArray().put(td("inlineKeyboardButton", "text" to "复制", "type" to
            td("inlineKeyboardButtonTypeCopyText", "text" to "copy-me")))))

    private fun keyboardMessage(id: Long, chat: Long = 1, markup: JSONObject = inlineKeyboard()) =
        td("message", "id" to id, "chat_id" to chat, "reply_markup" to markup,
            "content" to td("messageText", "text" to td("formattedText", "text" to "choose")))

    @Test fun inlineKeyboardsParseRenderAndUpdate() {
        auth("Ready"); chat(1, "1"); client.open(client.screen.chats.first())
        reply(wire.last(), td("messages", "messages" to JSONArray().put(keyboardMessage(20))))
        val message = client.screen.messages.single()
        assertEquals(2, message.buttons.size)
        assertEquals(MessageButton("打开", ButtonKind.CALLBACK, "YWJj"), message.buttons[0][0])
        assertEquals(MessageButton("网页", ButtonKind.URL, "https://example.org"), message.buttons[0][1])
        assertEquals(MessageButton("复制", ButtonKind.COPY, "copy-me"), message.buttons[1][0])
        val edited = td("replyMarkupInlineKeyboard", "rows" to JSONArray().put(
            JSONArray().put(td("inlineKeyboardButton", "text" to "新按钮", "type" to
                td("inlineKeyboardButtonTypeCallback", "data" to "bmV3")))))
        client.receive(td("updateMessageEdited", "chat_id" to 1, "message_id" to 20,
            "edit_date" to 2, "reply_markup" to edited))
        assertEquals(MessageButton("新按钮", ButtonKind.CALLBACK, "bmV3"),
            client.screen.messages.single().buttons.single().single())
        client.receive(td("updateMessageEdited", "chat_id" to 1, "message_id" to 20,
            "edit_date" to 3, "reply_markup" to td("replyMarkupNone")))
        assertTrue(client.screen.messages.single().buttons.isEmpty())
    }

    @Test fun callbackQueriesValidateSessionAndUsePasswordPayload() {
        auth("Ready"); chat(1, "1"); client.open(client.screen.chats.first())
        reply(wire.last(), td("messages", "messages" to JSONArray().put(keyboardMessage(20))))
        val page = client.screen.conversationId
        val count = wire.size
        client.callbackQuery(2, page, 1, 20, "YWJj", null) { _, _, _ -> fail("stale account") }
        client.callbackQuery(1, page + 1, 1, 20, "YWJj", null) { _, _, _ -> fail("stale page") }
        client.callbackQuery(1, page, 2, 20, "YWJj", null) { _, _, _ -> fail("wrong chat") }
        assertEquals(count, wire.size)
        client.callbackQuery(1, page, 1, 20, "YWJj", null) { text, alert, url ->
            assertEquals("Done", text); assertTrue(alert); assertNull(url)
        }
        val query = wire.last()
        assertEquals("getCallbackQueryAnswer", query.type)
        assertEquals("callbackQueryPayloadData", query.getJSONObject("payload").type)
        assertEquals("YWJj", query.getJSONObject("payload").getString("data"))
        reply(query, td("callbackQueryAnswer", "text" to "Done", "show_alert" to true, "url" to ""))
        client.callbackQuery(1, page, 1, 20, "YWJj", "secret") { _, _, _ -> }
        val protectedQuery = wire.last()
        assertEquals("callbackQueryPayloadDataWithPassword", protectedQuery.getJSONObject("payload").type)
        assertEquals("secret", protectedQuery.getJSONObject("payload").getString("password"))
        reply(protectedQuery, td("error", "code" to 400, "message" to "Wrong password"))
    }
}

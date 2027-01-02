package org.nerogram.client

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

internal fun td(type: String, vararg fields: Pair<String, Any>) = JSONObject().apply {
    put("@type", type)
    for ((key, value) in fields) put(key, value)
}
internal val CACHE_LIMITS = listOf(5, 10, 15, 0)
internal val JSONObject.type get() = optString("@type")

internal val loginQr = Regex("tg://login[?]token=[A-Za-z0-9_-]{16,512}={0,2}")

/** Single-threaded state machine. Requests carry only an opaque sequence number. */
internal class Session(private val parameters: () -> JSONObject, private val write: (JSONObject) -> Unit) {
    var screen = Screen()
        private set
    var loggingOut = false
        private set
    private var sequence = 0L
    private var generation = 0L
    private val pending = mutableMapOf<Long, (JSONObject) -> Unit>()
    private val store = Timeline()
    var identity: (AccountInfo) -> Unit = {}
    private var ownId = 0L
    private var sponsoredRequest = 0L
    private var searchAdsRequest = 0L
    private var videoAdsRequest = 0L
    private fun remember(user: JSONObject) {
        if (user.type != "user" || user.optLong("id") == 0L) return
        ownId = user.getLong("id")
        screen = screen.copy(selfId = ownId, ownAvatar = user.optJSONObject("profile_photo").portrait())
        identity(AccountInfo.fromUser(screen.account, user))
    }

    private fun request(query: JSONObject, reply: (JSONObject) -> Unit) {
        pending[++sequence] = reply
        write(query.put("@extra", sequence.toString()))
    }

    var nextAccount: Int? = null
        private set

    fun configure(account: Int) {
        screen = screen.copy(account = account)
    }

    fun switchAccount(account: Int) {
        if (account !in 1..3 || account == screen.account || nextAccount != null || loggingOut) return
        nextAccount = account
        generation++
        clearDownloads()
        pending.clear()
        loginRequest = null
        screen = Screen(account = screen.account)
        write(td("close"))
    }

    private fun inSettings() = screen.auth == Auth.READY && screen.panel == Panel.SETTINGS && screen.selected == null

    fun proxy(account: Int, query: JSONObject, done: (JSONObject) -> Unit) {
        if (screen.account != account || loggingOut || nextAccount != null ||
            !(inSettings() || (screen.auth == Auth.READY && screen.panel == Panel.CHATS && screen.selected == null && screen.proxyEnabled) ||
                screen.auth == Auth.PHONE || screen.auth.canEditPhone) ||
            query.type !in setOf("getProxies", "pingProxy", "addProxy", "editProxy", "disableProxy")) return
        val page = generation
        request(query) { result ->
            if (page != generation) return@request
            // TDLib retains the active flag when editing the currently enabled proxy.
            if (result.type == "addedProxy" && !query.optBoolean("enable") && result.optBoolean("is_enabled")) {
                request(td("disableProxy")) { if (page == generation) done(it) }
            } else done(result)
        }
    }

    fun setting(account: Int, query: JSONObject, done: (JSONObject) -> Unit) {
        val phoneChange = query.type in setOf("sendPhoneNumberCode", "checkPhoneNumberCode")
        if (screen.account != account || loggingOut || nextAccount != null) return
        if (query.type == "setPassword" && (query.optString("new_password").isBlank() ||
                query.optBoolean("set_recovery_email_address"))) return
        if (query.type == "confirmQrCodeAuthentication" && !loginQr.matches(query.optString("link"))) return
        if (phoneChange) {
            if (screen.auth != Auth.READY || screen.panel !in setOf(Panel.PROFILE, Panel.SETTINGS) ||
                screen.selected != null || screen.profile?.id != ownId) return
            if (query.type == "sendPhoneNumberCode" && query.optJSONObject("type")?.type != "phoneNumberCodeTypeChange") return
        } else if (screen.panel == Panel.CHATS) {
            val id = query.optInt("chat_folder_id")
            if (screen.auth != Auth.READY || screen.selected != null || id <= 0 || screen.folders.none { it.id == id } ||
                query.type !in setOf("getChatFolder", "editChatFolder", "deleteChatFolder")) return
        } else if (!inSettings() || query.type !in setOf(
                "getUserPrivacySettingRules", "setUserPrivacySettingRules", "getScopeNotificationSettings",
                "getPasswordState", "setPassword", "getPasskeyParameters", "addLoginPasskey", "getAccountTtl", "setAccountTtl",
                "setScopeNotificationSettings", "getChatFolder", "createChatFolder", "editChatFolder", "deleteChatFolder",
                "getRecommendedChatFolders", "getNetworkStatistics", "setAutoDownloadSettings", "clearAllDraftMessages", "getLoginPasskeys",
                "getDefaultMessageAutoDeleteTime", "setDefaultMessageAutoDeleteTime", "getBlockedMessageSenders",
                "getSuitablePersonalChats", "setPersonalChat", "setBirthdate", "resetAllNotificationSettings",
                "getChatNotificationSettingsExceptions", "setInactiveSessionTtl", "getChat", "getUser",
                "deleteSavedCredentials", "deleteSavedOrderInfo", "confirmQrCodeAuthentication")) return
        val page = generation
        request(query) { result ->
            if (page != generation) return@request
            if (query.type == "setInactiveSessionTtl" && result.type == "ok")
                screen = screen.copy(inactiveDays = query.getInt("inactive_session_ttl_days"))
            if (query.type == "checkPhoneNumberCode" && result.type == "ok") showPanel(screen.panel)
            done(result)
        }
    }

    fun devices() {
        if (!inSettings() || screen.loadingDevices) return
        val page = generation
        screen = screen.copy(loadingDevices = true, error = null)
        request(td("getActiveSessions")) { result ->
            if (generation != page) return@request
            val items = result.optJSONArray("sessions")
            val devices = items?.let { list -> (0 until list.length()).mapNotNull { index ->
                val item = list.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id").toLongOrNull() ?: return@mapNotNull null
                val kind = (item.optJSONObject("device_type") ?: item.optJSONObject("type"))
                    ?.type.orEmpty().removePrefix("sessionDeviceType").removePrefix("sessionType")
                val deviceType = when (kind) {
                    "Iphone" -> "iPhone"
                    "Ipad" -> "iPad"
                    "Unknown", "Device" -> ""
                    else -> kind
                }
                val official = item.optBoolean("is_official_application")
                val app = item.optString("application_name").ifBlank { if (official) "Telegram" else "" }
                val model = item.optString("device_model").ifBlank {
                    deviceType.ifBlank { item.optString("platform").ifBlank { app } }
                }
                Device(id, model, app,
                    item.optBoolean("is_current", id == 0L), item.optLong("last_active_date"),
                    item.optString("platform"), item.optString("system_version"),
                    item.optString("application_version"), item.optString("ip_address"),
                    item.optString("location"), official, deviceType)
            }.sortedWith(compareByDescending<Device> { it.current }.thenByDescending { it.active }) }
            screen = screen.copy(devices = devices, loadingDevices = false, error = result.errorMessage(),
                inactiveDays = result.optInt("inactive_session_ttl_days", screen.inactiveDays))
        }
    }

    fun terminate(device: Device) {
        if (!inSettings() || screen.loadingDevices || device.current || device.id == 0L ||
            device !in screen.devices.orEmpty()) return
        val page = generation
        screen = screen.copy(loadingDevices = true, error = null)
        request(td("terminateSession", "session_id" to device.id.toString())) { result ->
            if (generation != page) return@request
            screen = screen.copy(loadingDevices = false, error = result.errorMessage(),
                devices = if (result.type == "ok") screen.devices?.minus(device) else screen.devices)
        }
    }

    fun changeName(first: String, last: String) {
        val given = first.trim()
        val family = last.trim()
        if (given.isEmpty() || given.codePointCount(0, given.length) > 64 || family.codePointCount(0, family.length) > 64) return
        saveProfile(td("setName", "first_name" to given, "last_name" to family)) { s ->
            s.copy(firstName = given, lastName = family, profile = s.profile?.copy(name = "$given $family".trim()))
        }
    }

    fun changeUsername(name: String) {
        if (!name.matches(Regex("[A-Za-z][A-Za-z0-9_]{4,31}"))) return
        saveProfile(td("setUsername", "username" to name)) { s -> s.copy(profile = s.profile?.copy(username = name)) }
    }

    fun ownStories(account: Int, archived: Boolean, from: Int, done: (JSONObject) -> Unit) {
        if (screen.account != account || screen.panel != Panel.PROFILE || screen.auth != Auth.READY ||
            ownId <= 0 || screen.profile?.id != ownId || screen.selected != null) return
        val page = generation
        val method = if (archived) "getChatArchivedStories" else "getChatPostedToChatPageStories"
        request(td(method, "chat_id" to ownId, "from_story_id" to from, "limit" to 30)) {
            if (page == generation) done(it)
        }
    }

    fun changeAvatar(path: String) {
        saveProfile(td("setProfilePhoto", "photo" to td("inputChatPhotoStatic",
            "photo" to td("inputFileLocal", "path" to path)), "is_public" to false)) { s ->
            val page = generation
            request(td("getMe")) { user ->
                if (page == generation && user.type == "user") {
                    remember(user)
                    screen = screen.copy(profile = screen.profile?.copy(avatar = store.readUser(user).avatar))
                }
            }
            s
        }
    }

    fun changeBio(bio: String) {
        if (!screen.bioLoaded || '\n' in bio || '\r' in bio) return
        saveProfile(td("setBio", "bio" to bio)) { s -> s.copy(profile = s.profile?.copy(bio = bio)) }
    }

    private fun saveProfile(query: JSONObject, apply: (Screen) -> Screen) {
        if ((!inSettings() && screen.panel != Panel.PROFILE) || screen.auth != Auth.READY || screen.selected != null ||
            screen.profile == null || screen.searching || screen.savingProfile) return
        val page = generation
        screen = screen.copy(savingProfile = true, error = null)
        request(query) { result ->
            if (generation != page) return@request
            val updated = if (result.type == "ok") apply(screen) else screen
            screen = updated.copy(savingProfile = false, error = result.errorMessage())
        }
    }

    private var limitBytes = 0L
    private var nextTrim = 0L
    private var trimming = false
    var otherCache: () -> Long = { 0L }
    fun cacheLimit(gib: Int) {
        if (gib !in CACHE_LIMITS) return
        limitBytes = gib * 1024L * 1024 * 1024
        nextTrim = 0L
    }
    fun trimCache() {
        if (limitBytes == 0L || trimming || screen.auth != Auth.READY || loggingOut || nextAccount != null) return
        val now = System.nanoTime()
        if (nextTrim != 0L && now - nextTrim < 0L) return
        nextTrim = now + 900_000_000_000L
        trimming = true
        val other = otherCache()
        request(optimize((limitBytes - other).coerceAtLeast(0L))) { result ->
            trimming = false
            if (inSettings() && result.type == "storageStatistics") screen = screen.copy(cacheBytes = other + result.optLong("size"))
        }
    }
    private fun optimize(bytes: Long, clear: Boolean = false) = td("optimizeStorage",
        "size" to bytes, "ttl" to Int.MAX_VALUE, "count" to Int.MAX_VALUE, "immunity_delay" to if (clear) 0 else 300,
        "file_types" to JSONArray(listOf("Photo", "Video", "Document", "VoiceNote", "Audio", "Animation")
            .map { td("fileType$it") }), "return_deleted_file_statistics" to false, "chat_limit" to 0)

    fun storage(clear: Boolean) {
        if (screen.auth != Auth.READY || screen.panel != Panel.SETTINGS) return
        val page = generation
        val query = if (!clear) td("getStorageStatistics", "chat_limit" to 0) else optimize(0L, clear = true)
        request(query) { result ->
            if (generation != page) return@request
            screen = screen.copy(cacheBytes = if (result.type == "storageStatistics") otherCache() + result.optLong("size") else null,
                error = result.errorMessage())
        }
    }

    fun start() = write(td("getOption", "name" to "version"))
    fun dismissError() { screen = screen.copy(error = null) }

    fun flushChats() { screen = store.flushChats(screen) }

    fun receive(event: JSONObject, deferChats: Boolean = false) {
        val key = event.optLong("@extra", -1)
        if (key != -1L) {
            pending.remove(key)?.invoke(event)
            return
        }
        if (event.type == "updateOption" && event.optString("name") == "enabled_proxy_id") {
            screen = screen.copy(proxyEnabled = (event.optJSONObject("value")?.optLong("value") ?: 0) > 0)
            return
        }
        if (event.type == "updateUnreadMessageCount") {
            if (event.optJSONObject("chat_list")?.type == "chatListMain") {
                screen = screen.copy(notificationCount = event.optInt("unread_unmuted_count").coerceAtLeast(0))
            }
            return
        }
        if (event.type == "updateConnectionState") {
            val connection = when (event.optJSONObject("state")?.type) {
                "connectionStateWaitingForNetwork" -> Connection.WAITING
                "connectionStateConnectingToProxy" -> Connection.PROXY
                "connectionStateConnecting" -> Connection.CONNECTING
                "connectionStateUpdating" -> Connection.UPDATING
                "connectionStateReady" -> Connection.READY
                else -> return
            }
            if (connection != screen.connection) screen = screen.copy(connection = connection)
        } else if (event.type == "updateAuthorizationState") {
            authorization(event.getJSONObject("authorization_state"))
        } else if (screen.auth == Auth.READY) {
            if (event.type == "updateChatFolders") {
                val items = event.optJSONArray("chat_folders") ?: return
                val folders = (0 until items.length()).map { i ->
                    val item = items.getJSONObject(i)
                    val name = item.optJSONObject("name")?.optJSONObject("text")?.optString("text").orEmpty()
                    ChatFolder(item.getInt("id"), name.ifBlank { "分组" })
                }.toMutableList()
                folders.add(event.optInt("main_chat_list_position").coerceIn(0, folders.size), ChatFolder(0, "全部"))
                screen = screen.copy(folders = folders)
                if (folders.none { it.id == screen.folder }) selectFolder(0)
                return
            }
            if (event.type == "updateUser" && ownId != 0L) {
                event.optJSONObject("user")?.takeIf { it.optLong("id") == ownId }?.let { user ->
                    remember(user)
                    screen.profile?.let { screen = screen.copy(profile = it.copy(avatar = user.optJSONObject("profile_photo").portrait())) }
                }
            }
            screen.activePlayback?.let { playing ->
                if (event.optLong("chat_id") == playing.chat) {
                    val revoked = when (event.type) {
                        "updateDeleteMessages" -> !event.optBoolean("from_cache") && playing.message in event.ids("message_ids")
                        "updateMessageContent" -> event.optLong("message_id") == playing.message &&
                            event.optJSONObject("new_content")?.attachment()?.fileId != playing.fileId
                        "updateChatHasProtectedContent" -> event.optBoolean("has_protected_content")
                        else -> false
                    }
                    if (revoked) playback(null)
                    else if (screen.playbackQueue.isNotEmpty()) {
                        val removed = when (event.type) {
                            "updateDeleteMessages" -> if (!event.optBoolean("from_cache")) event.ids("message_ids") else emptyList()
                            "updateMessageContent" -> listOf(event.optLong("message_id"))
                            else -> emptyList()
                        }
                        if (removed.isNotEmpty()) {
                            removedTracks.addAll(removed)
                            screen = screen.copy(playbackQueue = screen.playbackQueue.filterNot { it.id in removed })
                        }
                    }
                }
            }
            if (event.type == "updateChatAction") {
                val chatId = event.optLong("chat_id")
                val sender = event.optJSONObject("sender_id")
                val userId = if (sender?.type == "messageSenderUser") sender.optLong("user_id") else 0L
                if (chatId == screen.selected?.id && userId != 0L && userId != ownId) {
                    val action = event.optJSONObject("action")?.type
                    val label = when (action) {
                        "chatActionTyping" -> "正在输入…"
                        "chatActionChoosingSticker" -> "正在选择贴纸…"
                        "chatActionRecordingVideo" -> "正在录制视频…"
                        "chatActionUploadingVideo" -> "正在上传视频…"
                        "chatActionRecordingVideoNote" -> "正在录制视频消息…"
                        "chatActionUploadingVideoNote" -> "正在上传视频消息…"
                        "chatActionRecordingVoiceNote" -> "正在录制语音消息…"
                        "chatActionUploadingVoiceNote" -> "正在上传语音消息…"
                        "chatActionUploadingPhoto" -> "正在上传图片…"
                        "chatActionUploadingDocument" -> "正在上传文件…"
                        "chatActionChoosingLocation" -> "正在选择位置…"
                        "chatActionChoosingContact" -> "正在选择联系人…"
                        else -> null
                    }
                    val typing = screen.typing.toMutableMap()
                    if (label == null) typing.remove(userId)
                    else {
                        val name = store.person(userId)?.name.orEmpty()
                        typing[userId] = if (name.isBlank()) label else "$name $label"
                    }
                    screen = screen.copy(typing = typing)
                }
            }
            screen = store.update(screen, event, deferChats)
            val chat = screen.selected ?: return
            if (event.type == "updateUser" && chat.kind == ChatKind.PRIVATE) {
                val userId = event.optJSONObject("user")?.optLong("id") ?: 0L
                if (userId == privatePeerId(chat)) {
                    val person = store.person(userId)
                    screen = screen.copy(peer = person ?: screen.peer, bot = screen.bot?.let { b ->
                        if (person != null && b.userId == userId) b.copy(name = person.name, username = person.username, hasMainWebApp = person.hasMainWebApp) else b
                    })
                }
            }
            if (event.type == "updateMessageIsPinned" && event.optLong("chat_id") == chat.id) loadPinned(chat)
            if (event.type == "updateChatMember" && event.optLong("chat_id") == chat.id &&
                event.optJSONObject("member_id")?.let { it.type == "messageSenderUser" && it.optLong("user_id") == ownId } == true)
                loadChannelPermissions(chat)
            when (event.type) {
                "updateChatOnlineMemberCount" -> if (chat.kind == ChatKind.GROUP && event.optLong("chat_id") == chat.id)
                    screen = screen.copy(onlineCount = event.optInt("online_member_count"))
                "updateSupergroup", "updateBasicGroup" -> if (chat.kind in setOf(ChatKind.GROUP, ChatKind.CHANNEL)) {
                    val group = event.optJSONObject(if (chat.supergroup) "supergroup" else "basic_group")
                    if (group != null && group.optLong("id") == chat.peerId) readMemberCount(group)
                }
                "updateUserFullInfo" -> if (chat.kind == ChatKind.PRIVATE && event.optLong("user_id") == privatePeerId(chat))
                    event.optJSONObject("user_full_info")?.let { readCommands(chat, it) }
                "updateBasicGroupFullInfo" -> if (chat.kind == ChatKind.GROUP && !chat.supergroup && event.optLong("basic_group_id") == chat.peerId)
                    event.optJSONObject("basic_group_full_info")?.let { readCommands(chat, it) }
                "updateSupergroupFullInfo" -> if (chat.kind == ChatKind.GROUP && chat.supergroup && event.optLong("supergroup_id") == chat.peerId)
                    event.optJSONObject("supergroup_full_info")?.let { readCommands(chat, it) }
            }
        }
    }

    private var submittedPhone = ""
    private fun JSONObject.channel() = when (type.removePrefix("authenticationCodeType")) {
        "TelegramMessage" -> "其他已登录设备上的 Telegram 消息"
        "Sms", "SmsWord", "SmsPhrase" -> "短信"
        "Call" -> "语音电话"
        "FlashCall" -> "来电号码"
        "MissedCall" -> "未接来电号码末尾数字"
        "Fragment" -> "Fragment"
        "FirebaseAndroid", "FirebaseIos" -> "需官方客户端验证的短信"
        else -> "Telegram 提供的验证方式"
    }

    private fun authorization(state: JSONObject) {
        if (nextAccount != null && state.type != "authorizationStateClosed") return
        val auth = when (state.type) {
            "authorizationStateWaitTdlibParameters" -> Auth.STARTING
            "authorizationStateWaitPhoneNumber" -> Auth.PHONE
            "authorizationStateWaitCode" -> Auth.CODE
            "authorizationStateWaitEmailAddress" -> Auth.EMAIL
            "authorizationStateWaitEmailCode" -> Auth.EMAIL_CODE
            "authorizationStateWaitPassword" -> Auth.PASSWORD
            "authorizationStateReady" -> Auth.READY
            "authorizationStateLoggingOut" -> { loggingOut = true; Auth.STARTING }
            "authorizationStateClosing" -> Auth.STARTING
            "authorizationStateClosed" -> Auth.CLOSED
            else -> Auth.UNSUPPORTED
        }
        val info = state.optJSONObject("code_info")
        val method = info?.optJSONObject("type")
        val phone = if (auth.canEditPhone || auth == Auth.PHONE) {
            info?.optString("phone_number")?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() }
                ?.let { "+$it" } ?: submittedPhone.ifBlank { screen.phone }
        } else ""
        val keepEditing = screen.editingPhone && submittedPhone.isEmpty()
        submittedPhone = ""
        val code = when (auth) {
            Auth.CODE -> LoginCode(method?.optInt("length") ?: 0,
                method?.type !in listOf("authenticationCodeTypeSmsWord", "authenticationCodeTypeSmsPhrase"),
                info?.optJSONObject("next_type")?.channel().orEmpty(),
                monotonicMs() + (info?.optInt("timeout") ?: 0).coerceAtLeast(0) * 1000L)
            Auth.EMAIL_CODE -> LoginCode(info?.optInt("length") ?: 0, true, "邮箱", monotonicMs() + 60000L)
            else -> null
        }
        val hint = when (auth) {
            Auth.CODE -> listOfNotNull(phone.takeIf { it.isNotBlank() }, method?.channel()).joinToString(" · ")
            Auth.PASSWORD -> state.optString("password_hint")
            Auth.EMAIL_CODE -> state.optJSONObject("code_info")?.optString("email_address_pattern").orEmpty()
            Auth.UNSUPPORTED -> "当前版本暂不支持该验证步骤或新账号注册"
            else -> ""
        }
        clearDownloads()
        pending.clear()
        loginRequest = null
        screen = Screen(auth = auth, connection = screen.connection, proxyEnabled = screen.proxyEnabled,
            notificationCount = if (auth == Auth.READY) screen.notificationCount else 0, hint = hint, phone = phone, loginCode = code,
            editingPhone = keepEditing && auth.canEditPhone,
            previews = screen.previews, timestamps = screen.timestamps,
            account = screen.account)
        if (state.type == "authorizationStateWaitTdlibParameters") authRequest(parameters())
        if (auth == Auth.READY) {
            request(td("getMe"), ::remember)
            write(td("setOption", "name" to "notification_group_count_max",
                "value" to td("optionValueInteger", "value" to 10)))
            write(td("setOption", "name" to "online", "value" to td("optionValueBoolean", "value" to true)))
            loadChats()
        }
    }

    private var loginRequest: Long? = null
    private var loginDeadline = 0L

    fun checkLoginTimeout(now: Long = monotonicMs()) {
        val request = loginRequest ?: return
        if (now < loginDeadline) return
        // Ignore late replies, but still accept authoritative TDLib state transitions.
        loginRequest = null
        pending.remove(request)
        screen = screen.copy(busy = false, error = "等待 Telegram 响应超时，请检查网络后重试。")
    }

    private fun authRequest(query: JSONObject) {
        screen = screen.copy(busy = true, error = null)
        request(query) {
            loginRequest = null
            if (it.type == "error") submittedPhone = ""
            if (it.type == "error" && it.optString("message") in setOf("PHONE_CODE_EXPIRED", "EMAIL_CODE_EXPIRED")) {
                screen = screen.copy(auth = Auth.PHONE, editingPhone = false, loginCode = null, hint = "")
            }
            screen = screen.copy(busy = false, error = it.errorMessage())
        }
        if (screen.auth == Auth.PHONE || screen.auth.canEditPhone) {
            loginRequest = sequence
            loginDeadline = monotonicMs() + 30_000L
        }
    }

    fun resendCode() {
        val code = screen.loginCode ?: return
        if (screen.busy || screen.editingPhone || code.next.isEmpty() || code.secondsLeft() > 0) return
        screen = screen.copy(loginCode = code.copy(deadline = monotonicMs() + 60000L))
        authRequest(td("resendAuthenticationCode", "reason" to td("resendCodeReasonUserRequest")))
    }

    fun authenticate(value: String) {
        if (screen.busy || value.isEmpty()) return
        val input = value.trim()
        if (screen.editingPhone || screen.auth == Auth.PHONE) {
            if (input.isEmpty()) return
            if (screen.editingPhone && input == screen.phone) {
                screen = screen.copy(editingPhone = false, error = null)
                return
            }
            submittedPhone = input
            // TDLib clears the old challenge as soon as a different number is submitted.
            if (screen.editingPhone) screen = screen.copy(auth = Auth.PHONE, phone = input,
                editingPhone = false, loginCode = null, hint = "")
            authRequest(td("setAuthenticationPhoneNumber", "phone_number" to input))
            return
        }
        val code = screen.loginCode
        if (code != null && code.length > 0 && input.length != code.length) {
            screen = screen.copy(error = "请输入 ${code.length} 位验证码")
            return
        }
        authRequest(when (screen.auth) {
            Auth.CODE -> td("checkAuthenticationCode", "code" to input)
            Auth.EMAIL -> td("setAuthenticationEmailAddress", "email_address" to input)
            Auth.EMAIL_CODE -> td("checkAuthenticationEmailCode", "code" to td("emailAddressAuthenticationCode", "code" to input))
            Auth.PASSWORD -> td("checkAuthenticationPassword", "password" to value)
            else -> return
        })
    }

    fun logout() {
        if (screen.auth == Auth.READY || screen.auth == Auth.UNSUPPORTED) {
            authRequest(td("logOut"))
        }
    }

    private var listVersion = 0L
    private fun chatList() = if (screen.folder == 0) td("chatListMain")
        else td("chatListFolder", "chat_folder_id" to screen.folder)

    fun selectFolder(id: Int) {
        if (screen.auth != Auth.READY || id == screen.folder || screen.folders.none { it.id == id }) return
        listVersion++
        screen = store.select(screen, id).copy(busy = false, hasMoreChats = true, error = null)
        loadChats()
    }

    fun loadChats() {
        if (screen.auth != Auth.READY || screen.busy || !screen.hasMoreChats) return
        val version = listVersion
        screen = screen.copy(busy = true)
        request(td("loadChats", "chat_list" to chatList(), "limit" to 50)) {
            if (version != listVersion) return@request
            // TDLib uses 404 for an exhausted list; chats arrive separately via updates.
            val end = it.optInt("code") == 404
            screen = screen.copy(busy = false, hasMoreChats = !end, error = if (end) null else it.errorMessage())
        }
    }

    private fun privatePeerId(chat: Chat) = chat.peerId.takeIf { it > 0 } ?: chat.id

    fun muteFolder(account: Int, id: Int) {
        fun valid() = screen.auth == Auth.READY && screen.account == account && !loggingOut && nextAccount == null &&
            id > 0 && screen.folders.any { it.id == id }
        if (!valid() || screen.panel != Panel.CHATS || screen.selected != null) return
        val folder = td("chatListFolder", "chat_folder_id" to id)
        // Snapshot the complete list before muting: exclude_muted folders change as we write.
        fun load() {
            request(td("loadChats", "chat_list" to folder, "limit" to 100)) { result ->
                if (!valid()) return@request
                when {
                    result.type == "ok" -> load()
                    result.optInt("code") == 404 -> {
                        val pending = store.folderChats(id).filterNot { it.isMuted(screen.mutedScopes) }.iterator()
                        fun next() {
                            if (valid() && pending.hasNext()) {
                                val chat = pending.next()
                                muteChat(store.chat(chat.id) ?: chat, true, done = ::next)
                            }
                        }
                        next()
                    }
                    else -> screen = screen.copy(error = result.errorMessage() ?: "操作失败")
                }
            }
        }
        load()
    }

    fun muteChat(chat: Chat, muted: Boolean, seconds: Int = Int.MAX_VALUE, done: () -> Unit = {}) {
        val settings = chat.notificationSettings?.let { JSONObject(it.toString()) } ?: td("chatNotificationSettings",
            "use_default_mute_for" to false, "mute_for" to 0,
            "use_default_sound" to true, "sound" to "",
            "use_default_show_preview" to true, "show_preview" to true,
            "use_default_disable_pinned_message_notifications" to false,
            "disable_pinned_message_notifications" to false,
            "use_default_disable_mention_notifications" to false,
            "disable_mention_notifications" to false)
        settings.remove("@extra")
        settings.remove("@client_id")
        settings.put("use_default_mute_for", false)
        settings.put("mute_for", if (muted) seconds else 0)
        request(td("setChatNotificationSettings", "chat_id" to chat.id, "notification_settings" to settings)) { result ->
            if (result.type != "ok") screen = screen.copy(error = result.errorMessage() ?: "操作失败")
            else done()
        }
    }

    fun markChatRead(chat: Chat) {
        if (screen.auth != Auth.READY || chat.kind == ChatKind.SECRET) return
        val source = if (screen.selected?.id == chat.id) "messageSourceChatHistory" else "messageSourceChatList"
        if (chat.markedUnread) write(td("toggleChatIsMarkedAsUnread", "chat_id" to chat.id, "is_marked_as_unread" to false))
        if (chat.unread <= 0) return
        fun view(ids: List<Long>) {
            if (ids.isEmpty()) return
            val messages = JSONArray()
            ids.forEach { messages.put(it) }
            write(td("viewMessages", "chat_id" to chat.id, "message_ids" to messages,
                "source" to td(source), "force_read" to true))
        }
        if (chat.lastMessageId > 0L) view(listOf(chat.lastMessageId))
        else request(td("getChatHistory", "chat_id" to chat.id, "from_message_id" to 0L,
            "offset" to 0, "limit" to 1, "only_local" to false)) { result ->
            val id = result.optJSONArray("messages")?.optJSONObject(0)?.optLong("id") ?: 0L
            if (id > 0L) view(listOf(id))
        }
    }

    fun markChatUnread(chat: Chat) {
        if (screen.auth != Auth.READY || chat.kind == ChatKind.SECRET) return
        write(td("toggleChatIsMarkedAsUnread", "chat_id" to chat.id, "is_marked_as_unread" to true))
    }

    fun open(chat: Chat, jump: Long = 0) {
        if (screen.auth != Auth.READY) return
        closeConversation()
        val peer = if (chat.kind == ChatKind.PRIVATE) store.person(privatePeerId(chat)) else null
        screen = screen.copy(selected = chat, searching = false, searchingMessages = false, conversationId = generation, jumpTarget = 0,
            typing = emptyMap(), sponsoredMessages = emptyList(), sponsoredMessagesBetween = 0, sponsoredAtLatest = true,
            unreadAnchor = if (chat.unread > 0) chat.lastReadInbox else 0,
            unreadCount = if (chat.unread > 0) chat.unread else 0,
            peer = peer, bot = null, pinnedMessages = emptyList(), memberCount = 0, onlineCount = 0)
        write(td("openChat", "chat_id" to chat.id))
        if (chat.markedUnread) write(td("toggleChatIsMarkedAsUnread", "chat_id" to chat.id, "is_marked_as_unread" to false))
        if (chat.peerId > 0 && chat.kind in setOf(ChatKind.GROUP, ChatKind.CHANNEL)) {
            val page = generation
            val query = if (chat.supergroup) td("getSupergroup", "supergroup_id" to chat.peerId)
                else td("getBasicGroup", "basic_group_id" to chat.peerId)
            request(query) { if (page == generation) readMemberCount(it) }
        }
        loadCommands(chat)
        loadPinned(chat)
        loadAds(chat)
        loadChannelPermissions(chat)
        if (jump > 0) jumpToMessage(chat.id, jump) else loadOlder()
    }

    fun openForward(chatId: Long, messageId: Long, userId: Long) {
        if (screen.auth != Auth.READY) return
        if (userId > 0) {
            request(td("createPrivateChat", "user_id" to userId, "force" to false)) { response ->
                if (response.type == "chat") open(store.readChat(response))
                else screen = screen.copy(error = response.errorMessage() ?: "无法打开来源用户")
            }
            return
        }
        if (chatId == 0L) return
        val cached = store.chat(chatId)
        if (cached != null) {
            open(cached, messageId)
            return
        }
        request(td("getChat", "chat_id" to chatId)) { response ->
            if (response.type == "chat") open(store.readChat(response), messageId)
            else screen = screen.copy(error = response.errorMessage() ?: "无法打开发送来源")
        }
    }

    fun clearHistory(chat: Chat, revoke: Boolean = false) {
        if (screen.selected?.id != chat.id || chat.kind == ChatKind.SECRET) return
        val page = generation
        request(td("deleteChatHistory", "chat_id" to chat.id, "remove_from_chat_list" to false,
            "revoke" to revoke)) { result ->
            if (page != generation) return@request
            if (result.type == "ok") {
                if (screen.activePlayback?.chat == chat.id) playback(null)
                sharedLoads.clear()
                loadedIndices.clear()
                screen = screen.copy(shared = emptyMap(), messages = emptyList(), pinnedMessages = emptyList(),
                    hasOlder = false, jumpTarget = 0)
            } else screen = screen.copy(error = result.errorMessage() ?: "清空失败")
        }
    }

    fun deleteChat(chat: Chat, block: Boolean) {
        if (screen.auth != Auth.READY) return
        val page = generation
        fun remove() {
            request(td("deleteChat", "chat_id" to chat.id)) { result ->
                if (page != generation) return@request
                if (result.type == "ok") {
                    if (screen.selected?.id == chat.id) showPanel(Panel.CHATS)
                } else screen = screen.copy(error = result.errorMessage() ?: "删除失败")
            }
        }
        if (!block) { remove(); return }
        val sender = if (chat.kind == ChatKind.PRIVATE)
            td("messageSenderUser", "user_id" to (chat.peerId.takeIf { it > 0 } ?: chat.id))
        else td("messageSenderChat", "chat_id" to chat.id)
        request(td("setMessageSenderBlockList", "sender_id" to sender,
            "block_list" to td("blockListMain"))) { result ->
            if (page != generation) return@request
            if (result.type == "ok") remove()
            else screen = screen.copy(error = result.errorMessage() ?: "屏蔽失败")
        }
    }

    fun messageLink(chatId: Long, messageId: Long, done: (String?) -> Unit) {
        request(td("getMessageLink", "chat_id" to chatId, "message_id" to messageId,
            "for_album" to false, "in_message_thread" to false)) { result ->
            done(result.optString("link").takeIf { result.type == "messageLink" && it.isNotBlank() })
        }
    }

    fun reportChat(chatId: Long, messageIds: List<Long>, optionId: String, text: String,
                   done: (JSONObject) -> Unit) {
        val ids = org.json.JSONArray()
        messageIds.forEach { ids.put(it) }
        request(td("reportChat", "chat_id" to chatId, "option_id" to optionId,
            "message_ids" to ids, "text" to text)) { result ->
            done(result)
        }
    }

    private var permissionRequest = 0L
    private fun loadChannelPermissions(chat: Chat) {
        if (chat.kind != ChatKind.CHANNEL || ownId == 0L) return
        val page = generation
        val ticket = ++permissionRequest
        request(td("getChatMember", "chat_id" to chat.id,
            "member_id" to td("messageSenderUser", "user_id" to ownId))) { result ->
            if (page != generation || ticket != permissionRequest || screen.selected?.id != chat.id) return@request
            if (result.type != "chatMember") return@request
            val status = result.optJSONObject("status") ?: return@request
            val canPost = status.type == "chatMemberStatusCreator" ||
                (status.type == "chatMemberStatusAdministrator" &&
                    status.optJSONObject("rights")?.optBoolean("can_post_messages", false) == true)
            if (!canPost) return@request
            val updated = store.setAdminCanPost(chat.id, true) ?: return@request
            screen = screen.copy(selected = updated,
                chats = screen.chats.map { if (it.id == updated.id) updated else it })
        }
    }

    private var pinnedRequest = 0L
    private fun loadPinned(chat: Chat) {
        val page = generation
        val ticket = ++pinnedRequest
        val secret = chat.kind == ChatKind.SECRET
        fun current() = page == generation && ticket == pinnedRequest && screen.selected?.id == chat.id
        fun set(items: List<Message>) {
            if (!current()) return
            screen = screen.copy(pinnedMessages = items.distinctBy { it.id }.sortedByDescending { it.id })
        }
        fun fallback() {
            request(td("getChatPinnedMessage", "chat_id" to chat.id)) { result ->
                if (!current()) return@request
                set(if (result.type == "message") listOf(store.message(result, secret)) else emptyList())
            }
        }
        if (secret) { fallback(); return }
        val collected = mutableListOf<Message>()
        fun fetch(fromId: Long, pageIndex: Int) {
            request(td("searchChatMessages", "chat_id" to chat.id, "topic_id" to JSONObject.NULL, "query" to "",
                "sender_id" to JSONObject.NULL, "from_message_id" to fromId, "offset" to 0, "limit" to 100,
                "filter" to td("searchMessagesFilterPinned"))) { result ->
                if (!current()) return@request
                if (result.type != "foundChatMessages") {
                    if (collected.isEmpty()) fallback() else set(collected)
                    return@request
                }
                val messages = result.optJSONArray("messages")
                val added = messages?.let { arr ->
                    (0 until arr.length()).map { store.message(arr.getJSONObject(it), false) }
                }.orEmpty()
                collected.addAll(added)
                val next = result.optLong("next_from_message_id")
                if (added.isNotEmpty() && next != 0L && next != fromId && pageIndex < 9) fetch(next, pageIndex + 1)
                else set(collected)
            }
        }
        fetch(0L, 0)
    }

    private var commandRevision = 0L
    private fun loadCommands(chat: Chat) {
        val query = when (chat.kind) {
            ChatKind.PRIVATE -> {
                val userId = chat.peerId.takeIf { it > 0 } ?: chat.id
                if (userId <= 0) return
                td("getUserFullInfo", "user_id" to userId)
            }
            ChatKind.GROUP -> {
                if (chat.peerId <= 0) return
                if (chat.supergroup) td("getSupergroupFullInfo", "supergroup_id" to chat.peerId)
                else td("getBasicGroupFullInfo", "basic_group_id" to chat.peerId)
            }
            else -> return
        }
        val page = generation
        val revision = commandRevision
        request(query) { full ->
            if (page == generation && revision == commandRevision && full.type != "error") readCommands(chat, full)
        }
    }

    private fun readMemberCount(group: JSONObject) {
        val count = group.optInt("member_count", group.optJSONArray("members")?.length() ?: 0)
        if (count > 0) screen = screen.copy(memberCount = count)
    }

    private fun readCommands(chat: Chat, full: JSONObject) {
        if (chat.kind == ChatKind.GROUP) readMemberCount(full)
        val revision = ++commandRevision
        val page = generation
        val items = mutableListOf<BotCommand>()
        fun append(info: JSONObject, suffix: String) {
            val commands = info.optJSONArray("commands") ?: return
            for (i in 0 until commands.length()) {
                val command = commands.optJSONObject(i) ?: continue
                val name = command.optString("command")
                if ('@' in name || !botCommand.matches("/$name")) continue
                items.add(BotCommand("/$name$suffix", command.optString("description")))
            }
        }
        fun publish() {
            screen = screen.copy(botCommands = items.distinctBy { it.text })
        }
        if (chat.kind == ChatKind.PRIVATE) {
            val userId = privatePeerId(chat)
            val bio = full.optJSONObject("bio")?.optString("text").orEmpty()
            val info = full.optJSONObject("bot_info")
            if (info != null) {
                append(info, "")
                store.setBio(userId, bio)
                readBotProfile(chat, userId, info, bio)
            }
            val existing = screen.peer?.takeIf { it.id == userId } ?: store.person(userId)
            if (existing != null && bio.isNotBlank() && bio != existing.bio) {
                store.setBio(userId, bio)
                screen = screen.copy(peer = existing.copy(bio = bio))
            }
            if (screen.peer == null || screen.bot != null && store.person(userId) == null || store.person(userId) == null) {
                request(td("getUser", "user_id" to userId)) { result ->
                    if (page != generation || screen.selected?.id != chat.id || result.type != "user" || result.optLong("id") != userId) return@request
                    val raw = store.readUser(result)
                    val person = raw.copy(bio = raw.bio.ifBlank {
                        if (screen.peer?.id == userId) screen.peer?.bio.orEmpty() else store.person(userId)?.bio.orEmpty()
                    })
                    val bot = screen.bot?.let { b ->
                        if (b.userId == userId) b.copy(name = person.name, username = person.username, hasMainWebApp = person.hasMainWebApp) else b
                    }
                    screen = screen.copy(peer = if (screen.peer == null || screen.peer?.id == userId) person else screen.peer, bot = bot)
                }
            }
        }
        else full.optJSONArray("bot_commands")?.let { bots ->
            for (i in 0 until bots.length()) {
                val info = bots.optJSONObject(i) ?: continue
                val id = info.optLong("bot_user_id")
                if (id <= 0) continue
                val handle = "@" + store.person(id)?.username.orEmpty()
                if (publicHandle.matches(handle)) append(info, handle)
                else request(td("getUser", "user_id" to id)) user@{ user ->
                    if (page != generation || revision != commandRevision || user.type != "user" || user.optLong("id") != id) return@user
                    val resolved = "@" + store.readUser(user).username
                    if (publicHandle.matches(resolved)) {
                        append(info, resolved)
                        publish()
                    }
                }
            }
        }
        publish()
    }

    private fun readBotProfile(chat: Chat, userId: Long, info: JSONObject, bio: String = "") {
        val person = store.person(userId)
        val menu = info.optJSONObject("menu_button")
        val description = info.optString("description").ifBlank { info.optString("short_description") }.ifBlank { bio }
        val bot = BotProfile(userId,
            person?.name?.takeIf { it.isNotBlank() } ?: screen.peer?.takeIf { it.id == userId }?.name?.takeIf { it.isNotBlank() } ?: chat.title,
            person?.username ?: screen.peer?.takeIf { it.id == userId }?.username.orEmpty(), description,
            menu?.optString("text").orEmpty(), menu?.optString("url").orEmpty(),
            person?.hasMainWebApp == true)
        screen = screen.copy(bot = bot)
    }

    private fun themeParameters() = td("themeParameters",
        "background_color" to 0xffffffff.toInt(), "secondary_background_color" to 0xfff2f2f2.toInt(),
        "header_background_color" to 0xffffffff.toInt(), "bottom_bar_background_color" to 0xffffffff.toInt(),
        "section_background_color" to 0xffffffff.toInt(), "section_separator_color" to 0xffe5e5e5.toInt(),
        "text_color" to 0xff111111.toInt(), "accent_text_color" to 0xff3390ec.toInt(),
        "section_header_text_color" to 0xff3390ec.toInt(), "subtitle_text_color" to 0xff7a7a7a.toInt(),
        "destructive_text_color" to 0xffd93636.toInt(), "hint_color" to 0xff9b9b9b.toInt(),
        "link_color" to 0xff3390ec.toInt(), "button_color" to 0xff3390ec.toInt(),
        "button_text_color" to 0xffffffff.toInt())

    private fun webAppParameters() = td("webAppOpenParameters", "theme" to themeParameters(),
        "application_name" to "NeroGram", "mode" to td("webAppOpenModeFullSize"))

    private fun webAppLink(url: String): Pair<String, String?>? {
        val match = Regex("^https?://(?:t\\.me|telegram\\.me)/([A-Za-z0-9_]+)(?:/([^/?#]+))?(?:[?#](.*))?$", RegexOption.IGNORE_CASE).matchEntire(url.trim()) ?: return null
        val username = match.groupValues[1]
        val shortName = match.groupValues[2]
        val query = match.groupValues[3]
        val start = query.split('&').firstNotNullOfOrNull { part ->
            val pair = part.split('=', limit = 2)
            if (pair[0] == "startapp" || pair[0] == "start") runCatching { URLDecoder.decode(pair.getOrElse(1) { "" }, "UTF-8") }.getOrNull() else null
        }
        return username to (if (shortName.isBlank() || shortName.equals("app", true)) null else shortName + "\u0000" + start.orEmpty())
    }

    fun openBotWebApp(chatId: Long, botUserId: Long, url: String, done: (Long, String) -> Unit) {
        val selected = screen.selected
        if (screen.auth != Auth.READY || selected == null || selected.id != chatId) { done(0L, ""); return }
        val page = generation
        val bot = botUserId.takeIf { it > 0 } ?: store.person(privatePeerId(selected))?.id ?: 0L
        if (bot <= 0L) { done(0L, url); return }
        val params = webAppParameters()
        fun launch(webUrl: String) {
            request(td("openWebApp", "chat_id" to chatId, "bot_user_id" to bot, "url" to webUrl,
                "topic_id" to JSONObject.NULL, "reply_to" to JSONObject.NULL, "parameters" to params)) { result ->
                if (page != generation || screen.selected?.id != chatId) return@request
                if (result.type == "webAppInfo") {
                    done(result.optLong("launch_id"), result.optJSONObject("url")?.optString("url").orEmpty())
                } else {
                    screen = screen.copy(error = result.errorMessage() ?: "无法打开机器人页面")
                    done(0L, "")
                }
            }
        }
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            val person = store.person(bot)
            if (person?.hasMainWebApp == true) {
                request(td("getMainWebApp", "chat_id" to chatId, "bot_user_id" to bot, "start_parameter" to "", "parameters" to params)) { result ->
                    if (page != generation || screen.selected?.id != chatId) return@request
                    val webUrl = result.optJSONObject("url")?.optString("url").orEmpty()
                    if (result.type == "mainWebApp" && webUrl.isNotBlank()) launch(webUrl)
                    else {
                        screen = screen.copy(error = result.errorMessage() ?: "无法打开机器人页面")
                        done(0L, "")
                    }
                }
            } else launch("")
            return
        }
        val link = webAppLink(trimmed)
        if (link != null) {
            val (username, rest) = link
            val shortName = rest?.substringBefore('\u0000')
            val start = rest?.substringAfter('\u0000').orEmpty()
            if (shortName == null) {
                request(td("getMainWebApp", "chat_id" to chatId, "bot_user_id" to bot, "start_parameter" to start, "parameters" to params)) { result ->
                    if (page != generation || screen.selected?.id != chatId) return@request
                    val webUrl = result.optJSONObject("url")?.optString("url").orEmpty()
                    if (result.type == "mainWebApp" && webUrl.isNotBlank()) launch(webUrl)
                    else { screen = screen.copy(error = result.errorMessage() ?: "无法打开机器人页面"); done(0L, "") }
                }
            } else {
                request(td("getWebAppLinkUrl", "chat_id" to chatId, "bot_user_id" to bot,
                    "web_app_short_name" to shortName, "start_parameter" to start, "allow_write_access" to true,
                    "parameters" to params)) { result ->
                    if (page != generation || screen.selected?.id != chatId) return@request
                    val webUrl = result.optString("url")
                    if (result.type == "webAppUrl" && webUrl.isNotBlank()) launch(webUrl)
                    else { screen = screen.copy(error = result.errorMessage() ?: "无法打开机器人页面"); done(0L, "") }
                }
            }
            return
        }
        launch(trimmed)
    }

    fun closeWebApp(launchId: Long) {
        if (screen.auth == Auth.READY && launchId > 0L)
            write(td("closeWebApp", "web_app_launch_id" to launchId))
    }

    fun sendCommand(account: Int, conversationId: Long, chatId: Long, command: String) {
        val chat = screen.selected ?: return
        if (screen.auth != Auth.READY || screen.account != account || generation != conversationId || chat.id != chatId ||
            chat.kind !in setOf(ChatKind.PRIVATE, ChatKind.GROUP) || !botCommand.matches(command)) return
        sendContent(chatId, textContent(command))
    }

    fun callbackQuery(account: Int, conversationId: Long, chatId: Long, messageId: Long, data: String,
        password: String?, answer: (String, Boolean, String?) -> Unit) {
        val chat = screen.selected ?: return
        if (screen.auth != Auth.READY || screen.account != account || generation != conversationId ||
            chat.id != chatId || messageId <= 0) return
        val payload = if (password != null) {
            td("callbackQueryPayloadDataWithPassword", "password" to password, "data" to data)
        } else {
            td("callbackQueryPayloadData", "data" to data)
        }
        val page = generation
        request(td("getCallbackQueryAnswer", "chat_id" to chatId, "message_id" to messageId,
            "payload" to payload)) { result ->
            if (page != generation) return@request
            if (result.type == "callbackQueryAnswer") {
                answer(result.optString("text"), result.optBoolean("show_alert"),
                    result.optString("url").takeIf { it.isNotBlank() })
            } else {
                answer(result.errorMessage() ?: "操作失败", false, null)
            }
        }
    }

    fun back() {
        if (screen.auth.canEditPhone) {
            screen = screen.copy(editingPhone = true, error = null)
            return
        }
        if (screen.selected != null) closeConversation() else showPanel(Panel.CHATS)
    }

    private fun closeConversation() {
        pendingJump = 0L
        sharedLoads.clear()
        loadedIndices.clear()
        generation++
        screen.selected?.let { write(td("closeChat", "chat_id" to it.id)) }
        pinnedRequest++
        screen = screen.copy(forwarding = null, selected = null, shared = emptyMap(), pinnedMessages = emptyList(), botCommands = emptyList(), bot = null, peer = null,
            messages = emptyList(), loadingHistory = false, hasOlder = true, sending = false, error = null,
            typing = emptyMap(), sponsoredMessages = emptyList(), sponsoredMessagesBetween = 0, sponsoredAtLatest = true,
            unreadAnchor = 0, unreadCount = 0)
    }

    fun preferences(previews: Boolean, timestamps: Boolean) {
        screen = screen.copy(previews = previews, timestamps = timestamps)
    }

    fun showPanel(panel: Panel) {
        if (screen.auth != Auth.READY) return
        closeConversation()
        val page = generation
        screen = screen.copy(panel = panel, query = "", results = emptyList(), people = emptyList(),
            messageResults = emptyList(), messageOffset = "", searchingMessages = false, sponsoredChats = emptyList(),
            devices = null, inactiveDays = 0, loadingDevices = false, savingProfile = false, profile = null,
            firstName = "", lastName = "", bioLoaded = false,
            searching = panel == Panel.SETTINGS || panel == Panel.PROFILE)
        when (panel) {
            Panel.SETTINGS, Panel.PROFILE -> request(td("getMe")) { user ->
                if (generation != page) return@request
                if (user.type != "user") {
                    screen = screen.copy(searching = false, error = user.errorMessage())
                    return@request
                }
                remember(user)
                val person = store.readUser(user)
                screen = screen.copy(profile = person, firstName = user.optString("first_name"), lastName = user.optString("last_name"))
                request(td("getUserFullInfo", "user_id" to person.id)) detail@{ info ->
                    if (generation != page) return@detail
                    val bio = info.optJSONObject("bio")?.optString("text").orEmpty()
                    screen = screen.copy(profile = screen.profile?.copy(bio = bio), bioLoaded = info.type == "userFullInfo",
                        searching = false, error = info.errorMessage())
                }
            }
            else -> Unit
        }
    }

    fun startSecret(person: Person) {
        val chat = screen.selected ?: return
        if (screen.auth != Auth.READY || chat.kind != ChatKind.PRIVATE || screen.searching ||
            person.id != privatePeerId(chat) || person.id == ownId || person.isBot || screen.peer?.id != person.id) return
        val page = generation
        screen = screen.copy(searching = true, error = null)
        request(td("createNewSecretChat", "user_id" to person.id)) { result ->
            if (generation != page) return@request
            screen = screen.copy(searching = false)
            if (result.type == "chat" && result.optJSONObject("type")?.type == "chatTypeSecret") {
                open(store.readChat(result))
            } else screen = screen.copy(error = result.errorMessage() ?: "无法建立秘密聊天")
        }
    }

    fun closeSecret(chatId: Long) {
        val chat = screen.selected ?: return
        if (chat.id == chatId && chat.kind == ChatKind.SECRET && chat.secretId != 0 && chat.secretState != SecretState.CLOSED)
            action(td("closeSecretChat", "secret_chat_id" to chat.secretId))
    }

    private var mentionRequest = 0L
    fun sponsorLink(url: String, fallback: () -> Unit) {
        val page = generation
        val ticket = ++mentionRequest
        fun current() = screen.auth == Auth.READY && page == generation && ticket == mentionRequest
        request(td("getInternalLinkType", "link" to url)) { link ->
            if (!current()) return@request
            when (link.type) {
                "internalLinkTypePublicChat", "internalLinkTypeBotStart" -> {
                    val handle = link.optString("chat_username").ifBlank { link.optString("bot_username") }
                    request(td("searchPublicChat", "username" to handle)) { chat ->
                        if (current()) {
                            if (chat.type == "chat") open(store.readChat(chat)) else fallback()
                        }
                    }
                }
                "internalLinkTypeMessage" -> request(td("getMessageLinkInfo", "url" to link.optString("url"))) { info ->
                    if (current()) {
                        val id = info.optLong("chat_id")
                        if (id != 0L) openForward(id, info.optJSONObject("message")?.optLong("id") ?: 0L, 0L)
                        else fallback()
                    }
                }
                else -> fallback()
            }
        }
    }

    fun openMention(chatId: Long, link: MessageLink) {
        if (screen.auth != Auth.READY || screen.selected?.id != chatId) return
        val query = when {
            link.userId > 0 -> td("createPrivateChat", "user_id" to link.userId, "force" to false)
            publicHandle.matches(link.url) -> td("searchPublicChat", "username" to link.url.drop(1))
            else -> return
        }
        val page = generation
        val ticket = ++mentionRequest
        request(query) { response ->
            if (page != generation || ticket != mentionRequest || screen.selected?.id != chatId) return@request
            if (response.type == "chat") open(store.readChat(response))
            else screen = screen.copy(error = response.errorMessage() ?: "无法打开链接")
        }
    }


    fun online(online: Boolean) {
        if (screen.auth == Auth.READY && !loggingOut && nextAccount == null)
            write(td("setOption", "name" to "online", "value" to td("optionValueBoolean", "value" to online)))
    }

    fun typing(chatId: Long) {
        val chat = screen.selected ?: return
        if (screen.auth != Auth.READY || chat.id != chatId ||
            (chat.kind == ChatKind.SECRET && chat.secretState != SecretState.READY)) return
        write(td("sendChatAction", "chat_id" to chatId,
            "business_connection_id" to "", "action" to td("chatActionTyping")))
    }

    fun openContent(chatId: Long, messageId: Long) {
        if (screen.auth != Auth.READY || messageId <= 0 ||
            (screen.selected?.id != chatId && screen.activePlayback?.chat != chatId)) return
        write(td("openMessageContent", "chat_id" to chatId, "message_id" to messageId))
    }

    private fun JSONObject?.sponsorAvatar(): Int = this?.optJSONObject("photo")?.let {
        td("messagePhoto", "photo" to it).attachment()?.previewId
    } ?: 0

    private fun loadAds(chat: Chat) {
        val page = generation
        val ticket = ++sponsoredRequest
        fun fetch() {
            request(td("getChatSponsoredMessages", "chat_id" to chat.id)) { result ->
                if (page != generation || ticket != sponsoredRequest || screen.selected?.id != chat.id) return@request
                val items = result.optJSONArray("messages") ?: run {
                    screen = screen.copy(sponsoredMessages = emptyList(), sponsoredMessagesBetween = 0)
                    return@request
                }
                val ads = (0 until items.length()).mapNotNull { i ->
                    val m = items.optJSONObject(i) ?: return@mapNotNull null
                    val sponsor = m.optJSONObject("sponsor")
                    val body = m.optJSONObject("content")?.let { content ->
                        val text = store.contentText(content)
                        Message(m.optLong("message_id"), text, false, 0, attachment = content.attachment(),
                            links = content.messageLinks(text), styles = content.messageStyles(text)).bubbleContent()
                    }
                    SponsoredMessage(m.optLong("message_id"), m.optString("title"), body?.text.orEmpty(),
                        sponsor?.optString("url").orEmpty(), sponsor?.optString("info").orEmpty(),
                        m.optString("button_text"), m.optBoolean("is_recommended"),
                        m.optBoolean("can_be_reported"), m.optString("additional_info"),
                        body, sponsor.sponsorAvatar(), m.optInt("accent_color_id", -1),
                        m.optJSONObject("content")?.type == "messageVideo")
                }
                screen = screen.copy(sponsoredMessages = ads,
                    sponsoredMessagesBetween = result.optInt("messages_between", 0).coerceAtLeast(0))
            }
        }
        when (chat.kind) {
            ChatKind.CHANNEL -> fetch()
            ChatKind.PRIVATE -> {
                val userId = chat.peerId.takeIf { it > 0 } ?: chat.id
                val person = store.person(userId)
                if (person?.isBot == true) fetch()
                else if (person == null) request(td("getUser", "user_id" to userId)) { user ->
                    if (user.type == "user" && store.readUser(user).isBot) fetch()
                }
            }
            else -> {}
        }
    }

    fun clickSponsored(chatId: Long, messageId: Long, isMedia: Boolean, fullscreen: Boolean) {
        if (screen.auth != Auth.READY) return
        write(td("clickChatSponsoredMessage", "chat_id" to chatId, "message_id" to messageId,
            "is_media_click" to isMedia, "from_fullscreen" to fullscreen))
    }

    fun viewSponsored(chatId: Long, messageId: Long) {
        if (screen.auth != Auth.READY || messageId == 0L) return
        write(td("viewMessages", "chat_id" to chatId, "message_ids" to JSONArray().put(messageId),
            "source" to td("messageSourceOther"), "force_read" to false))
    }

    fun viewSponsoredChat(uniqueId: Long) {
        if (screen.auth == Auth.READY && uniqueId != 0L && screen.panel == Panel.SEARCH &&
            screen.sponsoredChats.any { it.uniqueId == uniqueId })
            write(td("viewSponsoredChat", "sponsored_chat_unique_id" to uniqueId))
    }

    fun openSponsoredChat(uniqueId: Long, chatId: Long) {
        if (screen.auth != Auth.READY || uniqueId == 0L) return
        write(td("openSponsoredChat", "sponsored_chat_unique_id" to uniqueId))
        val cached = store.chat(chatId)
        if (cached != null) { open(cached); return }
        val page = generation
        request(td("getChat", "chat_id" to chatId)) { result ->
            if (page != generation) return@request
            if (result.type == "chat") open(store.readChat(result))
            else screen = screen.copy(error = result.errorMessage() ?: "无法打开赞助聊天")
        }
    }

    fun reportAd(kind: Int, chatId: Long, messageId: Long, uniqueId: Long, optionId: String, done: (JSONObject) -> Unit) {
        if (screen.auth != Auth.READY) return
        val query = when (kind) {
            0 -> td("reportChatSponsoredMessage", "chat_id" to chatId, "message_id" to messageId, "option_id" to optionId)
            1 -> td("reportSponsoredChat", "sponsored_chat_unique_id" to uniqueId, "option_id" to optionId)
            2 -> td("reportVideoMessageAdvertisement", "advertisement_unique_id" to uniqueId, "option_id" to optionId)
            else -> return
        }
        request(query) { done(it) }
    }

    fun videoAds(chatId: Long, messageId: Long, done: (VideoAdvertisements) -> Unit) {
        if (screen.auth != Auth.READY) return
        val page = generation
        val ticket = ++videoAdsRequest
        request(td("getMessageProperties", "chat_id" to chatId, "message_id" to messageId)) { props ->
            if (page != generation || ticket != videoAdsRequest) return@request
            if (!props.optBoolean("can_get_video_advertisements")) { done(VideoAdvertisements()); return@request }
            request(td("getVideoMessageAdvertisements", "chat_id" to chatId, "message_id" to messageId)) { result ->
                if (page != generation || ticket != videoAdsRequest) return@request
                val arr = result.optJSONArray("advertisements") ?: run { done(VideoAdvertisements()); return@request }
                val items = (0 until arr.length()).mapNotNull { i ->
                    val a = arr.optJSONObject(i) ?: return@mapNotNull null
                    val sponsor = a.optJSONObject("sponsor")
                    VideoAdvertisement(a.optLong("unique_id"), a.optString("title"), a.optString("text"),
                        sponsor?.optString("url").orEmpty(), sponsor?.optString("info").orEmpty(),
                        a.optString("additional_info"), a.optBoolean("can_be_reported"),
                        a.optInt("min_display_duration"), a.optInt("max_display_duration"), sponsor.sponsorAvatar())
                }
                done(VideoAdvertisements(items, result.optInt("start_delay"), result.optInt("between_delay")))
            }
        }
    }

    fun viewVideoAd(uniqueId: Long) {
        if (screen.auth == Auth.READY && uniqueId != 0L)
            write(td("viewVideoMessageAdvertisement", "advertisement_unique_id" to uniqueId))
    }

    fun clickVideoAd(uniqueId: Long, url: String) {
        if (screen.auth == Auth.READY && uniqueId != 0L)
            write(td("clickVideoMessageAdvertisement", "advertisement_unique_id" to uniqueId))
    }

    fun search(query: String) {
        if (screen.panel != Panel.SEARCH || screen.selected != null) return
        val term = query.trim()
        if (term == screen.query.trim() && screen.error == null) {
            screen = screen.copy(query = query)
            return
        }
        val page = ++generation
        screen = screen.copy(query = query, searching = term.isNotEmpty(), results = emptyList(),
            messageResults = emptyList(), messageOffset = "", searchingMessages = false,
            sponsoredChats = emptyList(), personalResults = 0, error = null)
        if (term.isEmpty()) return
        // TDLib supplies updateNewChat before referring to a previously unknown chat ID.
        val adsTicket = ++searchAdsRequest
        request(td("getSearchSponsoredChats", "query" to term)) { response ->
            if (generation != page || adsTicket != searchAdsRequest) return@request
            val items = response.optJSONArray("chats") ?: return@request
            val chats = MutableList<SponsoredChat?>(items.length()) { null }
            var left = items.length()
            fun publish() {
                if (generation == page && adsTicket == searchAdsRequest) {
                    val list = chats.filterNotNull()
                    screen = screen.copy(sponsoredChats = list)
                }
            }
            if (left == 0) publish()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: run { left--; null } ?: continue
                val uniqueId = item.optLong("unique_id")
                val chatId = item.optLong("chat_id")
                val sponsor = item.optString("sponsor_info")
                val info = item.optString("additional_info")
                val cached = store.chat(chatId)
                if (cached != null) {
                    chats[i] = SponsoredChat(uniqueId, chatId, cached, sponsor, info)
                    if (--left == 0) publish()
                } else {
                    request(td("getChat", "chat_id" to chatId)) { result ->
                        if (generation != page || adsTicket != searchAdsRequest) return@request
                        if (result.type == "chat") chats[i] = SponsoredChat(uniqueId, chatId, store.readChat(result), sponsor, info)
                        if (--left == 0) publish()
                    }
                }
            }
        }
        searchMessages(term, "")
        val requests = listOf(td("searchChats", "query" to term, "type_filter" to JSONObject.NULL, "limit" to 50),
            td("searchChatsOnServer", "query" to term, "type_filter" to JSONObject.NULL, "limit" to 50),
            td("searchPublicChats", "query" to term, "type_filter" to JSONObject.NULL))
        val groups = List(requests.size) { mutableListOf<Chat>() }
        var remaining = requests.size
        var successes = 0
        requests.forEachIndexed { index, queryObject ->
            request(queryObject) { response ->
                if (generation != page) return@request
                if (response.type == "chats") successes++
                groups[index].addAll(response.ids("chat_ids").mapNotNull(store::chat))
                remaining--
                screen = screen.copy(results = groups.flatten().distinctBy { it.id }, searching = remaining > 0,
                    personalResults = (groups[0] + groups[1]).distinctBy { it.id }.size,
                    error = if (remaining == 0 && successes == 0) response.errorMessage() else null)
            }
        }
    }

    fun moreSearchMessages() {
        if (screen.panel != Panel.SEARCH || screen.selected != null || screen.searchingMessages || screen.messageOffset.isEmpty()) return
        searchMessages(screen.query.trim(), screen.messageOffset)
    }

    private fun searchMessages(term: String, offset: String) {
        val page = generation
        screen = screen.copy(searchingMessages = true)
        request(td("searchMessages", "chat_list" to JSONObject.NULL, "query" to term, "offset" to offset,
            "limit" to 50, "filter" to JSONObject.NULL, "chat_type_filter" to JSONObject.NULL,
            "min_date" to 0, "max_date" to 0)) { result ->
            if (page != generation) return@request
            val rows = result.optJSONArray("messages")
            if (rows == null) {
                screen = screen.copy(searchingMessages = false, error = result.errorMessage())
                return@request
            }
            val hits = (0 until rows.length()).mapNotNull { index ->
                val raw = rows.getJSONObject(index)
                val chat = store.chat(raw.optLong("chat_id")) ?: return@mapNotNull null
                SearchHit(chat, store.message(raw, chat.kind == ChatKind.SECRET))
            }
            screen = screen.copy(searchingMessages = false,
                messageResults = (screen.messageResults + hits).distinctBy { it.chat.id to it.message.id },
                messageOffset = result.optString("next_offset").takeUnless { it == offset }.orEmpty())
        }
    }

    private fun JSONObject.ids(key: String): List<Long> {
        val values = optJSONArray(key) ?: return emptyList()
        return (0 until values.length()).map { values.getLong(it) }
    }

    fun viewed(account: Int, conversationId: Long, chatId: Long, ids: List<Long>) {
        val chat = screen.selected ?: return
        if (screen.auth != Auth.READY || screen.account != account || screen.conversationId != conversationId ||
            chat.id != chatId || ids.isEmpty()) return
        write(td("viewMessages", "chat_id" to chatId, "message_ids" to JSONArray(ids),
            "source" to td("messageSourceChatHistory"), "force_read" to false))
        if (chat.markedUnread) write(td("toggleChatIsMarkedAsUnread", "chat_id" to chatId, "is_marked_as_unread" to false))
    }

    private var pendingJump = 0L
    private var jumpRequest = 0L

    fun loadOlder() {
        val chat = screen.selected ?: return
        if (screen.loadingHistory || !screen.hasOlder) return
        val page = generation
        val cursor = screen.messages.firstOrNull()?.id ?: 0L
        screen = screen.copy(loadingHistory = true)
        request(td("getChatHistory", "chat_id" to chat.id, "from_message_id" to cursor,
            "offset" to 0, "limit" to 40, "only_local" to false)) { result ->
            if (page != generation) return@request
            screen = screen.copy(loadingHistory = false, error = result.errorMessage())
            if (pendingJump != 0L) {
                val target = pendingJump
                pendingJump = 0L
                jumpToMessage(chat.id, target)
            }
            val batch = result.optJSONArray("messages") ?: return@request
            val older = (0 until batch.length()).map { store.message(batch.getJSONObject(it), chat.kind == ChatKind.SECRET) }
            screen = screen.copy(messages = (screen.messages + older).distinctBy { it.id }.sortedBy { it.id },
                hasOlder = older.any { cursor == 0L || it.id < cursor })
        }
    }

    private val sharedLoads = mutableMapOf<SharedIndex, MutableList<(Boolean) -> Unit>>()
    private val loadedIndices = mutableSetOf<SharedIndex>()

    fun loadShared(account: Int, conversation: Long, chatId: Long, index: SharedIndex, done: (Boolean) -> Unit) {
        if (screen.account != account || screen.conversationId != conversation || screen.selected?.id != chatId ||
            screen.selected?.kind == ChatKind.SECRET) return done(false)
        if (index in loadedIndices) return done(true)
        sharedLoads[index]?.let { it.add(done); return }
        val callbacks = mutableListOf(done)
        sharedLoads[index] = callbacks
        readIndex(chatId, index, { sharedLoads[index] === callbacks }, { batch ->
            if (batch.isNotEmpty()) screen = screen.copy(shared = screen.shared + batch.associateBy { it.id })
        }) { ok ->
            sharedLoads.remove(index)
            if (ok) loadedIndices.add(index)
            callbacks.forEach { it(ok) }
        }
    }

    // TDLib caps filtered results at 100. Never walk chat history or expose cursors to the UI.
    private fun readIndex(chatId: Long, index: SharedIndex, active: () -> Boolean,
                          consume: (List<Message>) -> Unit, done: (Boolean) -> Unit) {
        fun read(cursor: Long) {
            searchPage(chatId, "", cursor, index.filter, background = true) { batch, next ->
                if (!active()) return@searchPage
                consume(batch)
                if (next > 0 && (cursor == 0L || next < cursor)) read(next) else done(next == 0L)
            }
        }
        read(0L)
    }

    fun searchChatMessages(chatId: Long, query: String, fromMessageId: Long, done: (List<Message>, Long) -> Unit) {
        val chat = screen.selected ?: return
        if (chat.id != chatId || chat.kind == ChatKind.SECRET || query.isBlank()) { done(emptyList(), 0L); return }
        searchPage(chatId, query, fromMessageId, "searchMessagesFilterEmpty", done = done)
    }

    private fun searchPage(chatId: Long, query: String, fromMessageId: Long, filter: String,
                           background: Boolean = false, done: (List<Message>, Long) -> Unit) {
        val page = generation
        request(td("searchChatMessages", "chat_id" to chatId, "topic_id" to JSONObject.NULL, "query" to query,
            "sender_id" to JSONObject.NULL, "from_message_id" to fromMessageId, "offset" to 0, "limit" to 100,
            "filter" to td(filter))) { result ->
            if (!background && page != generation) { done(emptyList(), 0L); return@request }
            if (result.type != "foundChatMessages") { done(emptyList(), if (query.isEmpty()) -1L else 0L); return@request }
            val arr = result.optJSONArray("messages")
            val list = arr?.let { a -> (0 until a.length()).map { i -> store.message(a.getJSONObject(i), false) } }.orEmpty()
            done(list, result.optLong("next_from_message_id"))
        }
    }

    fun jumpToPlayback(key: PlaybackKey) {
        if (screen.activePlayback != key || !key.valid(screen) || key.message <= 0 ||
            screen.playbackQueue.none { it.id == key.message && it.attachment?.fileId == key.fileId }) return
        if (screen.selected?.id == key.chat && !screen.loadingHistory) jumpToMessage(key.chat, key.message)
        else openForward(key.chat, key.message, 0)
    }

    fun jumpToMessage(chatId: Long, messageId: Long) {
        val chat = screen.selected ?: return
        if (chat.id != chatId || messageId == 0L) return
        val token = ++jumpRequest
        pendingJump = 0L
        if (screen.messages.any { it.id == messageId }) {
            screen = screen.copy(jumpTarget = messageId)
            return
        }
        if (screen.loadingHistory) {
            pendingJump = messageId
            return
        }
        val page = generation
        request(td("getChatHistory", "chat_id" to chatId, "from_message_id" to messageId,
            "offset" to -20, "limit" to 40, "only_local" to false)) { result ->
            if (page != generation || token != jumpRequest || screen.selected?.id != chatId) return@request
            val batch = result.optJSONArray("messages")
            if (batch == null) {
                screen = screen.copy(error = result.errorMessage() ?: "无法读取该消息")
                return@request
            }
            val around = (0 until batch.length()).map {
                store.message(batch.getJSONObject(it), chat.kind == ChatKind.SECRET)
            }
            if (around.none { it.id == messageId }) {
                screen = screen.copy(error = "无法读取该消息")
                return@request
            }
            screen = screen.copy(messages = around.sortedBy { it.id }, hasOlder = true, jumpTarget = messageId,
                sponsoredAtLatest = false)
        }
    }

    fun clearJumpTarget() {
        if (screen.jumpTarget != 0L) screen = screen.copy(jumpTarget = 0)
    }

    private fun action(query: JSONObject) {
        val page = generation
        request(query) { result ->
            if (generation != page) return@request
            if (query.type == "leaveChat" && result.type == "ok" && screen.selected?.id == query.optLong("chat_id")) {
                showPanel(Panel.CHATS)
                return@request
            }
            val notice = when (result.type) {
                "chatJoinResultRequestSent" -> "已发送加入申请"
                "chatJoinResultGuardBotApprovalRequired" -> "需要通过机器人验证"
                "chatJoinResultDeclined" -> "加入申请被拒绝"
                "messages" -> if (result.optJSONArray("messages")?.optJSONObject(0) == null) "转发失败" else null
                else -> result.errorMessage()
            }
            screen = screen.copy(error = notice)
            if (result.type == "message") screen = store.upsert(screen, result)
        }
    }

    fun groupInfo(chatId: Long, done: (ProfileInfo) -> Unit) {
        val chat = screen.selected ?: return
        if (chat.id != chatId) return
        val page = generation
        if (chat.kind == ChatKind.PRIVATE) {
            val userId = privatePeerId(chat)
            var blocked: Boolean? = null
            fun finish(person: Person?, handle: String, description: String) {
                if (page != generation) return
                val updatedPerson = person?.copy(bio = description)
                if (updatedPerson != null) store.setBio(userId, description)
                val botUpdated = screen.bot?.let { b ->
                    if (b.userId == userId) b.copy(description = description, username = b.username.ifBlank { handle }) else b
                }
                screen = screen.copy(
                    peer = if (updatedPerson != null && (screen.peer == null || screen.peer?.id == userId))
                        updatedPerson else screen.peer,
                    bot = botUpdated ?: screen.bot)
                done(ProfileInfo(handle, description, blocked = blocked))
            }
            val cached = store.person(userId) ?: screen.peer?.takeIf { it.id == userId }
            request(td("getUserFullInfo", "user_id" to userId)) { full ->
                if (page != generation) return@request
                if (full.type == "error") {
                    val botDescription = screen.bot?.description.orEmpty()
                    val existingBio = cached?.bio.orEmpty()
                    finish(cached, cached?.username.orEmpty(), botDescription.ifBlank { existingBio })
                    return@request
                }
                val bio = full.optJSONObject("bio")?.optString("text").orEmpty()
                blocked = full.optJSONObject("block_list")?.type == "blockListMain"
                val botInfo = full.optJSONObject("bot_info")
                val botDescription = botInfo?.optString("description").orEmpty()
                    .ifBlank { botInfo?.optString("short_description").orEmpty() }
                val description = botDescription.ifBlank { bio }
                val current = store.person(userId) ?: screen.peer?.takeIf { it.id == userId }
                if (current != null) finish(current, current.username, description)
                else request(td("getUser", "user_id" to userId)) user@{ result ->
                    if (page != generation) return@user
                    if (result.type != "user") { finish(null, "", description); return@user }
                    val person = store.readUser(result)
                    finish(person, person.username, description)
                }
            }
            return
        }
        if (chat.kind !in setOf(ChatKind.GROUP, ChatKind.CHANNEL)) return
        request(td("getChat", "chat_id" to chatId)) { result ->
            if (page != generation) return@request
            val key = if (chat.supergroup) "supergroup_id" else "basic_group_id"
            val id = result.optJSONObject("type")?.optLong(key) ?: 0L
            if (id <= 0) { done(ProfileInfo()); return@request }
            val method = if (chat.supergroup) "getSupergroup" else "getBasicGroup"
            request(td(method, key to id)) summary@{ group ->
                if (page != generation) return@summary
                request(td(method + "FullInfo", key to id)) { full ->
                    if (page == generation) done(groupProfileInfo(group, full))
                }
            }
        }
    }

    fun profileList(chatId: Long, kind: ProfileList, done: (List<ProfileEntry>, String?) -> Unit) {
        val chat = screen.selected?.takeIf { it.id == chatId } ?: return
        val page = generation
        val query = if (kind == ProfileList.COMMON) {
            if (chat.kind != ChatKind.PRIVATE) return
            td("getGroupsInCommon", "user_id" to privatePeerId(chat), "offset_chat_id" to 0, "limit" to 100)
        } else td("searchChatMembers", "chat_id" to chatId, "query" to "", "limit" to 100,
            "filter" to td(if (kind == ProfileList.ADMINS) "chatMembersFilterAdministrators" else "chatMembersFilterMembers"))
        request(query) { result ->
            if (generation != page) return@request
            val entries = if (kind == ProfileList.COMMON) result.ids("chat_ids").mapNotNull { id ->
                store.chat(id)?.let { ProfileEntry(id, it.title) }
            } else {
                val members = result.optJSONArray("members") ?: JSONArray()
                (0 until members.length()).mapNotNull { index ->
                    val id = members.getJSONObject(index).optJSONObject("member_id")?.optLong("user_id") ?: 0L
                    if (id == 0L) null else ProfileEntry(id, store.person(id)?.name ?: id.toString())
                }
            }
            done(entries, result.errorMessage())
        }
    }

    fun profileChange(chatId: Long, change: ProfileChange, done: (String?) -> Unit) {
        val chat = screen.selected?.takeIf { it.id == chatId } ?: return
        val page = generation
        val query = when (change) {
            is ProfileChange.Description -> {
                if (chat.kind != ChatKind.CHANNEL && chat.kind != ChatKind.GROUP) return
                td("setChatDescription", "chat_id" to chatId, "description" to change.text)
            }
            else -> {
                val id = privatePeerId(chat)
                if (chat.kind != ChatKind.PRIVATE || (store.person(id)?.isBot != true && screen.bot?.userId != id)) return
                when (change) {
                    is ProfileChange.BlockBot -> td("setMessageSenderBlockList", "sender_id" to td("messageSenderUser", "user_id" to id)).apply {
                        if (change.blocked) put("block_list", td("blockListMain"))
                    }
                    is ProfileChange.InviteBot -> td("addChatMember", "chat_id" to change.target, "user_id" to id, "forward_limit" to 0)
                    else -> return
                }
            }
        }
        request(query) { result ->
            if (page != generation) return@request
            val failed = (result.optJSONArray("failed_to_add_members")?.length() ?: 0) > 0
            done(if (failed) "添加失败" else result.errorMessage())
        }
    }

    fun membership(chatId: Long, join: Boolean) {
        val chat = screen.selected ?: return
        if (chat.id != chatId || chat.kind == ChatKind.PRIVATE || chat.kind == ChatKind.SECRET) return
        action(td(if (join) "joinChat" else "leaveChat", "chat_id" to chatId))
    }

    fun pin(chatId: Long, pinned: Boolean) {
        if (screen.chats.none { it.id == chatId }) return
        action(td("toggleChatIsPinned", "chat_id" to chatId, "chat_list" to chatList(), "is_pinned" to pinned))
    }

    fun pinMessage(chatId: Long, messageId: Long, pinned: Boolean) {
        val chat = screen.selected ?: return
        if (chat.id != chatId || chat.kind == ChatKind.SECRET) return
        val query = if (pinned) {
            td("pinChatMessage", "chat_id" to chatId, "message_id" to messageId,
                "disable_notification" to false, "only_for_self" to false)
        } else td("unpinChatMessage", "chat_id" to chatId, "message_id" to messageId)
        permitted(chatId, messageId, "can_be_pinned", query)
    }

    private fun permitted(chatId: Long, messageId: Long, permission: String, query: JSONObject) {
        fun known() = screen.messages.any { it.id == messageId } || screen.pinnedMessages.any { it.id == messageId }
        if (screen.selected?.id != chatId || !known()) return
        if (screen.selected?.kind == ChatKind.SECRET && (permission != "can_be_replied" ||
            screen.selected?.secretState != SecretState.READY)) return
        val page = generation
        request(td("getMessageProperties", "chat_id" to chatId, "message_id" to messageId)) { props ->
            if (page != generation || !known()) return@request
            if (props.optBoolean(permission)) action(query)
            else screen = screen.copy(error = props.errorMessage() ?: "此消息不支持该操作")
        }
    }

    var parseMarkdown: (JSONObject) -> JSONObject = { it }
    private fun formatted(text: String) = parseMarkdown(td("formattedText", "text" to text, "entities" to JSONArray()))
    private fun textContent(text: String) = td("inputMessageText", "text" to formatted(text))

    fun reply(chatId: Long, messageId: Long, text: String) {
        if (text.isBlank()) return
        permitted(chatId, messageId, "can_be_replied", td("sendMessage", "chat_id" to chatId,
            "reply_to" to td("inputMessageReplyToMessage", "message_id" to messageId),
            "input_message_content" to textContent(text)))
    }

    fun forward(chatId: Long, messageId: Long, targetId: Long) {
        if (screen.chats.none { it.id == targetId && it.kind != ChatKind.SECRET }) return
        permitted(chatId, messageId, "can_be_forwarded", td("forwardMessages", "from_chat_id" to chatId,
            "chat_id" to targetId, "message_ids" to JSONArray().put(messageId)))
    }

    fun edit(chatId: Long, messageId: Long, text: String) {
        if (text.isBlank() || screen.messages.none { it.id == messageId && it.editableText }) return
        permitted(chatId, messageId, "can_be_edited", td("editMessageText", "chat_id" to chatId,
            "message_id" to messageId, "input_message_content" to textContent(text)))
    }

    fun selectedAction(chatId: Long, conversation: Long, ids: List<Long>, target: Long?) =
        checkedBatch(chatId, conversation, ids, target?.let { setOf(it) })

    fun forwardChats(folder: Int, term: String, done: (List<Chat>) -> Unit) {
        val list = if (folder == 0) td("chatListMain") else td("chatListFolder", "chat_folder_id" to folder)
        val query = if (term.isEmpty()) td("getChats", "chat_list" to list, "limit" to 200)
            else td("searchChats", "query" to term, "limit" to 100)
        request(query) { done(it.ids("chat_ids").mapNotNull(store::chat)) }
    }

    fun prepareForward(account: Int, conversation: Long, ids: List<Long>, target: Long) {
        val source = screen.selected ?: return
        val wanted = ids.toSortedSet()
        if (screen.auth != Auth.READY || screen.account != account || screen.conversationId != conversation ||
            source.kind == ChatKind.SECRET || wanted.size !in 1..100 || wanted.first() <= 0 || screen.sending) return
        val known = (screen.pinnedMessages + screen.messages).associateBy { it.id }
        val items = wanted.map { key -> known[key]?.takeIf { it.shareable && !it.selfDestruct } ?: return }
        routeForward(ForwardDraft(account, source.id, source.title, items), target)
    }

    private fun routeForward(draft: ForwardDraft, target: Long) {
        val page = generation
        val prior = screen.forwarding
        fun route(chat: Chat?) {
            if (generation != page || screen.forwarding !== prior || screen.auth != Auth.READY) return
            if (chat == null || chat.id != target || !chat.acceptsForward) {
                screen = screen.copy(error = "暂时无法转发，请重试")
                return
            }
            if (screen.selected?.id != target) open(chat)
            if (screen.forwarding != draft) screen = screen.copy(forwarding = draft)
        }
        if (target == ownId && target > 0 && store.chat(target) == null) {
            request(td("createPrivateChat", "user_id" to target, "force" to false)) {
                route(if (it.type == "chat") store.readChat(it) else null)
            }
        } else route(store.chat(target))
    }

    fun changeForward(draft: ForwardDraft, next: ForwardDraft?, target: Long) {
        if (screen.forwarding !== draft || screen.sending || draft.account != screen.account) return
        if (next == null) screen = screen.copy(forwarding = null)
        else if (next.items.isNotEmpty() && next == draft.copy(items = draft.items.filter { it in next.items },
                copy = next.copy, removeCaption = next.removeCaption) && (!next.removeCaption || next.copy))
            routeForward(next, target)
    }

    fun sendForward(draft: ForwardDraft, comment: String, accepted: () -> Unit) {
        val target = screen.selected ?: return
        val page = generation
        fun current() = page == generation && screen.forwarding === draft && screen.auth == Auth.READY && screen.account == draft.account
        if (!current() || screen.sending || !target.acceptsForward) return
        screen = screen.copy(sending = true, error = null)
        fun fail(result: JSONObject) {
            screen = screen.copy(sending = false, error = result.errorMessage() ?: "转发失败")
        }
        fun submit() {
            val bubbles = draft.items.conversationRows()
            val delivered = mutableSetOf<Long>()
            var pendingCount = bubbles.size
            var error: String? = null
            for (bubble in bubbles) request(td("forwardMessages", "chat_id" to target.id, "from_chat_id" to draft.source,
                "message_ids" to JSONArray(bubble.map { it.id }), "send_copy" to draft.copy,
                "remove_caption" to draft.removeCaption)) { result ->
                if (!current()) return@request
                val sent = result.optJSONArray("messages")
                bubble.forEachIndexed { index, item ->
                    if (sent?.optJSONObject(index) != null) delivered.add(item.id)
                    else if (error == null) error = result.errorMessage() ?: "转发失败"
                }
                if (--pendingCount == 0) {
                    val missed = draft.items.filterNot { it.id in delivered }
                    screen = screen.copy(sending = false, forwarding = when {
                        missed.isEmpty() -> null
                        delivered.isEmpty() -> draft
                        else -> draft.copy(items = missed)
                    }, error = error)
                }
            }
        }
        var remaining = draft.items.size
        for (item in draft.items) request(td("getMessageProperties", "chat_id" to draft.source, "message_id" to item.id)) { props ->
            if (!current() || remaining <= 0) return@request
            if (!props.optBoolean("can_be_forwarded") || draft.copy && !props.optBoolean("can_be_copied") ||
                screen.selected?.acceptsForward != true) {
                remaining = 0
                fail(props)
            } else if (--remaining == 0) {
                if (comment.isBlank()) submit()
                else request(td("sendMessage", "chat_id" to target.id, "input_message_content" to textContent(comment))) sent@{ result ->
                    if (!current()) return@sent
                    if (result.type != "message") fail(result) else { accepted(); submit() }
                }
            }
        }
    }

    fun forwardToMany(chatId: Long, conversation: Long, ids: List<Long>, targets: Set<Long>) {
        if (targets.isEmpty()) return
        if (ownId > 0 && ownId in targets && store.chat(ownId) == null) {
            request(td("createPrivateChat", "user_id" to ownId, "force" to false)) {
                if (screen.conversationId != conversation) return@request
                if (store.chat(ownId) != null) checkedBatch(chatId, conversation, ids, targets)
                else screen = screen.copy(error = "暂时无法转发，请重试")
            }
        } else checkedBatch(chatId, conversation, ids, targets)
    }

    private fun checkedBatch(chatId: Long, conversation: Long, ids: List<Long>, targets: Set<Long>?) {
        val chat = screen.selected ?: return
        val chosen = ids.toSortedSet()
        if (chosen.size !in 1..100 || chosen.first() <= 0 || chat.id != chatId) return
        val page = generation
        fun valid() = generation == page && screen.auth == Auth.READY && screen.conversationId == conversation &&
            screen.selected?.id == chatId && (targets == null || chat.kind != ChatKind.SECRET &&
            targets.all { store.chat(it)?.canReceiveForward(chatId) == true }) &&
            (if (targets == null) screen.messages else (screen.messages + screen.pinnedMessages).distinctBy { it.id })
                .count { it.id in chosen && (targets == null || !it.selfDestruct && it.shareable) } == chosen.size
        val personal = chat.kind == ChatKind.PRIVATE || chat.kind == ChatKind.SECRET
        val permission = when {
            targets != null -> "can_be_forwarded"
            personal -> "can_be_deleted_only_for_self"
            else -> "can_be_deleted_for_all_users"
        }
        if (!valid()) return
        var remaining = chosen.size
        var denied = false
        for (id in chosen) request(td("getMessageProperties", "chat_id" to chatId, "message_id" to id)) { result ->
            if (denied || page != generation) return@request
            if (!result.optBoolean(permission)) {
                denied = true
                screen = screen.copy(error = result.errorMessage() ?: "此消息不支持该操作")
            } else if (--remaining == 0 && valid()) {
                if (targets == null) action(td("deleteMessages", "chat_id" to chatId, "message_ids" to JSONArray(chosen), "revoke" to !personal))
                else {
                    val known = (screen.pinnedMessages + screen.messages).associateBy { it.id }
                    val bubbles = chosen.map(known::getValue).conversationRows()
                    for (target in targets) for (bubble in bubbles) request(td("forwardMessages", "from_chat_id" to chatId,
                        "chat_id" to target, "message_ids" to JSONArray(bubble.map { it.id }))) sent@{ response ->
                        if (generation != page) return@sent
                        val sent = response.optJSONArray("messages")
                        if (bubble.indices.any { sent?.optJSONObject(it) == null })
                            screen = screen.copy(error = response.errorMessage() ?: "转发失败")
                    }
                }
            }
        }
    }

    fun vote(chatId: Long, messageId: Long, ballot: PollBallot, choices: List<Int>) {
        if (screen.selected?.id != chatId || screen.messages.find { it.id == messageId }?.poll != ballot ||
            !ballot.accepts(choices)) return
        action(td("setPollAnswer", "chat_id" to chatId, "message_id" to messageId, "option_ids" to JSONArray(choices.sorted())))
    }

    fun delete(chatId: Long, messageId: Long) {
        val chat = screen.selected ?: return
        if (chat.id != chatId || screen.messages.none { it.id == messageId }) return
        val private = chat.kind == ChatKind.PRIVATE || chat.kind == ChatKind.SECRET
        val permission = if (private) "can_be_deleted_only_for_self" else "can_be_deleted_for_all_users"
        val page = generation
        request(td("getMessageProperties", "chat_id" to chatId, "message_id" to messageId)) { props ->
            if (page != generation || screen.selected?.id != chatId || screen.messages.none { it.id == messageId }) return@request
            if (props.optBoolean(permission)) action(td("deleteMessages", "chat_id" to chatId,
                "message_ids" to JSONArray().put(messageId), "revoke" to !private))
            else screen = screen.copy(error = props.errorMessage() ?: "此消息不支持该操作")
        }
    }

    fun send(text: String, failed: () -> Unit = {}) {
        val chat = screen.selected ?: return failed()
        if (text.isBlank() || chat.kind == ChatKind.CHANNEL && !chat.canSend) return failed()
        if (chat.kind == ChatKind.SECRET && chat.secretState != SecretState.READY) {
            screen = screen.copy(error = "秘密聊天尚未就绪或不支持此附件")
            return failed()
        }
        // Text requests are independent: TDLib assigns and reconciles each temporary message ID.
        val page = generation
        screen = screen.copy(error = null)
        request(td("sendMessage", "chat_id" to chat.id, "input_message_content" to textContent(text))) { result ->
            if (result.type != "message") failed()
            if (page != generation) return@request
            screen = if (result.type == "message") store.upsert(screen, result).copy(sentCount = screen.sentCount + 1)
                else screen.copy(error = result.errorMessage() ?: "发送失败")
        }
    }

    fun sendFiles(account: Int, conversation: Long, chatId: Long, files: List<OutgoingFile>, caption: String) {
        if (account != screen.account || conversation != screen.conversationId || files.size !in 1..10) return
        val kind = files.first().kind
        if (kind == MediaKind.STICKER || kind == MediaKind.VOICE && files.size > 1) return
        if (!files.all { it.kind == kind } && !files.all { it.kind == MediaKind.PHOTO || it.kind == MediaKind.VIDEO }) return
        val contents = files.map { it.kind.content(it.path, it.width, it.height, it.duration) }
        if (caption.isNotBlank()) contents.first().put("caption", formatted(caption))
        if (contents.size == 1) sendContent(chatId, contents.single())
        else sendRequest(chatId, td("sendMessageAlbum", "chat_id" to chatId, "input_message_contents" to JSONArray(contents)))
    }

    fun loadSavedGifs() {
        val chat = screen.selected ?: return
        if (chat.kind == ChatKind.SECRET) return
        val page = generation
        request(td("getSavedAnimations")) { result ->
            if (page != generation) return@request
            val items = result.optJSONArray("animations") ?: JSONArray()
            val gifs = (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val file = item.optJSONObject("animation")?.optInt("id") ?: return@mapNotNull null
                if (file <= 0) return@mapNotNull null
                SavedGif(file, item.optJSONObject("thumbnail")?.optJSONObject("file")?.optInt("id") ?: 0,
                    item.optString("file_name"), item.optInt("width"), item.optInt("height"), item.optInt("duration"))
            }.distinctBy { it.fileId }
            screen = screen.copy(savedGifs = gifs, error = result.errorMessage())
        }
    }

    fun sendGif(chatId: Long, gif: SavedGif) {
        if (gif !in screen.savedGifs || screen.selected?.kind == ChatKind.SECRET) return
        val input = td("inputAnimation", "animation" to td("inputFileId", "id" to gif.fileId),
            "width" to gif.width, "height" to gif.height, "duration" to gif.duration)
        sendContent(chatId, td("inputMessageAnimation", "animation" to input))
    }

    fun loadStickers() {
        if (screen.selected == null) return
        val page = generation
        request(td("getFavoriteStickers")) { result ->
            if (page != generation) return@request
            val items = result.optJSONArray("stickers") ?: JSONArray()
            val stickers = (0 until items.length()).map { index ->
                val item = items.getJSONObject(index)
                FavoriteSticker(item.getJSONObject("sticker").getInt("id"), item.optString("emoji"),
                    item.optInt("width"), item.optInt("height"))
            }
            screen = screen.copy(stickers = stickers, error = result.errorMessage())
        }
    }

    fun sendSticker(chatId: Long, sticker: FavoriteSticker) {
        if (sticker !in screen.stickers || screen.selected?.kind == ChatKind.SECRET) return
        val input = td("inputSticker", "sticker" to td("inputFileId", "id" to sticker.fileId),
            "width" to sticker.width, "height" to sticker.height)
        sendContent(chatId, td("inputMessageSticker", "sticker" to input, "emoji" to sticker.emoji))
    }

    var downloadActivity: (Boolean) -> Unit = {}
    private var transfers = 0
    private fun clearDownloads() {
        val waiting = resolving.values.toList()
        resolving.clear()
        waiting.forEach { group -> group.forEach { it.complete(null) } }
        if (transfers > 0) downloadActivity(false)
        transfers = 0
    }
    private fun transfer(query: JSONObject, reply: (JSONObject) -> Unit) {
        if (++transfers == 1) downloadActivity(true)
        request(query) { response ->
            if (--transfers == 0) downloadActivity(false)
            reply(response)
        }
    }
    private val resolving = mutableMapOf<Int, MutableList<kotlinx.coroutines.CompletableDeferred<String?>>>()
    fun resolve(account: Int, fileId: Int, priority: Int, result: kotlinx.coroutines.CompletableDeferred<String?>) {
        if (screen.account != account || screen.auth != Auth.READY || fileId <= 0 || !result.isActive) {
            result.complete(null)
            return
        }
        resolving[fileId]?.let { it.add(result); return }
        resolving[fileId] = mutableListOf(result)
        // Automatic thumbnails must not start a foreground service.
        val submit = if (priority > 6) ::transfer else ::request
        submit(td("downloadFile", "file_id" to fileId, "priority" to priority, "offset" to 0,
            "limit" to 0, "synchronous" to true)) { response ->
            val path = response.optJSONObject("local")?.takeIf { it.optBoolean("is_downloading_completed") }
                ?.optString("path")?.takeIf { it.isNotBlank() }
            resolving.remove(fileId)?.forEach { it.complete(path) }
        }
    }



    private var queueSource: Pair<Long, MediaKind>? = null
    private var queueRevision = 0L
    private val removedTracks = mutableSetOf<Long>()

    // Only the current chat or the previously validated queue may supply a track.
    fun playback(key: PlaybackKey?) {
        val accepted = key?.takeIf { screen.playableMedia(it.account, it.chat, it.message)?.fileId == it.fileId }
        val tracks = accepted?.let { screen.audioQueue(it) }.orEmpty()
        screen = screen.copy(activePlayback = accepted, playbackQueue = tracks)
        val kind = tracks.firstOrNull()?.attachment?.kind
        val source = if (accepted != null && kind != null) accepted.chat to kind else null
        if (source == queueSource) return
        queueSource = source
        val ticket = ++queueRevision
        removedTracks.clear()
        if (source == null) return
        val indices = if (kind == MediaKind.VOICE) listOf(SharedIndex.VOICE)
            else listOf(SharedIndex.MUSIC, SharedIndex.DOCUMENT)
        // Playback can continue after leaving the source chat.
        for (index in indices) {
            if (screen.selected?.id == source.first && index in loadedIndices) continue
            readIndex(source.first, index, { ticket == queueRevision && screen.activePlayback?.chat == source.first }, { batch ->
                val extra = batch.filter { it.shareable && !it.selfDestruct && it.id !in removedTracks &&
                    it.attachment?.kind == source.second && it.attachment.fileId > 0 }
                if (extra.isNotEmpty()) screen = screen.copy(playbackQueue =
                    (screen.playbackQueue + extra).distinctBy { it.id }.sortedBy { it.id })
            }) { ok -> if (!ok) queueSource = null }
        }
    }

    fun mediaRange(key: PlaybackKey, offset: Long, limit: Int, result: kotlinx.coroutines.CompletableDeferred<MediaRange?>) {
        if (!result.isActive || !key.valid(screen) || offset < 0 || limit !in 1..MAX_RANGE) {
            result.complete(null)
            return
        }
        val page = generation
        val pinned = screen.activePlayback == key
        request(td("downloadFile", "file_id" to key.fileId, "priority" to 32, "offset" to offset,
            "limit" to limit, "synchronous" to true)) { response ->
            val current = if (pinned) screen.activePlayback == key else page == generation && key.valid(screen)
            result.complete(if (current && response.optInt("id") == key.fileId)
                response.availableRange(offset, limit) else null)
        }
    }

    fun download(fileId: Int) {
        if (screen.messages.none { it.attachment?.fileId == fileId } && screen.shared.values.none { it.attachment?.fileId == fileId } &&
            screen.playbackQueue.none { it.attachment?.fileId == fileId }) return
        val page = generation
        transfer(td("downloadFile", "file_id" to fileId, "priority" to 16, "offset" to 0,
            "limit" to 0, "synchronous" to true)) { result ->
            if (page != generation) return@transfer
            if (result.type != "error" || result.optInt("code") != 200)
                screen = screen.updateFile(result).copy(error = result.errorMessage())
        }
    }

    private fun sendContent(chatId: Long, content: JSONObject) =
        sendRequest(chatId, td("sendMessage", "chat_id" to chatId, "input_message_content" to content))

    private fun sendRequest(chatId: Long, query: JSONObject) {
        if (screen.selected?.id != chatId || screen.sending) return
        val chat = screen.selected ?: return
        if (chat.kind == ChatKind.SECRET && chat.secretState != SecretState.READY) {
            screen = screen.copy(error = "秘密聊天尚未就绪或不支持此附件")
            return
        }
        val page = generation
        screen = screen.copy(sending = true, error = null)
        request(query) { result ->
            if (page != generation) return@request
            screen = screen.copy(sending = false, error = result.errorMessage())
            if (result.type == "messages") {
                val sent = result.optJSONArray("messages") ?: return@request
                for (i in 0 until sent.length()) sent.optJSONObject(i)?.let { screen = store.upsert(screen, it) }
            } else if (result.type == "message") {
                screen = store.upsert(screen, result)
            }
        }
    }
}

internal fun JSONObject.errorMessage(): String? {
    if (type != "error") return null
    return when (optString("message")) {
        "PHONE_NUMBER_INVALID" -> "请检查手机号和国家区号"
        "PHONE_CODE_INVALID", "EMAIL_CODE_INVALID" -> "验证码不正确"
        "PHONE_CODE_EXPIRED", "EMAIL_CODE_EXPIRED" -> "验证码已过期，请重新获取"
        "PHONE_NUMBER_FLOOD" -> "验证码请求过于频繁，请稍后再试"
        "PASSWORD_HASH_INVALID" -> "两步验证密码不正确"
        else -> if (optInt("code") == 429) "操作过于频繁，请稍后重试" else "请求失败（${optInt("code")}）"
    }
}

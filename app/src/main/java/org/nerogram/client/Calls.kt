package org.nerogram.client

import com.imtelega.tgcalls.TgCallsConfig
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

data class CallSignal(val sequence: Long, val data: ByteArray)
data class PhoneCall(val id: Int, val name: String, val video: Boolean, val outgoing: Boolean,
    val accepted: Boolean, val ready: JSONObject?, val signals: List<CallSignal>, val userId: Long) {
    override fun toString() = "PhoneCall(id=$id)"
}

internal fun PhoneCall.mediaConfig(): TgCallsConfig {
    val state = requireNotNull(ready)
    val protocol = state.getJSONObject("protocol")
    val servers = state.getJSONArray("servers")
    val endpoints = Array(servers.length()) { i ->
        val server = servers.getJSONObject(i)
        val type = server.getJSONObject("type")
        val rtc = type.type == "callServerTypeWebrtc"
        require(rtc || type.type == "callServerTypeTelegramReflector")
        TgCallsConfig.Server(server.getString("id").toLong(), server.optString("ip_address"),
            server.optString("ipv6_address"), server.getInt("port"), rtc, type.optBoolean("supports_turn"),
            type.optBoolean("supports_stun"), type.optBoolean("is_tcp"),
            Base64.getDecoder().decode(type.optString("peer_tag")), type.optString("username"), type.optString("password"))
    }
    val key = Base64.getDecoder().decode(state.getString("encryption_key"))
    require(key.size == 256 && endpoints.isNotEmpty())
    return TgCallsConfig(protocol.getJSONArray("library_versions").getString(0), key, outgoing,
        state.optBoolean("allow_p2p") && protocol.optBoolean("udp_p2p"), false, protocol.getInt("max_layer"),
        TgCallsConfig.NET_UNKNOWN, true, true, true, video, state.optString("custom_parameters"), "", "", "", endpoints)
}

/** Called exclusively on the TDLib receive thread. Never accept media on a remote update alone. */
internal class Calls(private val state: () -> Screen, private val publish: (Screen) -> Unit,
    private val person: (Long) -> Person?, private val request: (JSONObject, (JSONObject) -> Unit) -> Unit,
    private val send: (JSONObject) -> Unit) {
    private var dialing: Pair<Long, Boolean>? = null
    private var expectedId: Int? = null
    private var sequence = 0L
    private val current get() = state().call
    val busy get() = dialing != null || current != null
    fun reset() { dialing = null; expectedId = null }
    private fun protocol(versions: List<String>, layer: Int) = td("callProtocol", "udp_p2p" to true,
        "udp_reflector" to true, "min_layer" to 65, "max_layer" to layer, "library_versions" to JSONArray(versions))

    fun dial(userId: Long, video: Boolean, versions: List<String>, maxLayer: Int) {
        if (busy || state().auth != Auth.READY || versions.isEmpty() || maxLayer < 65 ||
            state().people.none { it.id == userId }) return
        val intent = userId to video
        dialing = intent
        request(td("createCall", "user_id" to userId, "is_video" to video, "protocol" to protocol(versions, maxLayer))) { result ->
            if (dialing === intent) {
                if (result.type == "callId") expectedId = result.getInt("id") else {
                    reset()
                    publish(state().copy(error = "无法发起通话，请检查网络和对方的隐私设置"))
                }
            }
        }
    }

    fun accept(id: Int, versions: List<String>, maxLayer: Int) {
        val call = current ?: return
        if (call.id != id || call.outgoing || call.accepted || versions.isEmpty() || maxLayer < 65) return
        publish(state().copy(call = call.copy(accepted = true)))
        request(td("acceptCall", "call_id" to id, "protocol" to protocol(versions, maxLayer))) {
            if (it.type == "error") hangup(id, 0, 0, true)
        }
    }

    fun hangup(id: Int, duration: Int, relay: Long, failed: Boolean) {
        val call = current?.takeIf { it.id == id } ?: return
        send(td("discardCall", "call_id" to id, "is_disconnected" to failed, "duration" to duration.coerceAtLeast(0),
            "is_video" to call.video, "connection_id" to relay.toString(), "invite_link" to ""))
        publish(state().copy(call = null, error = if (failed) "通话连接失败" else null))
    }

    fun signal(id: Int, data: ByteArray) {
        val call = current ?: return
        if (call.id == id && call.accepted && call.ready != null)
            send(td("sendCallSignalingData", "call_id" to id, "data" to Base64.getEncoder().encodeToString(data)))
    }

    fun consume(id: Int, through: Long) {
        val call = current?.takeIf { it.id == id } ?: return
        publish(state().copy(call = call.copy(signals = call.signals.dropWhile { it.sequence <= through })))
    }

    fun receive(event: JSONObject): Boolean {
        val old = current
        if (event.type == "updateNewCallSignalingData") {
            if (old == null || old.id != event.optInt("call_id")) return true
            val data = event.optString("data")
            if (old.signals.size >= 128 || data.length > 131072) {
                hangup(old.id, 0, 0, true)
                return true
            }
            val bytes = runCatching { Base64.getDecoder().decode(data) }.getOrNull() ?: return true
            publish(state().copy(call = old.copy(signals = old.signals + CallSignal(++sequence, bytes))))
            return true
        }
        if (event.type != "updateCall") return false
        val call = event.getJSONObject("call")
        val id = call.getInt("id")
        val user = call.getLong("user_id")
        val outgoing = call.optBoolean("is_outgoing")
        val video = call.optBoolean("is_video")
        val phase = call.getJSONObject("state")
        if (old != null && (old.id != id || old.userId != user || old.video != video || old.outgoing != outgoing)) return true
        if (old == null) {
            if (outgoing) {
                if (dialing != (user to video) || (expectedId != null && expectedId != id)) return true
                reset()
            } else if (busy || phase.type != "callStatePending") return true
        }
        when (phase.type) {
            "callStatePending", "callStateExchangingKeys", "callStateReady" -> {
                val active = old ?: PhoneCall(id, person(user)?.name ?: "用户 $user", video, outgoing, outgoing, null, emptyList(), user)
                if (phase.type == "callStateReady" && !active.accepted) return true
                publish(state().copy(call = active.copy(ready = phase.takeIf { it.type == "callStateReady" } ?: active.ready)))
            }
            "callStateHangingUp", "callStateDiscarded", "callStateError" ->
                publish(state().copy(call = null, error = if (phase.type == "callStateError") "通话失败" else null))
        }
        return true
    }
}

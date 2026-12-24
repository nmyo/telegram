package org.nerogram.client

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PushTest {
    private val wire = mutableListOf<JSONObject>()
    private val session = Session({ td("setTdlibParameters") }, wire::add)
    private var allowed = true
    private val tokens = mutableListOf<(String) -> Unit>()
    private var completed = 0
    private val payload = td("data", "p" to "opaque").toString()

    init { session.setupPush({ allowed }) { tokens.add(it) } }

    private fun auth(state: String) = session.receive(td("updateAuthorizationState",
        "authorization_state" to td("authorizationState$state")))
    private fun registered(query: JSONObject, id: String) = session.receive(td("pushReceiverId",
        "id" to id, "@extra" to query.getString("@extra")))
    private fun receive(id: Long) = session.push!!.receive(id, payload) { completed++ }

    @Test fun optInAndPermissionRequired() {
        auth("Ready")
        assertTrue(tokens.isEmpty())
        allowed = false
        session.notifications(true)
        assertTrue(tokens.isEmpty())
        allowed = true
        session.notifications(true)
        session.notifications(false)
        tokens.single()("late")
        val unregister = wire.single { it.type == "registerDevice" }
        assertEquals("", unregister.getJSONObject("device_token").getString("token"))
    }

    @Test fun coldStartWaitsForMatchingEncryptedSubscription() {
        session.configure(2, true)
        receive(-42)
        receive(99)
        auth("WaitTdlibParameters")
        auth("Ready")
        tokens.single()("test-token")
        val query = wire.last()
        assertEquals("registerDevice", query.type)
        assertEquals(0, query.getJSONArray("other_user_ids").length())
        val device = query.getJSONObject("device_token")
        assertEquals("deviceTokenFirebaseCloudMessaging", device.type)
        assertTrue(device.getBoolean("encrypt"))
        registered(query, "-42")
        val process = wire.single { it.type == "processPushNotification" }
        assertEquals(payload, process.getString("payload"))
        assertEquals(1, completed)
        session.receive(td("ok", "@extra" to process.getString("@extra")))
        assertEquals(2, completed)
        allowed = false
        receive(-42)
        assertEquals(3, completed)
        assertEquals(1, wire.count { it.type == "processPushNotification" })
    }

    @Test fun rotationAndSwitchInvalidateStaleCallbacks() {
        session.configure(1, true)
        auth("Ready")
        tokens.single()("first")
        val first = wire.last()
        session.push!!.register("second")
        val second = wire.last()
        receive(11)
        registered(first, "11")
        assertEquals(0, completed)
        session.switchAccount(2)
        registered(second, "11")
        assertEquals(1, completed)
        assertFalse(wire.any { it.type == "processPushNotification" })
        assertEquals("close", wire.last().type)
    }

    @Test fun logoutDropsPushAndUnregisters() {
        session.configure(3, true)
        auth("Ready")
        tokens.single()("test-token")
        receive(10)
        session.logout()
        assertEquals(1, completed)
        assertFalse(session.screen.notifications)
        assertEquals("", wire.last { it.type == "registerDevice" }.getJSONObject("device_token").getString("token"))
    }

    @Test fun genericNoticeDoesNotExposePushDetails() {
        val item = td("notification", "type" to td("notificationTypeNewPushMessage", "sender_name" to "private"))
        val event = td("updateNotificationGroup", "added_notifications" to JSONArray().put(item))
        assertFalse(event.forNotices().toString().contains("private"))
        assertEquals("notificationTypeNewMessage", item.getJSONObject("type").type)
    }
}

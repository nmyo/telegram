package org.nerogram.client

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class ProxyNodesTest {
    private fun encoded(text: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray())
    private val reality = "vless://12345678-1234-1234-1234-123456789012@example.org:443?type=tcp&security=reality&sni=example.org&fp=chrome&pbk=${"A".repeat(43)}&sid=12ab&flow=xtls-rprx-vision#Test%20A"

    @Test fun subscriptionKeepsRealityAndSsParametersAndSkipsUnknownLines() {
        val nodes = parseNodes(encoded("$reality\ninvalid\nss://${encoded("aes-128-gcm:demo:pass")}@example.org:8888#SS"))
        assertEquals(2, nodes.size)
        assertEquals("Test A", nodes.first().label)
        val vless = nodes.first().outbound!!
        assertEquals("xtls-rprx-vision", vless.getJSONObject("settings").getString("flow"))
        val security = vless.getJSONObject("streamSettings").getJSONObject("realitySettings")
        assertEquals("12ab", security.getString("shortId"))
        assertEquals("A".repeat(43), security.getString("publicKey"))
        assertEquals("demo:pass", nodes.last().outbound!!.getJSONObject("settings").getString("password"))
    }

    @Test fun nativeTelegramProxyDoesNotGoThroughXray() {
        for (prefix in listOf("tg://proxy", "https://t.me/proxy")) {
            val node = parseNodes("$prefix?server=example.org&port=443&secret=${"ab".repeat(16)}").single()
            assertNull(node.outbound)
            assertEquals("proxyTypeMtproto", node.native!!.getJSONObject("type").type)
        }
    }

    @Test fun jsonUsesOnlyOutboundsAndForcesAuthenticatedLoopback() {
        val nodes = parseNodes("""{"inbounds":[{"listen":"0.0.0.0"}],"outbounds":[{"protocol":"wireguard"},{"protocol":"masque"}]}""")
        val bridge = socks5("127.0.0.1", "23456", "demo", "example")!!
        val profile = ProxyProfile("https://example.org", nodes, 1, true, bridge)
        val loaded = ProxyProfile.parse(JSONObject(profile.json().toString()))
        val config = xrayConfig(loaded.nodes[loaded.index].outbound!!, loaded.bridge!!)
        assertEquals("masque", config.getJSONArray("outbounds").getJSONObject(0).getString("protocol"))
        val inbound = config.getJSONArray("inbounds").getJSONObject(0)
        assertEquals("127.0.0.1", inbound.getString("listen"))
        assertEquals("password", inbound.getJSONObject("settings").getString("auth"))
        assertThrows(IllegalArgumentException::class.java) { parseNodes("""{"protocol":"http","settings":{"keyFile":"local"}}""") }
    }

    @Test fun socksAndHttpSupportEncodedCredentialsAndIpv6() {
        for (protocol in listOf("socks5", "http")) {
            val out = parseNodes("$protocol://demo:a%40b%2Bc@[::1]:8080").single().outbound!!
            assertEquals(protocol.removeSuffix("5"), out.getString("protocol"))
            assertEquals("a@b+c", out.getJSONObject("settings").getString("pass"))
            assertEquals("::1", out.getJSONObject("settings").getString("address"))
        }
        assertThrows(IllegalArgumentException::class.java) { parseNodes("socks5://example.org:65536") }
    }
}

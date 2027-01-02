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
        assertEquals("xtls-rprx-vision", vless.getString("flow"))
        val security = vless.getJSONObject("reality-opts")
        assertEquals("12ab", security.getString("short-id"))
        assertEquals("A".repeat(43), security.getString("public-key"))
        assertEquals("demo:pass", nodes.last().outbound!!.getString("password"))
    }

    @Test fun manualNativeProxiesUseOnlyTheirOwnCredentials() {
        val secret = "ab".repeat(16)
        val mt = manualNode(ManualProtocol.MT_PROXY, " example.org ", "443", "ignored", "ignored", secret)!!
        assertEquals("MTProxy", mt.protocol)
        val type = mt.native!!.getJSONObject("type")
        assertEquals("proxyTypeMtproto", type.type)
        assertEquals(secret, type.getString("secret"))
        assertFalse(type.has("password"))
        assertNull(manualNode(ManualProtocol.MT_PROXY, "example.org", "443", "", "", " "))
        val http = manualNode(ManualProtocol.HTTP, "example.org", "8080", "user", "demo", secret)!!
        assertEquals("HTTP", http.protocol)
        val auth = http.native!!.getJSONObject("type")
        assertEquals("proxyTypeHttp", auth.type)
        assertFalse(auth.getBoolean("http_only"))
        assertFalse(auth.has("secret"))
        assertEquals("user", auth.getString("username"))
        assertEquals("demo", auth.getString("password"))
        assertNull(manualNode(ManualProtocol.HTTP, "example.org", "65536", "", ""))
    }

    @Test fun nativeTelegramProxyDoesNotGoThroughMihomo() {
        for (prefix in listOf("tg://proxy", "https://t.me/proxy")) {
            val node = parseNodes("$prefix?server=example.org&port=443&secret=${"ab".repeat(16)}").single()
            assertNull(node.outbound)
            assertEquals("proxyTypeMtproto", node.native!!.getJSONObject("type").type)
        }
    }

    @Test fun importsOnlyNodesAndForcesAuthenticatedLoopback() {
        val nodes = parseNodes("""{"allow-lan":true,"proxies":[{"type":"http","server":"example.org","port":80,"name":"DIRECT"}]}""")
        val bridge = socks5("127.0.0.1", "23456", "demo", "example")!!
        val profile = ProxyProfile("https://example.org", nodes, 0, true, bridge)
        val loaded = ProxyProfile.parse(JSONObject(profile.json().toString()))
        val template = java.io.File("src/main/assets/mihomo.yaml").readText()
        val config = mihomoConfig(loaded.nodes.single().outbound!!, loaded.bridge!!, template)
        assertEquals("NeroNode", config.getJSONArray("proxies").getJSONObject(0).getString("name"))
        assertEquals("MATCH,NeroNode", config.getJSONArray("rules").getString(0))
        assertEquals("127.0.0.1", config.getString("bind-address"))
        assertFalse(config.getBoolean("allow-lan"))
        assertEquals("demo:example", config.getJSONArray("authentication").getString(0))
        assertThrows(IllegalArgumentException::class.java) { parseNodes("""{"protocol":"http","settings":{"keyFile":"local"}}""") }
    }

    @Test fun editingSubscriptionRequiresFreshNodesBeforeSaveOrTest() {
        val old = "https://example.org/sub?key=one"
        assertTrue(needsSubscriptionRefresh("https://example.org/sub?key=two", old, false))
        assertTrue(needsSubscriptionRefresh(old, "", false))
        assertTrue(needsSubscriptionRefresh(old, old, true))
        assertFalse(needsSubscriptionRefresh(" $old ", old, false))
        assertFalse(needsSubscriptionRefresh("", old, false))
    }

    @Test fun manualInputIsLimitedToNodeLinks() {
        assertEquals(2, parseNodeLinks("$reality\nsocks5://example.org:1080").size)
        for (input in listOf("file:///tmp/proxy.yaml", "content://files/config", encoded(reality),
            "proxies:\n  - {type: http, server: example.org, port: 80}",
            """{"type":"http","server":"example.org","port":80}""", "invalid\n$reality")) {
            assertThrows(IllegalArgumentException::class.java) { parseNodeLinks(input) }
        }
    }

    @Test fun mieruSubscriptionAndMultiPortLinks() {
        val nodes = parseNodes("""proxies:
  - {type: vless, server: example.org, port: 443, uuid: test}
  - {type: mieru, server: example.org, port-range: 1000-2000, username: user, password: demo, transport: UDP, multiplexing: MULTIPLEXING_LOW}
  - {type: snell, server: example.org, port: 8443, psk: demo, version: 4}
  - {type: direct, name: skip}""")
        assertEquals(3, nodes.size)
        assertEquals("1000-2000", nodes[1].outbound!!.getString("port-range"))
        assertEquals("demo", nodes[2].outbound!!.getString("psk"))
        val links = parseNodeLinks("mierus://test:p%3Aq@example.org?port=443&protocol=TCP&port=9000-9100&protocol=UDP")
        assertEquals(2, links.size)
        assertEquals("p:q", links[0].outbound!!.getString("password"))
        assertEquals("UDP", links[1].outbound!!.getString("transport"))
        assertThrows(IllegalArgumentException::class.java) { parseNodeLinks("mierus://a:b@example.org?port=500-1&protocol=UDP") }
    }

    @Test fun additionalShareLinksAndSensitiveFields() {
        val ssr = encoded("example.org:443:origin:aes-128-ctr:plain:" + encoded("demo"))
        val links = parseNodeLinks("ssr://$ssr\ntuic://id:demo@example.org:443\nanytls://demo@example.org:443\nhysteria://example.org:443?auth=demo")
        assertEquals(listOf("ssr", "tuic", "anytls", "hysteria"), links.map { it.outbound!!.getString("type") })
        assertThrows(IllegalArgumentException::class.java) {
            parseNodes("""{"type":"ssh","server":"example.org","port":22,"private-key":"/tmp/key"}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseNodes("""{"type":"zerotier","planet":"/tmp/local"}""")
        }
    }

    @Test fun yamlAndSavedProfiles() {
        val yaml = """mixed-port: 7890
proxies:
  - {name: Demo, type: trojan, server: example.org, port: 443, password: test}
"""
        val node = parseNodes(encoded(yaml)).single()
        assertEquals("Demo", node.label)
        assertFalse(node.outbound!!.has("mixed-port"))
        val old = obj("protocol" to "socks", "settings" to obj("address" to "example.org", "port" to 1080, "user" to "demo"))
        assertEquals("demo", mihomoNode(old).getString("username"))
    }

    @Test fun socksAndHttpSupportEncodedCredentialsAndIpv6() {
        for (protocol in listOf("socks5", "http")) {
            val out = parseNodes("$protocol://demo:a%40b%2Bc@[::1]:8080").single().outbound!!
            assertEquals(protocol, out.getString("type"))
            assertEquals("a@b+c", out.getString("password"))
            assertEquals("::1", out.getString("server"))
        }
        assertThrows(IllegalArgumentException::class.java) { parseNodes("socks5://example.org:65536") }
    }
}

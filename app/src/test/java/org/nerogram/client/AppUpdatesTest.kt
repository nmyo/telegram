package org.nerogram.client

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AppUpdatesTest {
    @Test fun updateRequiresSamePackageNewerCodeExactVersionAndTrustedSigner() {
        val current = UpdateIdentity("app", "1", 1, setOf("old"))
        val next = current.copy(version = "2", code = 2)
        assertTrue(current.accepts(next, "2"))
        val rotated = next.copy(signers = setOf("new"), history = listOf("old", "new"))
        assertTrue(current.accepts(rotated, "2"))
        for (bad in listOf(next.copy(name = "other"), next.copy(version = "3"), next.copy(code = 1),
            next.copy(code = 0), next.copy(signers = emptySet()), rotated.copy(history = emptyList()),
            rotated.copy(history = listOf("new", "old")), rotated.copy(signers = setOf("old", "new")))) {
            assertFalse(current.accepts(bad, "2"))
        }
        assertFalse(rotated.accepts(next.copy(code = 3), "2"))
    }

    @Test fun voicePrefetchRequiresBothSwitches() {
        val voice = Attachment(5, MediaKind.VOICE, "")
        assertTrue(AutoMedia(0).accepts(voice))
        assertFalse(AutoMedia(2, enabled = false).accepts(voice))
        assertFalse(AutoMedia(2, voice = false).accepts(voice))
    }

    @Test fun updateChecksUseOnlyTheEnabledProxy() {
        val socks = socks5("127.0.0.1", "23456", "", "")!!
        assertNull(updateTransport(proxies(socks, false)).proxy)
        assertNotSame(javax.net.SocketFactory.getDefault(), updateTransport(proxies(socks)).socketFactory)
    }

    private val tag = "nerogram-v2.0.45"
    private val url = "https://github.com/nmyo/telegram/releases/download/$tag/$tag.apk"
    private fun release(link: String) = JSONObject().put("tag_name", tag).put("assets",
        JSONArray().put(JSONObject().put("browser_download_url", link)))

    private fun proxies(proxy: JSONObject, enabled: Boolean = true) = td("addedProxies", "proxies" to
        JSONArray().put(td("addedProxy", "proxy" to proxy, "is_enabled" to enabled)))

    @Test fun invalidAndTelegramOnlyRoutesNeverFallBackToDirect() {
        val mt = td("proxy", "type" to td("proxyTypeMtproto"))
        assertThrows(TelegramOnlyProxy::class.java) { updateTransport(proxies(mt)) }
        assertThrows(IllegalArgumentException::class.java) { updateTransport(td("error")) }
        assertNull(updateTransport(proxies(mt, false)).proxy)
    }

    @Test fun httpProxyAuthStaysOnTheConnectTunnel() {
        val proxy = manualNode(ManualProtocol.HTTP, "127.0.0.1", "8080", "user", "demo")!!.native!!
        val client = updateTransport(proxies(proxy))
        assertEquals(java.net.Proxy.Type.HTTP, client.proxy!!.type())
        fun challenge(request: okhttp3.Request) = okhttp3.Response.Builder().request(request)
            .protocol(okhttp3.Protocol.HTTP_1_1).code(407).message("Proxy Authentication Required").build()
        val request = okhttp3.Request.Builder().url(url).build()
        val auth = client.proxyAuthenticator
        assertNull(auth.authenticate(null, challenge(request)))
        val tunnel = request.newBuilder().method("CONNECT", null).build()
        val retry = auth.authenticate(null, challenge(tunnel))!!
        assertEquals(okhttp3.Credentials.basic("user", "demo"), retry.header("Proxy-Authorization"))
        assertNull(auth.authenticate(null, challenge(retry)))
    }

    @Test fun updateHttpsAuthenticatesAndSendsHostnameThroughLoopback() {
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { listener ->
            listener.soTimeout = 3000
            val http = updateTransport(proxies(socks5("127.0.0.1", listener.localPort.toString(), "a", "b")!!))
            val request = okhttp3.Request.Builder().url("https://updates.invalid/latest").build()
            val check = java.util.concurrent.CompletableFuture.runAsync {
                http.newCall(request).execute().close()
            }
            try { listener.accept() } catch (e: java.net.SocketTimeoutException) { check.get(); throw e }.use { socket ->
                socket.soTimeout = 3000
                val input = java.io.DataInputStream(socket.getInputStream())
                fun read(n: Int) = ByteArray(n).also { input.readFully(it) }
                val out = socket.getOutputStream()
                assertArrayEquals(byteArrayOf(5, 1, 2), read(3))
                out.write(byteArrayOf(5, 2))
                assertArrayEquals(byteArrayOf(1, 1, 97, 1, 98), read(5))
                out.write(byteArrayOf(1, 0))
                assertArrayEquals(byteArrayOf(5, 1, 0, 3), read(4))
                assertEquals("updates.invalid", String(read(input.readUnsignedByte())))
                assertEquals(443, input.readUnsignedShort())
                out.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 0))
                assertEquals(22, input.readUnsignedByte()) // TLS handshake, not a cleartext GET
            }
            val failure = assertThrows(java.util.concurrent.ExecutionException::class.java) {
                check.get(5, java.util.concurrent.TimeUnit.SECONDS)
            }
            assertTrue(failure.cause is java.io.IOException)
        }
    }

    private fun checkFallback(code: Int, location: String = "https://github.com/nmyo/telegram/releases/tag/$tag"): Release {
        val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .message("fixture").body(okhttp3.ResponseBody.create(null, ""))
            when (request.url.host) {
                "api.github.com" -> if (code == 0) throw java.net.SocketTimeoutException() else response.code(code).build()
                "github.com" -> response.code(302).header("Location", location).build()
                else -> error("Unexpected update host")
            }
        }.build()
        return kotlinx.coroutines.runBlocking { latestRelease(http) }
    }

    @Test fun proxyRecoversWhenBothGithubHostsInitiallyReset() {
        val attempts = mutableListOf<String>()
        val http = updateTransport(proxies(socks5("127.0.0.1", "23456", "", "")!!)).newBuilder()
            .addInterceptor { chain ->
                val request = chain.request()
                attempts.add(request.url.host)
                if (attempts.size <= 2) throw java.net.SocketException("reset")
                okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                    .message("fixture").code(200).body(okhttp3.ResponseBody.create(null, release(url).toString())).build()
            }.build()
        assertEquals(url, kotlinx.coroutines.runBlocking { latestRelease(http) }.download)
        assertEquals(listOf("api.github.com", "github.com", "api.github.com"), attempts)
    }

    @Test fun rateLimitedApiAcceptsOfficialRelativeRedirect() {
        assertEquals(url, checkFallback(429, "/nmyo/telegram/releases/tag/$tag").download)
    }

    @Test fun transientApi404UsesOfficialReleasePage() {
        assertEquals(url, checkFallback(404).download)
    }

    @Test fun apiTimeoutUsesOfficialReleasePage() {
        assertEquals(url, checkFallback(0).download)
    }

    @Test fun releaseFallbackRejectsUnexpectedRedirects() {
        assertEquals(url, checkFallback(429).download)
        assertThrows(IllegalArgumentException::class.java) { checkFallback(429, "https://example.org/$tag") }
    }

    @Test fun successfulCheckOnlyRequestsTheAppRelease() {
        val requests = mutableListOf<String>()
        val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request.url.toString())
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .message("fixture").code(200).body(okhttp3.ResponseBody.create(null, release(url).toString())).build()
        }.build()
        assertEquals(url, kotlinx.coroutines.runBlocking { latestRelease(http) }.download)
        assertEquals(listOf("https://api.github.com/repos/nmyo/telegram/releases/latest"), requests)
    }

    @Test fun checksumIsBoundToTheExactAsset() {
        val hash = "af".repeat(32)
        assertEquals(hash, expectedDigest("$hash  $tag.apk\n", "$tag.apk"))
        assertThrows(IllegalArgumentException::class.java) { expectedDigest("$hash  other.apk", "$tag.apk") }
        assertThrows(IllegalArgumentException::class.java) { expectedDigest("abc  $tag.apk", "$tag.apk") }
    }

    @Test fun comparesNumericComponents() {
        val update = parseRelease(release(url))
        assertEquals(url, update.download)
        assertTrue(update.newerThan("2.0.9"))
        assertTrue(update.newerThan("1.99.99"))
        assertFalse(update.newerThan("2.0.45"))
        assertFalse(update.newerThan("2.1.0"))
    }

    @Test fun ignoresUntrustedOrUnfinishedAssets() {
        for (invalid in listOf(release(url + ".sha256"), release(url.replace("github.com", "example.org")),
            release(url).put("draft", true), release(url).put("prerelease", true))) {
            assertTrue(runCatching { parseRelease(invalid) }.isFailure)
        }
    }
}

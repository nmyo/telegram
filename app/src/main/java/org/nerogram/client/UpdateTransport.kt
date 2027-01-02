package org.nerogram.client

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.*
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

internal class TelegramOnlyProxy : IOException()

internal suspend fun updateTransport(client: Client, account: Int): OkHttpClient {
    val reply = CompletableDeferred<JSONObject>()
    client.proxy(account, td("getProxies")) { reply.complete(it) }
    return updateTransport(withTimeoutOrNull(8000) { reply.await() } ?: throw IOException())
}

internal fun updateTransport(reply: JSONObject): OkHttpClient {
    require(reply.type == "addedProxies")
    val entries = reply.getJSONArray("proxies")
    val enabled = (0 until entries.length()).map { entries.getJSONObject(it) }.filter { it.getBoolean("is_enabled") }
    val builder = OkHttpClient.Builder().followSslRedirects(false).connectTimeout(8, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
    if (enabled.isEmpty()) return builder.build()
    val proxy = enabled.single().getJSONObject("proxy")
    val type = proxy.getJSONObject("type")
    if (type.type == "proxyTypeMtproto") throw TelegramOnlyProxy()
    if (type.type == "proxyTypeHttp") {
        require(!type.optBoolean("http_only"))
        val address = InetSocketAddress.createUnresolved(proxy.getString("server"), proxy.getInt("port"))
        builder.proxy(Proxy(Proxy.Type.HTTP, address))
        val user = type.optString("username")
        val password = type.optString("password")
        if (user.isNotEmpty() || password.isNotEmpty()) builder.proxyAuthenticator { _, response ->
            val request = response.request
            if (request.method != "CONNECT" || request.header("Proxy-Authorization") != null) null
            else request.newBuilder().header("Proxy-Authorization", okhttp3.Credentials.basic(user, password, Charsets.UTF_8)).build()
        }
        return builder.build()
    }
    require(type.type == "proxyTypeSocks5")
    // Keep the original hostname for TLS and send it to SOCKS, never to the device resolver.
    return builder.proxy(Proxy.NO_PROXY).dns(object : Dns {
        override fun lookup(hostname: String) = listOf(InetAddress.getByAddress(hostname, byteArrayOf(127, 0, 0, 1)))
    }).socketFactory(UpdateSockets(proxy.getString("server"), proxy.getInt("port"),
        type.optString("username").toByteArray(), type.optString("password").toByteArray())).build()
}

// Android's system SOCKS authenticator is process-wide. Authenticate only this request's socket.
private class UpdateSockets(val server: String, val proxyPort: Int, val user: ByteArray, val password: ByteArray) : SocketFactory() {
    override fun createSocket() = object : Socket(Proxy.NO_PROXY) {
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val target = endpoint as InetSocketAddress
            val host = target.hostString.toByteArray()
            require(host.size in 1..255 && user.size <= 255 && password.size <= 255)
            super.connect(InetSocketAddress(server, proxyPort), timeout)
            val readTimeout = soTimeout
            soTimeout = if (readTimeout > 0) readTimeout else timeout.coerceAtLeast(1000)
            val input = DataInputStream(getInputStream())
            val output = DataOutputStream(getOutputStream())
            val method = if (user.isEmpty() && password.isEmpty()) 0 else 2
            output.write(byteArrayOf(5, 1, method.toByte()))
            if (input.readUnsignedShort() != 0x0500 + method) throw IOException()
            if (method == 2) {
                output.writeByte(1)
                output.writeByte(user.size); output.write(user)
                output.writeByte(password.size); output.write(password)
                if (input.readUnsignedShort() != 0x0100) throw IOException()
            }
            output.write(byteArrayOf(5, 1, 0, 3, host.size.toByte()))
            output.write(host); output.writeShort(target.port)
            if (input.readUnsignedShort() != 0x0500 || input.readUnsignedByte() != 0) throw IOException()
            val length = when (input.readUnsignedByte()) {
                1 -> 4
                3 -> input.readUnsignedByte()
                4 -> 16
                else -> throw IOException()
            }
            input.readFully(ByteArray(length + 2))
            soTimeout = readTimeout
        }
    }
    override fun createSocket(host: String, port: Int): Socket = throw IOException()
    override fun createSocket(host: InetAddress, port: Int): Socket = throw IOException()
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = throw IOException()
    override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = throw IOException()
}

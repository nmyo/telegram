package org.nerogram.client

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class ProxyProfile(val url: String = "", val nodes: List<ProxyNode> = emptyList(), val index: Int = 0,
                            val imported: Boolean = false, val bridge: JSONObject? = null) {
    fun json() = obj("url" to url, "nodes" to JSONArray(nodes.map { it.encode() }), "index" to index,
        "imported" to imported).put("bridge", bridge)

    companion object {
        fun parse(json: JSONObject): ProxyProfile {
            val array = json.getJSONArray("nodes")
            val nodes = (0 until array.length()).map {
                val node = array.getJSONObject(it)
                ProxyNode(node.getString("label"), node.optJSONObject("outbound"), node.optJSONObject("native"))
            }
            return ProxyProfile(json.getString("url"), nodes, json.getInt("index"), json.getBoolean("imported"), json.optJSONObject("bridge"))
        }
    }
}

internal fun mihomoConfig(outbound: JSONObject, bridge: JSONObject, template: String): JSONObject {
    val auth = bridge.getJSONObject("type")
    val login = auth.getString("username") + ":" + auth.getString("password")
    val node = mihomoNode(outbound).put("name", "NeroNode")
    val base = Yaml(SafeConstructor(LoaderOptions())).load<Map<String, Any>>(template)
    return JSONObject(base).put("socks-port", bridge.getInt("port"))
        .put("authentication", JSONArray().put(login)).put("proxies", JSONArray().put(node))
}

internal class Mihomo(private val context: Context) {
    private val prefs = context.getSharedPreferences("proxy-profiles", Context.MODE_PRIVATE)
    private val key by lazy {
        val alias = "nerogram-nodes"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    private var active: Process? = null
    private var current = 0
    private var bridgePort: Int? = null

    private var activeProtocol: String? = null

    @Synchronized fun bridgeProtocol(account: Int, proxy: JSONObject): String? =
        activeProtocol?.takeIf { current == account && active?.isAlive == true &&
            proxy.optString("server") == "127.0.0.1" && bridgePort == proxy.optInt("port") }

    fun load(account: Int): ProxyProfile {
        val data = prefs.getString("slot$account", null) ?: return ProxyProfile()
        val bytes = Base64.getDecoder().decode(data)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(byteArrayOf(account.toByte()))
        return ProxyProfile.parse(JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)))
    }

    @Synchronized fun save(account: Int, profile: ProxyProfile, process: Process?) {
        check(current == account)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(byteArrayOf(account.toByte()))
        val data = cipher.iv + cipher.doFinal(profile.json().toString().toByteArray())
        check(prefs.edit().putString("slot$account", Base64.getEncoder().encodeToString(data)).commit())
        active?.destroy()
        active = process
        bridgePort = profile.bridge?.optInt("port")
        activeProtocol = profile.nodes.getOrNull(profile.index)?.protocol
    }

    @Synchronized fun switch(account: Int, logout: Boolean = false) {
        active?.destroy()
        active = null
        bridgePort = null
        activeProtocol = null
        if (logout) prefs.edit().remove("slot$current").apply()
        current = account
        if (account == 0) return
        // TDLib retains the loopback proxy. Never silently fall back to a direct connection.
        runCatching {
            val profile = load(account)
            val bridge = profile.bridge ?: return
            active = start(profile.nodes[profile.index].outbound!!, bridge)
            bridgePort = bridge.getInt("port")
            activeProtocol = profile.nodes[profile.index].protocol
        }
    }

    fun bridge(): JSONObject {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        return socks5("127.0.0.1", port.toString(), UUID.randomUUID().toString(), UUID.randomUUID().toString())!!
    }

    fun start(outbound: JSONObject, bridge: JSONObject): Process {
        val binary = File(context.applicationInfo.nativeLibraryDir, "libmihomo.so")
        val template = context.assets.open("mihomo.yaml").bufferedReader().use { it.readText() }
        val config = mihomoConfig(outbound, bridge, template)
        val home = File(context.cacheDir, "mihomo-${bridge.getInt("port")}").apply { mkdirs() }
        val process = ProcessBuilder(binary.path, "-d", home.path, "-f", "-")
            .redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
        try {
            process.outputStream.bufferedWriter().use { it.write(config.toString()) }
            val address = InetSocketAddress("127.0.0.1", bridge.getInt("port"))
            repeat(80) {
                check(process.isAlive)
                if (runCatching { Socket().use {
                        it.connect(address, 100)
                        it.soTimeout = 300
                        it.getOutputStream().write(byteArrayOf(5, 2, 0, 2))
                        val input = it.getInputStream()
                        check(input.read() == 5 && input.read() == 2)
                    } }.isSuccess && process.isAlive) return process
                Thread.sleep(50)
            }
            error("Mihomo startup timeout")
        } catch (e: Exception) {
            process.destroy()
            throw e
        }
    }
}

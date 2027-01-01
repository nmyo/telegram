package org.nerogram.client

import org.json.JSONArray
import org.json.JSONObject
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.util.Base64

internal fun obj(vararg fields: Pair<String, Any>) = JSONObject().apply { fields.forEach { put(it.first, it.second) } }
internal class ProxyNode(val label: String, val outbound: JSONObject? = null, val native: JSONObject? = null) {
    fun encode() = JSONObject().put("label", label).put("outbound", outbound).put("native", native)
}

private fun decode(value: String) = URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
private fun base64(value: String) = String(Base64.getDecoder().decode(value.filterNot(Char::isWhitespace)
    .replace('-', '+').replace('_', '/')), Charsets.UTF_8)

private fun linkNodes(line: String): List<ProxyNode> {
    if (!line.startsWith("mierus://") && !line.startsWith("mieru://")) return listOf(fromLink(line))
    val uri = URI(line)
    val host = requireNotNull(uri.host).removeSurrounding("[", "]")
    val auth = requireNotNull(uri.rawUserInfo)
    require(':' in auth)
    val query = uri.rawQuery.orEmpty().split('&').groupBy({ it.substringBefore('=') }, { decode(it.substringAfter('=', "")) })
    val ports = query["port"] ?: listOf(uri.port.toString())
    val protocols = query["protocol"] ?: listOf(query["transport"]?.first() ?: "TCP")
    require(ports.size == protocols.size && ports.size <= 1000)
    val name = uri.fragment.orEmpty().ifBlank { query["profile"]?.first() ?: host }
    return ports.zip(protocols).map { (port, protocol) ->
        val node = obj("type" to "mieru", "server" to host, "username" to decode(auth.substringBefore(':')),
            "password" to decode(auth.substringAfter(':')), "transport" to protocol.uppercase(), "udp" to true)
        if ('-' in port) node.put("port-range", port) else node.put("port", port.toInt())
        for (key in listOf("multiplexing", "handshake-mode", "traffic-pattern")) query[key]?.first()?.let { node.put(key, it) }
        ProxyNode("$name:$port/$protocol".take(80), mihomoNode(node))
    }
}

private fun fromLink(line: String): ProxyNode {
    val name = decode(line.substringAfter('#', "")).take(80)
    var link = line.substringBefore('#')
    if (link.startsWith("ss://") && '@' !in link) link = "ss://" + base64(link.drop(5).trimEnd('/'))
    if (link.startsWith("vmess://") && '@' !in link) {
        val v = JSONObject(base64(link.drop(8)))
        val q = listOf("net" to "type", "tls" to "security", "sni" to "sni", "path" to "path", "host" to "host", "scy" to "scy", "aid" to "aid")
            .filter { v.optString(it.first).isNotBlank() }.joinToString("&") { (k, key) ->
                key + "=" + java.net.URLEncoder.encode(v.getString(k), "UTF-8")
            }
        val node = fromLink("vmess://${v.getString("id")}@${v.getString("add")}:${v.getInt("port")}?$q")
        return ProxyNode(v.optString("ps").ifBlank { node.label }.take(80), node.outbound)
    }
    val uri = URI(link)
    val q = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to decode(it.substringAfter('=', "")) }
    val telegram = (uri.scheme == "tg" && uri.host in listOf("proxy", "socks")) ||
        (uri.scheme == "https" && uri.host == "t.me" && uri.path in listOf("/proxy", "/socks"))
    val host = (if (telegram) q.getValue("server") else requireNotNull(uri.host)).removeSurrounding("[", "]")
    val port = if (telegram) q.getValue("port").toInt() else uri.port
    require(host.isNotBlank() && port in 1..65535)
    val scheme = if (telegram) if (uri.host == "socks" || uri.path == "/socks") "socks" else "mtproxy" else uri.scheme
    val label = name.ifBlank { "$scheme · $host:$port" }
    val auth = uri.userInfo.orEmpty()
    if (scheme == "mtproxy" || scheme == "mtproto") {
        val secret = q["secret"] ?: auth
        require(secret.isNotBlank())
        return ProxyNode(label, native = td("proxy", "server" to host, "port" to port,
            "type" to td("proxyTypeMtproto", "secret" to secret)))
    }
    val settings = obj("address" to host, "port" to port)
    val protocol = when (scheme) {
        "vless", "vmess" -> {
            settings.put("id", auth.ifBlank { error("Missing ID") })
            if (scheme == "vless") settings.put("encryption", q["encryption"] ?: "none").put("flow", q["flow"] ?: "")
            else settings.put("security", q["scy"] ?: "auto").put("alterId", q["aid"]?.toIntOrNull() ?: 0)
            scheme
        }
        "ss" -> {
            require("plugin" !in q)
            val pair = if (':' in auth) auth else base64(auth)
            require(':' in pair)
            settings.put("method", pair.substringBefore(':')).put("password", pair.substringAfter(':'))
            "shadowsocks"
        }
        "socks", "socks5", "http", "https" -> {
            val pair = if (scheme == "socks" && auth.isNotEmpty() && ':' !in auth) base64(auth) else auth
            settings.put("user", q["user"] ?: pair.substringBefore(':')).put("pass", q["pass"] ?: pair.substringAfter(':', ""))
            if (scheme.startsWith("http")) "http" else "socks"
        }
        "anytls" -> return ProxyNode(label, mihomoNode(obj("type" to scheme, "server" to host, "port" to port,
            "password" to auth, "sni" to (q["sni"] ?: host))))
        "trojan" -> { settings.put("password", auth); "trojan" }
        "hy2", "hysteria2" -> { settings.put("version", 2); "hysteria" }
        else -> error("Unknown link")
    }
    val network = if (protocol == "hysteria") "hysteria" else q["type"] ?: "tcp"
    val security = q["security"] ?: if (scheme in setOf("trojan", "https") || protocol == "hysteria") "tls" else "none"
    val stream = obj("network" to network, "security" to security)
    val tls = obj("serverName" to (q["sni"] ?: host), "fingerprint" to (q["fp"] ?: "chrome"))
    when (security) {
        "reality" -> stream.put("realitySettings", tls.put("publicKey", q.getValue("pbk"))
            .put("shortId", q["sid"] ?: "").put("spiderX", q["spx"] ?: "").put("mldsa65Verify", q["pqv"] ?: ""))
        "tls" -> {
            q["alpn"]?.let { tls.put("alpn", JSONArray(it.split(','))) }
            stream.put("tlsSettings", tls)
        }
        "none" -> Unit
        else -> error("Unknown security")
    }
    when (network) {
        "ws", "xhttp", "httpupgrade" -> {
            val transport = obj("path" to (q["path"] ?: "/"), "host" to (q["host"] ?: ""))
            q["mode"]?.let { transport.put("mode", it) }
            stream.put("${network}Settings", transport)
        }
        "grpc" -> stream.put("grpcSettings", obj("serviceName" to (q["serviceName"] ?: ""), "authority" to (q["authority"] ?: "")))
        "hysteria" -> stream.put("hysteriaSettings", obj("version" to 2, "auth" to auth))
    }
    return ProxyNode(label, mihomoNode(obj("protocol" to protocol, "settings" to settings, "streamSettings" to stream)))
}

// Import only outbounds, never a subscription's listeners, API, logging or local file references.
private fun validateTree(value: Any, depth: Int = 0) {
    require(depth < 32)
    when (value) {
        is JSONObject -> for (key in value.keys()) {
            require(!key.endsWith("file", true) && key.lowercase() !in setOf("echconfiglist", "sockopt", "reverse", "certificate", "path-file", "download-settings", "config-path", "state-dir"))
            if (key.equals("private-key", true)) require(value.optString("type") in setOf("wireguard", "ssh") &&
                (value.getString(key).startsWith("-----BEGIN ") || Regex("[A-Za-z0-9+/]{43}=").matches(value.getString(key))))
            validateTree(value.get(key), depth + 1)
        }
        is JSONArray -> for (i in 0 until value.length()) validateTree(value.get(i), depth + 1)
    }
}

// Manual input accepts share links only. Structured profiles belong to HTTPS subscriptions.
internal fun parseNodeLinks(source: String): List<ProxyNode> {
    require(source.length in 1..1048576)
    val nodes = source.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(1001).flatMap {
        require(Regex("[a-z0-9]+://\\S+").matches(it))
        linkNodes(it)
    }.take(1001).toList()
    require(nodes.size in 1..1000)
    return nodes
}

internal fun parseNodes(source: String): List<ProxyNode> {
    val raw = source.trim().removePrefix("\uFEFF")
    require(raw.length in 1..1048576)
    val text = if (raw.first() in "[{" || ':' in raw) raw else base64(raw).trim()
    val yaml = Regex("(?m)^\\s*proxies\\s*:").containsMatchIn(text)
    val nodes = if (yaml || text.startsWith("{") || text.startsWith("[")) {
        val items = when {
            yaml -> {
                val options = LoaderOptions().apply {
                    maxAliasesForCollections = 0
                    nestingDepthLimit = 30
                    isAllowDuplicateKeys = false
                }
                val root = Yaml(SafeConstructor(options)).load<Map<String, Any>>(text)
                JSONArray(root["proxies"] as List<*>)
            }
            text.startsWith("[") -> JSONArray(text)
            else -> JSONArray().put(JSONObject(text))
        }
        buildList {
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val out = item.optJSONArray("proxies") ?: item.optJSONArray("outbounds") ?: JSONArray().put(item)
                for (j in 0 until out.length()) {
                    val o = out.getJSONObject(j)
                    validateTree(o)
                    val node = runCatching { mihomoNode(o) }.getOrNull() ?: continue
                    val label = o.optString("name").ifBlank { o.optString("tag") }.ifBlank { node.getString("type") + " " + (size + 1) }
                    add(ProxyNode(label.take(80), node))
                    require(size <= 1000)
                }
            }
        }
    } else text.lineSequence().flatMap { runCatching { linkNodes(it.trim()) }.getOrDefault(emptyList()) }.take(1001).toList()
    require(nodes.size in 1..1000)
    return nodes
}

internal fun subscription(url: String): List<ProxyNode> {
    val uri = URI(url.trim())
    require(uri.scheme == "https" && uri.host != null && uri.rawUserInfo == null && uri.port in -1..65535)
    val connection = uri.toURL().openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.setRequestProperty("User-Agent", "mihomo/Nerogram")
        check(connection.responseCode == 200 && connection.url.protocol == "https")
        return connection.inputStream.bufferedReader().use { reader ->
            val text = StringBuilder()
            val chunk = CharArray(8192)
            while (true) {
                val n = reader.read(chunk)
                if (n < 0) break
                require(text.length + n <= 1048576)
                text.append(chunk, 0, n)
            }
            parseNodes(text.toString())
        }
    } finally { connection.disconnect() }
}

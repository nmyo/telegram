package org.nerogram.client

import org.json.JSONObject

// Links and encrypted profiles from earlier builds use the same intermediate fields.
internal fun mihomoNode(source: JSONObject): JSONObject {
    if (source.has("type")) return checkedNode(source)
    val settings = source.getJSONObject("settings")
    val type = when (val protocol = source.getString("protocol")) {
        "shadowsocks" -> "ss"
        "socks" -> "socks5"
        "hysteria" -> "hysteria2"
        else -> protocol
    }
    val stream = source.optJSONObject("streamSettings") ?: JSONObject()
    val security = stream.optString("security", "none")
    val network = stream.optString("network", "tcp")
    val node = obj("type" to type, "server" to settings.getString("address"), "port" to settings.getInt("port"))
    when (type) {
        "vless", "vmess" -> {
            node.put("uuid", settings.getString("id"))
            if (type == "vmess") node.put("cipher", settings.optString("security", "auto")).put("alterId", settings.optInt("alterId"))
            else node.put("flow", settings.optString("flow")).put("encryption", settings.optString("encryption", "none"))
        }
        "ss" -> node.put("cipher", settings.getString("method")).put("password", settings.getString("password"))
        "socks5", "http" -> node.put("username", settings.optString("user")).put("password", settings.optString("pass"))
        "trojan" -> node.put("password", settings.getString("password"))
        "hysteria2" -> node.put("password", stream.getJSONObject("hysteriaSettings").getString("auth"))
        else -> error("Unsupported protocol")
    }
    if (security != "none") {
        require(security == "tls" || security == "reality")
        val tls = stream.getJSONObject("${security}Settings")
        node.put("tls", true).put(if (type in setOf("vless", "vmess")) "servername" else "sni", tls.optString("serverName"))
            .put("client-fingerprint", tls.optString("fingerprint", "chrome")).put("alpn", tls.optJSONArray("alpn"))
        if (security == "reality") {
            require(tls.optString("mldsa65Verify").isBlank())
            node.put("reality-opts", obj("public-key" to tls.getString("publicKey"), "short-id" to tls.optString("shortId")))
        }
    }
    when (network) {
        "tcp", "raw", "hysteria" -> Unit
        "ws", "httpupgrade", "xhttp" -> {
            val transport = stream.getJSONObject("${network}Settings")
            val opts = obj("path" to transport.optString("path", "/"))
            val host = transport.optString("host")
            if (network == "xhttp") {
                opts.put("host", host).put("mode", transport.optString("mode", "auto"))
                node.put("network", "xhttp").put("xhttp-opts", opts)
            } else {
                if (host.isNotBlank()) opts.put("headers", obj("Host" to host))
                node.put("network", "ws").put("ws-opts", opts.put("v2ray-http-upgrade", network == "httpupgrade"))
            }
        }
        "grpc" -> node.put("network", "grpc").put("grpc-opts", obj("grpc-service-name" to
            stream.getJSONObject("grpcSettings").optString("serviceName")))
        else -> error("Unsupported transport")
    }
    return checkedNode(node)
}

private fun checkedNode(node: JSONObject): JSONObject {
    require(node.getString("type") in setOf("ss", "socks5", "http", "vless", "vmess", "trojan", "hysteria2", "tuic"))
    require(node.getString("server").isNotBlank() && node.getInt("port") in 1..65535)
    // Never import providers, local key paths, plugins, dialers, listeners or controllers.
    val allowed = setOf("type", "server", "port", "uuid", "cipher", "alterId", "username", "password", "flow",
        "encryption", "tls", "sni", "servername", "alpn", "network", "client-fingerprint", "reality-opts", "ws-opts",
        "grpc-opts", "xhttp-opts", "h2-opts", "http-opts", "obfs", "obfs-password", "udp", "packet-encoding",
        "skip-cert-verify", "token", "congestion-controller", "udp-relay-mode", "fingerprint")
    require(!node.has("plugin") && !node.has("dialer-proxy"))
    return JSONObject().apply { for (key in allowed) if (node.has(key)) put(key, node.get(key)) }
}

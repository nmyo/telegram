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
    val type = node.getString("type")
    require(type in setOf("ss", "ssr", "socks5", "http", "vmess", "vless", "snell", "trojan", "hysteria", "hysteria2",
        "wireguard", "tuic", "shadowquic", "gost-relay", "ssh", "mieru", "anytls", "sudoku", "masque", "trusttunnel",
        "naive", "openvpn", "tailscale", "zerotier", "easytier"))
    if (type == "mieru") {
        require(node.getString("transport").uppercase() in setOf("TCP", "UDP"))
        require(node.has("port") xor node.has("port-range"))
    }
    if (type !in setOf("tailscale", "zerotier", "easytier", "openvpn") && !node.has("peers")) {
        require(node.getString("server").isNotBlank())
        if (type == "mieru" && node.has("port-range")) {
            val range = node.getString("port-range").split('-').map(String::toInt)
            require(range.size == 2 && range[0] in 1..65535 && range[1] in range[0]..65535)
        } else if (!node.has("ports")) require(node.getInt("port") in 1..65535)
    }
    // Never import providers, local key paths, plugins, dialers, listeners or controllers.
    val blocked = setOf("name", "interface-name", "routing-mark", "dialer-proxy", "proxy-providers", "external-controller",
        "listeners", "mixed-port", "socks-port", "allow-lan", "bind-address", "tun", "rules", "dns-listen", "proxy-groups", "providers", "proxies", "config-path", "state-dir")
    require(!node.has("plugin") && !node.has("dialer-proxy"))
    return JSONObject().apply {
        for (key in node.keys()) if (key !in blocked) put(key, node.get(key))
        if (type == "mieru") put("transport", node.getString("transport").uppercase())
    }
}

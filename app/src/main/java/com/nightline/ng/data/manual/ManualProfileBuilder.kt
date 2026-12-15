package com.nightline.ng.data.manual

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Manual protocol forms, narrowed to what this app really runs.
 *
 * Every field here is read by UniversalConfigParser and then by
 * ConfigCompiler (Xray stream settings, the sing-box Hysteria2/TUIC
 * outbounds, the sing-box WireGuard endpoint). Options the backend does not
 * consume - a TUIC zero-RTT switch, a VMess alterId the Xray compiler drops,
 * a Shadowsocks plugin, a TCP header type there is no tcpSettings block for -
 * are deliberately absent instead of being decorative controls.
 *
 * The builder only produces the same URI / INI text an import would carry;
 * the caller still runs it through the parser before storing, so a form can
 * never store a profile an import would have refused. Error messages never
 * echo a credential.
 */
enum class ManualProtocol(val label: String, val defaultPort: Int) {
    VLESS("VLESS", 443),
    VMESS("VMess", 443),
    TROJAN("Trojan", 443),
    SHADOWSOCKS("Shadowsocks", 8388),
    SOCKS("SOCKS5", 1080),
    HTTP("HTTP", 8080),
    HTTPS_PROXY("HTTPS", 443),
    HYSTERIA2("Hysteria2", 443),
    ANYTLS("AnyTLS", 443),
    TUIC("TUIC", 443),
    WIREGUARD("WireGuard", 51820)
}

data class ManualProfileFields(
    val name: String = "",
    val host: String = "",
    val port: String = "443",
    val uuid: String = "",
    val password: String = "",
    val username: String = "",
    val method: String = "aes-256-gcm",
    val network: String = "tcp",
    val security: String = "tls",
    val sni: String = "",
    val headerHost: String = "",
    val path: String = "/",
    val serviceName: String = "",
    val flow: String = "",
    val encryption: String = "none",
    val fingerprint: String = "chrome",
    val publicKey: String = "",
    val shortId: String = "",
    val spiderX: String = "",
    val alpn: String = "",
    val mode: String = "",
    val seed: String = "",
    val headerType: String = "none",
    val vmessSecurity: String = "auto",
    val obfs: String = "",
    val obfsPassword: String = "",
    val congestionControl: String = "bbr",
    val udpRelayMode: String = "native",
    val insecure: Boolean = false,
    // WireGuard
    val privateKey: String = "",
    val peerPublicKey: String = "",
    val addresses: String = "",
    val allowedIps: String = "0.0.0.0/0, ::/0",
    val dns: String = "",
    val presharedKey: String = "",
    val mtu: String = "1280",
    val keepalive: String = "25",
    val reserved: String = ""
)

object ManualProfileBuilder {

    val NETWORKS = listOf("tcp", "ws", "grpc", "httpupgrade", "xhttp", "kcp")
    val VMESS_NETWORKS = listOf("tcp", "ws", "grpc", "httpupgrade", "xhttp")
    val FINGERPRINTS = listOf(
        "", "chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq", "random", "randomized", "unsafe"
    )
    val FLOWS = listOf("", "xtls-rprx-vision", "xtls-rprx-vision-udp443")
    val SS_METHODS = listOf(
        "aes-128-gcm", "aes-256-gcm", "chacha20-poly1305", "xchacha20-poly1305",
        "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305"
    )
    val VMESS_SECURITIES = listOf("auto", "aes-128-gcm", "chacha20-poly1305", "none", "zero")
    val KCP_HEADER_TYPES = listOf("none", "srtp", "utp", "wechat-video", "dtls", "wireguard")
    val XHTTP_MODES = listOf("", "auto", "packet-up", "stream-up", "stream-one")

    private val UUID = Regex(
        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
    )
    private val HOSTNAME = Regex(
        "[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)*"
    )

    /** The URI or INI for [fields], or an [IllegalArgumentException] saying what is wrong. */
    fun build(protocol: ManualProtocol, fields: ManualProfileFields): String {
        val name = fields.name.trim()
        require(name.isNotEmpty() && name.none { it.isISOControl() }) { "A name is required." }
        val host = cleanHost(fields.host)
        val port = fields.port.trim().toIntOrNull()
        require(port != null && port in 1..65535) { "Port must be a number in 1..65535." }
        return when (protocol) {
            ManualProtocol.VLESS -> vless(name, host, port, fields)
            ManualProtocol.VMESS -> vmess(name, host, port, fields)
            ManualProtocol.TROJAN -> trojan(name, host, port, fields)
            ManualProtocol.SHADOWSOCKS -> shadowsocks(name, host, port, fields)
            ManualProtocol.SOCKS -> plainProxy("socks5", name, host, port, fields)
            ManualProtocol.HTTPS_PROXY -> plainProxy("https-proxy", name, host, port, fields)
            ManualProtocol.HTTP -> plainProxy("http", name, host, port, fields)
            ManualProtocol.HYSTERIA2 -> hysteria2(name, host, port, fields)
            ManualProtocol.ANYTLS -> {
                require(fields.password.isNotBlank()) { "AnyTLS needs a password." }
                val params = LinkedHashMap<String, String>()
                optionalHost(fields.sni, "SNI")?.let { params["sni"] = it }
                alpn(fields.alpn)?.let { params["alpn"] = it }
                uri("anytls", encode(fields.password), host, port, params, name)
            }
            ManualProtocol.TUIC -> tuic(name, host, port, fields)
            ManualProtocol.WIREGUARD -> wireGuard(name, host, port, fields)
        }
    }

    // ------------------------------------------------------------------ Xray

    private fun vless(name: String, host: String, port: Int, f: ManualProfileFields): String {
        val id = f.uuid.trim()
        require(id.isNotEmpty() && id.none { it.isWhitespace() || it.isISOControl() }) {
            "VLESS needs an ID (usually a UUID)."
        }
        val params = streamParams(f)
        val flow = f.flow.trim()
        require(flow in FLOWS) { "Unknown VLESS flow." }
        require(flow.isEmpty() || f.security in setOf("tls", "reality")) {
            "XTLS Vision flow needs TLS or REALITY."
        }
        if (flow.isNotEmpty()) params["flow"] = flow
        val encryption = f.encryption.trim().ifBlank { "none" }
        require(encryption.none { it.isWhitespace() }) { "Encryption cannot contain spaces." }
        params["encryption"] = encryption
        return uri("vless", encode(id), host, port, params, name)
    }

    private fun trojan(name: String, host: String, port: Int, f: ManualProfileFields): String {
        require(f.password.isNotEmpty()) { "Trojan needs a password." }
        return uri("trojan", encode(f.password), host, port, streamParams(f), name)
    }

    /** type/security plus exactly the keys ConfigCompiler.xrayStreamSettings reads. */
    private fun streamParams(f: ManualProfileFields): LinkedHashMap<String, String> {
        val network = f.network.trim().lowercase()
        val security = f.security.trim().lowercase()
        require(network in NETWORKS) { "Unknown transport." }
        require(security in setOf("none", "tls", "reality")) { "Security must be none, tls or reality." }
        require(network != "kcp" || security == "none") { "mKCP runs without TLS/REALITY here." }
        val params = linkedMapOf("type" to network, "security" to security)
        if (security == "tls" || security == "reality") {
            optionalHost(f.sni, "SNI")?.let { params["sni"] = it }
            val fingerprint = f.fingerprint.trim().lowercase()
            require(fingerprint in FINGERPRINTS) { "Unknown TLS fingerprint." }
            if (fingerprint.isNotEmpty()) params["fp"] = fingerprint
            alpn(f.alpn)?.let { params["alpn"] = it }
            if (security == "tls" && f.insecure) params["insecure"] = "1"
            if (security == "reality") {
                val publicKey = f.publicKey.trim()
                require(publicKey.isNotEmpty() && publicKey.none { it.isWhitespace() }) {
                    "REALITY needs the server public key (pbk)."
                }
                params["pbk"] = publicKey
                val shortId = f.shortId.trim()
                require(shortId.isEmpty() || (shortId.length <= 16 && shortId.length % 2 == 0 &&
                    shortId.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' })) {
                    "REALITY shortId must be even-length hex, at most 16 characters."
                }
                if (shortId.isNotEmpty()) params["sid"] = shortId
                if (f.spiderX.isNotBlank()) params["spx"] = f.spiderX.trim()
            }
        }
        when (network) {
            "ws", "httpupgrade", "xhttp" -> {
                params["path"] = cleanPath(f.path)
                optionalHost(f.headerHost, "Host")?.let { params["host"] = it }
                if (network == "xhttp") {
                    val mode = f.mode.trim().lowercase()
                    require(mode in XHTTP_MODES) { "Unknown XHTTP mode." }
                    if (mode.isNotEmpty()) params["mode"] = mode
                }
            }
            "grpc" -> {
                val service = f.serviceName.trim()
                require(service.none { it.isWhitespace() }) { "gRPC serviceName cannot contain spaces." }
                if (service.isNotEmpty()) params["serviceName"] = service
                if (f.mode.trim().lowercase() == "multi") params["mode"] = "multi"
            }
            "kcp" -> {
                if (f.seed.isNotBlank()) params["seed"] = f.seed.trim()
                val header = f.headerType.trim().lowercase()
                require(header in KCP_HEADER_TYPES) { "Unknown mKCP header type." }
                params["headerType"] = header
            }
        }
        return params
    }

    private fun vmess(name: String, host: String, port: Int, f: ManualProfileFields): String {
        val id = f.uuid.trim()
        require(UUID.matches(id)) { "VMess needs a UUID." }
        val network = f.network.trim().lowercase()
        require(network in VMESS_NETWORKS) { "Unknown VMess transport." }
        val security = f.vmessSecurity.trim().lowercase()
        require(security in VMESS_SECURITIES) { "Unknown VMess security." }
        val tls = f.security.trim().lowercase()
        require(tls in setOf("none", "tls")) { "VMess security here is none or tls." }
        // The compiler parses the VMess JSON properly, so commas and braces
        // inside a name or path are ordinary characters now.
        val path = if (network == "grpc") f.serviceName.trim() else cleanPath(f.path)
        val values = linkedMapOf(
            "v" to "2",
            "ps" to name,
            "add" to host,
            "port" to port.toString(),
            "id" to id,
            "aid" to "0",
            "scy" to security,
            "net" to network,
            "type" to "none",
            "host" to (optionalHost(f.headerHost, "Host") ?: ""),
            "path" to path,
            "tls" to if (tls == "tls") "tls" else "",
            "sni" to (optionalHost(f.sni, "SNI") ?: ""),
            "fp" to f.fingerprint.trim().lowercase().takeIf { it in FINGERPRINTS }.orEmpty(),
            "alpn" to (alpn(f.alpn) ?: "")
        )
        val json = Json.encodeToString(
            JsonElement.serializer(),
            JsonObject(values.mapValues { (_, value) -> JsonPrimitive(value) })
        )
        return "vmess://" + base64(json.toByteArray(Charsets.UTF_8), urlSafe = false, padding = true)
    }

    private fun shadowsocks(name: String, host: String, port: Int, f: ManualProfileFields): String {
        val method = f.method.trim().lowercase()
        require(method in SS_METHODS) { "Unknown Shadowsocks method." }
        require(f.password.isNotEmpty()) { "Shadowsocks needs a password or key." }
        // SIP002: base64url(method:password)@host:port, no plugin query -
        // the bundled cores refuse plugins and the form must not invent one.
        val userInfo = base64("$method:${f.password}".toByteArray(Charsets.UTF_8), urlSafe = true, padding = false)
        return uri("ss", userInfo, host, port, emptyMap(), name)
    }

    private fun plainProxy(
        scheme: String,
        name: String,
        host: String,
        port: Int,
        f: ManualProfileFields
    ): String {
        val user = f.username.trim()
        require(':' !in user) { "A proxy username cannot contain a colon." }
        require(user.isNotEmpty() || f.password.isEmpty()) { "A password needs a username." }
        val userInfo = when {
            user.isEmpty() -> ""
            f.password.isEmpty() -> encode(user)
            else -> encode(user) + ":" + encode(f.password)
        }
        return uri(scheme, userInfo, host, port, emptyMap(), name)
    }

    // --------------------------------------------------------------- sing-box

    private fun hysteria2(name: String, host: String, port: Int, f: ManualProfileFields): String {
        val params = LinkedHashMap<String, String>()
        optionalHost(f.sni, "SNI")?.let { params["sni"] = it }
        alpn(f.alpn)?.let { params["alpn"] = it }
        if (f.insecure) params["insecure"] = "1"
        val obfs = f.obfs.trim().lowercase()
        require(obfs in setOf("", "salamander")) { "Hysteria2 obfs here is salamander or none." }
        if (obfs.isNotEmpty()) {
            require(f.obfsPassword.isNotEmpty()) { "Salamander obfs needs its password." }
            params["obfs"] = obfs
            params["obfs-password"] = f.obfsPassword
        }
        return uri("hysteria2", encode(f.password), host, port, params, name)
    }

    private fun tuic(name: String, host: String, port: Int, f: ManualProfileFields): String {
        val id = f.uuid.trim()
        require(UUID.matches(id)) { "TUIC needs a UUID." }
        require(f.password.isNotEmpty()) { "TUIC needs a password." }
        val congestion = f.congestionControl.trim().lowercase()
        require(congestion in setOf("cubic", "new_reno", "bbr")) { "Unknown TUIC congestion control." }
        val relay = f.udpRelayMode.trim().lowercase()
        require(relay in setOf("native", "quic")) { "TUIC UDP relay mode is native or quic." }
        val params = linkedMapOf("congestion_control" to congestion, "udp_relay_mode" to relay)
        optionalHost(f.sni, "SNI")?.let { params["sni"] = it }
        if (f.insecure) params["insecure"] = "1"
        // No ALPN field: the compiler pins TUIC to h3 whatever the link says.
        return uri("tuic", encode(id) + ":" + encode(f.password), host, port, params, name)
    }

    private fun wireGuard(name: String, host: String, port: Int, f: ManualProfileFields): String {
        require(f.privateKey.isNotBlank()) { "WireGuard needs the interface private key." }
        require(f.peerPublicKey.isNotBlank()) { "WireGuard needs the peer public key." }
        require(f.addresses.isNotBlank()) { "WireGuard needs at least one tunnel address." }
        val mtu = f.mtu.trim().toIntOrNull()
        require(mtu != null && mtu in 576..9000) { "MTU must be a number in 576..9000." }
        val keepalive = f.keepalive.trim().toIntOrNull()
        require(keepalive != null && keepalive in 0..65535) { "Keepalive must be a number in 0..65535." }
        // One line per key: a pasted line break must not smuggle a second
        // directive (PostUp and friends) into the INI.
        fun line(label: String, value: String): String {
            val clean = value.trim()
            require(clean.none { it.isISOControl() }) { "$label must be a single line." }
            return clean
        }
        return buildString {
            appendLine("[Interface]")
            appendLine("Name = ${line("Name", name)}")
            appendLine("PrivateKey = ${line("PrivateKey", f.privateKey)}")
            appendLine("Address = ${line("Address", f.addresses)}")
            if (f.dns.isNotBlank()) appendLine("DNS = ${line("DNS", f.dns)}")
            appendLine("MTU = $mtu")
            appendLine()
            appendLine("[Peer]")
            appendLine("PublicKey = ${line("PublicKey", f.peerPublicKey)}")
            if (f.presharedKey.isNotBlank()) {
                appendLine("PresharedKey = ${line("PresharedKey", f.presharedKey)}")
            }
            appendLine("Endpoint = ${authority(host, port)}")
            appendLine("AllowedIPs = ${line("AllowedIPs", f.allowedIps).ifBlank { "0.0.0.0/0, ::/0" }}")
            appendLine("PersistentKeepalive = $keepalive")
            if (f.reserved.isNotBlank()) appendLine("Reserved = ${line("Reserved", f.reserved)}")
        }.trim()
    }

    // ---------------------------------------------------------------- helpers

    private fun cleanHost(raw: String): String {
        var host = raw.trim()
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length - 1)
        require(host.isNotEmpty()) { "A server address is required." }
        val valid = if (host.contains(':')) {
            host.all { it == ':' || it == '.' || it.isDigit() || it.lowercaseChar() in 'a'..'f' }
        } else {
            HOSTNAME.matches(host)
        }
        require(valid) { "Server must be a hostname or IP, without a scheme, port or path." }
        return host
    }

    private fun optionalHost(raw: String, label: String): String? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        require(HOSTNAME.matches(value)) { "$label must be a hostname." }
        return value
    }

    private fun cleanPath(raw: String): String {
        val path = raw.trim().ifBlank { "/" }
        require(path.none { it.isWhitespace() || it.isISOControl() }) { "Path cannot contain spaces." }
        return if (path.startsWith("/")) path else "/$path"
    }

    private fun alpn(raw: String): String? {
        val tokens = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        require(tokens.all { token -> token.all { it.isLetterOrDigit() || it in "._-/" } }) {
            "ALPN is a comma-separated list like h2,http/1.1 without spaces."
        }
        return tokens.joinToString(",")
    }

    private fun authority(host: String, port: Int): String =
        (if (host.contains(':')) "[$host]" else host) + ":" + port

    private fun uri(
        scheme: String,
        userInfo: String,
        host: String,
        port: Int,
        params: Map<String, String>,
        name: String
    ): String = buildString {
        append(scheme).append("://")
        if (userInfo.isNotEmpty()) append(userInfo).append('@')
        append(authority(host, port))
        if (params.isNotEmpty()) {
            append('?')
            append(params.entries.joinToString("&") { (k, v) -> encode(k) + "=" + encode(v) })
        }
        append('#').append(encode(name))
    }

    /**
     * Percent-encoding of everything but the unreserved set. The compiler
     * URL-decodes query values, where a bare '+' would become a space, so
     * '+' is encoded too.
     */
    private fun encode(value: String): String = buildString {
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val code = byte.toInt() and 0xFF
            val char = code.toChar()
            if (char.isLetterOrDigit() && code < 128 || char in "-._~") {
                append(char)
            } else {
                append('%')
                append("0123456789ABCDEF"[code shr 4])
                append("0123456789ABCDEF"[code and 0x0F])
            }
        }
    }

    /** Own encoder: java.util.Base64 is API 26+ and minSdk here is 24. */
    private fun base64(bytes: ByteArray, urlSafe: Boolean, padding: Boolean): String {
        val alphabet = if (urlSafe) {
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        } else {
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        }
        val out = StringBuilder()
        var i = 0
        while (i + 3 <= bytes.size) {
            val n = ((bytes[i].toInt() and 0xFF) shl 16) or
                ((bytes[i + 1].toInt() and 0xFF) shl 8) or (bytes[i + 2].toInt() and 0xFF)
            out.append(alphabet[n shr 18]).append(alphabet[(n shr 12) and 63])
                .append(alphabet[(n shr 6) and 63]).append(alphabet[n and 63])
            i += 3
        }
        when (bytes.size - i) {
            1 -> {
                val n = (bytes[i].toInt() and 0xFF) shl 16
                out.append(alphabet[n shr 18]).append(alphabet[(n shr 12) and 63])
                if (padding) out.append("==")
            }
            2 -> {
                val n = ((bytes[i].toInt() and 0xFF) shl 16) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
                out.append(alphabet[n shr 18]).append(alphabet[(n shr 12) and 63])
                    .append(alphabet[(n shr 6) and 63])
                if (padding) out.append('=')
            }
        }
        return out.toString()
    }
}

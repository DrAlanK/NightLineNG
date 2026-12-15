package com.nightline.ng.data.parser

import com.nightline.ng.engines.api.AmneziaWgParams
import com.nightline.ng.data.manual.ManualProfileBuilder
import com.nightline.ng.data.manual.ManualProfileFields
import com.nightline.ng.data.manual.ManualProtocol
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.MasqueConfig
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileKind
import com.nightline.ng.engines.api.WireGuardParams
import com.nightline.ng.engines.manager.AmneziaWgUapi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.net.URI
import java.net.URLDecoder
import com.nightline.ng.engines.api.NightLineBase64
import java.util.UUID

/**
 * Turns text the user pasted or a subscription returned into profiles.
 *
 * Accepted: vless/vmess/trojan/hysteria2/hy2/anytls/tuic/ss/socks/socks5/http-proxy
 * URIs (one per line), a full Xray or sing-box JSON config, a JSON object with
 * a "nodes" array of URIs, a JSON array of URIs, a WireGuard INI file, and any
 * of those wrapped in base64. Anything that does not validate (no host, port
 * out of range, missing credential, malformed keys, JSON that is not a core
 * config) yields no profile at all instead of a broken one.
 */
object UniversalConfigParser {

    private val schemes = listOf(
        "vless://", "vmess://", "trojan://", "hysteria2://", "hy2://",
        "anytls://", "tuic://", "ss://", "socks5://", "socks://", "https-proxy://", "http://", "ssh://", "wireguard://"
    )

    fun parsePayload(rawBody: String, groupName: String = "Manual"): List<ProfileConfig> =
        parse(rawBody, groupName.ifBlank { "Manual" }, depth = 0)

    private fun parse(rawBody: String, groupName: String, depth: Int): List<ProfileConfig> {
        val trimmed = rawBody.trim().trim('\uFEFF')
        if (trimmed.isEmpty() || depth > 2 || trimmed.length > 4_000_000) return emptyList()

        if (isWireGuardIni(trimmed)) {
            return parseWireGuardIni(trimmed, groupName)?.let { listOf(it) } ?: emptyList()
        }
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val json = parseJson(trimmed, groupName)
            if (json.isNotEmpty()) return json
            // JSON that is not a usable config is invalid, not base64 fodder.
            return emptyList()
        }

        val lines = extractLines(trimmed)
        if (lines.isNotEmpty()) {
            return lines.mapIndexedNotNull { i, u -> uriToProfile(u, groupName, i + 1) }
        }

        val decoded = tryDecodeBase64(trimmed)
        if (decoded != null && decoded.trim() != trimmed) return parse(decoded, groupName, depth + 1)
        return emptyList()
    }

    // ------------------------------------------------------------------ JSON

    private fun parseJson(text: String, groupName: String): List<ProfileConfig> = runCatching {
        val element = Json.parseToJsonElement(text)
        if (element is JsonArray) {
            // An array may mix share URIs and complete core documents
            // (v2rayNG subscription JSON); each object goes through the same
            // full-config validation as a lone document.
            val out = ArrayList<ProfileConfig>()
            element.forEachIndexed { i, item ->
                when (item) {
                    is JsonPrimitive -> item.content.trim()
                        .takeIf { line -> schemes.any { line.startsWith(it, true) } }
                        ?.let { uriToProfile(it, groupName, i + 1) }?.let { out.add(it) }
                    is JsonObject -> out += parseJson(item.toString(), groupName)
                    else -> Unit
                }
            }
            return@runCatching out
        }
        val root = element.jsonObject

        // SIP008 subscriptions are lists of Shadowsocks accounts. Only accept
        // records the native SIP002 builder supports, never drop a plugin silently.
        if ((root["version"] as? JsonPrimitive)?.content == "1" && root["servers"] is JsonArray) {
            return@runCatching (root.getValue("servers") as JsonArray).mapIndexedNotNull { i, item ->
                val obj = item as? JsonObject ?: return@mapIndexedNotNull null
                fun value(key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }
                    ?.content.orEmpty()
                if (value("plugin").isNotBlank() || value("plugin_opts").isNotBlank()) return@mapIndexedNotNull null
                val raw = runCatching {
                    ManualProfileBuilder.build(ManualProtocol.SHADOWSOCKS, ManualProfileFields(
                        name = value("remarks").ifBlank { "Shadowsocks #${i+1}" }, host = value("server"),
                        port = value("server_port"), method = value("method"), password = value("password")
                    ))
                }.getOrNull() ?: return@mapIndexedNotNull null
                uriToProfile(raw, groupName, i + 1)
            }
        }

        // A usque account file the user already holds: kept byte for byte as
        // rawConfig (id/access_token included), with display metadata beside
        // it. This is the MASQUE profile v2rayNG/ZedSecure keep in their own
        // shape; ours is the file usque itself registered.
        fun field(key: String): String = (root[key] as? JsonPrimitive)?.content?.trim().orEmpty()
        val usqueRequired = listOf("private_key", "endpoint_pub_key", "ipv4", "endpoint_v4", "id", "access_token")
        if (usqueRequired.all { field(it).isNotBlank() }) {
            return@runCatching listOf(
                ProfileConfig(
                    id = UUID.randomUUID().toString(),
                    name = "MASQUE (usque)",
                    group = groupName,
                    kind = ProfileKind.MASQUE,
                    preferredEngine = EngineType.MASQUE,
                    rawConfig = text,
                    masqueConfig = MasqueConfig(
                        // private_key stays only in rawConfig, never duplicated in metadata.
                        endpointPublicKey = field("endpoint_pub_key"),
                        tunnelIpv4 = field("ipv4"),
                        tunnelIpv6 = field("ipv6"),
                        endpointHost = field("endpoint_v4"),
                        endpointIpv6 = field("endpoint_v6"),
                        endpointH2Ipv4 = field("endpoint_h2_v4"),
                        endpointH2Ipv6 = field("endpoint_h2_v6")
                    )
                )
            )
        }

        // Psiphon is imported explicitly in Settings, never from subscription JSON.

        val nodes = (root["nodes"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
            ?.filter { line -> schemes.any { line.startsWith(it, true) } }
            .orEmpty()
        if (nodes.isNotEmpty()) {
            return@runCatching nodes.mapIndexedNotNull { i, u -> uriToProfile(u, groupName, i + 1) }
        }

        // A full core config only: Xray outbounds carry "protocol", sing-box
        // outbounds/endpoints carry "type". A lone outbound or an unrelated
        // JSON document is rejected rather than stored as an unusable profile.
        val outbounds = (root["outbounds"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val endpoints = (root["endpoints"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val isXray = outbounds.any { it["protocol"] is JsonPrimitive }
        val isSingBox = endpoints.any { it["type"] is JsonPrimitive } ||
            (outbounds.isNotEmpty() && outbounds.all { it["type"] is JsonPrimitive })
        if (!isXray && !isSingBox) return@runCatching emptyList()

        val remark = listOf("remarks", "name", "tag")
            .firstNotNullOfOrNull { (root[it] as? JsonPrimitive)?.content?.trim()?.ifBlank { null } }
        listOf(
            ProfileConfig(
                id = UUID.randomUUID().toString(),
                name = remark ?: "$groupName (${if (isSingBox && !isXray) "sing-box" else "Xray"} JSON)",
                group = groupName,
                kind = if (isSingBox && !isXray) ProfileKind.SINGBOX_JSON else ProfileKind.STANDARD_PROXY,
                preferredEngine = if (isSingBox && !isXray) EngineType.SINGBOX else EngineType.XRAY,
                rawConfig = text
            )
        )
    }.getOrDefault(emptyList())

    // ------------------------------------------------------------------- URI

    private fun extractLines(text: String): List<String> {
        val lines = text.lines()
            .map { it.trim().trim('"', ',', '\'') }
            .filter { line -> schemes.any { line.startsWith(it, true) } }
        if (lines.isNotEmpty()) return lines
        // Links pasted inside prose (Alan extracts them the same way). Every
        // match still has to pass isValidUri, so an ordinary web address with
        // no explicit proxy port never becomes a node.
        val pattern = Regex(
            "(?i)(vless|vmess|trojan|hysteria2|hy2|anytls|https-proxy|tuic|ss|socks5|socks|ssh|wireguard)://[^\\s\"'<>]+"
        )
        return pattern.findAll(text).map { it.value.trimEnd('.', ',', ';') }.toList()
    }

    /** CDN-frontable in the Aether sense: VLESS/VMess/Trojan over WS, HTTPUpgrade or XHTTP. */
    fun isCdnCompatible(profile: ProfileConfig): Boolean {
        val raw = profile.rawConfig.trim()
        val lower = raw.lowercase()
        if (lower.startsWith("vmess://")) {
            val net = vmessFields(raw)?.get("net")?.lowercase().orEmpty()
            return net in setOf("ws", "httpupgrade", "xhttp", "splithttp")
        }
        if (!lower.startsWith("vless://") && !lower.startsWith("trojan://")) return false
        val query = runCatching { URI(raw).rawQuery.orEmpty().lowercase() }.getOrDefault("")
        val type = query.split('&').firstOrNull { it.startsWith("type=") }
            ?.substringAfter('=').orEmpty()
        return type in setOf("ws", "httpupgrade", "xhttp", "splithttp")
    }

    /**
     * The same profile dialling one endpoint the user supplied, with SNI, Host,
     * path and credentials untouched. Call only after that endpoint passed a
     * real tunnel test of this config: a TCP answer alone is not a working node
     * (Aether's Clean-IP rule). No range is generated here and no other name is
     * tried. Null for a profile that is not CDN-compatible or a bad endpoint.
     */
    fun withUserEndpoint(profile: ProfileConfig, endpoint: String): ProfileConfig? {
        val (host, port) = splitHostPort(endpoint) ?: return null
        if (!isCdnCompatible(profile)) return null
        val raw = profile.rawConfig.trim()
        if (raw.lowercase().startsWith("vmess://")) {
            val decoded = tryDecodeBase64(raw.substringAfter("://").substringBefore('#')) ?: return null
            val root = runCatching { Json.parseToJsonElement(decoded).jsonObject }.getOrNull() ?: return null
            val updated = JsonObject(
                root.toMutableMap().apply {
                    put("add", JsonPrimitive(host))
                    put("port", JsonPrimitive(port.toString()))
                }
            )
            val body = NightLineBase64.encode(
                Json.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), updated)
                    .toByteArray(Charsets.UTF_8),
                padding = false
            )
            return profile.copy(rawConfig = "vmess://$body", lastPingMs = null, lastTestedMillis = null)
        }
        return runCatching {
            val uri = URI(raw)
            val authority = buildString {
                uri.rawUserInfo?.let { append(it).append('@') }
                if (host.contains(':')) append('[').append(host).append(']') else append(host)
                append(':').append(port)
            }
            val rebuilt = buildString {
                append(uri.scheme).append("://").append(authority)
                append(uri.rawPath.orEmpty())
                uri.rawQuery?.let { append('?').append(it) }
                uri.rawFragment?.let { append('#').append(it) }
            }
            if (isValidUri(rebuilt, uri.scheme.lowercase())) {
                profile.copy(rawConfig = rebuilt, lastPingMs = null, lastTestedMillis = null)
            } else null
        }.getOrNull()
    }

    private fun uriToProfile(uri: String, groupName: String, idx: Int): ProfileConfig? {
        val scheme = uri.substringBefore("://", "").lowercase()
        if (scheme == "wireguard") return parseWireGuardUri(uri, groupName)
        if (!isValidUri(uri, scheme)) return null
        val engine = when (scheme) {
            "hysteria2", "hy2", "tuic", "ssh", "https-proxy", "anytls" -> EngineType.SINGBOX
            else -> EngineType.XRAY
        }
        return ProfileConfig(
            id = UUID.randomUUID().toString(),
            name = extractName(uri, scheme)?.ifBlank { null } ?: "Node #$idx",
            group = groupName,
            // URI profiles are standard proxies whichever core runs them;
            // SINGBOX_JSON is reserved for a stored sing-box document.
            kind = ProfileKind.STANDARD_PROXY,
            preferredEngine = engine,
            rawConfig = uri
        )
    }

    private fun isValidUri(uri: String, scheme: String): Boolean {
        if (uri.any { it.isWhitespace() }) return false
        return when (scheme) {
            "vmess" -> vmessFields(uri) != null
            "ss" -> shadowsocksHostPort(uri) != null
            else -> runCatching {
                val u = URI(uri)
                val host = u.host
                if (host.isNullOrBlank()) return@runCatching false
                // Proxy URIs must name their port: without one an ordinary web
                // address in a subscription would become a fake node.
                if ((scheme == "http" || scheme == "socks" || scheme == "socks5") && u.port <= 0) {
                    return@runCatching false
                }
                if (u.port != -1 && u.port !in 1..65535) return@runCatching false
                val user = u.rawUserInfo.orEmpty()
                when (scheme) {
                    "vless", "trojan", "anytls" -> user.isNotBlank()
                    // tuic://uuid:password@host:port
                    "tuic" -> user.contains(':') &&
                        user.substringBefore(':').isNotBlank() &&
                        user.substringAfter(':').isNotBlank()
                    "ssh" -> user.substringBefore(':').isNotBlank()
                    "hysteria2", "hy2", "socks", "socks5", "http", "https-proxy" -> true
                    else -> false
                }
            }.getOrDefault(false)
        }
    }

    /** VMess body fields, or null when the base64/JSON or its server is unusable. */
    fun vmessFields(uri: String): Map<String, String>? = runCatching {
        val body = uri.substringAfter("://").substringBefore('#').trim()
        val decoded = tryDecodeBase64(body) ?: return null
        val root = Json.parseToJsonElement(decoded).jsonObject
        val fields = root.mapValues { (_, v) -> (v as? JsonPrimitive)?.content?.trim().orEmpty() }
        val port = fields["port"]?.toIntOrNull()
        if (fields["add"].isNullOrBlank() || fields["id"].isNullOrBlank() || port == null || port !in 1..65535) {
            return null
        }
        fields
    }.getOrNull()

    /**
     * Shadowsocks host/port for both forms: SIP002
     * `ss://base64(method:password)@host:port#name` (userinfo may also be plain
     * `method:password`) and the legacy `ss://base64(method:password@host:port)`.
     */
    fun shadowsocksHostPort(uri: String): Pair<String, Int>? = runCatching {
        val rest = uri.substringAfter("://").substringBefore('#').substringBefore('?')
        if (rest.contains('@')) {
            val u = URI(uri.substringBefore('#'))
            val host = u.host
            if (host.isNullOrBlank() || u.port !in 1..65535) return null
            val user = u.rawUserInfo.orEmpty()
            val credentials = if (user.contains(':')) user else tryDecodeBase64(user).orEmpty()
            if (!credentials.contains(':') || credentials.substringBefore(':').isBlank()) return null
            host to u.port
        } else {
            val decoded = tryDecodeBase64(rest) ?: return null
            // method:password@host:port  (password itself may contain '@'/':')
            val at = decoded.lastIndexOf('@')
            if (at <= 0) return null
            val credentials = decoded.substring(0, at)
            if (!credentials.contains(':') || credentials.substringBefore(':').isBlank()) return null
            splitHostPort(decoded.substring(at + 1))
        }
    }.getOrNull()

    /** "host:port" or "[ipv6]:port", null when either half is unusable. */
    fun splitHostPort(text: String): Pair<String, Int>? {
        val value = text.trim()
        if (value.isEmpty() || value.any { it.isWhitespace() } || value.contains('/')) return null
        val host: String
        val portText: String
        if (value.startsWith("[")) {
            val close = value.indexOf(']')
            if (close <= 1 || close + 1 >= value.length || value[close + 1] != ':') return null
            host = value.substring(1, close)
            portText = value.substring(close + 2)
        } else {
            val colon = value.lastIndexOf(':')
            if (colon <= 0) return null
            host = value.substring(0, colon)
            portText = value.substring(colon + 1)
            if (host.contains(':')) return null // bare IPv6 without brackets is ambiguous
        }
        val port = portText.toIntOrNull() ?: return null
        if (host.isBlank() || port !in 1..65535) return null
        return host to port
    }

    private fun extractName(uri: String, scheme: String): String? {
        if (scheme == "vmess") return vmessFields(uri)?.get("ps")?.trim()
        val hash = uri.lastIndexOf('#')
        if (hash == -1 || hash >= uri.length - 1) return null
        return runCatching { URLDecoder.decode(uri.substring(hash + 1), "UTF-8").trim() }
            .getOrNull() ?: uri.substring(hash + 1).trim()
    }

    // ------------------------------------------------------------- WireGuard

    private fun isWireGuardIni(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("[interface]") && lower.contains("[peer]")
    }

    /**
     * One [Interface] plus exactly one [Peer]; a multi-peer file is rejected
     * instead of silently keeping the first peer. Keys must be base64 32-byte
     * Curve25519 keys, the endpoint a real host:port, and every address or
     * allowed IP a plausible IP/CIDR. The original text is kept as rawConfig.
     */
    private fun parseWireGuardIni(text: String, groupName: String): ProfileConfig? {
        val sections = mutableListOf<Pair<String, MutableMap<String, String>>>()
        var current: MutableMap<String, String>? = null
        var commentName: String? = null
        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#") || line.startsWith(";")) {
                val body = line.drop(1).trim()
                if (commentName == null && body.lowercase().startsWith("name")) {
                    val separator = body.indexOfFirst { it == '=' || it == ':' }
                    if (separator >= 0) commentName = body.substring(separator + 1).trim().ifBlank { null }
                }
                continue
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                val map = mutableMapOf<String, String>()
                sections.add(line.substring(1, line.length - 1).trim().lowercase() to map)
                current = map
                continue
            }
            val eq = line.indexOf('=')
            val target = current
            if (eq <= 0 || target == null) return null
            target[line.substring(0, eq).trim().lowercase()] = line.substring(eq + 1).trim()
        }

        val interfaces = sections.filter { it.first == "interface" }
        val peers = sections.filter { it.first == "peer" }
        if (interfaces.size != 1 || peers.size != 1) return null
        val iface = interfaces[0].second
        val peer = peers[0].second

        // AmneziaWG parameters are preserved exactly as written and run by
        // the separate amneziawg-go bridge, never by sing-box. They belong
        // in [Interface]; a peer-side copy, a duplicate spelling, or a
        // script/routing directive this app cannot honour is refused rather
        // than silently dropped.
        fun normalized(key: String): String = key.lowercase().replace("_", "")
        if ((iface.keys + peer.keys).any {
                normalized(it) in setOf(
                    "postup", "preup", "postdown", "predown", "table", "saveconfig", "fwmark"
                )
            }
        ) return null
        if (peer.keys.any { normalized(it) in AmneziaWgUapi.CONF_KEYS }) return null
        val amneziaParameters = LinkedHashMap<String, String>()
        for ((key, value) in iface) {
            val canonical = AmneziaWgUapi.CONF_KEYS[normalized(key)] ?: continue
            if (value.isBlank() || amneziaParameters.put(canonical, value) != null) return null
        }
        val isAmnezia = amneziaParameters.isNotEmpty()
        val listenPort = iface["listenport"]?.let { it.toIntOrNull() ?: return null }
        if (listenPort != null && listenPort !in 0..65535) return null

        val privateKey = iface["privatekey"].orEmpty()
        val publicKey = peer["publickey"].orEmpty()
        if (!isWireGuardKey(privateKey) || !isWireGuardKey(publicKey)) return null
        val preshared = peer["presharedkey"]?.ifBlank { null }
        if (preshared != null && !isWireGuardKey(preshared)) return null

        val addresses = csv(iface["address"])
        if (addresses.isEmpty() || !addresses.all { isIpOrCidr(it) }) return null
        // AmneziaWG routes by AllowedIPs only, so an absent list is refused
        // instead of inventing a default route.
        val allowedIps = csv(peer["allowedips"]).ifEmpty {
            if (isAmnezia) return null else listOf("0.0.0.0/0", "::/0")
        }
        if (!allowedIps.all { isIpOrCidr(it) }) return null
        val dns = csv(iface["dns"]).filter { isIpOrCidr(it) }

        val endpoint = peer["endpoint"].orEmpty()
        if (splitHostPort(endpoint) == null) return null

        val mtu = iface["mtu"]?.let { it.toIntOrNull() ?: return null } ?: 1280
        if (mtu !in 576..9000) return null
        val keepaliveText = peer["persistentkeepalive"]?.trim().orEmpty()
        val keepalive: Int?
        if (isAmnezia) {
            // The pinned core parses this as a UintRange; "off" means absent.
            if (keepaliveText.isNotEmpty() &&
                !keepaliveText.equals("off", ignoreCase = true) &&
                !keepaliveText.matches(Regex("[0-9]+(-[0-9]+)?"))
            ) return null
            keepalive = null
        } else {
            keepalive = peer["persistentkeepalive"]?.let { it.toIntOrNull() ?: return null }
            if (keepalive != null && keepalive !in 0..65535) return null
        }
        val reserved = peer["reserved"]?.let { value ->
            val parts = csv(value).map { it.toIntOrNull() ?: return null }
            if (parts.size != 3 || parts.any { it !in 0..255 }) return null
            parts
        } ?: emptyList()
        // reserved is a sing-box WireGuard field, not an AmneziaWG one.
        if (isAmnezia && reserved.isNotEmpty()) return null

        return ProfileConfig(
            id = UUID.randomUUID().toString(),
            name = iface["name"]?.ifBlank { null } ?: commentName
                ?: if (isAmnezia) "AmneziaWG" else "WireGuard",
            group = groupName,
            kind = if (isAmnezia) ProfileKind.AMNEZIAWG else ProfileKind.WIREGUARD,
            preferredEngine = if (isAmnezia) EngineType.AMNEZIAWG else EngineType.SINGBOX,
            rawConfig = text,
            wireGuard = WireGuardParams(
                privateKey = privateKey,
                publicKey = publicKey,
                address = addresses.first(),
                endpoint = endpoint,
                mtu = mtu,
                // Backend contract: comma-separated strings, blank when absent.
                addresses = addresses.joinToString(","),
                allowedIps = allowedIps.joinToString(","),
                dns = dns.joinToString(","),
                presharedKey = preshared.orEmpty(),
                persistentKeepalive = keepalive ?: 0,
                reserved = reserved.joinToString(",")
            ),
            amneziaWg = if (isAmnezia) AmneziaWgParams(
                parameters = amneziaParameters,
                listenPort = listenPort,
                persistentKeepalive = keepaliveText
            ) else null
        )
    }

    private fun csv(value: String?): List<String> =
        value.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun isWireGuardKey(value: String): Boolean = runCatching {
        value.isNotBlank() && NightLineBase64.decode(value)?.size == 32
    }.getOrDefault(false)

    /** IPv4/IPv6 literal with an optional prefix length; never a DNS lookup. */
    private fun isIpOrCidr(value: String): Boolean {
        val address = value.substringBefore('/')
        val prefix = value.substringAfter('/', "")
        if (value.contains('/') && (prefix.toIntOrNull() ?: -1) !in 0..128) return false
        if (address.contains(':')) {
            return address.length >= 2 && address.all { it == ':' || it == '.' || it.isDigit() || it.lowercaseChar() in 'a'..'f' }
        }
        val parts = address.split('.')
        return parts.size == 4 && parts.all { (it.toIntOrNull() ?: -1) in 0..255 } &&
            (prefix.isEmpty() || (prefix.toIntOrNull() ?: -1) in 0..32)
    }


    /**
     * v2rayNG wireguard:// share link (WireguardFmt): the private key is the
     * userinfo, publickey/address/presharedkey/mtu/dns/reserved are query
     * fields. This is the user's own WireGuard account, run by sing-box; a
     * finalmask field is refused rather than silently dropped, because the
     * sing-box endpoint schema has no such field.
     */
    private fun parseWireGuardUri(uri: String, groupName: String): ProfileConfig? = runCatching {
        val u = URI(uri)
        val host = u.host?.takeIf { it.isNotBlank() } ?: return null
        val port = u.port.takeIf { it in 1..65535 } ?: return null
        val query = u.rawQuery.orEmpty().split('&').mapNotNull { pair ->
            val i = pair.indexOf('=')
            if (i <= 0) null else URLDecoder.decode(pair.substring(0, i), "UTF-8").lowercase() to
                URLDecoder.decode(pair.substring(i + 1), "UTF-8")
        }.toMap()
        if (query.keys.any { it in setOf("fm", "finalmask") }) return null
        val privateKey = u.userInfo.orEmpty()
        val publicKey = query["publickey"].orEmpty()
        if (!isWireGuardKey(privateKey) || !isWireGuardKey(publicKey)) return null
        val preshared = query["presharedkey"]?.ifBlank { null }
        if (preshared != null && !isWireGuardKey(preshared)) return null
        val addresses = csv(query["address"])
        if (addresses.isEmpty() || !addresses.all { isIpOrCidr(it) }) return null
        val allowed = csv(query["allowedips"]).ifEmpty { listOf("0.0.0.0/0", "::/0") }
        if (!allowed.all { isIpOrCidr(it) }) return null
        val mtu = query["mtu"]?.let { it.toIntOrNull() ?: return null } ?: 1280
        if (mtu !in 576..9000) return null
        val reserved = query["reserved"]?.takeIf { it.isNotBlank() }?.let { value ->
            val parts = csv(value).map { it.toIntOrNull() ?: return null }
            if (parts.size != 3 || parts.any { it !in 0..255 }) return null
            parts
        } ?: emptyList()
        ProfileConfig(
            id = UUID.randomUUID().toString(),
            name = extractName(uri, "wireguard")?.ifBlank { null } ?: "WireGuard",
            group = groupName,
            kind = ProfileKind.WIREGUARD,
            preferredEngine = EngineType.SINGBOX,
            rawConfig = uri,
            wireGuard = WireGuardParams(
                privateKey = privateKey,
                publicKey = publicKey,
                address = addresses.first(),
                endpoint = if (host.contains(':')) "[$host]:$port" else "$host:$port",
                mtu = mtu,
                addresses = addresses.joinToString(","),
                allowedIps = allowed.joinToString(","),
                dns = csv(query["dns"]).filter { isIpOrCidr(it) }.joinToString(","),
                presharedKey = preshared.orEmpty(),
                persistentKeepalive = query["persistentkeepalive"]?.toIntOrNull()?.coerceIn(0, 65535) ?: 0,
                reserved = reserved.joinToString(",")
            )
        )
    }.getOrNull()

    // ---------------------------------------------------------------- base64

    fun tryDecodeBase64(input: String): String? {
        val clean = input.replace(Regex("\\s"), "")
        val bytes = NightLineBase64.decode(clean) ?: return null
        val text = String(bytes, Charsets.UTF_8)
        // Reject binary noise that merely happened to be valid base64.
        return if (text.any { it == '�' || (it.code < 0x09) }) null else text
    }
}

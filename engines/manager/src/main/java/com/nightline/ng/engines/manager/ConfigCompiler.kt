package com.nightline.ng.engines.manager

import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.RuntimeOptions
import java.io.File
import java.net.URI
import java.net.URLDecoder
import com.nightline.ng.engines.api.NightLineBase64

/**
 * Compiles URIs and structured profiles into modern Xray-core (flat VLESS +
 * finalmask + settings.multiplex), sing-box (WireGuard endpoint + local .srs
 * rule-sets) and usque JSON configs.
 *
 * Rules that are never bent here:
 *  - A raw JSON config the user supplied is returned byte for byte. It is not
 *    rewritten, so its own inbound ports, DNS and routing stay the user's.
 *  - The usque config is the exact file usque registered. It is only checked
 *    for the keys usque needs; values are never logged or copied elsewhere.
 *  - Nothing is invented for a protocol whose schema is not known: an
 *    unsupported URI throws with a clear message instead of producing a
 *    config the core would reject or, worse, silently ignore.
 *  - Custom rules are plain domains or IPs/CIDRs. Anything else is dropped
 *    rather than pasted into JSON.
 *
 * Custom rules come first (block, then proxy, then direct) so an explicit user
 * rule wins; inside the Iran preset, block rules still come before direct.
 */
object ConfigCompiler {

    /** Outbound tag of the local SOCKS hop used for a chain. */
    const val CHAIN_TAG = "chain"

    /**
     * @param options when not null it wins over [routingPreset]/[enableFragment];
     *   the legacy parameters stay so existing calls and tests keep working.
     * @param rulesDir directory that may hold geosite-ir.srs / geoip-ir.srs.
     *   A rule-set is referenced only when the file is really there.
     * @param chainSocksPort loopback SOCKS port of an already running chain
     *   engine. Xray URI profiles only; see MultiCoreEngineManager.
     */
    fun compile(
        profile: ProfileConfig,
        engine: EngineType,
        routingPreset: String = "IRAN_DIRECT",
        socksPort: Int = 10808,
        hasGeoData: Boolean = false,
        enableFragment: Boolean = false,
        options: RuntimeOptions? = null,
        rulesDir: String = "",
        chainSocksPort: Int? = null,
        overrideTarget: Pair<String, Int>? = null
    ): String {
        val opts = options ?: RuntimeOptions(
            routingPreset = routingPreset,
            socksPort = socksPort,
            enableFragment = enableFragment
        )
        val raw = profile.rawConfig.trim()
        return when (engine) {
            EngineType.XRAY -> {
                if (raw.startsWith("{")) {
                    require(chainSocksPort == null) {
                        "A chain cannot be added to a raw Xray JSON config, which is used exactly as supplied."
                    }
                    raw
                } else {
                    compileXrayFromUri(raw, socksPort, hasGeoData, opts, chainSocksPort, overrideTarget)
                }
            }
            EngineType.SINGBOX -> {
                if (profile.wireGuard != null) {
                    require(chainSocksPort == null) {
                        "A WireGuard endpoint cannot be chained here; endpoint detour is not in the sing-box schema we verified."
                    }
                    compileSingBoxWireGuard(profile, socksPort, opts, rulesDir)
                } else if (raw.startsWith("{")) {
                    require(chainSocksPort == null) {
                        "A chain cannot be added to a raw sing-box JSON config, which is used exactly as supplied."
                    }
                    raw
                } else {
                    compileSingBoxFromUri(raw, socksPort, opts, rulesDir, chainSocksPort)
                }
            }
            EngineType.MASQUE -> {
                require(chainSocksPort == null) {
                    "usque has no upstream proxy flag in the source we verified, so MASQUE cannot be the main profile of a chain."
                }
                validatedUsqueConfig(raw)
            }
            EngineType.PSIPHON -> error("Psiphon uses its own Android library.")
            EngineType.AMNEZIAWG -> throw IllegalArgumentException(
                "AmneziaWG takes UAPI settings and the TUN fd directly (AmneziaWgUapi); there is no SOCKS core config."
            )
            EngineType.TOR, EngineType.AETHER -> throw IllegalArgumentException(
                "Tor (torrc) and Aether (CLI flags) are prepared by ProcessEngineAdapter, not compiled here."
            )
        }
    }

    /**
     * The usque account file, unchanged, after checking the keys usque itself
     * requires. Only missing key *names* are ever reported.
     */
    fun validatedUsqueConfig(raw: String): String {
        val text = raw.trim()
        require(text.startsWith("{")) {
            "MASQUE needs the JSON config usque registered; this profile does not hold one."
        }
        val required = listOf(
            "private_key", "endpoint_v4", "endpoint_pub_key", "id", "access_token", "ipv4"
        )
        val missing = required.filter { key ->
            val match = Regex("\"" + key + "\"\\s*:\\s*\"([^\"]*)\"").find(text)
            match == null || match.groupValues[1].isBlank()
        }
        require(missing.isEmpty()) {
            "usque config is missing required field(s): ${missing.joinToString(", ")}"
        }
        return text
    }

    // ------------------------------------------------------------------ JSON

    private fun esc(value: String): String {
        val out = StringBuilder(value.length + 8)
        for (c in value) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c == '\b' -> out.append("\\b")
                c.code < 0x20 -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    private fun q(value: String): String = "\"" + esc(value) + "\""

    private fun arr(values: List<String>): String =
        values.joinToString(",", "[", "]") { q(it) }

    /** Joins `"key":value` fragments, dropping the blank ones. */
    private fun fields(vararg parts: String): String =
        parts.filter { it.isNotBlank() }.joinToString(",")

    private fun parseQuery(query: String?): Map<String, String> {
        if (query.isNullOrBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8").lowercase()
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            } else null
        }.toMap()
    }

    private fun decodeBase64(value: String): String? {
        val cleaned = value.trim().replace("\n", "").replace(" ", "")
        if (cleaned.isEmpty()) return null
        return NightLineBase64.decode(cleaned)?.let { String(it, Charsets.UTF_8) }
    }

    /**
     * Top-level scalar fields of one JSON object, parsed properly: escapes,
     * commas and braces inside a value survive, which the old field regex cut
     * in half (a VMess path or name with a comma dialled something else).
     * Nested objects/arrays are skipped, not flattened. Empty on malformed
     * input; this module has no JSON library and org.json is a JVM-test stub.
     */
    private fun jsonScalarFields(text: String): Map<String, String> {
        val scanner = JsonScanner(text)
        return runCatching { scanner.objectScalars() }.getOrDefault(emptyMap())
    }

    /** True only for one complete, well-formed JSON object and nothing else. */
    private fun isJsonObject(text: String): Boolean = runCatching {
        val scanner = JsonScanner(text.trim())
        scanner.skipValue()
        scanner.atEnd() && text.trim().startsWith("{")
    }.getOrDefault(false)

    private class JsonScanner(private val text: String) {
        private var i = 0

        fun atEnd(): Boolean { ws(); return i >= text.length }
        private fun ws() { while (i < text.length && text[i].isWhitespace()) i++ }
        private fun expect(c: Char) { ws(); require(i < text.length && text[i] == c); i++ }
        private fun peek(): Char { ws(); require(i < text.length); return text[i] }

        fun objectScalars(): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            expect('{')
            if (peek() == '}') { i++; return out }
            while (true) {
                val key = string()
                expect(':')
                when (peek()) {
                    '"' -> out[key] = string()
                    '{', '[' -> skipValue()
                    else -> out[key] = literal()
                }
                when (peek()) {
                    ',' -> i++
                    '}' -> { i++; return out }
                    else -> error("bad object")
                }
            }
        }

        fun skipValue() {
            when (peek()) {
                '"' -> string()
                '{' -> {
                    i++
                    if (peek() == '}') { i++; return }
                    while (true) {
                        string(); expect(':'); skipValue()
                        when (peek()) { ',' -> i++; '}' -> { i++; return }; else -> error("bad object") }
                    }
                }
                '[' -> {
                    i++
                    if (peek() == ']') { i++; return }
                    while (true) {
                        skipValue()
                        when (peek()) { ',' -> i++; ']' -> { i++; return }; else -> error("bad array") }
                    }
                }
                else -> literal()
            }
        }

        private fun literal(): String {
            ws()
            val start = i
            while (i < text.length && text[i] !in ",}] \t\n\r") i++
            val value = text.substring(start, i)
            require(value == "true" || value == "false" || value == "null" ||
                value.matches(Regex("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?")))
            return value
        }

        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                require(i < text.length)
                val c = text[i++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        require(i < text.length)
                        when (val e = text[i++]) {
                            '"', '\\', '/' -> out.append(e)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                require(i + 4 <= text.length)
                                out.append(text.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> error("bad escape")
                        }
                    }
                    else -> { require(c.code >= 0x20); out.append(c) }
                }
            }
        }
    }

    /** An Xray Int32Range ("16-32" or "10"); anything else falls back. */
    private fun range(value: String, fallback: String): String {
        val v = value.trim()
        return if (Regex("\\d{1,6}(-\\d{1,6})?").matches(v)) v else fallback
    }

    private fun xrayLogLevel(value: String): String =
        value.trim().lowercase().takeIf { it in setOf("debug", "info", "warning", "error", "none") }
            ?: "warning"

    private fun singBoxLogLevel(value: String): String = when (value.trim().lowercase()) {
        "debug" -> "debug"
        "info" -> "info"
        "error" -> "error"
        "none" -> "fatal"
        else -> "warn"
    }

    // ------------------------------------------------------------ custom rules

    private class RuleEntries(
        val domains: List<String>,
        val ips: List<String>,
        val geoDomains: List<String>,
        val geoIps: List<String>
    ) {
        fun isEmpty(): Boolean =
            domains.isEmpty() && ips.isEmpty() && geoDomains.isEmpty() && geoIps.isEmpty()
    }

    private val ipv4Regex = Regex("\\d{1,3}(\\.\\d{1,3}){3}(/\\d{1,2})?")
    private val ipv6Regex = Regex("[0-9A-Fa-f]*:[0-9A-Fa-f:]*(/\\d{1,3})?")
    private val domainRegex = Regex("[A-Za-z0-9_\\-]+(\\.[A-Za-z0-9_\\-]+)*")
    private val geoRegex = Regex("[A-Za-z0-9_\\-!]+")

    /**
     * Plain domains and IPs/CIDRs, separated by new lines, commas or
     * semicolons. `*.example.com`, `.example.com`, `domain:` and `full:` are
     * accepted and normalised; `geosite:`/`geoip:` are kept for Xray only.
     * Everything else (regexps, URLs, stray punctuation) is dropped.
     */
    private fun parseRules(raw: String): RuleEntries {
        val domains = LinkedHashSet<String>()
        val ips = LinkedHashSet<String>()
        val geoDomains = LinkedHashSet<String>()
        val geoIps = LinkedHashSet<String>()
        for (token in raw.split(Regex("[\\n\\r,;]+"))) {
            var entry = token.trim()
            if (entry.isEmpty() || entry.startsWith("#")) continue
            val lower = entry.lowercase()
            when {
                lower.startsWith("geosite:") -> {
                    val name = entry.substring(8).trim()
                    if (geoRegex.matches(name)) geoDomains.add("geosite:$name")
                    continue
                }
                lower.startsWith("geoip:") -> {
                    val name = entry.substring(6).trim()
                    if (geoRegex.matches(name)) geoIps.add("geoip:$name")
                    continue
                }
                lower.startsWith("domain:") -> entry = entry.substring(7).trim()
                lower.startsWith("full:") -> entry = entry.substring(5).trim()
            }
            entry = entry.removePrefix("*.").removePrefix(".").trim()
            if (entry.isEmpty()) continue
            when {
                ipv4Regex.matches(entry) -> ips.add(entry)
                entry.contains(":") && ipv6Regex.matches(entry) -> ips.add(entry)
                domainRegex.matches(entry) && entry.contains(".") -> domains.add(entry.lowercase())
                // Anything else is not a plain domain or IP: dropped on purpose.
            }
        }
        return RuleEntries(domains.toList(), ips.toList(), geoDomains.toList(), geoIps.toList())
    }

    private fun cidr(ip: String): String = when {
        ip.contains("/") -> ip
        ip.contains(":") -> "$ip/128"
        else -> "$ip/32"
    }

    // ------------------------------------------------------------------ Xray

    /** Extracts remote (host, port) from VLESS/VMess/Trojan URI for Alan-RIP-Dpi bridge. */
    fun extractV2RayTargetHostPort(uriStr: String): Pair<String, Int>? = runCatching {
        val raw = uriStr.trim()
        val lower = raw.lowercase()
        when {
            lower.startsWith("vmess://") -> {
                val decoded = decodeBase64(raw.substringAfter("://").substringBefore("#")) ?: return null
                val f = jsonScalarFields(decoded)
                val host = f["add"]?.trim().orEmpty()
                val port = f["port"]?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 443
                if (host.isBlank()) null else host to port
            }
            lower.startsWith("vless://") || lower.startsWith("trojan://") -> {
                val uri = URI(raw)
                val host = uri.host?.trim().orEmpty()
                val port = if (uri.port > 0) uri.port else 443
                if (host.isBlank()) null else host to port
            }
            else -> null
        }
    }.getOrNull()

    private fun compileXrayFromUri(
        uriStr: String,
        socksPort: Int,
        hasGeoData: Boolean,
        opts: RuntimeOptions,
        chainSocksPort: Int?,
        overrideTarget: Pair<String, Int>? = null
    ): String {
        val lower = uriStr.lowercase()
        val chained = chainSocksPort != null
        val outboundJson = when {
            lower.startsWith("vless://") -> buildXrayVlessFlat(uriStr, opts, chained, overrideTarget)
            lower.startsWith("trojan://") -> buildXrayTrojan(uriStr, opts, chained, overrideTarget)
            lower.startsWith("vmess://") -> buildXrayVmess(uriStr, opts, chained, overrideTarget)
            lower.startsWith("ss://") -> buildXrayShadowsocks(uriStr, chained)
            lower.startsWith("socks://") || lower.startsWith("socks5://") ->
                buildXrayPlainProxy(uriStr, "socks", 1080, chained)
            lower.startsWith("http://") -> buildXrayPlainProxy(uriStr, "http", 8080, chained)
            else -> throw IllegalArgumentException(
                "Unsupported URI scheme for Xray-core: ${uriStr.substringBefore("://").take(18)}"
            )
        }

        val rules = ArrayList<String>()
        // DNS first, exactly as v2rayNG orders it: the domestic resolver
        // dials direct, the remote DoH dials through the proxy, and plain
        // port-53 traffic from the TUN goes to the core DNS module instead
        // of needing UDP through a node that may not carry it (the classic
        // "proxy works, tunnel has no internet" failure).
        rules.add("""{"type":"field","outboundTag":"direct","inboundTag":["domestic-dns"]}""")
        rules.add("""{"type":"field","outboundTag":"proxy","inboundTag":["dns"]}""")
        if (opts.enableDnsHijack) {
            rules.add(
                """{"type":"field","outboundTag":"dns-out","inboundTag":["socks-in"],"port":"53"}"""
            )
        }
        rules += xrayRules("block", parseRules(opts.customBlock))
        rules += xrayRules("proxy", parseRules(opts.customProxy))
        rules += xrayRules("direct", parseRules(opts.customDirect))
        rules += xrayPresetRules(opts, hasGeoData)

        val chainOutbound = if (chainSocksPort != null) {
            "," + """{"tag":${q(CHAIN_TAG)},"protocol":"socks","settings":{"address":"127.0.0.1","port":$chainSocksPort}}"""
        } else ""

        val dnsBlock = "," + xrayDns(opts, hasGeoData)
        val sniffing = if (!opts.enableSniffing) """"sniffing": { "enabled": false }"""
        else """"sniffing": { "enabled": true, "destOverride": ["http", "tls", "quic"], "routeOnly": ${opts.sniffingRouteOnly} }"""

        return """
        {
          "log": { "loglevel": ${q(xrayLogLevel(opts.logLevel))} }$dnsBlock,
          "inbounds": [
            {
              "tag": "socks-in",
              "port": $socksPort,
              "listen": "127.0.0.1",
              "protocol": "socks",
              "settings": { "udp": ${opts.enableUdp} },
              $sniffing
            },
            {
              "tag": "http-in",
              "port": ${socksPort + 1},
              "listen": "127.0.0.1",
              "protocol": "http"
            }
          ],
          "outbounds": [
            $outboundJson,
            { "tag": "direct", "protocol": "freedom", "settings": {} },
            { "tag": "block", "protocol": "blackhole", "settings": {} },
            { "tag": "dns-out", "protocol": "dns", "settings": {} }$chainOutbound
          ],
          "routing": {
            "domainStrategy": ${q(opts.domainStrategy.takeIf { it in setOf("AsIs", "IPIfNonMatch", "IPOnDemand") } ?: "IPIfNonMatch")},
            "rules": [ ${rules.joinToString(",\n")} ]
          }
        }
        """.trimIndent()
    }

    /**
     * Remote DoH through the proxy (tag "dns"), plus the user's plain server
     * as a direct domestic resolver for Iranian names in the Iran-direct
     * preset. The plain server is never a silent fallback for foreign names:
     * skipFallback keeps a blocked DoH from leaking the query in clear text.
     */
    private fun xrayDns(opts: RuntimeOptions, hasGeoData: Boolean): String {
        val remote = opts.dnsUrl.trim().ifBlank { "https://1.1.1.1/dns-query" }
        val domestic = opts.dnsServer.trim()
        val servers = ArrayList<String>()
        if (opts.routingPreset == "IRAN_DIRECT" && domestic.isNotBlank() && domestic != remote) {
            val domains = if (hasGeoData) listOf("geosite:ir", "regexp:.*\\.ir$") else listOf("regexp:.*\\.ir$")
            servers.add(
                """{"address":${q(domestic)},"domains":${arr(domains)},"tag":"domestic-dns","skipFallback":true}"""
            )
        }
        servers.add(q(remote))
        val strategy = if (opts.enableIpv6) "UseIP" else "UseIPv4"
        return """"dns":{"tag":"dns","servers":[${servers.joinToString(",")}],"queryStrategy":"$strategy","disableFallbackIfMatch":true}"""
    }

    private fun xrayRules(tag: String, entries: RuleEntries): List<String> {
        if (entries.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        val domains = entries.geoDomains + entries.domains.map { "domain:$it" }
        val ips = entries.geoIps + entries.ips
        if (domains.isNotEmpty()) {
            out.add("""{"type":"field","outboundTag":${q(tag)},"domain":${arr(domains)}}""")
        }
        if (ips.isNotEmpty()) {
            out.add("""{"type":"field","outboundTag":${q(tag)},"ip":${arr(ips)}}""")
        }
        return out
    }

    /** Block before direct, as in the Iran rule sets the blueprint read. */
    private fun xrayPresetRules(opts: RuntimeOptions, hasGeoData: Boolean): List<String> {
        val privateCidrs = listOf("10.0.0.0/8", "127.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")
        val rules = ArrayList<String>()
        val irDomain = if (hasGeoData) """["geosite:ir","regexp:.*\\.ir${'$'}"]"""
        else """["regexp:.*\\.ir${'$'}"]"""
        when (opts.routingPreset) {
            "IRAN_DIRECT" -> {
                if (hasGeoData) {
                    rules.add("""{"type":"field","outboundTag":"direct","protocol":["bittorrent"]}""")
                    if (opts.blockAds) {
                        rules.add("""{"type":"field","outboundTag":"block","domain":["geosite:category-ads-all","geosite:malware","geosite:phishing","geosite:cryptominers"]}""")
                        rules.add("""{"type":"field","outboundTag":"block","ip":["geoip:malware","geoip:phishing"]}""")
                    }
                }
                rules.add("""{"type":"field","outboundTag":"direct","domain":$irDomain}""")
                if (hasGeoData) rules.add("""{"type":"field","outboundTag":"direct","ip":["geoip:ir"]}""")
            }
            "IRAN_BLOCK" -> {
                rules.add("""{"type":"field","outboundTag":"block","domain":$irDomain}""")
                if (hasGeoData) rules.add("""{"type":"field","outboundTag":"block","ip":["geoip:ir"]}""")
            }
        }
        if (opts.bypassLan) {
            rules.add(
                if (hasGeoData) """{"type":"field","outboundTag":"direct","ip":["geoip:private"]}"""
                else """{"type":"field","outboundTag":"direct","ip":${arr(privateCidrs)}}"""
            )
        }
        return rules
    }

    /**
     * streamSettings.finalmask, only the mask that matches the transport:
     * fragment on a TCP transport carrying TLS/REALITY, noise on a UDP one
     * (kcp/quic). A TCP profile never gets a UDP noise mask, and neither mask
     * is added behind a dialerProxy, where the bytes are not ours to split.
     */
    private fun finalMaskField(
        opts: RuntimeOptions,
        network: String,
        security: String,
        chained: Boolean,
        query: Map<String, String>
    ): String {
        if (chained) return ""
        // mKCP seed/header moved out of kcpSettings into a mkcp-legacy mask
        // in the pinned core (v2rayNG CoreOutboundBuilder); the old fields
        // are refused. That mask owns UDP, so no noise is stacked on it.
        if (network == "kcp") {
            val masks = ArrayList<String>()
            val seed = query["seed"]?.takeIf { it.isNotBlank() }
            masks.add(
                if (seed == null) """{"type":"mkcp-legacy"}"""
                else """{"type":"mkcp-legacy","settings":{"value":${q(seed)}}}"""
            )
            val header = query["headertype"]?.takeIf { it.isNotBlank() && it != "none" }
            if (header != null) {
                val type = if (header == "wechat-video") "wechat" else header
                val value = if (header == "dns") query["host"]?.takeIf { it.isNotBlank() } else null
                masks.add(
                    """{"type":"mkcp-legacy","settings":{${fields(
                        """"header":${q(type)}""",
                        value?.let { """"value":${q(it)}""" } ?: ""
                    )}}}"""
                )
            }
            return """"finalmask":{"udp":[${masks.joinToString(",")}]}"""
        }
        if (network == "quic") {
            if (!opts.enableNoise) return ""
            return """"finalmask":{"udp":[${noiseMask(opts)}]}"""
        }
        val tcp = ArrayList<String>()
        if (opts.enableFragment && (security == "tls" || security == "reality")) {
            val wanted = opts.fragmentPackets.trim()
            val packets = when {
                wanted == "tlshello" && security == "reality" -> "1-3"
                wanted == "tlshello" || Regex("\\d{1,6}(-\\d{1,6})?").matches(wanted) -> wanted
                security == "reality" -> "1-3"
                else -> "tlshello"
            }
            tcp.add(
                """{"type":"fragment","settings":{"packets":${q(packets)},"length":${q(range(opts.fragmentLength, "16-32"))},"delay":${q(range(opts.fragmentDelay, "2-10"))},"maxSplit":${q(range(opts.fragmentMaxSplit, "3-6"))}}}"""
            )
        }
        val udp = if (opts.enableNoise) listOf(noiseMask(opts)) else emptyList()
        if (tcp.isEmpty() && udp.isEmpty()) return ""
        return """"finalmask":{${fields(
            if (tcp.isEmpty()) "" else """"tcp":[${tcp.joinToString(",")}]""",
            if (udp.isEmpty()) "" else """"udp":[${udp.joinToString(",")}]"""
        )}}"""
    }

    private fun noiseMask(opts: RuntimeOptions): String =
        """{"type":"noise","settings":{"reset":"0","noise":[{"rand":${q(range(opts.noiseLength, "10-20"))},"delay":${q(range(opts.noiseDelay, "10-16"))}}]}}"""

    private fun xrayStreamSettings(
        rawNetwork: String,
        security: String,
        query: Map<String, String>,
        host: String,
        opts: RuntimeOptions,
        chained: Boolean
    ): String {
        val network = when (rawNetwork.trim().lowercase()) {
            "raw", "" -> "tcp"
            "websocket" -> "ws"
            "splithttp" -> "xhttp"
            "h2" -> "http"
            else -> rawNetwork.trim().lowercase()
        }
        val sni = query["sni"]?.takeIf { it.isNotBlank() }
            ?: query["host"]?.takeIf { it.isNotBlank() }?.substringBefore(',')
            ?: query["authority"]?.takeIf { it.isNotBlank() } ?: host
        val fingerprint = opts.fingerprintOverride.takeIf { it.isNotBlank() }
            ?: query["fp"]?.takeIf { it.isNotBlank() } ?: "chrome"
        val pinned = query["pcs"]?.takeIf { it.isNotBlank() }
        // A pinned certificate and skipping verification cannot both be
        // meant; the pin wins, as in v2rayNG.
        val insecure = pinned == null && (opts.allowInsecure ||
            listOf("insecure", "allowinsecure", "allow_insecure").any { query[it] == "1" })
        val alpn = (opts.alpnOverride.takeIf { it.isNotBlank() } ?: query["alpn"].orEmpty())
            .split(",").map { it.trim() }.filter { it.isNotBlank() }
        // cipherSuites only reaches native Go TLS; with a uTLS fingerprint
        // the core would ignore it, so it is not emitted as decoration.
        val cipher = (opts.cipherSuites.takeIf { it.isNotBlank() } ?: query["cs"])
            ?.takeIf { it.isNotBlank() && fingerprint == "unsafe" }

        val securityBlock = when (security) {
            "tls" -> """"tlsSettings":{${fields(
                """"serverName":${q(sni)}""",
                """"fingerprint":${q(fingerprint)}""",
                if (alpn.isEmpty()) "" else """"alpn":${arr(alpn)}""",
                if (insecure) """"allowInsecure":true""" else "",
                cipher?.let { """"cipherSuites":${q(it)}""" } ?: "",
                query["ech"]?.takeIf { it.isNotBlank() }?.let { """"echConfigList":${q(it)}""" } ?: "",
                query["vcn"]?.takeIf { it.isNotBlank() }?.let { """"verifyPeerCertByName":${q(it)}""" } ?: "",
                pinned?.let { """"pinnedPeerCertSha256":${q(it)}""" } ?: ""
            )}}"""
            "reality" -> """"realitySettings":{${fields(
                """"serverName":${q(sni)}""",
                """"fingerprint":${q(fingerprint)}""",
                """"publicKey":${q(query["pbk"] ?: "")}""",
                """"shortId":${q(query["sid"] ?: "")}""",
                query["spx"]?.takeIf { it.isNotBlank() }?.let { """"spiderX":${q(it)}""" } ?: "",
                query["pqv"]?.takeIf { it.isNotBlank() }?.let { """"mldsa65Verify":${q(it)}""" } ?: ""
            )}}"""
            else -> ""
        }

        val path = query["path"]?.takeIf { it.isNotBlank() } ?: "/"
        val headerHost = query["host"]?.takeIf { it.isNotBlank() } ?: sni
        val networkBlock = when (network) {
            "tcp" -> if (query["headertype"] != "http") "" else {
                val hosts = headerHost.split(",").map { it.trim() }.filter { it.isNotBlank() }
                val paths = path.split(",").map { it.trim() }.filter { it.isNotBlank() }.ifEmpty { listOf("/") }
                """"tcpSettings":{"header":{"type":"http","request":{"version":"1.1","method":"GET","path":${arr(paths)},"headers":{"Host":${arr(hosts)},"User-Agent":["Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.6478.122 Mobile Safari/537.36"],"Accept-Encoding":["gzip, deflate"],"Connection":["keep-alive"],"Pragma":"no-cache"}}}}"""
            }
            "ws" -> """"wsSettings":{"path":${q(path)},"host":${q(headerHost)}}"""
            "httpupgrade" ->
                """"httpupgradeSettings":{"path":${q(path)},"host":${q(headerHost)}}"""
            "xhttp" -> """"xhttpSettings":{${fields(
                """"path":${q(path)}""",
                """"host":${q(headerHost)}""",
                query["mode"]?.takeIf { it.isNotBlank() }?.let { """"mode":${q(it)}""" } ?: "",
                // The profile's own extra object, only when it really is one.
                query["extra"]?.trim()?.takeIf { isJsonObject(it) }?.let { "\"extra\":" + it } ?: ""
            )}}"""
            "grpc" -> """"grpcSettings":{${fields(
                """"serviceName":${q(query["servicename"] ?: "")}""",
                query["authority"]?.takeIf { it.isNotBlank() }?.let { """"authority":${q(it)}""" } ?: "",
                """"idle_timeout":60""",
                """"health_check_timeout":20""",
                if (query["mode"] == "multi") """"multiMode":true""" else ""
            )}}"""
            "http" -> """"httpSettings":{"host":${arr(headerHost.split(",").map { it.trim() }.filter { it.isNotBlank() })},"path":${q(path)}}"""
            "kcp" -> """"kcpSettings":{${fields(
                query["mtu"]?.toIntOrNull()?.takeIf { it in 576..9000 }?.let { """"mtu":$it""" } ?: "",
                query["tti"]?.toIntOrNull()?.takeIf { it in 1..1000 }?.let { """"tti":$it""" } ?: ""
            )}}"""
            else -> ""
        }

        val sockopt = fields(
            if (chained) """"dialerProxy":${q(CHAIN_TAG)}""" else "",
            if (opts.tcpFastOpen && !chained) """"tcpFastOpen":true""" else ""
        )
        return """{${fields(
            """"network":${q(network)}""",
            """"security":${q(security)}""",
            securityBlock,
            networkBlock,
            // A profile's own finalmask (fm) wins over the generated one,
            // but only when it is one well-formed JSON object: a truncated
            // fm must not take the whole core config down with it.
            query["fm"]?.trim()?.takeIf { !chained && isJsonObject(it) }
                ?.let { "\"finalmask\":" + it }
                ?: finalMaskField(opts, network, security, chained, query),
            if (sockopt.isBlank()) "" else """"sockopt":{$sockopt}"""
        )}}"""
    }

    /** Mux never with XTLS Vision or XHTTP (v2rayNG's global-settings rule). */
    private fun multiplexField(opts: RuntimeOptions, flow: String, network: String): String {
        if (!opts.enableMux || flow.isNotBlank() || network.lowercase() in setOf("xhttp", "splithttp")) return ""
        val udp443 = opts.muxXudpProxyUdp443.takeIf { it in setOf("reject", "allow", "skip") } ?: "reject"
        return """"multiplex":{"maxInnerConns":${opts.muxMaxInnerConns.coerceIn(1, 128)},"xudpMaxInnerConns":${opts.muxXudpMaxInnerConns.coerceIn(0, 128)},"xudpProxyUDP443":${q(udp443)}}"""
    }

    private fun requireHost(uri: URI, scheme: String): String {
        val host = uri.host
        require(!host.isNullOrBlank()) { "This $scheme link has no readable server address." }
        return host
    }

    /**
     * Modern Xray-core flat VLESS outbound: no legacy vnext, multiplex inside
     * settings, fragment/noise in streamSettings.finalmask.
     */
    private fun buildXrayVlessFlat(
        uriStr: String,
        opts: RuntimeOptions,
        chained: Boolean,
        overrideTarget: Pair<String, Int>? = null
    ): String {
        val uri = URI(uriStr)
        val host = requireHost(uri, "VLESS")
        val port = if (uri.port > 0) uri.port else 443
        val dialHost = overrideTarget?.first ?: host
        val dialPort = overrideTarget?.second ?: port
        val effectiveOpts = if (overrideTarget != null) opts.copy(enableFragment = false) else opts
        val query = parseQuery(uri.rawQuery)
        val network = query["type"]?.takeIf { it.isNotBlank() } ?: "tcp"
        val security = query["security"]?.takeIf { it.isNotBlank() } ?: "none"
        val flow = query["flow"] ?: ""

        val multiplex = multiplexField(effectiveOpts, flow, network)

        return """
        {
          "tag": "proxy",
          "protocol": "vless",
          "settings": {${fields(
            """"address":${q(dialHost)}""",
            """"port":$dialPort""",
            """"id":${q(uri.userInfo ?: "")}""",
            """"encryption":${q(query["encryption"]?.takeIf { it.isNotBlank() } ?: "none")}""",
            if (flow.isBlank()) "" else """"flow":${q(flow)}""",
            multiplex
          )}},
          "streamSettings": ${xrayStreamSettings(network, security, query, host, effectiveOpts, chained)}
        }
        """.trimIndent()
    }

    private fun buildXrayTrojan(
        uriStr: String,
        opts: RuntimeOptions,
        chained: Boolean,
        overrideTarget: Pair<String, Int>? = null
    ): String {
        val uri = URI(uriStr)
        val host = requireHost(uri, "Trojan")
        val port = if (uri.port > 0) uri.port else 443
        val dialHost = overrideTarget?.first ?: host
        val dialPort = overrideTarget?.second ?: port
        val effectiveOpts = if (overrideTarget != null) opts.copy(enableFragment = false) else opts
        val query = parseQuery(uri.rawQuery)
        val network = query["type"]?.takeIf { it.isNotBlank() } ?: "tcp"
        val security = query["security"]?.takeIf { it.isNotBlank() } ?: "tls"

        return """
        {
          "tag": "proxy",
          "protocol": "trojan",
          "settings": {
            "address": ${q(dialHost)}, "port": $dialPort, "password": ${q(uri.userInfo ?: "")}
          },
          "streamSettings": ${xrayStreamSettings(network, security, query, host, effectiveOpts, chained)}
        }
        """.trimIndent()
    }

    private fun buildXrayVmess(
        uriStr: String,
        opts: RuntimeOptions,
        chained: Boolean,
        overrideTarget: Pair<String, Int>? = null
    ): String {
        val decoded = decodeBase64(uriStr.substringAfter("://").substringBefore("#"))
            ?: throw IllegalArgumentException("This VMess link is not readable base64.")
        val f = jsonScalarFields(decoded)
        fun extract(key: String): String = f[key]?.trim().orEmpty()
        val host = extract("add")
        require(host.isNotBlank()) { "This VMess link has no server address." }
        require(extract("id").isNotBlank()) { "This VMess link has no user id." }
        val port = extract("port").toIntOrNull()?.takeIf { it in 1..65535 } ?: 443
        val dialHost = overrideTarget?.first ?: host
        val dialPort = overrideTarget?.second ?: port
        val effectiveOpts = if (overrideTarget != null) opts.copy(enableFragment = false) else opts
        val network = extract("net").ifBlank { "tcp" }
        val security = if (extract("tls") == "tls") "tls" else "none"
        val query = HashMap(f)
        query["headertype"] = extract("type")
        query["sni"] = extract("sni").ifBlank { extract("host").ifBlank { host } }
        query["path"] = extract("path").ifBlank { "/" }
        query["servicename"] = extract("path")

        return """
        {
          "tag": "proxy",
          "protocol": "vmess",
          "settings": {
            "address": ${q(dialHost)},
            "port": $dialPort,
            "id": ${q(extract("id"))},
            "security": ${q(extract("scy").ifBlank { "auto" })}
          },
          "streamSettings": ${xrayStreamSettings(network, security, query, host, effectiveOpts, chained)}
        }
        """.trimIndent()
    }

    private class ShadowsocksParts(
        val method: String,
        val password: String,
        val host: String,
        val port: Int
    )

    /** SIP002 and the older whole-link base64 form. Plugins are refused, not ignored. */
    private fun parseShadowsocks(uriStr: String): ShadowsocksParts {
        val body = uriStr.substringAfter("://").substringBefore("#")
        val query = body.substringAfter("?", "")
        require(!query.lowercase().contains("plugin=")) {
            "Shadowsocks plugins are not supported by the bundled cores."
        }
        val main = body.substringBefore("?")
        val plain = if (main.contains("@")) main
        else decodeBase64(main) ?: throw IllegalArgumentException("This Shadowsocks link is not readable.")

        val userInfo = plain.substringBeforeLast("@", "")
        val hostPort = plain.substringAfterLast("@", "")
        require(userInfo.isNotBlank() && hostPort.isNotBlank()) {
            "This Shadowsocks link is missing its server or credentials."
        }
        val credentials = if (userInfo.contains(":")) {
            URLDecoder.decode(userInfo, "UTF-8")
        } else {
            decodeBase64(userInfo)
                ?: throw IllegalArgumentException("This Shadowsocks link has unreadable credentials.")
        }
        val method = credentials.substringBefore(":", "")
        val password = credentials.substringAfter(":", "")
        require(method.isNotBlank() && password.isNotEmpty()) {
            "This Shadowsocks link is missing its method or password."
        }
        val (host, port) = splitHostPort(hostPort, 443)
        return ShadowsocksParts(method, password, host, port)
    }

    /** host:port, [ipv6]:port or a bare host. */
    private fun splitHostPort(value: String, defaultPort: Int): Pair<String, Int> {
        val text = value.trim().trimEnd('/')
        if (text.startsWith("[")) {
            val end = text.indexOf(']')
            require(end > 1) { "Unreadable IPv6 address: $text" }
            val host = text.substring(1, end)
            val port = text.substring(end + 1).removePrefix(":").toIntOrNull() ?: defaultPort
            return host to port
        }
        val idx = text.lastIndexOf(':')
        // A bare IPv6 address has several colons and no port.
        if (idx <= 0 || text.count { it == ':' } > 1) return text to defaultPort
        val port = text.substring(idx + 1).toIntOrNull() ?: return text to defaultPort
        return text.substring(0, idx) to port
    }

    private fun chainedStream(chained: Boolean): String =
        if (chained) ""","streamSettings":{"network":"tcp","security":"none","sockopt":{"dialerProxy":${q(CHAIN_TAG)}}}"""
        else ""

    private fun buildXrayShadowsocks(uriStr: String, chained: Boolean): String {
        val ss = parseShadowsocks(uriStr)
        return """
        {
          "tag": "proxy",
          "protocol": "shadowsocks",
          "settings": {
            "address": ${q(ss.host)}, "port": ${ss.port},
            "method": ${q(ss.method)}, "password": ${q(ss.password)}
          }${chainedStream(chained)}
        }
        """.trimIndent()
    }

    /** A plain socks:// or http:// proxy outbound, with credentials when present. */
    private fun buildXrayPlainProxy(
        uriStr: String,
        protocol: String,
        defaultPort: Int,
        chained: Boolean
    ): String {
        val uri = URI(uriStr)
        val host = requireHost(uri, protocol.uppercase())
        val port = if (uri.port > 0) uri.port else defaultPort
        var userInfo = uri.userInfo ?: ""
        if (userInfo.isNotBlank() && !userInfo.contains(":")) {
            // Some clients base64 the whole user:pass pair.
            decodeBase64(userInfo)?.takeIf { it.contains(":") }?.let { userInfo = it }
        }
        val user = userInfo.substringBefore(":")
        val pass = userInfo.substringAfter(":", "")
        val users = if (user.isBlank()) "" else
            ""","user":${q(user)},"pass":${q(pass)}"""

        return """
        {
          "tag": "proxy",
          "protocol": ${q(protocol)},
          "settings": {
            "address": ${q(host)}, "port": $port$users
          }${chainedStream(chained)}
        }
        """.trimIndent()
    }

    // -------------------------------------------------------------- sing-box

    /** "block" is a reject action: sing-box 1.13 removed the block outbound. */
    private fun singBoxAction(tag: String): String =
        if (tag == "block") """"action":"reject"""" else """"outbound":${q(tag)}"""

    private fun singBoxRules(tag: String, entries: RuleEntries): List<String> {
        // geosite:/geoip: names mean nothing to sing-box; the .srs sets below do.
        val action = singBoxAction(tag)
        val out = ArrayList<String>()
        if (entries.domains.isNotEmpty()) {
            out.add("""{"domain":${arr(entries.domains)},$action}""")
            out.add(
                """{"domain_suffix":${arr(entries.domains.map { ".$it" })},$action}"""
            )
        }
        if (entries.ips.isNotEmpty()) {
            out.add("""{"ip_cidr":${arr(entries.ips.map { cidr(it) })},$action}""")
        }
        return out
    }

    /**
     * Modern typed DNS (sing-box 1.12+): a local bootstrap resolver for the
     * names outbounds themselves dial, the user's plain server direct for
     * Iranian names in the Iran-direct preset, and remote DoH detoured
     * through the proxy for everything else. No silent clear-text fallback
     * for foreign names, and no legacy "address" server.
     */
    private fun singBoxDns(opts: RuntimeOptions, proxyTag: String): String {
        val plain = opts.dnsServer.trim().takeIf {
            ipv4Regex.matches(it) || (it.contains(":") && ipv6Regex.matches(it))
        } ?: "1.1.1.1"
        val remoteUrl = opts.dnsUrl.trim()
        val uri = runCatching { URI(remoteUrl) }.getOrNull()
        val remote = if (uri != null && uri.scheme?.lowercase() == "https" && !uri.host.isNullOrBlank()) {
            val host = uri.host
            val isIp = ipv4Regex.matches(host) || host.contains(":")
            """{${fields(
                "\"type\":\"https\"",
                "\"tag\":\"remote-dns\"",
                "\"server\":${q(host)}",
                if (uri.port > 0) "\"server_port\":${uri.port}" else "",
                "\"path\":${q(uri.path?.takeIf { it.isNotBlank() } ?: "/dns-query")}",
                "\"detour\":${q(proxyTag)}",
                if (isIp) "" else "\"domain_resolver\":\"bootstrap-dns\""
            )}}"""
        } else {
            // Not a DoH URL: treat the configured plain server as the remote
            // resolver, still through the proxy, never silently direct.
            """{"type":"udp","tag":"remote-dns","server":${q(plain)},"detour":${q(proxyTag)}}"""
        }
        val servers = listOf(
            """{"type":"local","tag":"bootstrap-dns"}""",
            // The empty direct outbound is rejected as a DNS detour at startup.
            // A UDP transport with no detour already uses the direct dialer.
            """{"type":"udp","tag":"direct-dns","server":${q(plain)}}""",
            remote
        )
        val rules = if (opts.routingPreset == "IRAN_DIRECT") {
            ""","rules":[{"domain_suffix":[".ir"],"server":"direct-dns"}]"""
        } else ""
        val strategy = when {
            !opts.enableIpv6 -> "ipv4_only"
            opts.preferIpv6 -> "prefer_ipv6"
            else -> "prefer_ipv4"
        }
        return """{"servers":[${servers.joinToString(",")}]$rules,"final":"remote-dns","strategy":"$strategy"}"""
    }

    /**
     * The route block. Local binary rule-sets are referenced only when the
     * file is really in [rulesDir]; without them the only honest Iran rule is
     * the .ir suffix, and ALL_PROXY adds no Iran rule at all. Private
     * addresses always stay direct so the loopback cores keep working.
     */
    private fun singBoxRoute(opts: RuntimeOptions, rulesDir: String, proxyTag: String): String {
        val geosite = rulesDir.takeIf { it.isNotBlank() }
            ?.let { File(it, "geosite-ir.srs") }?.takeIf { it.isFile && it.length() > 0L }
        val geoip = rulesDir.takeIf { it.isNotBlank() }
            ?.let { File(it, "geoip-ir.srs") }?.takeIf { it.isFile && it.length() > 0L }

        val rules = ArrayList<String>()
        if (opts.enableSniffing) rules.add("""{"action":"sniff"}""")
        if (opts.enableDnsHijack) {
            rules.add("""{"protocol":"dns","action":"hijack-dns"}""")
            rules.add("""{"port":53,"action":"hijack-dns"}""")
        }
        rules += singBoxRules("block", parseRules(opts.customBlock))
        rules += singBoxRules(proxyTag, parseRules(opts.customProxy))
        rules += singBoxRules("direct", parseRules(opts.customDirect))

        val iranTag = when (opts.routingPreset) {
            "IRAN_DIRECT" -> "direct"
            "IRAN_BLOCK" -> "block"
            else -> null
        }
        val ruleSets = ArrayList<String>()
        if (opts.routingPreset == "IRAN_DIRECT" && opts.blockAds && rulesDir.isNotBlank()) {
            // The rest of the Iran rule-set example, each file only if present.
            val securityTags = ArrayList<String>()
            for (tag in listOf(
                "geosite-category-ads-all", "geosite-malware", "geosite-phishing",
                "geosite-cryptominers", "geoip-malware", "geoip-phishing"
            )) {
                val file = File(rulesDir, "$tag.srs")
                if (file.isFile && file.length() > 0L) {
                    securityTags.add(tag)
                    ruleSets.add(
                        """{"tag":${q(tag)},"type":"local","format":"binary","path":${q(file.absolutePath)}}"""
                    )
                }
            }
            if (securityTags.isNotEmpty()) {
                rules.add("""{"rule_set":${arr(securityTags)},"action":"reject"}""")
            }
        }
        if (iranTag != null) {
            val tags = ArrayList<String>()
            if (geosite != null) {
                tags.add("geosite-ir")
                ruleSets.add(
                    """{"tag":"geosite-ir","type":"local","format":"binary","path":${q(geosite.absolutePath)}}"""
                )
            }
            if (geoip != null) {
                tags.add("geoip-ir")
                ruleSets.add(
                    """{"tag":"geoip-ir","type":"local","format":"binary","path":${q(geoip.absolutePath)}}"""
                )
            }
            if (tags.isNotEmpty()) {
                rules.add("""{"rule_set":${arr(tags)},${singBoxAction(iranTag)}}""")
            }
            if (geosite == null) {
                rules.add("""{"domain_suffix":[".ir"],${singBoxAction(iranTag)}}""")
            }
        }
        if (opts.bypassLan) rules.add("""{"ip_is_private":true,"outbound":"direct"}""")

        val ruleSetField = if (ruleSets.isEmpty()) "" else
            ""","rule_set":[${ruleSets.joinToString(",")}]"""
        return """{"rules":[${rules.joinToString(",")}]$ruleSetField,"final":${q(proxyTag)},"default_domain_resolver":"bootstrap-dns"}"""
    }

    private fun singBoxInbound(socksPort: Int): String =
        """{"type":"mixed","tag":"mixed-in","listen":"127.0.0.1","listen_port":$socksPort}"""

    private fun singBoxTls(
        query: Map<String, String>,
        sni: String,
        opts: RuntimeOptions,
        alpn: List<String> = emptyList()
    ): String {
        val realityKey = query["pbk"]?.takeIf { it.isNotBlank() }
        val insecure = realityKey == null && (opts.allowInsecure ||
            listOf("insecure", "allowinsecure", "allow_insecure").any { query[it] == "1" })
        val alpnValues = alpn.ifEmpty {
            (opts.alpnOverride.takeIf { it.isNotBlank() } ?: query["alpn"].orEmpty())
                .split(",").map { it.trim() }.filter { it.isNotBlank() }
        }
        val fingerprint = opts.fingerprintOverride.takeIf { it.isNotBlank() }
            ?: query["fp"]?.takeIf { it.isNotBlank() }
            ?: if (realityKey != null) "chrome" else null
        return """{${fields(
            "\"enabled\":true",
            "\"server_name\":${q(sni)}",
            if (insecure) "\"insecure\":true" else "",
            if (alpnValues.isEmpty()) "" else "\"alpn\":${arr(alpnValues)}",
            if (realityKey == null) "" else
                "\"reality\":{\"enabled\":true,\"public_key\":${q(realityKey)},\"short_id\":${q(query["sid"] ?: "")}}",
            // "unsafe" is Xray's native-TLS name; sing-box uTLS does not know it.
            if (fingerprint == null || fingerprint == "unsafe") "" else
                "\"utls\":{\"enabled\":true,\"fingerprint\":${q(fingerprint)}}"
        )}}"""
    }

    /** ws/grpc transports; anything else sing-box does not name the same way is left plain. */
    private fun singBoxTransportField(query: Map<String, String>, sni: String): String {
        val path = query["path"]?.takeIf { it.isNotBlank() } ?: "/"
        val headerHost = query["host"]?.takeIf { it.isNotBlank() } ?: sni
        return when (query["type"]?.lowercase()) {
            null, "", "tcp", "raw", "none" -> ""
            "ws", "websocket" -> """"transport":{"type":"ws","path":${q(path)},"headers":{"Host":${q(headerHost)}}}"""
            "grpc" -> """"transport":{"type":"grpc","service_name":${q(query["servicename"] ?: "")}}"""
            "httpupgrade" ->
                """"transport":{"type":"httpupgrade","host":${q(headerHost)},"path":${q(path)}}"""
            "http", "h2" ->
                """"transport":{"type":"http","host":${arr(headerHost.split(",").map { it.trim() }.filter { it.isNotBlank() })},"path":${q(path)}}"""
            // Never dial a different transport than the profile names.
            else -> throw IllegalArgumentException(
                "sing-box cannot carry the '${query["type"]}' transport of this profile; use Xray for it."
            )
        }
    }

    private fun compileSingBoxFromUri(
        uriStr: String,
        socksPort: Int,
        opts: RuntimeOptions,
        rulesDir: String,
        chainSocksPort: Int? = null
    ): String {
        val lower = uriStr.lowercase()
        val outbound = if (lower.startsWith("ss://")) {
            val ss = parseShadowsocks(uriStr)
            """{"type":"shadowsocks","tag":"proxy","server":${q(ss.host)},"server_port":${ss.port},"method":${q(ss.method)},"password":${q(ss.password)}}"""
        } else if (lower.startsWith("vmess://")) {
            buildSingBoxVmess(uriStr, opts)
        } else {
            val uri = URI(uriStr)
            val host = requireHost(uri, "sing-box")
            val port = if (uri.port > 0) uri.port else 443
            val query = parseQuery(uri.rawQuery)
            val sni = query["sni"]?.takeIf { it.isNotBlank() } ?: host
            val userInfo = uri.userInfo ?: ""
            when {
                lower.startsWith("hysteria2://") || lower.startsWith("hy2://") -> {
                    val obfs = query["obfs"]?.takeIf { it.isNotBlank() }
                    """{${fields(
                        """"type":"hysteria2"""",
                        """"tag":"proxy"""",
                        """"server":${q(host)}""",
                        """"server_port":$port""",
                        """"password":${q(userInfo)}""",
                        if (obfs == null) "" else
                            """"obfs":{"type":${q(obfs)},"password":${q(query["obfs-password"] ?: "")}}""",
                        """"tls":${singBoxTls(query, sni, opts)}"""
                    )}}"""
                }
                lower.startsWith("https-proxy://") -> """{${fields(
                    """"type":"http"""",
                    """"tag":"proxy"""",
                    """"server":${q(host)}""",
                    """"server_port":$port""",
                    if (userInfo.isBlank()) "" else """"username":${q(userInfo.substringBefore(":"))}""",
                    if (userInfo.contains(":")) """"password":${q(userInfo.substringAfter(":"))}""" else "",
                    """"tls":{"enabled":true,"server_name":${q(sni)}}"""
                )}}"""
                lower.startsWith("anytls://") -> {
                    require(userInfo.isNotBlank()) { "AnyTLS needs a password." }
                    """{${fields(
                        """"type":"anytls"""",
                        """"tag":"proxy"""",
                        """"server":${q(host)}""",
                        """"server_port":$port""",
                        """"password":${q(userInfo)}""",
                        """"tls":${singBoxTls(query, sni, opts)}"""
                    )}}"""
                }
                lower.startsWith("tuic://") -> """{${fields(
                    """"type":"tuic"""",
                    """"tag":"proxy"""",
                    """"server":${q(host)}""",
                    """"server_port":$port""",
                    """"uuid":${q(userInfo.substringBefore(":"))}""",
                    """"password":${q(userInfo.substringAfter(":", ""))}""",
                    """"congestion_control":${q(query["congestion_control"]?.takeIf { it.isNotBlank() } ?: "bbr")}""",
                    """"udp_relay_mode":${q(query["udp_relay_mode"]?.takeIf { it.isNotBlank() } ?: "native")}""",
                    """"tls":${singBoxTls(query, sni, opts, listOf("h3"))}"""
                )}}"""
                lower.startsWith("vless://") -> {
                    val security = query["security"] ?: "none"
                    val flow = query["flow"] ?: ""
                    """{${fields(
                        """"type":"vless"""",
                        """"tag":"proxy"""",
                        """"server":${q(host)}""",
                        """"server_port":$port""",
                        """"uuid":${q(userInfo)}""",
                        if (flow.isBlank()) "" else """"flow":${q(flow)}""",
                        if (security == "tls" || security == "reality")
                            """"tls":${singBoxTls(query, sni, opts)}""" else "",
                        singBoxTransportField(query, sni)
                    )}}"""
                }
                lower.startsWith("trojan://") -> """{${fields(
                    """"type":"trojan"""",
                    """"tag":"proxy"""",
                    """"server":${q(host)}""",
                    """"server_port":$port""",
                    """"password":${q(userInfo)}""",
                    """"tls":${singBoxTls(query, sni, opts)}""",
                    singBoxTransportField(query, sni)
                )}}"""
                lower.startsWith("socks://") || lower.startsWith("socks5://") ||
                    lower.startsWith("http://") -> """{${fields(
                    """"type":${q(if (lower.startsWith("http://")) "http" else "socks")}""",
                    """"tag":"proxy"""",
                    """"server":${q(host)}""",
                    """"server_port":${if (uri.port > 0) uri.port else if (lower.startsWith("http://")) 8080 else 1080}""",
                    if (userInfo.isBlank()) "" else """"username":${q(userInfo.substringBefore(":"))}""",
                    if (userInfo.contains(":")) """"password":${q(userInfo.substringAfter(":"))}""" else ""
                )}}"""
                lower.startsWith("ssh://") -> """{${fields(
                    """"type":"ssh"""",
                    """"tag":"proxy"""",
                    """"server":${q(host)}""",
                    """"server_port":${if (uri.port > 0) uri.port else 22}""",
                    """"user":${q(userInfo.substringBefore(":"))}""",
                    if (userInfo.contains(":")) """"password":${q(userInfo.substringAfter(":"))}""" else ""
                )}}"""
                else -> throw IllegalArgumentException(
                    "Unsupported URI scheme for sing-box: ${uriStr.substringBefore("://").take(18)}"
                )
            }
        }

        // sing-box dialer detour: the outbound dials through the chain hop.
        val mainOutbound = if (chainSocksPort == null) outbound
        else outbound.trim().dropLast(1) + ""","detour":${q(CHAIN_TAG)}}"""
        val chainOutbound = if (chainSocksPort == null) "" else
            "," + """{"type":"socks","tag":${q(CHAIN_TAG)},"server":"127.0.0.1","server_port":$chainSocksPort,"version":"5"}"""

        return """
        {
          "log": { "level": ${q(singBoxLogLevel(opts.logLevel))} },
          "dns": ${singBoxDns(opts, "proxy")},
          "inbounds": [ ${singBoxInbound(socksPort)} ],
          "outbounds": [
            $mainOutbound,
            { "type": "direct", "tag": "direct" }$chainOutbound
          ],
          "route": ${singBoxRoute(opts, rulesDir, "proxy")}
        }
        """.trimIndent()
    }

    private fun buildSingBoxVmess(uriStr: String, opts: RuntimeOptions): String {
        val decoded = decodeBase64(uriStr.substringAfter("://").substringBefore("#"))
            ?: throw IllegalArgumentException("This VMess link is not readable base64.")
        val f = jsonScalarFields(decoded)
        fun extract(key: String): String = f[key]?.trim().orEmpty()
        val host = extract("add")
        require(host.isNotBlank()) { "This VMess link has no server address." }
        require(extract("id").isNotBlank()) { "This VMess link has no user id." }
        val query = HashMap(f)
        query["type"] = extract("net").ifBlank { "tcp" }
        query["path"] = extract("path").ifBlank { "/" }
        query["servicename"] = extract("path")
        val sni = extract("sni").ifBlank { extract("host").ifBlank { host } }
        return """{${fields(
            "\"type\":\"vmess\"",
            "\"tag\":\"proxy\"",
            "\"server\":${q(host)}",
            "\"server_port\":${extract("port").toIntOrNull()?.takeIf { it in 1..65535 } ?: 443}",
            "\"uuid\":${q(extract("id"))}",
            "\"security\":${q(extract("scy").ifBlank { "auto" })}",
            "\"alter_id\":${extract("aid").toIntOrNull()?.coerceIn(0, 65535) ?: 0}",
            if (extract("tls") == "tls") "\"tls\":${singBoxTls(query, sni, opts)}" else "",
            singBoxTransportField(query, sni)
        )}}"""
    }

    /**
     * Official sing-box WireGuard endpoint schema (no fake AmneziaWG fields).
     * The endpoint may be a host, an IPv4 address or [ipv6]:port.
     */
    private fun compileSingBoxWireGuard(
        profile: ProfileConfig,
        socksPort: Int,
        opts: RuntimeOptions,
        rulesDir: String
    ): String {
        val wg = profile.wireGuard!!
        require(wg.privateKey.isNotBlank()) { "This WireGuard profile has no private key." }
        require(wg.endpoint.isNotBlank()) { "This WireGuard profile has no endpoint." }
        require(wg.publicKey.isNotBlank()) { "This WireGuard profile has no peer public key." }
        val (server, port) = splitHostPort(wg.endpoint, 51820)
        val addresses = wg.addresses.split(",").map { it.trim() }.filter { it.isNotBlank() }
            .ifEmpty { listOf(wg.address) }
        val allowed = wg.allowedIps.split(",").map { it.trim() }.filter { it.isNotBlank() }
            .ifEmpty { listOf("0.0.0.0/0") }
        val reserved = wg.reserved.split(",").mapNotNull { it.trim().toIntOrNull() }
            .takeIf { it.isNotEmpty() && it.all { byte -> byte in 0..255 } }
        val mtu = if (wg.mtu > 0) wg.mtu.coerceIn(576, 9000) else 1280

        val peer = """{${fields(
            """"address":${q(server)}""",
            """"port":$port""",
            """"public_key":${q(wg.publicKey)}""",
            if (wg.presharedKey.isBlank()) "" else """"pre_shared_key":${q(wg.presharedKey)}""",
            """"allowed_ips":${arr(allowed)}""",
            if (wg.persistentKeepalive > 0)
                """"persistent_keepalive_interval":${wg.persistentKeepalive}""" else "",
            if (reserved == null) "" else """"reserved":[${reserved.joinToString(",")}]"""
        )}}"""

        return """
        {
          "log": { "level": ${q(singBoxLogLevel(opts.logLevel))} },
          "dns": ${singBoxDns(opts, "wg-out")},
          "inbounds": [ ${singBoxInbound(socksPort)} ],
          "endpoints": [
            {
              "type": "wireguard",
              "tag": "wg-out",
              "mtu": $mtu,
              "address": ${arr(addresses)},
              "private_key": ${q(wg.privateKey)},
              "peers": [ $peer ]
            }
          ],
          "outbounds": [
            { "type": "direct", "tag": "direct" }
          ],
          "route": ${singBoxRoute(opts, rulesDir, "wg-out")}
        }
        """.trimIndent()
    }
}

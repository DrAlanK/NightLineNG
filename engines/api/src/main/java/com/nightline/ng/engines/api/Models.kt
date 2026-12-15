package com.nightline.ng.engines.api

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.net.URI

@Serializable
enum class EngineType(
    val displayName: String,
    val binaryName: String
) {
    XRAY("Xray-core", "libxray.so"),
    SINGBOX("sing-box", "libsingbox.so"),
    MASQUE("MASQUE (usque)", "libusque.so"),
    // In-process library, never an executable: AmneziaWG is a c-shared JNI
    // library that consumes the TUN fd. ProcessEngineAdapter must refuse it.
    AMNEZIAWG("AmneziaWG", "libnightline-awg.so"),
    // Child-process cores. Tor is Guardian Project's libtor.so, extracted in
    // CI from the pinned tor-android Maven AAR (its README documents direct
    // libtor.so use and an API 24 floor; taking the .so, not the AAR, keeps
    // the AAR's higher compileSdk metadata out of this compileSdk 35 build).
    // Aether is the non-proprietary QW-AI-Code/Aether Rust engine, built in CI
    // by upstream's own scripts/build-natives.sh; upstream's app floor is
    // API 26, so the adapter refuses it below that instead of breaking API 24.
    TOR("Tor", "libtor.so"),
    AETHER("Aether", "libaether.so"),
    PSIPHON("Psiphon", "libgojni.so")
}

@Serializable
enum class OperatingMode(val labelFa: String, val labelEn: String) {
    VPN("حالت VPN (TUN)", "VPN Mode (TUN)"),
    PROXY_ONLY("فقط پروکسی (10808)", "Proxy-Only (10808)")
}

@Serializable
enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    VERIFYING_DATAPATH,
    CONNECTED,
    STOPPING,
    ERROR
}

@Serializable
enum class ProfileKind {
    STANDARD_PROXY,
    SINGBOX_JSON,
    WIREGUARD,
    MASQUE,
    AMNEZIAWG,
    TOR,
    AETHER,
    PSIPHON
}

@Serializable
data class TrafficStats(
    val uplinkBytesPerSec: Long = 0L,
    val downlinkBytesPerSec: Long = 0L,
    val totalUplinkBytes: Long = 0L,
    val totalDownlinkBytes: Long = 0L
)

/**
 * Shared runtime contract between the UI/coordinator and the backend.
 *
 * String values (kept as strings so stored JSON stays forward compatible):
 *  - [routingPreset]: "IRAN_DIRECT", "IRAN_BLOCK" or "ALL_PROXY"
 *  - [operatingMode]: "VPN" or "PROXY_ONLY"
 *  - [perAppMode]: "OFF", "ALLOW" or "DENY"
 *  - [customDirect]/[customProxy]/[customBlock]: plain domains or IPs/CIDRs,
 *    separated by new lines, commas or semicolons
 *  - [perAppPackages]: package names separated by new lines, commas or semicolons
 *  - [fragmentLength]/[fragmentDelay]: an Xray Int32Range such as "16-32" or "10"
 */
@Serializable
data class RuntimeOptions(
    val routingPreset: String = "IRAN_DIRECT",
    val operatingMode: String = "VPN",
    val mtu: Int = 1280,
    val dnsUrl: String = "https://1.1.1.1/dns-query",
    val dnsServer: String = "1.1.1.1",
    val enableIpv6: Boolean = false,
    val enableFragment: Boolean = false,
    val fragmentLength: String = "16-32",
    val fragmentDelay: String = "2-10",
    val enableNoise: Boolean = false,
    val enableMux: Boolean = false,
    val muxMaxInnerConns: Int = 8,
    val customDirect: String = "",
    val customProxy: String = "",
    val customBlock: String = "",
    val perAppMode: String = "OFF",
    val perAppPackages: String = "",
    val socksPort: Int = 10808,
    val logLevel: String = "warning",
    val realDelayUrl: String = "https://www.gstatic.com/generate_204",
    val chainProfileId: String = "",
    /** "HEV" (default) or "TUN2SOCKS"; see NightLineVpnService. */
    val tunBridge: String = "HEV",
    // --- Core settings, every one consumed by ConfigCompiler (see
    // docs/research-engines.md for the reference-app map). Defaults are the
    // behaviour the compiler already had, so stored options decode unchanged.
    /** Xray inbound sniffing / sing-box sniff route action. */
    val enableSniffing: Boolean = true,
    /** Xray only: sniffed name decides routing, original address is dialled. */
    val sniffingRouteOnly: Boolean = true,
    /** Send port-53 traffic to the core DNS module instead of the proxy UDP path. */
    val enableDnsHijack: Boolean = true,
    /** Xray routing domainStrategy: "AsIs", "IPIfNonMatch" or "IPOnDemand". */
    val domainStrategy: String = "IPIfNonMatch",
    /** Private/LAN addresses stay direct. */
    val bypassLan: Boolean = true,
    /** Ads/malware/phishing rule-sets of the Iran-direct preset. */
    val blockAds: Boolean = true,
    /** Prefer AAAA answers; only meaningful with [enableIpv6]. */
    val preferIpv6: Boolean = false,
    /** Global TLS certificate-skip. Never REALITY, never a pinned certificate. */
    val allowInsecure: Boolean = false,
    /** Blank = the profile's own fp; otherwise a uTLS name or "unsafe". */
    val fingerprintOverride: String = "",
    /** Blank = the profile's own ALPN; otherwise e.g. "h2,http/1.1". */
    val alpnOverride: String = "",
    /** Xray TLS cipherSuites; emitted only with the "unsafe" fingerprint. */
    val cipherSuites: String = "",
    /** Blank = auto ("tlshello", "1-3" for REALITY); otherwise an Xray range. */
    val fragmentPackets: String = "",
    val fragmentMaxSplit: String = "3-6",
    val noiseLength: String = "10-20",
    val noiseDelay: String = "10-16",
    val muxXudpMaxInnerConns: Int = 16,
    /** "reject", "allow" or "skip". */
    val muxXudpProxyUdp443: String = "reject",
    /** UDP on the local SOCKS inbound. */
    val enableUdp: Boolean = true,
    /** Xray sockopt.tcpFastOpen on the proxy outbound. */
    val tcpFastOpen: Boolean = false,
    /** Alan-RIP-Dpi low-level VEC mutator bridge — strictly V2Ray/Xray only. */
    val enableAlanRipDpi: Boolean = false,
    val alanRipDpiVector: String = "VEC-27",
    /** Deep telemetry across network, cores, mutator bridge, OOB and Psiphon. */
    val deepLogging: Boolean = true
)

/**
 * MASQUE (usque) metadata.
 *
 * The account itself is NOT rebuilt from these fields: [ProfileConfig.rawConfig]
 * holds the exact JSON file usque registered (private_key, endpoint_v4,
 * endpoint_pub_key, id, access_token, ipv4, ...) and that file is a secret.
 * The fields below are only what the launcher needs (transport, connect port,
 * keepalive, SNI, IPv6) plus endpoint copies for display/probing. The legacy
 * key fields are kept for stored-profile compatibility and are not required.
 */
@Serializable
data class MasqueConfig(
    val privateKey: String = "",
    val endpointPublicKey: String = "",
    val tunnelIpv4: String = "172.16.0.2/32",
    val tunnelIpv6: String = "",
    val endpointHost: String = "engage.cloudflareclient.com",
    val endpointPort: Int = 443,
    val transport: String = "H3",
    val sni: String = "",
    val mtu: Int = 1280,
    val endpointIpv6: String = "",
    val endpointH2Ipv4: String = "",
    val endpointH2Ipv6: String = "",
    val connectPort: Int = 443,
    val keepaliveSeconds: Int = 30,
    val enableIpv6: Boolean = false
)

@Serializable
data class WireGuardParams(
    val privateKey: String = "",
    val publicKey: String = "",
    val address: String = "",
    val endpoint: String = "",
    val mtu: Int = 1280,
    /** Comma separated tunnel addresses; when blank, [address] is used. */
    val addresses: String = "",
    /** Comma separated allowed IPs/CIDRs for the peer. */
    val allowedIps: String = "0.0.0.0/0",
    /** Stored for the UI; not an endpoint field in the sing-box schema. */
    val dns: String = "",
    val presharedKey: String = "",
    val persistentKeepalive: Int = 25,
    /** Comma separated reserved bytes, e.g. "1,2,3"; emitted only when valid. */
    val reserved: String = ""
)

/** Tor profile options. No bridges: no pluggable transport is bundled. */
@Serializable
data class TorConfig(
    /** Two-letter exit country, blank = Tor's own choice. Needs geoip. */
    val exitCountry: String = ""
)

/**
 * Aether engine options, only flags read in QW-AI-Code/Aether Profile.kt at
 * e8f06f243df0e93a8ef0b8720eaf0a696898c558: --masque/--wg/--gool/
 * --gool-classic/--mim, --turbo/--balanced/--thorough/--stealth/--ironclad,
 * --noize <light|firewall|balanced|gfw|aggressive>, --fragment, --dns,
 * --bind, AETHER_MASQUE_HTTP2, -4/-6/--dual,
 * --quick-reconnect/--no-quick-reconnect, --peer for one manual endpoint,
 * --ech (auto or a config), --keepalive, --validate-secs, --reconnect-secs
 * and --no-profile-retry. The engine provisions and keeps its own WARP
 * identity in its private working directory; no identity secret is stored
 * in this profile.
 *
 * Every field after [fragment] has the default the previous adapter already
 * behaved as, so a stored older profile decodes unchanged: IP version from
 * the app IPv6 switch, quick reconnect on, no manual endpoint, no ECH and
 * the engine's own keepalive/validate/reconnect values (0 = flag omitted).
 * Fragment size/delay deliberately have no fields: the flag names are known
 * but their value format at the pinned commit was not verified, and a
 * guessed control could make the engine refuse to start.
 */
@Serializable
data class AetherConfig(
    val protocol: String = "MASQUE",
    val scanMode: String = "BALANCED",
    val http2: Boolean = false,
    val noize: String = "OFF",
    val fragment: Boolean = false,
    /** "AUTO" (app IPv6 switch), "IPV4" (-4), "IPV6" (-6) or "DUAL" (--dual). */
    val ipVersion: String = "AUTO",
    val quickReconnect: Boolean = true,
    /** One user-typed IP literal endpoint, "192.0.2.1:443" or "[2001:db8::1]:443"; blank = engine scan. Never a range or CIDR. */
    val manualEndpoint: String = "",
    /** "OFF", "AUTO" (--ech auto) or "CONFIG" (--ech <echConfig>). */
    val echMode: String = "OFF",
    val echConfig: String = "",
    /** Seconds; 0 omits --keepalive. */
    val keepaliveSeconds: Int = 0,
    /** Seconds; 0 omits --validate-secs. */
    val validateSeconds: Int = 0,
    /** Seconds; 0 omits --reconnect-secs. */
    val reconnectSeconds: Int = 0,
    val noProfileRetry: Boolean = false
)

/**
 * The one place Aether profile options are checked, so the settings
 * UI, backup restore and the engine adapters cannot drift apart. A stored
 * or restored value is never trusted: adapters normalise again and refuse
 * to start on null. Nothing here logs a value, so an ECH config cannot
 * leak through a validation message.
 */
object ProfileOptionRules {

    val AETHER_KEEPALIVE_SECONDS = 0..600
    val AETHER_VALIDATE_SECONDS = 0..300
    val AETHER_RECONNECT_SECONDS = 0..300


    /**
     * One IP-literal endpoint only: IPv4 "a.b.c.d:port" or bracketed IPv6.
     * Hostnames, CIDRs, ranges, lists and a missing port are all refused, so
     * --peer can never turn into a scan range this app invented.
     */
    fun isValidAetherEndpoint(value: String): Boolean {
        val endpoint = value.trim()
        if (endpoint.isEmpty()) return true
        if (endpoint.any { it.isWhitespace() || it.isISOControl() } ||
            endpoint.contains('/') || endpoint.contains(',')
        ) {
            return false
        }
        if (endpoint.startsWith("[")) {
            return runCatching {
                val uri = URI("http://$endpoint")
                // URI keeps the brackets on an IPv6 host and rejects a
                // malformed literal, a missing port colon or a path.
                uri.host?.contains(':') == true && uri.port in 1..65535 &&
                    uri.rawPath.isNullOrEmpty() && uri.rawQuery == null && uri.rawFragment == null
            }.getOrDefault(false)
        }
        val match = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):(\d{1,5})""")
            .matchEntire(endpoint) ?: return false
        val parts = match.groupValues.drop(1).map { it.toIntOrNull() ?: return false }
        return parts.take(4).all { it in 0..255 } && parts[4] in 1..65535
    }

    /**
     * Normalised copy, or null when any field is out of contract. The five
     * original fields are checked against the same sets the UI and backup
     * marker offer; an unused ECH config is dropped rather than stored.
     */
    fun normalizedAether(config: AetherConfig): AetherConfig? {
        val protocol = config.protocol.trim().uppercase()
        val scan = config.scanMode.trim().uppercase()
        val noize = config.noize.trim().uppercase()
        val ipVersion = config.ipVersion.trim().uppercase()
        val echMode = config.echMode.trim().uppercase()
        val endpoint = config.manualEndpoint.trim()
        val echConfig = config.echConfig.trim()
        if (protocol !in setOf("MASQUE", "WG", "WIREGUARD", "GOOL", "GOOL_CLASSIC", "MIM")) return null
        if (scan !in setOf("TURBO", "BALANCED", "THOROUGH", "STEALTH", "IRONCLAD")) return null
        if (noize !in setOf("OFF", "LIGHT", "FIREWALL", "BALANCED", "GFW", "AGGRESSIVE")) return null
        if (ipVersion !in setOf("AUTO", "IPV4", "IPV6", "DUAL")) return null
        if (echMode !in setOf("OFF", "AUTO", "CONFIG")) return null
        if (!isValidAetherEndpoint(endpoint)) return null
        // An endpoint the chosen IP version cannot even dial is a clear
        // refusal here, not an engine exit minutes into a scan.
        if (endpoint.startsWith("[") && ipVersion == "IPV4") return null
        if (endpoint.isNotEmpty() && !endpoint.startsWith("[") && ipVersion == "IPV6") return null
        if (echMode == "CONFIG" &&
            (echConfig.length !in 4..8192 || !echConfig.matches(Regex("[A-Za-z0-9+/_-]+={0,2}")))
        ) {
            return null
        }
        if (config.keepaliveSeconds !in AETHER_KEEPALIVE_SECONDS) return null
        if (config.validateSeconds !in AETHER_VALIDATE_SECONDS) return null
        if (config.reconnectSeconds !in AETHER_RECONNECT_SECONDS) return null
        return config.copy(
            protocol = protocol,
            scanMode = scan,
            noize = noize,
            ipVersion = ipVersion,
            manualEndpoint = endpoint,
            echMode = echMode,
            echConfig = if (echMode == "CONFIG") echConfig else ""
        )
    }
}

@Serializable
data class ProfileConfig(
    val id: String,
    val name: String,
    val group: String = "Manual",
    val kind: ProfileKind = ProfileKind.STANDARD_PROXY,
    val preferredEngine: EngineType = EngineType.XRAY,
    val rawConfig: String,
    val masqueConfig: MasqueConfig? = null,
    val wireGuard: WireGuardParams? = null,
    // Nullable with a default, so profiles stored before AmneziaWG still decode.
    val amneziaWg: AmneziaWgParams? = null,
    val tor: TorConfig? = null,
    val aether: AetherConfig? = null,
    val lastPingMs: Int? = null,
    val countryCode: String? = null,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val lastTestedMillis: Long? = null,
    val pinned: Boolean = false,
    val chainProfileId: String? = null,
    // null honors the imported default, "" requests automatic selection.
    val psiphonRegion: String? = null
)

interface VpnEngine {
    val type: EngineType
    val state: StateFlow<ConnectionState>

    /** True only when an executable binary file is actually present. */
    fun isBinaryInstalled(): Boolean

    /**
     * Version line reported by running the binary itself (cached), or an
     * honest "not bundled" / "version not reported" string. This can block
     * briefly on first call, so call it off the main thread.
     */
    fun reportedVersion(): String

    suspend fun start(
        profile: ProfileConfig,
        options: RuntimeOptions,
        socksPort: Int = options.socksPort
    ): Result<Unit>

    /** Legacy overload kept for existing callers. */
    suspend fun start(
        profile: ProfileConfig,
        routingPreset: String,
        socksPort: Int = 10808,
        enableFragment: Boolean = false
    ): Result<Unit> = start(
        profile,
        RuntimeOptions(
            routingPreset = routingPreset,
            socksPort = socksPort,
            enableFragment = enableFragment
        ),
        socksPort
    )

    suspend fun verifyLocalListener(socksPort: Int = 10808): Boolean
    suspend fun stop()
}

/**
 * The one Base64 codec every module uses. java.util.Base64 only exists from
 * API 26 and this app runs on API 24, and android.util.Base64 is a stub in
 * JVM unit tests, so neither platform codec can be the contract.
 *
 * Decoding accepts the standard and URL-safe alphabets, with or without
 * padding, and refuses anything else (whitespace must be stripped by the
 * caller when the format allows it, so a key with a stray space is invalid
 * rather than quietly repaired). Null on any malformed input.
 */
object NightLineBase64 {

    private const val STANDARD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val URL_SAFE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun decode(value: String): ByteArray? {
        val clean = value.trimEnd('=')
        if (clean.isEmpty() || clean.length % 4 == 1) return null
        val padding = value.length - clean.length
        if (padding > 2 || (padding > 0 && value.length % 4 != 0)) return null
        val out = ByteArray(clean.length * 3 / 4)
        var count = 0
        var buffer = 0
        var bits = 0
        for (c in clean) {
            val digit = STANDARD.indexOf(c).takeIf { it >= 0 } ?: URL_SAFE.indexOf(c)
            if (digit < 0) return null
            buffer = (buffer shl 6) or digit
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[count++] = (buffer shr bits).toByte()
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        // Leftover bits must be zero padding, not data the sender truncated.
        if (buffer != 0) return null
        return out
    }

    fun encode(bytes: ByteArray, urlSafe: Boolean = false, padding: Boolean = true): String {
        val alphabet = if (urlSafe) URL_SAFE else STANDARD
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

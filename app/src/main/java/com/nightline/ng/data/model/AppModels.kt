package com.nightline.ng.data.model

import com.nightline.ng.engines.api.RuntimeOptions
import kotlinx.serialization.Serializable

@Serializable
enum class RoutingPreset(val labelFa: String, val labelEn: String) {
    IRAN_DIRECT("ایران مستقیم", "Iran Direct"),
    ALL_PROXY("همه پروکسی", "All Proxy"),
    IRAN_BLOCK("مسدودسازی ایران", "Iran Block")
}

@Serializable
data class SubscriptionItem(
    val id: String,
    val name: String,
    val url: String,
    val etag: String? = null,
    val nodeCount: Int = 0,
    val lastUpdatedMillis: Long? = null,
    val lastError: String? = null,
    // Panel metadata from the subscription response headers (ZedSecure's
    // model): subscription-userinfo, profile-title, profile-update-interval,
    // support-url, profile-web-page-url. Absent headers leave these null/0,
    // never invented numbers.
    val uploadBytes: Long? = null,
    val downloadBytes: Long? = null,
    val totalBytes: Long? = null,
    val expireEpochSeconds: Long? = null,
    val title: String? = null,
    val updateIntervalHours: Int = 0,
    val supportUrl: String? = null,
    val webPageUrl: String? = null,
    val userAgent: String = ""
)

/**
 * Persisted user settings. Every field added after the first release has a
 * default, so an older settings.json (theme/language/preset/fragment/mtu/dns
 * only) still decodes. Ranges are re-checked in [toRuntimeOptions]; a stored
 * value is never trusted blindly.
 *
 * [customDns] is the DoH URL handed to the cores, [dnsServer] the plain DNS
 * address used for the TUN / bootstrap resolver. [fragmentLength] and
 * [fragmentDelay] are Xray finalmask ranges ("16-32", "2-10"). The string
 * fields mirror RuntimeOptions exactly, so stored JSON stays forward
 * compatible: [operatingMode] is "VPN" or "PROXY_ONLY", [perAppMode] is "OFF",
 * "ALLOW" (only listed apps) or "DENY" (all but listed), and
 * [customDirect]/[customProxy]/[customBlock]/[perAppPackages] are entries
 * separated by new lines, commas or semicolons.
 */
@Serializable
data class AppSettings(
    val themeName: String = "CALM_DEFAULT",
    val isPersian: Boolean = true,
    val routingPreset: RoutingPreset = RoutingPreset.IRAN_DIRECT,
    val enableFragment: Boolean = false,
    val mtu: Int = 1280,
    val customDns: String = "https://1.1.1.1/dns-query",
    val operatingMode: String = "VPN",
    val dnsServer: String = "1.1.1.1",
    val enableIpv6: Boolean = false,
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
    val reducedMotion: Boolean = false,
    val autoFallback: Boolean = false,
    val smartAutoCheck: Boolean = false,
    val onlineCountryLookup: Boolean = false,
    val masqueTransport: String = "H3",
    val masqueSni: String = "",
    val masqueConnectPort: Int = 443,
    /** Panel URL the user explicitly saved after an install; never a password or token. */
    val panelUrl: String = "",
    /** Start the selected profile after BOOT_COMPLETED (consent still required). */
    val startOnBoot: Boolean = false,
    /** WorkManager period in hours for all subscriptions; 0 = off. */
    val subscriptionUpdateIntervalHours: Int = 0,
    val subscriptionUpdateUnmeteredOnly: Boolean = false,
    /** "HEV" or "TUN2SOCKS". */
    val tunBridge: String = "HEV",
    // Core settings mirroring RuntimeOptions one for one; see that class and
    // docs/research-engines.md. Every default is the pre-existing behaviour,
    // so a settings.json written before these fields decodes unchanged.
    val enableSniffing: Boolean = true,
    val sniffingRouteOnly: Boolean = true,
    val enableDnsHijack: Boolean = true,
    val domainStrategy: String = "IPIfNonMatch",
    val bypassLan: Boolean = true,
    val blockAds: Boolean = true,
    val preferIpv6: Boolean = false,
    val allowInsecure: Boolean = false,
    val fingerprintOverride: String = "",
    val alpnOverride: String = "",
    val cipherSuites: String = "",
    val fragmentPackets: String = "",
    val fragmentMaxSplit: String = "3-6",
    val noiseLength: String = "10-20",
    val noiseDelay: String = "10-16",
    val muxXudpMaxInnerConns: Int = 16,
    val muxXudpProxyUdp443: String = "reject",
    val enableUdp: Boolean = true,
    val tcpFastOpen: Boolean = false,
    val enableAlanRipDpi: Boolean = false,
    val alanRipDpiVector: String = "VEC-27",
    val deepLogging: Boolean = true
) {
    /**
     * Engine-facing options for one session. [chainProfileId] comes from the
     * profile being started (profiles carry their own chain), so it is a
     * parameter with a null default rather than a stored setting.
     */
    fun toRuntimeOptions(chainProfileId: String? = null): RuntimeOptions = RuntimeOptions(
        routingPreset = routingPreset.name,
        operatingMode = operatingMode.trim().uppercase().let { if (it == "PROXY_ONLY") it else "VPN" },
        mtu = mtu.coerceIn(576, 9000),
        dnsUrl = customDns.trim().ifBlank { "https://1.1.1.1/dns-query" },
        dnsServer = dnsServer.trim().ifBlank { "1.1.1.1" },
        enableIpv6 = enableIpv6,
        enableFragment = enableFragment,
        fragmentLength = fragmentLength.trim().ifBlank { "16-32" },
        fragmentDelay = fragmentDelay.trim().ifBlank { "2-10" },
        enableNoise = enableNoise,
        enableMux = enableMux,
        muxMaxInnerConns = muxMaxInnerConns.coerceIn(1, 128),
        customDirect = customDirect.trim(),
        customProxy = customProxy.trim(),
        customBlock = customBlock.trim(),
        perAppMode = perAppMode.trim().uppercase().let { if (it in PER_APP_MODES) it else "OFF" },
        perAppPackages = perAppPackages.trim(),
        // The Xray HTTP inbound sits on socksPort + 1, so 65535 can never work.
        socksPort = socksPort.coerceIn(1024, 65534),
        logLevel = logLevel.trim().lowercase().ifBlank { "warning" },
        realDelayUrl = realDelayUrl.trim().ifBlank { "https://www.gstatic.com/generate_204" },
        chainProfileId = chainProfileId.orEmpty().trim(),
        tunBridge = if (tunBridge.trim().uppercase() == "TUN2SOCKS") "TUN2SOCKS" else "HEV",
        enableSniffing = enableSniffing,
        sniffingRouteOnly = sniffingRouteOnly,
        enableDnsHijack = enableDnsHijack,
        domainStrategy = domainStrategy.trim().takeIf { it in DOMAIN_STRATEGIES } ?: "IPIfNonMatch",
        bypassLan = bypassLan,
        blockAds = blockAds,
        preferIpv6 = preferIpv6 && enableIpv6,
        allowInsecure = allowInsecure,
        fingerprintOverride = fingerprintOverride.trim().lowercase()
            .takeIf { it in FINGERPRINTS }.orEmpty(),
        alpnOverride = alpnOverride.trim().take(100),
        cipherSuites = cipherSuites.trim().take(1000),
        fragmentPackets = fragmentPackets.trim().take(30),
        fragmentMaxSplit = fragmentMaxSplit.trim().ifBlank { "3-6" },
        noiseLength = noiseLength.trim().ifBlank { "10-20" },
        noiseDelay = noiseDelay.trim().ifBlank { "10-16" },
        muxXudpMaxInnerConns = muxXudpMaxInnerConns.coerceIn(0, 128),
        muxXudpProxyUdp443 = muxXudpProxyUdp443.trim().lowercase()
            .takeIf { it in setOf("reject", "allow", "skip") } ?: "reject",
        enableUdp = enableUdp,
        tcpFastOpen = tcpFastOpen,
        enableAlanRipDpi = enableAlanRipDpi,
        alanRipDpiVector = alanRipDpiVector.trim().uppercase().takeIf { it.startsWith("VEC-") } ?: "VEC-27",
        deepLogging = deepLogging
    )
}

// Top-level, not a private companion: the serialization plugin owns the
// companion of a @Serializable class for its generated serializer.
private val PER_APP_MODES = setOf("OFF", "ALLOW", "DENY")

private val DOMAIN_STRATEGIES = setOf("AsIs", "IPIfNonMatch", "IPOnDemand")

// uTLS names the bundled Xray accepts, plus "unsafe" (native Go TLS, the only
// fingerprint cipherSuites can apply to). An unknown stored value becomes
// blank, i.e. the profile's own fingerprint, never a core startup failure.
private val FINGERPRINTS = setOf(
    "chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq",
    "random", "randomized", "unsafe"
)

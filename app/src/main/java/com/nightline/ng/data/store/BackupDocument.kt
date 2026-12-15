package com.nightline.ng.data.store

import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.data.model.SubscriptionItem
import com.nightline.ng.data.parser.UniversalConfigParser
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.AetherConfig
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.ProfileKind
import com.nightline.ng.engines.api.ProfileOptionRules
import com.nightline.ng.engines.api.TorConfig
import kotlinx.serialization.Serializable
import java.net.URI

/**
 * The whole app state in one JSON document: profiles (raw configs included,
 * so MASQUE accounts and WireGuard keys too), subscriptions
 * with their secret addresses, settings and the selected profile.
 *
 * It is NOT encrypted. The UI says so and asks before writing, the file only
 * ever goes where the user picks in the system document picker, and nothing
 * from it is logged - validation errors name a field, never a value, and a
 * decode failure is reported without the parser's message, which can quote
 * the input.
 */
@Serializable
data class NightLineBackup(
    val format: String,
    val version: Int,
    val createdAtMillis: Long,
    val profiles: List<ProfileConfig> = emptyList(),
    val subscriptions: List<SubscriptionItem> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val selectedProfileId: String? = null
)

/** A backup that passed validation, plus what had to be dropped to make it safe. */
data class ValidatedBackup(
    val backup: NightLineBackup,
    val clearedChains: Int
)

object BackupCodec {

    const val FORMAT = "nightline-ng-backup"
    const val VERSION = 1
    const val MAX_BACKUP_BYTES = 16 * 1024 * 1024
    private const val MAX_PROFILES = 5000
    private const val MAX_SUBSCRIPTIONS = 500
    private const val MAX_RAW_CHARS = 1_000_000
    private const val MAX_TEXT_CHARS = 100_000

    /**
     * Checks an untrusted document end to end and returns the sanitised copy
     * that may be written. Throws [IllegalArgumentException] with a safe
     * message; on any throw, nothing of the current state has been touched.
     *
     * Profiles are re-parsed from their raw text, so kind, engine, WireGuard
     * and AmneziaWG parameters always match the config itself and a tampered
     * metadata block cannot point a key somewhere else. A chain that no
     * longer validates is cleared and counted rather than refusing a backup
     * this app itself could have written after a profile edit.
     */
    fun validate(
        raw: NightLineBackup,
        chainError: (List<ProfileConfig>, String) -> String?
    ): ValidatedBackup {
        require(raw.format == FORMAT) { "This is not a NightLineNG backup." }
        require(raw.version == VERSION) { "Unsupported backup version." }
        require(raw.createdAtMillis > 0L) { "The backup has no creation time." }
        require(raw.profiles.size <= MAX_PROFILES) { "The backup holds too many profiles." }
        require(raw.subscriptions.size <= MAX_SUBSCRIPTIONS) { "The backup holds too many subscriptions." }

        val profileIds = raw.profiles.map { it.id }
        require(profileIds.all { it.isNotBlank() && it.length <= 200 }) { "A profile has no usable id." }
        require(profileIds.toSet().size == profileIds.size) { "Two profiles share one id." }

        // Profiles of removed engines were already dropped as JSON by
        // ProfileMigration.backupText, before typed decoding.
        val profiles = raw.profiles.map { profile ->
            require(profile.name.isNotBlank() && profile.name.length <= 500) { "A profile has no usable name." }
            require(profile.group.isNotBlank() && profile.group.length <= 200) { "A profile has no usable group." }
            require(profile.rawConfig.isNotBlank() && profile.rawConfig.length <= MAX_RAW_CHARS) {
                "A profile config is empty or too large."
            }
            val parsed = builtInProfile(profile)
                ?: UniversalConfigParser.parsePayload(profile.rawConfig, profile.group).singleOrNull()
            require(parsed != null) { "A profile config is not one valid config this app accepts." }
            profile.copy(
                psiphonRegion = profile.psiphonRegion?.takeIf {
                    parsed.kind == ProfileKind.PSIPHON && (it.isEmpty() ||
                        com.nightline.ng.engines.api.PsiphonSettings.validRegion(it))
                },
                kind = parsed.kind,
                preferredEngine = parsed.preferredEngine,
                wireGuard = parsed.wireGuard,
                amneziaWg = parsed.amneziaWg,
                tor = parsed.tor,
                aether = parsed.aether,
                // MASQUE display metadata (transport, port, SNI) is the
                // user's own choice and is kept, but the private key never
                // lives outside rawConfig.
                masqueConfig = if (parsed.kind == ProfileKind.MASQUE) {
                    (profile.masqueConfig ?: parsed.masqueConfig)?.copy(privateKey = "")
                } else {
                    null
                },
                lastPingMs = profile.lastPingMs?.coerceIn(-1, 600_000),
                countryCode = profile.countryCode?.trim()?.uppercase()
                    ?.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } },
                successCount = profile.successCount.coerceIn(0, 1_000_000),
                failureCount = profile.failureCount.coerceIn(0, 1_000_000),
                lastTestedMillis = profile.lastTestedMillis?.takeIf { it > 0L }
            )
        }

        var clearedChains = 0
        val chained = profiles.map { profile ->
            val hop = profile.chainProfileId
            if (hop == null) {
                profile
            } else if (hop == profile.id || profiles.none { it.id == hop } ||
                chainError(profiles, profile.id) != null
            ) {
                clearedChains++
                profile.copy(chainProfileId = null)
            } else {
                profile
            }
        }

        val subIds = raw.subscriptions.map { it.id }
        require(subIds.all { it.isNotBlank() && it.length <= 200 }) { "A subscription has no usable id." }
        require(subIds.toSet().size == subIds.size) { "Two subscriptions share one id." }
        require(raw.subscriptions.map { it.name }.toSet().size == raw.subscriptions.size) {
            "Two subscriptions share one name; their nodes could not be told apart."
        }
        require(raw.subscriptions.map { it.url.trim() }.toSet().size == raw.subscriptions.size) {
            "Two subscriptions share one address."
        }
        val subscriptions = raw.subscriptions.map { sub ->
            require(sub.name.isNotBlank() && sub.name.length <= 200) { "A subscription has no usable name." }
            require(isValidSubscriptionUrl(sub.url.trim())) { "A subscription address is not http/https." }
            // User-Agent and ETag go into request headers; a line break in
            // either is header injection, not a preference.
            require(sub.userAgent.length <= 200 && sub.userAgent.none { it.isISOControl() }) {
                "A subscription user agent is not usable."
            }
            require(sub.etag == null || (sub.etag.length <= 500 && sub.etag.none { it.isISOControl() })) {
                "A subscription ETag is not usable."
            }
            sub.copy(
                url = sub.url.trim(),
                userAgent = sub.userAgent.trim(),
                nodeCount = sub.nodeCount.coerceIn(0, MAX_PROFILES),
                lastUpdatedMillis = sub.lastUpdatedMillis?.takeIf { it > 0L },
                lastError = sub.lastError?.take(500),
                uploadBytes = sub.uploadBytes?.coerceAtLeast(0L),
                downloadBytes = sub.downloadBytes?.coerceAtLeast(0L),
                totalBytes = sub.totalBytes?.coerceAtLeast(0L),
                expireEpochSeconds = sub.expireEpochSeconds?.takeIf { it > 0L },
                title = sub.title?.take(200),
                updateIntervalHours = sub.updateIntervalHours.coerceIn(0, 24 * 30),
                supportUrl = sub.supportUrl?.trim()?.takeIf { isValidSubscriptionUrl(it) },
                webPageUrl = sub.webPageUrl?.trim()?.takeIf { isValidSubscriptionUrl(it) }
            )
        }

        return ValidatedBackup(
            backup = raw.copy(
                profiles = chained,
                subscriptions = subscriptions,
                settings = sanitize(raw.settings),
                selectedProfileId = raw.selectedProfileId
                    ?.takeIf { id -> chained.any { it.id == id } }
                    ?: chained.firstOrNull()?.id
            ),
            clearedChains = clearedChains
        )
    }

    /** Ranges re-checked, modes normalised, long text capped; never trusted as stored. */
    private fun sanitize(s: AppSettings): AppSettings = s.copy(
        themeName = s.themeName.trim().take(100).ifBlank { AppSettings().themeName },
        mtu = s.mtu.coerceIn(576, 9000),
        customDns = s.customDns.trim().take(500),
        operatingMode = if (s.operatingMode.trim().uppercase() == "PROXY_ONLY") "PROXY_ONLY" else "VPN",
        dnsServer = s.dnsServer.trim().take(100),
        fragmentLength = s.fragmentLength.trim().take(50),
        fragmentDelay = s.fragmentDelay.trim().take(50),
        muxMaxInnerConns = s.muxMaxInnerConns.coerceIn(1, 128),
        customDirect = s.customDirect.take(MAX_TEXT_CHARS),
        customProxy = s.customProxy.take(MAX_TEXT_CHARS),
        customBlock = s.customBlock.take(MAX_TEXT_CHARS),
        perAppMode = s.perAppMode.trim().uppercase().let { if (it in setOf("OFF", "ALLOW", "DENY")) it else "OFF" },
        perAppPackages = s.perAppPackages.take(MAX_TEXT_CHARS),
        socksPort = s.socksPort.coerceIn(1024, 65534),
        logLevel = s.logLevel.trim().lowercase().take(20).ifBlank { "warning" },
        realDelayUrl = s.realDelayUrl.trim().take(500),
        masqueTransport = if (s.masqueTransport.trim().uppercase() == "H2") "H2" else "H3",
        masqueSni = s.masqueSni.trim().take(255),
        masqueConnectPort = s.masqueConnectPort.coerceIn(1, 65535),
        panelUrl = s.panelUrl.trim().take(500),
        subscriptionUpdateIntervalHours = s.subscriptionUpdateIntervalHours.coerceIn(0, 24 * 30),
        tunBridge = if (s.tunBridge.trim().uppercase() == "TUN2SOCKS") "TUN2SOCKS" else "HEV",
        domainStrategy = s.domainStrategy.trim()
            .takeIf { it in setOf("AsIs", "IPIfNonMatch", "IPOnDemand") } ?: "IPIfNonMatch",
        fingerprintOverride = s.fingerprintOverride.trim().lowercase().take(30),
        alpnOverride = s.alpnOverride.trim().take(100),
        cipherSuites = s.cipherSuites.trim().take(1000),
        fragmentPackets = s.fragmentPackets.trim().take(30),
        fragmentMaxSplit = s.fragmentMaxSplit.trim().take(50).ifBlank { "3-6" },
        noiseLength = s.noiseLength.trim().take(50).ifBlank { "10-20" },
        noiseDelay = s.noiseDelay.trim().take(50).ifBlank { "10-16" },
        muxXudpMaxInnerConns = s.muxXudpMaxInnerConns.coerceIn(0, 128),
        muxXudpProxyUdp443 = s.muxXudpProxyUdp443.trim().lowercase()
            .takeIf { it in setOf("reject", "allow", "skip") } ?: "reject"
    )

    /**
     * Tor and Aether profiles are created in Settings, not imported, so the
     * config parser does not know their markers. Rebuild them from the exact
     * marker the app writes, with every option checked against the same sets
     * the UI offers. The Aether marker only carries the original five
     * options, so the typed block beside it is kept only when those five
     * match the marker exactly and the whole block passes the same checks
     * the adapter runs; a backup from before those fields decodes with the
     * old defaults.
     */
    private fun builtInProfile(profile: ProfileConfig): ProfileConfig? {
        val raw = profile.rawConfig.trim()
        if (profile.kind == ProfileKind.PSIPHON) {
            requireNotNull(com.nightline.ng.engines.api.PsiphonSettings.parse(raw)) { "Invalid Psiphon profile." }
            return ProfileConfig(id = profile.id, name = profile.name, rawConfig = raw,
                kind = ProfileKind.PSIPHON, preferredEngine = EngineType.PSIPHON)
        }
        Regex("tor://direct(?:\\?exit=([a-z]{2}))?").matchEntire(raw)?.let { match ->
            return profile.copy(
                kind = ProfileKind.TOR, preferredEngine = EngineType.TOR,
                wireGuard = null, amneziaWg = null, masqueConfig = null, aether = null,
                tor = TorConfig(exitCountry = match.groupValues[1])
            )
        }
        val match = Regex(
            "aether://([A-Z_]+)\\?scan=([A-Z]+)&noize=([A-Z]+)&h2=(true|false)&fragment=(true|false)"
        ).matchEntire(raw) ?: return null
        val (protocol, scan, noize, h2, fragment) = match.destructured
        require(protocol in setOf("MASQUE", "WG", "GOOL", "GOOL_CLASSIC", "MIM")) { "Unknown Aether protocol." }
        require(scan in setOf("TURBO", "BALANCED", "THOROUGH", "STEALTH", "IRONCLAD")) { "Unknown Aether scan mode." }
        require(noize in setOf("OFF", "LIGHT", "FIREWALL", "BALANCED", "GFW", "AGGRESSIVE")) { "Unknown Aether noize mode." }
        val marker = AetherConfig(protocol, scan, h2.toBoolean(), noize, fragment.toBoolean())
        val stored = profile.aether
        val options = if (stored == null) {
            marker
        } else {
            require(
                stored.protocol == marker.protocol && stored.scanMode == marker.scanMode &&
                    stored.http2 == marker.http2 && stored.noize == marker.noize &&
                    stored.fragment == marker.fragment
            ) { "An Aether profile does not match its own marker." }
            ProfileOptionRules.normalizedAether(stored)
                ?: throw IllegalArgumentException("An Aether profile has invalid stored options.")
        }
        return profile.copy(
            kind = ProfileKind.AETHER, preferredEngine = EngineType.AETHER,
            wireGuard = null, amneziaWg = null, masqueConfig = null, tor = null,
            aether = options
        )
    }

    fun isValidSubscriptionUrl(url: String): Boolean = runCatching {
        val uri = URI(url)
        (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank() &&
            (uri.port == -1 || uri.port in 1..65535)
    }.getOrDefault(false)
}

package com.nightline.ng

import com.nightline.ng.data.manual.ManualProfileBuilder
import com.nightline.ng.data.manual.ManualProfileFields
import com.nightline.ng.data.manual.ManualProtocol
import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.data.model.SubscriptionItem
import com.nightline.ng.data.network.AutoSelectPolicy
import com.nightline.ng.data.parser.UniversalConfigParser
import com.nightline.ng.data.store.BackupCodec
import com.nightline.ng.data.store.NightLineBackup
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileKind
import com.nightline.ng.engines.api.RuntimeOptions
import com.nightline.ng.engines.api.WireGuardParams
import com.nightline.ng.engines.manager.ConfigCompiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Manual forms, backup validation and auto-select ranking. Every credential
 * is a made-up placeholder, and a form is only counted as working when the
 * import parser accepts its output and the real compiler compiles it.
 */
class UxUnitTests {

    private val uuid = "11111111-1111-1111-1111-111111111111"
    private val base = ManualProfileFields(name = "Test node", host = "example.com", port = "443")

    private fun compiled(protocol: ManualProtocol, fields: ManualProfileFields): Pair<ProfileConfig, String> {
        val raw = ManualProfileBuilder.build(protocol, fields)
        val parsed = UniversalConfigParser.parsePayload(raw, "Manual").singleOrNull()
            ?: throw AssertionError("$protocol form was refused by the import parser")
        return parsed to ConfigCompiler.compile(parsed, parsed.preferredEngine, options = RuntimeOptions())
    }

    @Test
    fun manualVlessRealityAndWebSocketCompile() {
        val (_, reality) = compiled(
            ManualProtocol.VLESS,
            base.copy(
                uuid = uuid, security = "reality", sni = "example.com",
                publicKey = "A".repeat(43), shortId = "ab12", flow = "xtls-rprx-vision"
            )
        )
        assertTrue(reality.contains("\"publicKey\""))
        assertTrue(reality.contains("xtls-rprx-vision"))
        assertTrue(reality.contains("\"shortId\":\"ab12\""))

        val (_, ws) = compiled(
            ManualProtocol.VLESS,
            base.copy(
                uuid = uuid, network = "ws", security = "tls", sni = "example.com",
                headerHost = "cdn.example.com", path = "/ws?ed=2048", alpn = "h2,http/1.1"
            )
        )
        // The '?' and '=' inside the path survive the query round trip.
        assertTrue(ws.contains("/ws?ed=2048"))
        assertTrue(ws.contains("cdn.example.com"))
        assertTrue(ws.contains("http/1.1"))
    }

    @Test
    fun manualVmessTrojanAndShadowsocksCompile() {
        val (vmess, vmessJson) = compiled(
            ManualProtocol.VMESS,
            base.copy(uuid = uuid, network = "ws", security = "tls", path = "/vm", headerHost = "example.com")
        )
        assertEquals("Test node", vmess.name)
        assertTrue(vmessJson.contains("/vm"))

        // The import parser and compiler parse VMess JSON properly, so a
        // comma inside a WebSocket path is data, not a field separator, and
        // must reach Xray's wsSettings unchanged.
        val (_, vmessCommaPath) = compiled(
            ManualProtocol.VMESS,
            base.copy(uuid = uuid, network = "ws", path = "/a,b")
        )
        assertTrue(vmessCommaPath.contains("\"path\":\"/a,b\""))

        val (_, trojan) = compiled(
            ManualProtocol.TROJAN,
            base.copy(password = "p@ss:w/rd+1", network = "grpc", serviceName = "gun", mode = "multi")
        )
        assertTrue(trojan.contains("p@ss:w/rd+1"))
        assertTrue(trojan.contains("\"serviceName\":\"gun\""))
        assertTrue(trojan.contains("\"multiMode\":true"))

        val (_, ss) = compiled(
            ManualProtocol.SHADOWSOCKS,
            base.copy(port = "8388", method = "chacha20-poly1305", password = "p@ss:1")
        )
        assertTrue(ss.contains("chacha20-poly1305"))
        assertTrue(ss.contains("p@ss:1"))
    }

    @Test
    fun manualPlainProxiesHysteria2TuicAndWireGuardCompile() {
        val (_, socks) = compiled(
            ManualProtocol.SOCKS,
            base.copy(port = "1080", username = "user", password = "p@ss")
        )
        assertTrue(socks.contains("\"user\":\"user\""))
        assertTrue(socks.contains("p@ss"))

        val (_, http) = compiled(ManualProtocol.HTTP, base.copy(port = "8080"))
        assertTrue(http.contains("\"protocol\": \"http\""))

        val (hy2, hy2Json) = compiled(
            ManualProtocol.HYSTERIA2,
            base.copy(password = "placeholder", sni = "example.com", obfs = "salamander", obfsPassword = "obfs-pass")
        )
        assertEquals(EngineType.SINGBOX, hy2.preferredEngine)
        assertTrue(hy2Json.contains("salamander"))
        assertTrue(hy2Json.contains("obfs-pass"))

        val (_, tuic) = compiled(
            ManualProtocol.TUIC,
            base.copy(uuid = uuid, password = "placeholder", congestionControl = "cubic", udpRelayMode = "quic")
        )
        assertTrue(tuic.contains("\"congestion_control\":\"cubic\""))
        assertTrue(tuic.contains("\"udp_relay_mode\":\"quic\""))

        val key = "A".repeat(43) + "="
        val (wg, wgJson) = compiled(
            ManualProtocol.WIREGUARD,
            base.copy(
                port = "51820", privateKey = key, peerPublicKey = key,
                addresses = "10.0.0.2/32", reserved = "1,2,3", keepalive = "15"
            )
        )
        assertEquals(ProfileKind.WIREGUARD, wg.kind)
        assertTrue(wgJson.contains("\"reserved\":[1,2,3]"))
        assertTrue(wgJson.contains("\"persistent_keepalive_interval\":15"))
        assertTrue(wgJson.contains("example.com"))
    }

    @Test
    fun manualFormRefusesWhatTheBackendCannotRun() {
        fun refused(protocol: ManualProtocol, fields: ManualProfileFields) {
            try {
                ManualProfileBuilder.build(protocol, fields)
                fail("$protocol should have been refused")
            } catch (expected: IllegalArgumentException) {
                // Field names only, never the credential.
                assertTrue(!expected.message.orEmpty().contains("placeholder-secret"))
            }
        }
        refused(ManualProtocol.VLESS, base.copy(uuid = uuid, security = "reality"))
        refused(ManualProtocol.VLESS, base.copy(uuid = uuid, network = "kcp", security = "tls"))
        refused(ManualProtocol.VLESS, base.copy(uuid = uuid, security = "none", flow = "xtls-rprx-vision"))
        refused(ManualProtocol.VMESS, base.copy(uuid = uuid, network = "ws", path = "/a b"))
        refused(ManualProtocol.TUIC, base.copy(uuid = "not-a-uuid", password = "placeholder-secret"))
        refused(ManualProtocol.TROJAN, base.copy(host = "https://example.com", password = "placeholder-secret"))
        refused(ManualProtocol.SOCKS, base.copy(password = "placeholder-secret"))
        refused(ManualProtocol.HYSTERIA2, base.copy(password = "placeholder-secret", obfs = "salamander"))
    }

    private fun backup(
        profiles: List<ProfileConfig>,
        subscriptions: List<SubscriptionItem> = emptyList(),
        settings: AppSettings = AppSettings()
    ) = NightLineBackup(
        format = BackupCodec.FORMAT,
        version = BackupCodec.VERSION,
        createdAtMillis = 1_700_000_000_000L,
        profiles = profiles,
        subscriptions = subscriptions,
        settings = settings,
        selectedProfileId = profiles.firstOrNull()?.id
    )

    @Test
    fun backupValidationCanonicalisesAndClearsBrokenChains() {
        val raw = ManualProfileBuilder.build(ManualProtocol.VLESS, base.copy(uuid = uuid))
        val tampered = ProfileConfig(
            id = "1", name = "Node", group = "Manual",
            kind = ProfileKind.MASQUE, preferredEngine = EngineType.MASQUE,
            rawConfig = raw, wireGuard = WireGuardParams(privateKey = "placeholder"),
            chainProfileId = "missing", countryCode = "de"
        )
        val validated = BackupCodec.validate(
            backup(
                listOf(tampered),
                listOf(SubscriptionItem(id = "s1", name = "Panel", url = "https://example.com/sub")),
                AppSettings(socksPort = 99999, perAppMode = "bogus", mtu = 10)
            )
        ) { _, _ -> null }
        val profile = validated.backup.profiles.single()
        // Kind, engine and WireGuard parameters come from the config itself.
        assertEquals(ProfileKind.STANDARD_PROXY, profile.kind)
        assertEquals(EngineType.XRAY, profile.preferredEngine)
        assertNull(profile.wireGuard)
        assertNull(profile.chainProfileId)
        assertEquals(1, validated.clearedChains)
        assertEquals("DE", profile.countryCode)
        assertEquals(65534, validated.backup.settings.socksPort)
        assertEquals("OFF", validated.backup.settings.perAppMode)
        assertEquals(576, validated.backup.settings.mtu)
        assertEquals("1", validated.backup.selectedProfileId)
    }

    @Test
    fun backupValidationRefusesDuplicatesAndHeaderInjection() {
        val raw = ManualProfileBuilder.build(ManualProtocol.VLESS, base.copy(uuid = uuid))
        val profile = ProfileConfig(id = "1", name = "Node", rawConfig = raw)
        fun refused(document: NightLineBackup) {
            try {
                BackupCodec.validate(document) { _, _ -> null }
                fail("the backup should have been refused")
            } catch (expected: IllegalArgumentException) {
                assertTrue(!expected.message.orEmpty().contains(uuid))
            }
        }
        refused(backup(listOf(profile, profile.copy(name = "Other"))))
        refused(backup(listOf(profile.copy(rawConfig = "not a config"))))
        refused(
            backup(
                listOf(profile),
                listOf(SubscriptionItem(id = "s", name = "P", url = "file:///etc/passwd"))
            )
        )
        refused(
            backup(
                listOf(profile),
                listOf(
                    SubscriptionItem(
                        id = "s", name = "P", url = "https://example.com/sub",
                        userAgent = "agent\nInjected: 1"
                    )
                )
            )
        )
        refused(backup(listOf(profile)).copy(version = 99))
        refused(backup(listOf(profile)).copy(format = "something-else"))
    }

    @Test
    fun autoSelectPicksTheStrictLowestRealDelayOnly() {
        val fast = ProfileConfig(id = "a", name = "Fast", rawConfig = "x", successCount = 1, failureCount = 9)
        val steady = ProfileConfig(id = "b", name = "Steady", rawConfig = "x", successCount = 9, failureCount = 1)
        val dead = ProfileConfig(id = "c", name = "Dead", rawConfig = "x", lastPingMs = 5)
        val all = listOf(fast, steady, dead)
        // A stored 5 ms that failed this sweep never wins.
        assertEquals("a", AutoSelectPolicy.winner(all, mapOf("a" to 80, "b" to 120, "c" to -1))?.id)
        // A tie goes to the better recorded success rate.
        assertEquals("b", AutoSelectPolicy.winner(all, mapOf("a" to 80, "b" to 80, "c" to -1))?.id)
        assertNull(AutoSelectPolicy.winner(all, mapOf("a" to -1, "b" to -1, "c" to -1)))
        assertNull(AutoSelectPolicy.winner(all, emptyMap()))
    }
}

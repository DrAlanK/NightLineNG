package com.nightline.ng

import com.nightline.ng.core.smartconnect.CandidateScorer
import com.nightline.ng.data.network.CountryTable
import com.nightline.ng.engines.api.AmneziaWgParams
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.LogBus
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.RuntimeOptions
import com.nightline.ng.engines.api.WireGuardParams
import com.nightline.ng.engines.manager.AmneziaWgUapi
import com.nightline.ng.engines.manager.ConfigCompiler
import com.nightline.ng.engines.manager.NodePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Static config tests. Every credential below is a made-up placeholder.
 */
class CoreUnitTests {

    private val vless = ProfileConfig(
        id = "1",
        name = "Test",
        rawConfig = "vless://11111111-1111-1111-1111-111111111111@example.com:443" +
            "?type=tcp&security=tls&sni=example.com#Test"
    )

    @Test
    fun candidateScorerRanksReachableHigher() {
        val good = CandidateScorer.score(reachable = true, tlsOk = true, historySuccessRate = 1.0, rttMs = 80)
        val bad = CandidateScorer.score(reachable = false, tlsOk = false, historySuccessRate = 0.0, rttMs = 600, recentFailure = true)
        assertTrue(good > bad)
    }

    @Test
    fun xrayCompilerUsesFlatVlessAndFinalmask() {
        val json = ConfigCompiler.compile(vless, EngineType.XRAY, "IRAN_DIRECT", 10808, hasGeoData = true, enableFragment = true)
        assertFalse(json.contains("\"vnext\""))
        assertTrue(json.contains("\"finalmask\""))
        assertTrue(json.contains("geosite:ir"))
        // Block before direct inside routing (the DNS block also names geosite:ir).
        val routing = json.substringAfter("\"routing\"")
        assertTrue(routing.indexOf("category-ads-all") < routing.indexOf("geosite:ir"))
    }

    @Test
    fun xrayOptionsDriveDnsFragmentMuxAndCustomRules() {
        val options = RuntimeOptions(
            dnsUrl = "https://9.9.9.9/dns-query",
            dnsServer = "9.9.9.9",
            enableFragment = true,
            fragmentLength = "50-100",
            fragmentDelay = "10-20",
            enableNoise = true,
            enableMux = true,
            muxMaxInnerConns = 4,
            customDirect = "*.bank.example\n192.0.2.0/24",
            customProxy = "video.example",
            customBlock = "ads.example, 198.51.100.7",
            logLevel = "info"
        )
        val json = ConfigCompiler.compile(vless, EngineType.XRAY, options = options)
        assertTrue(json.contains("https://9.9.9.9/dns-query"))
        assertTrue(json.contains("\"length\":\"50-100\""))
        assertTrue(json.contains("\"delay\":\"10-20\""))
        assertTrue(json.contains("\"multiplex\":{\"maxInnerConns\":4"))
        assertTrue(json.contains("domain:bank.example"))
        assertTrue(json.contains("192.0.2.0/24"))
        assertTrue(json.contains("domain:video.example"))
        assertTrue(json.contains("domain:ads.example"))
        assertTrue(json.contains("\"loglevel\": \"info\""))
        // v2rayNG pairs the TCP fragment mask with a UDP noise mask.
        assertTrue(json.contains("\"udp\":[{\"type\":\"noise\""))
        // Custom block wins over the preset.
        assertTrue(json.indexOf("domain:ads.example") < json.indexOf("domain:bank.example"))
    }

    @Test
    fun xrayRawJsonIsUntouchedAndRefusesAChain() {
        val raw = """{"inbounds":[],"outbounds":[{"tag":"proxy","protocol":"freedom"}]}"""
        val profile = ProfileConfig(id = "2", name = "Raw", rawConfig = raw)
        assertEquals(raw, ConfigCompiler.compile(profile, EngineType.XRAY, options = RuntimeOptions()))
        try {
            ConfigCompiler.compile(profile, EngineType.XRAY, options = RuntimeOptions(), chainSocksPort = 10818)
            fail("a raw JSON config must not be rewritten for a chain")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("raw Xray JSON"))
        }
    }

    @Test
    fun xrayChainDialsThroughLocalSocks() {
        val json = ConfigCompiler.compile(
            vless, EngineType.XRAY,
            options = RuntimeOptions(enableFragment = true),
            chainSocksPort = 10818
        )
        assertTrue(json.contains("\"dialerProxy\":\"chain\""))
        assertTrue(json.contains("\"tag\":\"chain\",\"protocol\":\"socks\""))
        assertTrue(json.contains("10818"))
        // No fragment behind a dialerProxy.
        assertFalse(json.contains("\"finalmask\""))
    }

    @Test
    fun xrayShadowsocksAndPlainProxies() {
        // ss://base64(aes-256-gcm:placeholder)@host:8388
        val ss = ProfileConfig(
            id = "3", name = "SS",
            rawConfig = "ss://YWVzLTI1Ni1nY206cGxhY2Vob2xkZXI@example.com:8388#SS"
        )
        val ssJson = ConfigCompiler.compile(ss, EngineType.XRAY, options = RuntimeOptions())
        assertTrue(ssJson.contains("\"shadowsocks\""))
        assertTrue(ssJson.contains("aes-256-gcm"))
        assertTrue(ssJson.contains("8388"))

        val socks = ProfileConfig(id = "4", name = "S", rawConfig = "socks://user:placeholder@example.com:1080")
        val socksJson = ConfigCompiler.compile(socks, EngineType.XRAY, options = RuntimeOptions())
        assertTrue(socksJson.contains("\"protocol\": \"socks\""))
        assertTrue(socksJson.contains("\"user\":\"user\""))

        val http = ProfileConfig(id = "5", name = "H", rawConfig = "http://example.com:8080")
        assertTrue(
            ConfigCompiler.compile(http, EngineType.XRAY, options = RuntimeOptions())
                .contains("\"protocol\": \"http\"")
        )
    }

    @Test
    fun singBoxUsesLocalSrsOnlyWhenTheFilesExist() {
        val profile = ProfileConfig(
            id = "6", name = "HY2", preferredEngine = EngineType.SINGBOX,
            rawConfig = "hysteria2://placeholder@example.com:443?sni=example.com#HY2"
        )
        val dir = Files.createTempDirectory("nightline-rules").toFile()
        try {
            val without = ConfigCompiler.compile(
                profile, EngineType.SINGBOX,
                options = RuntimeOptions(), rulesDir = dir.absolutePath
            )
            assertFalse(without.contains(".srs"))
            assertTrue(without.contains("\"domain_suffix\":[\".ir\"]"))

            File(dir, "geosite-ir.srs").writeText("placeholder")
            File(dir, "geoip-ir.srs").writeText("placeholder")
            val with = ConfigCompiler.compile(
                profile, EngineType.SINGBOX,
                options = RuntimeOptions(customBlock = "ads.example"),
                rulesDir = dir.absolutePath
            )
            assertTrue(with.contains("\"tag\":\"geosite-ir\",\"type\":\"local\",\"format\":\"binary\""))
            assertTrue(with.contains("geoip-ir.srs"))
            assertTrue(with.contains("\"rule_set\":[\"geosite-ir\",\"geoip-ir\"],\"outbound\":\"direct\""))
            assertTrue(with.contains("ads.example"))

            val blocked = ConfigCompiler.compile(
                profile, EngineType.SINGBOX,
                options = RuntimeOptions(routingPreset = "IRAN_BLOCK"),
                rulesDir = dir.absolutePath
            )
            assertTrue(blocked.contains("\"rule_set\":[\"geosite-ir\",\"geoip-ir\"],\"action\":\"reject\""))
            assertFalse(blocked.contains("\"type\": \"block\""))

            val allProxy = ConfigCompiler.compile(
                profile, EngineType.SINGBOX,
                options = RuntimeOptions(routingPreset = "ALL_PROXY"),
                rulesDir = dir.absolutePath
            )
            assertFalse(allProxy.contains(".srs"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun singBoxWireGuardIsCompleteAndKeepsIpv6Endpoint() {
        val profile = ProfileConfig(
            id = "7", name = "WG", preferredEngine = EngineType.SINGBOX, rawConfig = "",
            wireGuard = WireGuardParams(
                privateKey = "PLACEHOLDER_PRIVATE_KEY",
                publicKey = "PLACEHOLDER_PUBLIC_KEY",
                endpoint = "[2606:4700:d0::1]:2408",
                addresses = "172.16.0.2/32, fd00::2/128",
                allowedIps = "0.0.0.0/0, ::/0",
                presharedKey = "PLACEHOLDER_PRESHARED_KEY",
                persistentKeepalive = 15,
                reserved = "1,2,3"
            )
        )
        val json = ConfigCompiler.compile(profile, EngineType.SINGBOX, options = RuntimeOptions())
        assertTrue(json.contains("\"address\":\"2606:4700:d0::1\""))
        assertTrue(json.contains("\"port\":2408"))
        assertTrue(json.contains("fd00::2/128"))
        assertTrue(json.contains("\"allowed_ips\":[\"0.0.0.0/0\",\"::/0\"]"))
        assertTrue(json.contains("\"pre_shared_key\""))
        assertTrue(json.contains("\"persistent_keepalive_interval\":15"))
        assertTrue(json.contains("\"reserved\":[1,2,3]"))
    }

    @Test
    fun masqueConfigIsValidatedAndReturnedUnchanged() {
        val account = """{"private_key":"PLACEHOLDER","endpoint_v4":"162.159.198.1",""" +
            """"endpoint_pub_key":"PLACEHOLDER","id":"PLACEHOLDER","access_token":"PLACEHOLDER","ipv4":"172.16.0.2"}"""
        val profile = ProfileConfig(
            id = "8", name = "MASQUE", preferredEngine = EngineType.MASQUE, rawConfig = account
        )
        assertEquals(account, ConfigCompiler.compile(profile, EngineType.MASQUE, options = RuntimeOptions()))

        val broken = profile.copy(rawConfig = """{"private_key":"PLACEHOLDER"}""")
        try {
            ConfigCompiler.compile(broken, EngineType.MASQUE, options = RuntimeOptions())
            fail("an incomplete usque config must be refused")
        } catch (expected: IllegalArgumentException) {
            // Key names only, never values.
            assertTrue(expected.message!!.contains("access_token"))
            assertFalse(expected.message!!.contains("PLACEHOLDER"))
        }
    }

    @Test
    fun singBoxChainUsesDetour() {
        val profile = ProfileConfig(
            id = "9", name = "HY2", preferredEngine = EngineType.SINGBOX,
            rawConfig = "hysteria2://placeholder@example.com:443?sni=example.com#HY2"
        )
        val json = ConfigCompiler.compile(
            profile, EngineType.SINGBOX, options = RuntimeOptions(), chainSocksPort = 10818
        )
        assertTrue(json.contains("\"detour\":\"chain\""))
        assertTrue(json.contains("\"server_port\":10818"))
    }

    @Test
    fun nodePolicyNeedsARealImprovement() {
        val now = 1_000_000L
        val current = vless.copy(lastPingMs = 200, lastTestedMillis = now)
        val slightly = vless.copy(id = "10", lastPingMs = 180, lastTestedMillis = now)
        val much = vless.copy(id = "11", lastPingMs = 100, lastTestedMillis = now)
        val stale = vless.copy(id = "12", lastPingMs = 10, lastTestedMillis = now - 600_000L)
        assertEquals(null, NodePolicy.autoSelect(current, listOf(slightly, stale), now))
        assertEquals("11", NodePolicy.autoSelect(current, listOf(slightly, much, stale), now)?.id)
        assertEquals("11", NodePolicy.sortByTestResults(listOf(current, much)).first().id)
    }

    @Test
    fun amneziaUapiRefusesUnknownKeys() {
        val wg = WireGuardParams(
            privateKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            publicKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            endpoint = "example.com:51820",
            allowedIps = "0.0.0.0/0, 192.0.2.7"
        )
        // The core's ParseEndpoint is IP-literal only, so build() takes the
        // resolved endpoint, converts on/off and bare IPs, and keeps ranges.
        val text = AmneziaWgUapi.build(
            wg,
            AmneziaWgParams(
                parameters = mapOf("jc" to "4", "h1" to "1-2", "random_trailers" to "on"),
                persistentKeepalive = "22-30"
            ),
            "192.0.2.1:51820"
        )
        assertTrue(text.contains("jc=4"))
        assertTrue(text.contains("random_trailers=1"))
        assertTrue(text.contains("allowed_ip=0.0.0.0/0"))
        assertTrue(text.contains("allowed_ip=192.0.2.7/32"))
        assertTrue(text.contains("persistent_keepalive_interval=22-30"))
        assertTrue(text.indexOf("jc=4") < text.indexOf("public_key="))
        try {
            AmneziaWgUapi.build(
                wg, AmneziaWgParams(parameters = mapOf("invented" to "1")), "192.0.2.1:51820"
            )
            fail("unknown AmneziaWG keys must be refused")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("invented"))
        }
    }

    @Test
    fun logBusRedactsSecrets() {
        val clean = LogBus.redact("url=https://panel.example.com/secret-token private_key=ABC12345")
        assertFalse(clean.contains("secret-token"))
        assertFalse(clean.contains("ABC12345"))

        val json = LogBus.redact("""{"access_token":"ABC12345","endpoint_v4":"162.159.198.1"}""")
        assertFalse(json.contains("ABC12345"))
        assertTrue(json.contains("162.159.198.1"))

        val uri = LogBus.redact("vless://11111111-1111-1111-1111-111111111111@example.com:443")
        assertFalse(uri.contains("11111111"))
    }

    @Test
    fun offlineCountryTableLooksUpBothFamiliesAndRejectsDamage() {
        // Documentation addresses only; the real table is built in CI.
        val sink = java.io.ByteArrayOutputStream()
        val out = java.io.DataOutputStream(sink)
        out.writeBytes("NLGC"); out.writeByte(1); out.writeInt(202612)
        out.writeInt(2); out.writeInt(1)
        fun record(start: String, end: String, code: String) {
            out.write(java.net.InetAddress.getByName(start).address)
            out.write(java.net.InetAddress.getByName(end).address)
            out.writeBytes(code)
        }
        record("192.0.2.0", "192.0.2.255", "DE")
        record("198.51.100.0", "198.51.100.255", "IR")
        record("2001:db8::", "2001:db8:ffff:ffff:ffff:ffff:ffff:ffff", "FR")
        out.flush()
        val table = CountryTable(sink.toByteArray())
        assertEquals(202612, table.month)
        assertEquals("DE", table.lookup(java.net.InetAddress.getByName("192.0.2.255")))
        assertEquals("IR", table.lookup(java.net.InetAddress.getByName("198.51.100.0")))
        assertEquals("FR", table.lookup(java.net.InetAddress.getByName("2001:db8::1")))
        assertEquals(null, table.lookup(java.net.InetAddress.getByName("203.0.113.1")))
        assertEquals(null, table.lookup(java.net.InetAddress.getByName("2001:db9::1")))
        try {
            CountryTable(sink.toByteArray().copyOf(20))
            fail("a truncated country table must be refused")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("country table"))
        }
    }
}

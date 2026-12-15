package com.nightline.ng

import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.data.parser.UniversalConfigParser
import com.nightline.ng.data.store.ProfileMigration
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.NightLineBase64
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileKind
import com.nightline.ng.engines.api.RuntimeOptions
import com.nightline.ng.engines.manager.ConfigCompiler
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Backend audit regressions. All credentials are placeholders. */
class BackendAuditUnitTests {

    private fun vless(query: String) = ProfileConfig(
        id = "a", name = "A",
        rawConfig = "vless://11111111-1111-1111-1111-111111111111@example.com:443?$query"
    )

    @Test
    fun base64WorksWithoutApi26AndRefusesDamage() {
        assertEquals("hello", String(NightLineBase64.decode("aGVsbG8=")!!, Charsets.UTF_8))
        assertEquals("hello", String(NightLineBase64.decode("aGVsbG8")!!, Charsets.UTF_8))
        assertEquals("aGVsbG8=", NightLineBase64.encode("hello".toByteArray()))
        assertNull(NightLineBase64.decode("a"))
        assertNull(NightLineBase64.decode("aGVs bG8="))
        assertNull(NightLineBase64.decode("####"))
    }

    @Test
    fun oldSettingsDecodeWithSafeCoreDefaults() {
        val old = Json { ignoreUnknownKeys = true }
            .decodeFromString<AppSettings>("""{"mtu":1280,"socksPort":65535}""")
        assertTrue(old.enableSniffing)
        assertTrue(old.enableDnsHijack)
        assertFalse(old.allowInsecure)
        // The HTTP inbound sits one port above SOCKS.
        assertEquals(65534, old.toRuntimeOptions().socksPort)
    }

    @Test
    fun xrayDnsHijackComesBeforeUserRules() {
        val json = ConfigCompiler.compile(
            vless("type=tcp&security=tls&sni=example.com"), EngineType.XRAY,
            options = RuntimeOptions(customBlock = "ads.example")
        )
        assertTrue(json.contains("\"outboundTag\":\"dns-out\""))
        assertTrue(json.contains("\"port\":\"53\""))
        assertTrue(json.contains("\"protocol\": \"dns\""))
        assertTrue(json.indexOf("dns-out") < json.indexOf("ads.example"))
        val off = ConfigCompiler.compile(
            vless("type=tcp&security=tls"), EngineType.XRAY,
            options = RuntimeOptions(enableDnsHijack = false, enableSniffing = false)
        )
        assertFalse(off.contains("\"port\":\"53\""))
        assertTrue(off.contains("\"enabled\": false"))
    }

    @Test
    fun cipherSuitesOnlyWithUnsafeAndBadFinalmaskDropped() {
        val chrome = ConfigCompiler.compile(
            vless("type=tcp&security=tls&fp=chrome&cs=TLS_AES_128_GCM_SHA256"),
            EngineType.XRAY, options = RuntimeOptions()
        )
        assertFalse(chrome.contains("cipherSuites"))
        val unsafe = ConfigCompiler.compile(
            vless("type=tcp&security=tls&fp=unsafe&cs=TLS_AES_128_GCM_SHA256"),
            EngineType.XRAY, options = RuntimeOptions()
        )
        assertTrue(unsafe.contains("cipherSuites"))
        val bad = ConfigCompiler.compile(
            vless("type=tcp&security=tls&fm=%7Bbroken"), EngineType.XRAY,
            options = RuntimeOptions()
        )
        assertFalse(bad.contains("broken"))
    }

    @Test
    fun modernKcpAndVmessCommas() {
        val kcp = ConfigCompiler.compile(
            vless("type=kcp&security=none&seed=placeholder&headerType=dtls&mtu=1350&tti=50"),
            EngineType.XRAY, options = RuntimeOptions()
        )
        assertTrue(kcp.contains("mkcp-legacy"))
        assertTrue(kcp.contains("\"mtu\":1350"))
        assertFalse(kcp.contains("\"kcpSettings\":{\"seed\""))

        val vmessJson = """{"v":"2","ps":"a,b}","add":"example.com","port":"443",""" +
            """"id":"11111111-1111-1111-1111-111111111111","aid":"0","scy":"auto",""" +
            """"net":"ws","type":"none","host":"example.com","path":"/x,y",""" +
            """"tls":"tls","sni":"example.com"}"""
        val body = NightLineBase64.encode(vmessJson.toByteArray(Charsets.UTF_8))
        val json = ConfigCompiler.compile(
            ProfileConfig(id = "v", name = "V", rawConfig = "vmess://$body"),
            EngineType.XRAY, options = RuntimeOptions()
        )
        assertTrue(json.contains("/x,y"))
        assertTrue(json.contains("example.com"))
    }

    @Test
    fun singBoxModernDnsAndNoBlockOutbound() {
        val json = ConfigCompiler.compile(
            ProfileConfig(
                id = "h", name = "H", preferredEngine = EngineType.SINGBOX,
                rawConfig = "hysteria2://placeholder@example.com:443?sni=example.com"
            ),
            EngineType.SINGBOX,
            options = RuntimeOptions(enableIpv6 = true, preferIpv6 = true, customBlock = "ads.example")
        )
        assertTrue(json.contains("\"type\":\"https\""))
        assertTrue(json.contains("\"detour\":\"proxy\""))
        assertTrue(json.contains("hijack-dns"))
        assertTrue(json.contains("\"action\":\"sniff\""))
        assertTrue(json.contains("\"action\":\"reject\""))
        assertTrue(json.contains("prefer_ipv6"))
        assertTrue(json.contains("default_domain_resolver"))
        assertFalse(json.contains("\"type\": \"block\""))
    }

    @Test
    fun parserAcceptsSshWireGuardUriAndJsonArray() {
        val key = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        val parsed = UniversalConfigParser.parsePayload(
            "ssh://user:placeholder@example.com:22#SSH\n" +
                "wireguard://$key@example.com:51820?publickey=$key&address=172.16.0.2/32&mtu=1280#WG"
        )
        assertEquals(2, parsed.size)
        assertEquals(EngineType.SINGBOX, parsed[0].preferredEngine)
        assertEquals(ProfileKind.WIREGUARD, parsed[1].kind)
        assertEquals("example.com:51820", parsed[1].wireGuard!!.endpoint)

        val array = UniversalConfigParser.parsePayload(
            """[{"outbounds":[{"tag":"proxy","protocol":"freedom"}]}]"""
        )
        assertEquals(1, array.size)
    }

    @Test
    fun oldPsiphonProfileDoesNotBreakTheWholeList() {
        val old = """[{"id":"p","name":"P","kind":"PSIPHON","preferredEngine":"PSIPHON","rawConfig":"{}","psiphon":{}},""" +
            """{"id":"v","name":"V","kind":"STANDARD_PROXY","preferredEngine":"XRAY",""" +
            """"rawConfig":"vless://x@example.com:443","chainProfileId":"p"}]"""
        val clean = ProfileMigration.profilesText(old)
        assertFalse(clean.contains("PSIPHON"))
        assertFalse(clean.contains("chainProfileId"))
        assertTrue(clean.contains("\"id\":\"v\""))
        val backup = ProfileMigration.backupText(
            """{"profiles":$old,"selectedProfileId":"p"}"""
        )
        assertFalse(backup.contains("selectedProfileId"))
        assertTrue(backup.contains("\"id\":\"v\""))
    }
}

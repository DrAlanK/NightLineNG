package com.nightline.ng

import com.nightline.ng.data.manual.*
import com.nightline.ng.data.parser.UniversalConfigParser
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.manager.ConfigCompiler
import java.io.File
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class RuntimeConfigTest {
    @Test fun anyTlsManualAndLink() {
        val link = ManualProfileBuilder.build(ManualProtocol.ANYTLS,
            ManualProfileFields(name = "Test", host = "example.org", password = "A+B@c:d", sni = "example.org"))
        val profile = UniversalConfigParser.parsePayload(link).single()
        assertEquals(EngineType.SINGBOX, profile.preferredEngine)
        val config = Json.parseToJsonElement(ConfigCompiler.compile(profile, profile.preferredEngine)).jsonObject
        val proxy = config.getValue("outbounds").jsonArray.first().jsonObject
        val directDns = config.getValue("dns").jsonObject.getValue("servers").jsonArray
            .map { it.jsonObject }.first { it["tag"]?.jsonPrimitive?.content == "direct-dns" }
        assertFalse("detour" in directDns)
        assertEquals("anytls", proxy["type"]!!.jsonPrimitive.content)
        assertEquals("A+B@c:d", proxy["password"]!!.jsonPrimitive.content)
        assertTrue(proxy["tls"]!!.jsonObject["enabled"]!!.jsonPrimitive.boolean)
        assertTrue(UniversalConfigParser.parsePayload("anytls://example.org:443").isEmpty())
    }

    @Test fun sip008ImportsOnlySupportedServers() {
        val item = """"server":"example.org","server_port":443,"method":"aes-256-gcm","password":"demo""""
        val raw = """{"version":1,"servers":[{$item},{$item,"plugin":"unsupported"}]}"""
        val node = UniversalConfigParser.parsePayload(raw).single()
        assertTrue(node.rawConfig.startsWith("ss://"))
        assertEquals("example.org" to 443, UniversalConfigParser.shadowsocksHostPort(node.rawConfig))
        assertTrue(UniversalConfigParser.parsePayload("https://example.org/").isEmpty())
    }

    @Test fun compileOfflineFixtures() {
        val out = File("build/core-fixtures").apply { mkdirs() }
        val rules = File("src/main/assets/rules").absolutePath
        val id = "68a327ac-cb9e-40cd-b80e-885de755c58d"
        val links = listOf(
            "vless://$id@example.org:443?security=tls&type=ws&path=%2F",
            "trojan://test@example.org:443?security=tls",
            "socks5://test:pass@127.0.0.1:8999",
            "http://test:pass@127.0.0.1:8888",
            ManualProfileBuilder.build(ManualProtocol.VMESS,
                ManualProfileFields(name = "Test", host = "example.org", uuid = id)),
            "anytls://test@example.org:443?sni=example.org",
            "https-proxy://test:pass@example.org:443",
            "tuic://$id:test@example.org:443",
            "hysteria2://test@example.org:443",
            "ss://YWVzLTI1Ni1nY206dGVzdA@example.org:443"
        )
        for (link in links) {
            val profile = UniversalConfigParser.parsePayload(link).single()
            val name = profile.preferredEngine.name + "-" + link.substringBefore(':')
            val doc = ConfigCompiler.compile(profile, profile.preferredEngine, hasGeoData = true, rulesDir = rules)
            assertTrue(Json.parseToJsonElement(doc).jsonObject.containsKey("inbounds"))
            File(out, "$name.json").writeText(doc)
            if (profile.preferredEngine == EngineType.XRAY) {
                val settings = Json.parseToJsonElement(doc).jsonObject.getValue("outbounds")
                    .jsonArray.first().jsonObject.getValue("settings").jsonObject
                assertFalse("vnext" in settings || "servers" in settings)
                assertTrue("address" in settings && "port" in settings)
            }
            if (link.startsWith("vless://") || link.startsWith("anytls://")) {
                val chained = ConfigCompiler.compile(profile, profile.preferredEngine, hasGeoData = true,
                    rulesDir = rules, chainSocksPort = 10908)
                File(out, "$name-chain.json").writeText(chained)
            }
        }
    }
}

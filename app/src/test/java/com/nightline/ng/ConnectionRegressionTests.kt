package com.nightline.ng

import com.nightline.ng.data.network.NodeAnalyzer
import com.nightline.ng.data.parser.UniversalConfigParser
import com.nightline.ng.data.store.*
import com.nightline.ng.engines.api.*
import com.nightline.ng.ui.screens.flagImage
import com.nightline.ng.ui.screens.profileBadge
import com.nightline.ng.ui.screens.isUntestableRawJson
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ConnectionRegressionTests {
    private val fixture = """{"SponsorId":"test","PropagationChannelId":"test","EmbeddedServerEntries":"test-only"}"""
    private val profile = ProfileConfig("test", "Example", kind = ProfileKind.PSIPHON,
        preferredEngine = EngineType.PSIPHON, rawConfig = fixture)

    @Test fun importRequiresNetworkDataAndIdentity() {
        assertNull(PsiphonSettings.parse("""{"SponsorId":"test","PropagationChannelId":"test"}"""))
        assertNull(PsiphonSettings.parse("""{"EmbeddedServerEntries":"test"}"""))
        assertNull(PsiphonSettings.parse("[]"))
        assertNull(PsiphonSettings.parse(" ".repeat(PsiphonSettings.MAX_BYTES) + fixture))
        assertNull(PsiphonSettings.parse(fixture.dropLast(1) + ""","RemoteServerListURLs":[{}]}"""))
        assertEquals("test-only", PsiphonSettings.parse(fixture)!!.entries)
    }

    @Test fun runtimeOwnsLocalListenerAndPrivateDirectory() {
        val raw = fixture.dropLast(1) +
            ""","LocalSocksProxyPort":1,"ListenInterface":"any","DataRootDirectory":"test","EnableUpgradeDownload":true}"""
        val runtime = PsiphonSettings.parse(raw)!!.runtimeJson(12080, "expected")
        val json = Json.parseToJsonElement(runtime).jsonObject
        assertEquals(12080, json.getValue("LocalSocksProxyPort").jsonPrimitive.int)
        assertTrue(json.getValue("DisableLocalHTTPProxy").jsonPrimitive.boolean)
        assertEquals("", json.getValue("ListenInterface").jsonPrimitive.content)
        assertEquals("expected", json.getValue("DataRootDirectory").jsonPrimitive.content)
        assertFalse("EmbeddedServerEntries" in json)
        assertFalse("EnableUpgradeDownload" in json)
    }

    @Test fun psiphonRoutesAndExitRegionsRespectTheSelectedHop() {
        val config = PsiphonSettings.parse(fixture.dropLast(1) +
            ""","EgressRegion":"de","UpstreamProxyURL":"ignored"}""")!!
        fun compiled(up: Int?, region: String?) =
            Json.parseToJsonElement(config.runtimeJson(15000,"test", up, region)).jsonObject
        assertEquals("DE", compiled(null,null).getValue("EgressRegion").jsonPrimitive.content)
        assertFalse("UpstreamProxyURL" in compiled(null,null))
        assertEquals("socks5://127.0.0.1:15010", compiled(15010,"NL").getValue("UpstreamProxyURL").jsonPrimitive.content)
        assertEquals("", compiled(null,"").getValue("EgressRegion").jsonPrimitive.content)
        assertEquals("NL", compiled(15010,"NL").getValue("EgressRegion").jsonPrimitive.content)
        assertTrue(runCatching { compiled(15000,"NL") }.isFailure)
        assertTrue(runCatching { compiled(0,"NL") }.isFailure)
        assertTrue(runCatching { compiled(15010,"BAD") }.isFailure)
        assertEquals(listOf("DE","NL"), PsiphonSettings.availableRegions(listOf("NL","nl","De","1X","")))
    }

    @Test fun explicitPsiphonProfileSurvivesReloadAndBackup() {
        val text = Json.encodeToString(listOf(profile))
        val result = Json.decodeFromString<List<ProfileConfig>>(ProfileMigration.profilesText(text))
        assertEquals(listOf(profile), result)
        val doc = NightLineBackup(BackupCodec.FORMAT, BackupCodec.VERSION, 1,
            profiles = result, selectedProfileId = profile.id)
        val parsed = Json.decodeFromString<NightLineBackup>(ProfileMigration.backupText(Json.encodeToString(doc)))
        val validated = BackupCodec.validate(parsed) { _, _ -> null }.backup
        assertEquals(profile, validated.profiles.single())
        assertEquals(profile.id, validated.selectedProfileId)
    }

    @Test fun noSubscriptionOrParallelProbeForInProcessCore() {
        assertTrue(UniversalConfigParser.parsePayload(fixture).isEmpty())
        assertTrue(NodeAnalyzer.isUdpOnly(profile))
        assertTrue(isUntestableRawJson(profile))
    }

    @Test fun base64RespectsPaddingAndLargeRoundTrips() {
        listOf("QQ=", "YWJj=", "YWI==", "AAAA==", "Q===").forEach { assertNull(NightLineBase64.decode(it)) }
        for (n in listOf(1, 2, 3, 4, 1024, 65537)) {
            val bytes = ByteArray(n) { it.toByte() }
            for (pad in listOf(true, false)) {
                val text = NightLineBase64.encode(bytes, urlSafe = true, padding = pad)
                assertArrayEquals(bytes, NightLineBase64.decode(text))
            }
        }
    }

    @Test fun exitLookupAcceptsOnlySuccessfulLiteralResults() {
        fun parse(ip: String, country: String = "NL", ok: Boolean = true) =
            NodeAnalyzer.parseExit("""{"success":$ok,"ip":"$ip","country_code":"$country"}""")
        assertEquals("NL", parse("192.0.2.1", "nl")?.countryCode)
        assertEquals("2001:db8::1", parse("2001:db8::1")?.address)
        assertNull(parse("example.org"))
        assertNull(parse("999.1.1.1"))
        assertNull(parse("192.0.2.1", "1X"))
        assertNull(parse("192.0.2.1", ok = false))
    }

    @Test fun countryFlagsUseImagesAndKeepImportedNamesIntact() {
        assertNotNull(flagImage("IR"))
        assertNull(flagImage("--"))
        assertNull(flagImage("ZZ"))
        val node = profile.copy(name = "🇳🇱 سرور آزمایشی 🇩🇪")
        assertEquals("NL", profileBadge(node))
        assertEquals("IR", profileBadge(node.copy(countryCode = "ir")))
        assertEquals("سرور آزمایشی", node.label)
        assertEquals("🇳🇱 سرور آزمایشی 🇩🇪", node.name)
        assertEquals("IR", "🇮🇷".displayLabel())
        assertEquals("🚀 01", "🚀 01".displayLabel())
        assertEquals("--", profileBadge(profile))
    }
}

package com.nightline.ng

import com.nightline.ng.data.store.BackupCodec
import com.nightline.ng.data.store.NightLineBackup
import com.nightline.ng.engines.api.AetherConfig
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileKind
import com.nightline.ng.engines.api.ProfileOptionRules
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Typed Aether profile options: the same rules the settings UI,
 * backup restore and adapters share. Every config value is a placeholder.
 */
class ProfileOptionsUnitTests {

    @Test
    fun aetherOptionsTakeOneEndpointAndNoRange() {
        val manual = AetherConfig(
            ipVersion = "IPV4",
            quickReconnect = false,
            manualEndpoint = "192.0.2.1:443",
            echMode = "AUTO",
            keepaliveSeconds = 25,
            validateSeconds = 30,
            reconnectSeconds = 5,
            noProfileRetry = true
        )
        assertNotNull(ProfileOptionRules.normalizedAether(manual))
        assertNotNull(
            ProfileOptionRules.normalizedAether(
                manual.copy(ipVersion = "IPV6", manualEndpoint = "[2001:db8::1]:443")
            )
        )
        // A range, a CIDR, a hostname and a list are not one endpoint.
        listOf(
            "192.0.2.0/24", "192.0.2.1-192.0.2.9:443", "example.com:443",
            "192.0.2.1:443,192.0.2.2:443", "192.0.2.1", "999.0.2.1:443", "192.0.2.1:0"
        ).forEach { endpoint ->
            assertNull(endpoint, ProfileOptionRules.normalizedAether(manual.copy(manualEndpoint = endpoint)))
        }
        assertNull(ProfileOptionRules.normalizedAether(manual.copy(ipVersion = "IPV6")))
        assertNull(ProfileOptionRules.normalizedAether(manual.copy(echMode = "CONFIG", echConfig = "")))
        assertNull(ProfileOptionRules.normalizedAether(manual.copy(echMode = "CONFIG", echConfig = "a b c")))
        assertNotNull(
            ProfileOptionRules.normalizedAether(manual.copy(echMode = "CONFIG", echConfig = "QUJDRA=="))
        )
        // An unused ECH config is dropped, not stored beside an off switch.
        assertEquals(
            "",
            ProfileOptionRules.normalizedAether(manual.copy(echMode = "OFF", echConfig = "QUJDRA=="))?.echConfig
        )
        assertNull(ProfileOptionRules.normalizedAether(manual.copy(keepaliveSeconds = 601)))
        assertNull(ProfileOptionRules.normalizedAether(manual.copy(validateSeconds = 301)))
        assertNull(ProfileOptionRules.normalizedAether(manual.copy(reconnectSeconds = -1)))
        assertNull(ProfileOptionRules.normalizedAether(manual.copy(ipVersion = "IPV5")))
    }

    @Test
    fun profilesStoredBeforeTheTypedOptionsStillDecode() {
        val json = Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString<ProfileConfig>(
            """
            {"id":"1","name":"Aether MASQUE","group":"Aether","kind":"AETHER",
             "preferredEngine":"AETHER",
             "rawConfig":"aether://MASQUE?scan=BALANCED&noize=OFF&h2=false&fragment=false",
             "aether":{"protocol":"MASQUE","scanMode":"BALANCED","http2":false,
                       "noize":"OFF","fragment":false}}
            """.trimIndent()
        )
        // The defaults are what the previous adapter already did.
        assertEquals("AUTO", old.aether?.ipVersion)
        assertEquals(true, old.aether?.quickReconnect)
        assertEquals("", old.aether?.manualEndpoint)
        assertEquals("OFF", old.aether?.echMode)
        assertEquals(0, old.aether?.keepaliveSeconds)
        assertEquals(false, old.aether?.noProfileRetry)
        assertNotNull(old.aether?.let { ProfileOptionRules.normalizedAether(it) })
    }

    @Test
    fun backupKeepsValidatedTypedOptionsOnly() {
        val aetherOptions = AetherConfig(
            ipVersion = "IPV4", manualEndpoint = "192.0.2.1:443",
            echMode = "AUTO", keepaliveSeconds = 25, noProfileRetry = true
        )
        val aether = ProfileConfig(
            id = "a", name = "Aether MASQUE", group = "Aether",
            kind = ProfileKind.AETHER, preferredEngine = EngineType.AETHER,
            rawConfig = "aether://MASQUE?scan=BALANCED&noize=OFF&h2=false&fragment=false",
            aether = aetherOptions
        )
        fun document(profiles: List<ProfileConfig>) = NightLineBackup(
            format = BackupCodec.FORMAT,
            version = BackupCodec.VERSION,
            createdAtMillis = 1_700_000_000_000L,
            profiles = profiles,
            selectedProfileId = profiles.firstOrNull()?.id
        )
        // Removed-engine profiles are dropped before typed decoding by
        // ProfileMigration (covered in BackendAuditUnitTests).
        val restored = BackupCodec.validate(document(listOf(aether))) { _, _ -> null }
        assertEquals(1, restored.backup.profiles.size)
        assertEquals(aetherOptions, restored.backup.profiles[0].aether)

        // An invalid typed block refuses the document instead of restoring a
        // profile that cannot start.
        listOf(
            aether.copy(aether = aetherOptions.copy(manualEndpoint = "192.0.2.0/24")),
            aether.copy(aether = aetherOptions.copy(protocol = "WG"))
        ).forEach { bad ->
            var refused = false
            try {
                BackupCodec.validate(document(listOf(bad))) { _, _ -> null }
            } catch (expected: IllegalArgumentException) {
                refused = true
            }
            assertTrue(refused)
        }
    }
}

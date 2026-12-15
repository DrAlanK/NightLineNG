package com.nightline.ng.alanripdpi

import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileKind
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class AlanRipDpiUnitTests {

    private fun sampleClientHello(sniHost: String = "sub.example.com"): ByteArray {
        val hostBytes = sniHost.toByteArray(Charsets.US_ASCII)
        val sniExtBody = ByteArrayOutputStream().apply {
            val listLen = hostBytes.size + 3
            write((listLen shr 8) and 0xFF); write(listLen and 0xFF)
            write(0x00) // host_name
            write((hostBytes.size shr 8) and 0xFF); write(hostBytes.size and 0xFF)
            write(hostBytes)
        }.toByteArray()
        val keyShareExt = byteArrayOf(0x00, 0x33, 0x00, 0x04, 0x01, 0x02, 0x03, 0x04)
        val extensions = ByteArrayOutputStream().apply {
            write(0x00); write(0x00) // SNI ext type
            write((sniExtBody.size shr 8) and 0xFF); write(sniExtBody.size and 0xFF)
            write(sniExtBody)
            write(keyShareExt)
        }.toByteArray()
        val hsBody = ByteArrayOutputStream().apply {
            write(0x01) // ClientHello
            write(0x00); write(0x00); write(0x00) // placeholder
            write(0x03); write(0x03) // TLS 1.2
            write(ByteArray(32) { 0x42 }) // random
            write(0x00) // session id len
            write(0x00); write(0x02); write(0x13); write(0x01) // cipher suite
            write(0x01); write(0x00) // compression
            write((extensions.size shr 8) and 0xFF); write(extensions.size and 0xFF)
            write(extensions)
        }.toByteArray()
        val bodyLen = hsBody.size - 4
        hsBody[1] = ((bodyLen shr 16) and 0xFF).toByte()
        hsBody[2] = ((bodyLen shr 8) and 0xFF).toByte()
        hsBody[3] = (bodyLen and 0xFF).toByte()
        val rec = ByteArray(5 + hsBody.size)
        rec[0] = 0x16; rec[1] = 0x03; rec[2] = 0x01
        rec[3] = ((hsBody.size shr 8) and 0xFF).toByte()
        rec[4] = (hsBody.size and 0xFF).toByte()
        System.arraycopy(hsBody, 0, rec, 5, hsBody.size)
        return rec
    }

    @Test
    fun all29ExactVectorsPresent() {
        assertEquals(29, AlanRipDpiRegistry.VECTOR_REGISTRY.size)
        for (i in 0..28) {
            val id = "VEC-%02d".format(i)
            assertEquals(id, AlanRipDpiRegistry.findVector(id).vectorId)
        }
        assertEquals("Regional PMTU Guard (1180B)", AlanRipDpiRegistry.findVector("VEC-27").codeName)
        assertEquals("Anti-16KB Flow-Stall", AlanRipDpiRegistry.findVector("VEC-28").codeName)
        assertEquals("Adaptive Core Alpha", AlanRipDpiRegistry.findVector("VEC-01").codeName)
        assertEquals("Direct Tunnel Passthrough", AlanRipDpiRegistry.findVector("VEC-00").codeName)
    }

    @Test
    fun strictlyAppliesOnlyToV2RayXrayNotWarpOrPsiphon() {
        val vless = ProfileConfig("1", "vless", rawConfig = "vless://uuid@example.com:443?type=ws&security=tls#v", preferredEngine = EngineType.XRAY)
        val vmess = ProfileConfig("2", "vmess", rawConfig = "vmess://eyJhZGQiOiJleGFtcGxlLmNvbSJ9", preferredEngine = EngineType.XRAY)
        val trojan = ProfileConfig("3", "trojan", rawConfig = "trojan://pass@example.com:443?security=tls#t", preferredEngine = EngineType.XRAY)
        val wg = ProfileConfig("4", "wg", kind = ProfileKind.WIREGUARD, preferredEngine = EngineType.SINGBOX, rawConfig = "[Interface]")
        val awg = ProfileConfig("5", "awg", kind = ProfileKind.AMNEZIAWG, preferredEngine = EngineType.AMNEZIAWG, rawConfig = "[Interface]")
        val masque = ProfileConfig("6", "masque", kind = ProfileKind.MASQUE, preferredEngine = EngineType.MASQUE, rawConfig = "{}")
        val psiphon = ProfileConfig("7", "psiphon", kind = ProfileKind.PSIPHON, preferredEngine = EngineType.PSIPHON, rawConfig = "{}")
        val tor = ProfileConfig("8", "tor", kind = ProfileKind.TOR, preferredEngine = EngineType.TOR, rawConfig = "tor://direct")
        val aether = ProfileConfig("9", "aether", kind = ProfileKind.AETHER, preferredEngine = EngineType.AETHER, rawConfig = "aether://MASQUE")
        val hy2 = ProfileConfig("10", "hy2", preferredEngine = EngineType.SINGBOX, rawConfig = "hysteria2://pw@example.com:443")

        assertTrue(AlanRipDpiRegistry.isV2RayVecEligible(vless))
        assertTrue(AlanRipDpiRegistry.isV2RayVecEligible(vmess))
        assertTrue(AlanRipDpiRegistry.isV2RayVecEligible(trojan))

        assertFalse(AlanRipDpiRegistry.isV2RayVecEligible(wg))
        assertFalse(AlanRipDpiRegistry.isV2RayVecEligible(awg))
        assertFalse(AlanRipDpiRegistry.isV2RayVecEligible(masque))
        assertFalse(AlanRipDpiRegistry.isV2RayVecEligible(psiphon))
        assertFalse(AlanRipDpiRegistry.isV2RayVecEligible(tor))
        assertFalse(AlanRipDpiRegistry.isV2RayVecEligible(aether))
        assertFalse(AlanRipDpiRegistry.isV2RayVecEligible(hy2))
    }

    @Test
    fun locatesSniAndReassemblesHandshakePayloadAcrossAllVectors() {
        val hello = sampleClientHello("cdn.example.org")
        val sni = TlsByteMutator.locateSni(hello)
        assertNotNull(sni)
        assertEquals("cdn.example.org", String(hello, sni!!.hostStartOffset, sni.hostEndOffset - sni.hostStartOffset, Charsets.US_ASCII))

        val originalHs = hello.copyOfRange(5, hello.size)
        for (vec in AlanRipDpiRegistry.VECTOR_REGISTRY) {
            val stream = ByteArrayOutputStream()
            var oobCount = 0
            val sink = object : RawTcpSink {
                override fun sendAll(data: ByteArray, offset: Int, length: Int) { stream.write(data, offset, length) }
                override fun sendOobByte(oobByte: Int): Boolean { oobCount++; return true }
                override fun setSndBuf(bytes: Int) {}
            }
            TlsByteMutator.transmitMutatedFlight(sink, hello, vec, flightIndex = 1)
            val wire = stream.toByteArray()
            // Reassemble TLS 0x16 record payloads and verify zero byte corruption of ClientHello body!
            val reassembled = ByteArrayOutputStream()
            var pos = 0
            while (pos + 5 <= wire.size) {
                assertEquals("Vector ${vec.vectorId} non-handshake record", 0x16, wire[pos].toInt() and 0xFF)
                val len = ((wire[pos + 3].toInt() and 0xFF) shl 8) or (wire[pos + 4].toInt() and 0xFF)
                pos += 5
                assertTrue("Vector ${vec.vectorId} truncated frame", pos + len <= wire.size)
                reassembled.write(wire, pos, len)
                pos += len
            }
            assertEquals("Vector ${vec.vectorId} trailing bytes", wire.size, pos)
            assertArrayEquals("Vector ${vec.vectorId} corrupted handshake", originalHs, reassembled.toByteArray())
        }
    }
}

package com.nightline.ng.oob

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class OobUnitTests {

    @Test
    fun androidMethodOrderMatchesOobRs() {
        assertEquals(
            listOf(
                "disoob-byte0-ttl1",
                "oob-insni+5-ttl1",
                "oob-byte0-nottl",
                "disoob-byte0-ttl1-plain",
                "disoob-byte0-ttl1-andr",
                "disoob-byte0-ttl1-split"
            ),
            OobMethod.ANDROID_ORDER.map { it.wireName }
        )
    }

    @Test
    fun sniSplitOffsetMatchesOobRs() {
        val hello = "\u0016\u0003\u0001....\u0000\u0018api.cloudflareclient.com....".toByteArray(Charsets.ISO_8859_1)
        val sni = OobMethod.findSni(hello, "api.cloudflareclient.com")!!
        assertEquals(sni + 5, OobMethod.splitOffset(hello, OobMethod.OOB_INSNI5_TTL1, "api.cloudflareclient.com"))
        assertEquals(0, OobMethod.splitOffset(hello, OobMethod.DISOOB_BYTE0_TTL1, "api.cloudflareclient.com"))
        assertEquals(0, OobMethod.splitOffset(hello, OobMethod.OOB_BYTE0_NOTTL, "api.cloudflareclient.com"))
        assertEquals(0, OobMethod.splitOffset("short".toByteArray(), OobMethod.OOB_INSNI5_TTL1, "nope.example"))
    }

    @Test
    fun builtinEdgesAreCloudflareAndCoverBothFamilies() {
        val addrs = CloudflareApiEdges.API_EDGES.map { InetAddress.getByName(it) }
        assertTrue(addrs.any { it.address.size == 4 })
        assertTrue(addrs.any { it.address.size == 16 })
        assertTrue(addrs.all { CloudflareApiEdges.isCloudflareIp(it) })
        assertFalse(CloudflareApiEdges.isCloudflareIp(InetAddress.getByName("10.10.34.35")))
        assertFalse(CloudflareApiEdges.isCloudflareIp(InetAddress.getByName("8.8.8.8")))
    }

    @Test
    fun x25519MatchesRfc7748Section61Vector() {
        fun hexToBytes(hex: String) = ByteArray(hex.length / 2) {
            hex.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
        fun bytesToHex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        val alicePriv = hexToBytes("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val expectedPub = "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a"
        assertEquals(expectedPub, bytesToHex(X25519KeyGen.publicFromPrivate(alicePriv)))
    }

    @Test
    fun parsesChunkedAndContentLengthResponses() {
        val raw = "HTTP/1.1 200 OK\r\nContent-Length: 11\r\n\r\n{\"ok\":true}".toByteArray()
        assertTrue(OobWarpClient.isHttpComplete(raw))
        val resp = OobWarpClient.parseHttpResponse(raw, "test", OobMethod.DISOOB_BYTE0_TTL1)
        assertEquals(200, resp.status)
        assertEquals("{\"ok\":true}", resp.body)

        val chunked = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n0\r\n\r\n".toByteArray()
        assertTrue(OobWarpClient.isHttpComplete(chunked))
        assertEquals("hello", OobWarpClient.parseHttpResponse(chunked, "test", OobMethod.OOB_BYTE0_NOTTL).body)
    }
}

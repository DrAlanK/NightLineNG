/*
 * Exact port of oob.rs Android method definitions, ordering, SNI split logic,
 * and Cloudflare API edge validation.
 * Credit: https://github.com/Floxu1/UAC-SNI-Spoofer-Android
 */
package com.nightline.ng.oob

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

enum class OobMethod(
    val wireName: String,
    val usesTtl1: Boolean,
    val sniRel: Int? = null,
    val plainTtlDesync: Boolean = false,
    val waitBeforeRestoreTtl: Boolean = false,
    val splitAfterOob: Boolean = false
) {
    DISOOB_BYTE0_TTL1("disoob-byte0-ttl1", usesTtl1 = true),
    OOB_INSNI5_TTL1("oob-insni+5-ttl1", usesTtl1 = true, sniRel = 5),
    OOB_BYTE0_NOTTL("oob-byte0-nottl", usesTtl1 = false),
    DISOOB_BYTE0_TTL1_PLAIN("disoob-byte0-ttl1-plain", usesTtl1 = true, plainTtlDesync = true),
    DISOOB_BYTE0_TTL1_ANDR("disoob-byte0-ttl1-andr", usesTtl1 = true, waitBeforeRestoreTtl = true),
    DISOOB_BYTE0_TTL1_SPLIT("disoob-byte0-ttl1-split", usesTtl1 = true, splitAfterOob = true);

    /** Matches oob.rs Android pause(): 50ms for TTL1 methods, 30ms for no-TTL. */
    fun pauseMs(): Long = if (usesTtl1) 50L else 30L

    companion object {
        /** Exact Android order from oob.rs METHOD_ORDER. */
        val ANDROID_ORDER: List<OobMethod> = listOf(
            DISOOB_BYTE0_TTL1,
            OOB_INSNI5_TTL1,
            OOB_BYTE0_NOTTL,
            DISOOB_BYTE0_TTL1_PLAIN,
            DISOOB_BYTE0_TTL1_ANDR,
            DISOOB_BYTE0_TTL1_SPLIT
        )

        fun findSni(buf: ByteArray, host: String): Int? {
            val needle = host.toByteArray(Charsets.US_ASCII)
            if (needle.isEmpty() || needle.size > buf.size) return null
            outer@ for (i in 0..(buf.size - needle.size)) {
                for (j in needle.indices) {
                    if (buf[i + j] != needle[j]) continue@outer
                }
                return i
            }
            return null
        }

        /** Matches oob.rs split_offset(): SNI not found or out of range -> 0. */
        fun splitOffset(buf: ByteArray, method: OobMethod, sniHost: String): Int {
            val rel = method.sniRel ?: return 0
            val start = findSni(buf, sniHost) ?: 0
            val off = start + rel
            return if (off >= buf.size) 0 else off
        }
    }
}

enum class OobTlsVariant(val label: String, val protocols: Array<String>) {
    /** TLS 1.2 without ALPN — tried FIRST on Android per oob.rs ordered_variants(). */
    OOB_TLS12("oob-tls12", arrayOf("TLSv1.2")),
    /** TLS 1.3 + 1.2 fallback. */
    MODERN_TLS13("plain-tls13", arrayOf("TLSv1.3", "TLSv1.2"))
}

object CloudflareApiEdges {
    /** Built-in api.cloudflareclient.com A / AAAA from oob.rs. */
    val API_EDGES: List<String> = listOf(
        "104.16.24.84",
        "104.16.192.82",
        "2606:4700::6810:1854",
        "2606:4700::6810:c052"
    )

    private val CF_V4_PREFIXES = listOf(
        Triple(0x68100000L, 12, "104.16.0.0/12"),
        Triple(0x68100000L, 13, "104.16.0.0/13"),
        Triple(0x68180000L, 14, "104.24.0.0/14"),
        Triple(0xA29F0000L, 16, "162.159.0.0/16"),
        Triple(0xAC400000L, 13, "172.64.0.0/13"),
        Triple(0xBC726000L, 20, "188.114.96.0/20"),
        Triple(0xC6298000L, 17, "198.41.128.0/17"),
        Triple(0x8D654000L, 18, "141.101.64.0/18"),
        Triple(0x6C22C000L, 18, "108.162.192.0/18")
    )

    /** Ensures resolved addresses belong to real Cloudflare ranges (never poisoned DNS). */
    fun isCloudflareIp(address: InetAddress): Boolean = when (address) {
        is Inet4Address -> {
            val b = address.address
            val ip = ((b[0].toLong() and 0xFF) shl 24) or
                ((b[1].toLong() and 0xFF) shl 16) or
                ((b[2].toLong() and 0xFF) shl 8) or
                (b[3].toLong() and 0xFF)
            CF_V4_PREFIXES.any { (net, bits, _) ->
                val mask = if (bits == 0) 0L else (-1L shl (32 - bits)) and 0xFFFFFFFFL
                (ip and mask) == (net and mask)
            }
        }
        is Inet6Address -> {
            val b = address.address
            // 2606:4700::/32 or 2803:f800::/32 or 2400:cb00::/32
            (b[0] == 0x26.toByte() && b[1] == 0x06.toByte() && b[2] == 0x47.toByte() && b[3] == 0x00.toByte()) ||
                (b[0] == 0x28.toByte() && b[1] == 0x03.toByte() && b[2] == 0xF8.toByte() && b[3] == 0x00.toByte()) ||
                (b[0] == 0x24.toByte() && b[1] == 0x00.toByte() && b[2] == 0xCB.toByte() && b[3] == 0x00.toByte())
        }
        else -> false
    }
}

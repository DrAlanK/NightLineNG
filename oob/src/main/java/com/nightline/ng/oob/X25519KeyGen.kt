package com.nightline.ng.oob

import com.nightline.ng.engines.api.NightLineBase64
import java.math.BigInteger
import java.security.SecureRandom

/**
 * RFC 7748 X25519 key generation in pure Kotlin (works on Android API 24+,
 * where java.security.KeyPairGenerator("X25519") is unavailable until API 33).
 */
object X25519KeyGen {

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val A24: BigInteger = BigInteger.valueOf(121665)
    private val EXP_INV: BigInteger = P.subtract(BigInteger.valueOf(2))
    private val BASEPOINT: BigInteger = BigInteger.valueOf(9)
    private val random = SecureRandom()

    data class KeyPair(val privateKeyBase64: String, val publicKeyBase64: String)

    fun generateKeyPair(): KeyPair {
        val priv = ByteArray(32)
        random.nextBytes(priv)
        clamp(priv)
        val pub = publicFromPrivate(priv)
        return KeyPair(
            privateKeyBase64 = NightLineBase64.encode(priv),
            publicKeyBase64 = NightLineBase64.encode(pub)
        )
    }

    fun publicFromPrivate(privateKey: ByteArray): ByteArray {
        require(privateKey.size == 32) { "X25519 private key must be 32 bytes" }
        val k = privateKey.copyOf()
        clamp(k)
        return scalarMult(k, BASEPOINT)
    }

    private fun clamp(k: ByteArray) {
        k[0] = (k[0].toInt() and 248).toByte()
        k[31] = ((k[31].toInt() and 127) or 64).toByte()
    }

    private fun scalarMult(kBytes: ByteArray, u: BigInteger): ByteArray {
        val k = decodeLittleEndian(kBytes)
        val x1 = u.mod(P)
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0

        for (t in 254 downTo 0) {
            val kt = if (k.testBit(t)) 1 else 0
            swap = swap xor kt
            if (swap == 1) {
                val tx = x2; x2 = x3; x3 = tx
                val tz = z2; z2 = z3; z3 = tz
            }
            swap = kt

            val a = x2.add(z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb).mod(P)
            val c = x3.add(z3).mod(P)
            val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)
            val daPlusCb = da.add(cb).mod(P)
            val daMinusCb = da.subtract(cb).mod(P)
            x3 = daPlusCb.multiply(daPlusCb).mod(P)
            z3 = x1.multiply(daMinusCb.multiply(daMinusCb).mod(P)).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa.add(A24.multiply(e).mod(P)).mod(P)).mod(P)
        }
        if (swap == 1) {
            val tx = x2; x2 = x3; x3 = tx
            val tz = z2; z2 = z3; z3 = tz
        }
        val res = x2.multiply(z2.modPow(EXP_INV, P)).mod(P)
        return encodeLittleEndian(res)
    }

    private fun decodeLittleEndian(bytes: ByteArray): BigInteger {
        val be = ByteArray(bytes.size)
        for (i in bytes.indices) be[bytes.size - 1 - i] = bytes[i]
        return BigInteger(1, be)
    }

    private fun encodeLittleEndian(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        val out = ByteArray(32)
        var src = raw.size - 1
        var dst = 0
        while (src >= 0 && dst < 32) {
            out[dst++] = raw[src--]
        }
        return out
    }
}

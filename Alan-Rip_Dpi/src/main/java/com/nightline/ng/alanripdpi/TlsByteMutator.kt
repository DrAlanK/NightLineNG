/*
 * Copyright (c) 2026 DrAlanK (https://github.com/DrAlanK/Alan-RIP-Dpi-Android)
 * Exact port of TlsByteMutator from mutator.py with low-level native socket sink.
 */
package com.nightline.ng.alanripdpi

import com.nightline.ng.engines.api.LogBus
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.random.Random

/** Abstraction over the native POSIX socket so unit tests can verify exact wire framing. */
interface RawTcpSink {
    fun sendAll(data: ByteArray, offset: Int = 0, length: Int = data.size)
    fun sendOobByte(oobByte: Int): Boolean
    fun setSndBuf(bytes: Int)
}

data class SniLocation(
    val extTypeOffset: Int,
    val extLenOffset: Int,
    val hostStartOffset: Int,
    val hostEndOffset: Int
)

object TlsByteMutator {

    private fun u16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    fun locateSni(payload: ByteArray): SniLocation? {
        val n = payload.size
        if (n < 48 || (payload[0].toInt() and 0xFF) != 0x16 || (payload[5].toInt() and 0xFF) != 0x01) {
            return null
        }
        return runCatching {
            var pos = 43
            if (pos >= n) return null
            val sidLen = payload[pos].toInt() and 0xFF
            pos += 1 + sidLen
            if (pos + 2 > n) return null
            val csLen = u16(payload, pos)
            pos += 2 + csLen
            if (pos + 1 > n) return null
            val compLen = payload[pos].toInt() and 0xFF
            pos += 1 + compLen
            if (pos + 2 > n) return null
            val extTotalLen = u16(payload, pos)
            pos += 2
            val extLimit = minOf(n, pos + extTotalLen)

            while (pos + 4 <= extLimit) {
                val extType = u16(payload, pos)
                val extLen = u16(payload, pos + 2)
                if (extType == 0x0000 && pos + 9 <= extLimit) {
                    val nameLen = u16(payload, pos + 7)
                    val hStart = pos + 9
                    val hEnd = minOf(extLimit, hStart + nameLen)
                    if (hEnd > hStart) {
                        return SniLocation(pos, pos + 2, hStart, hEnd)
                    }
                }
                pos += 4 + extLen
            }
            null
        }.getOrNull()
    }

    fun locateKeyshareOrExtPivot(payload: ByteArray, fallbackOffset: Int): Int {
        val n = payload.size
        if (n < 56 || (payload[0].toInt() and 0xFF) != 0x16 || (payload[5].toInt() and 0xFF) != 0x01) {
            return fallbackOffset
        }
        return runCatching {
            var pos = 43
            val sidLen = payload[pos].toInt() and 0xFF
            pos += 1 + sidLen
            val csLen = u16(payload, pos)
            pos += 2 + csLen
            val compLen = payload[pos].toInt() and 0xFF
            pos += 1 + compLen
            val extTotalLen = u16(payload, pos)
            pos += 2
            val extLimit = minOf(n, pos + extTotalLen)

            while (pos + 4 <= extLimit) {
                val extType = u16(payload, pos)
                val extLen = u16(payload, pos + 2)
                if ((extType == 0x0033 || extType == 0x002B || extType == 0x000D) && pos > fallbackOffset) {
                    return pos
                }
                pos += 4 + extLen
            }
            fallbackOffset
        }.getOrDefault(fallbackOffset)
    }

    fun buildPreambleBytes(mode: String, outerVer: Int = 0x0304): ByteArray {
        val vHi = ((outerVer shr 8) and 0xFF).toByte()
        val vLo = (outerVer and 0xFF).toByte()
        return when (mode) {
            "zero0304" -> byteArrayOf(0x16, vHi, vLo, 0x00, 0x00)
            "2xzero" -> byteArrayOf(0x16, 0x03, 0x03, 0x00, 0x00, 0x16, vHi, vLo, 0x00, 0x00)
            "4xzero" -> byteArrayOf(
                0x16, 0x03, 0x01, 0x00, 0x00,
                0x16, 0x03, 0x03, 0x00, 0x00,
                0x16, vHi, vLo, 0x00, 0x00,
                0x16, 0x03, 0x03, 0x00, 0x00
            )
            else -> ByteArray(0)
        }
    }

    fun reframeHandshakeChunks(
        hsBody: ByteArray,
        chunkSizes: List<Int>,
        outerVersion: Int = 0x0303,
        alternatingVersions: IntArray? = null
    ): List<ByteArray> {
        val frames = ArrayList<ByteArray>(chunkSizes.size + 1)
        var pos = 0
        val total = hsBody.size
        var idx = 0
        fun makeFrame(start: Int, len: Int, ver: Int): ByteArray {
            val out = ByteArray(5 + len)
            out[0] = 0x16
            out[1] = ((ver shr 8) and 0xFF).toByte()
            out[2] = (ver and 0xFF).toByte()
            out[3] = ((len shr 8) and 0xFF).toByte()
            out[4] = (len and 0xFF).toByte()
            System.arraycopy(hsBody, start, out, 5, len)
            return out
        }
        for (sz in chunkSizes) {
            if (pos >= total) break
            val step = maxOf(1, minOf(sz, total - pos))
            val ver = if (alternatingVersions != null && alternatingVersions.isNotEmpty()) {
                alternatingVersions[idx % alternatingVersions.size]
            } else outerVersion
            frames.add(makeFrame(pos, step, ver))
            pos += step
            idx++
        }
        if (pos < total) {
            val rem = total - pos
            val ver = if (alternatingVersions != null && alternatingVersions.isNotEmpty()) {
                alternatingVersions[idx % alternatingVersions.size]
            } else outerVersion
            frames.add(makeFrame(pos, rem, ver))
        }
        return frames
    }

    fun buildRecordEnvelopeFrames(payload: ByteArray, vec: BypassVector): List<ByteArray> {
        if (payload.size <= 5 || (payload[0].toInt() and 0xFF) != 0x16) return listOf(payload)
        val hs = payload.copyOfRange(5, payload.size)
        val sni = locateSni(payload)

        return when (vec.recordEnvelope) {
            "rfc_dot_keyshare_4rec" -> {
                if (sni != null) {
                    val hsStart = maxOf(1, sni.hostStartOffset - 5)
                    val hsEnd = maxOf(hsStart + 2, sni.hostEndOffset - 5)
                    val dots = ArrayList<Int>()
                    for (i in hsStart until minOf(hsEnd, hs.size)) {
                        if (hs[i].toInt() == 0x2E) dots.add(i - hsStart)
                    }
                    val cuts = ArrayList<Int>()
                    if (dots.size >= 2) {
                        val c1 = hsStart + dots.first() + 1
                        val c2 = hsStart + dots.last()
                        if (c1 > 0) cuts.add(c1)
                        if (c2 > c1) cuts.add(c2 - c1)
                    } else {
                        cuts.add(hsStart + maxOf(1, (hsEnd - hsStart) / 2))
                    }
                    val consumed = cuts.sum()
                    val ksOff = locateKeyshareOrExtPivot(payload, sni.hostEndOffset) - 5
                    if (ksOff > consumed + 8 && ksOff < hs.size - 8) {
                        cuts.add(ksOff - consumed)
                    } else if (hsEnd > consumed) {
                        cuts.add(hsEnd - consumed)
                    }
                    reframeHandshakeChunks(hs, cuts, vec.outerVersion)
                } else {
                    reframeHandshakeChunks(hs, listOf(42, 28, 64), vec.outerVersion)
                }
            }
            "sni_dot_3rec" -> {
                if (sni != null) {
                    val hsS = maxOf(1, sni.hostStartOffset - 5)
                    val hsE = maxOf(hsS + 2, sni.hostEndOffset - 5)
                    var dotRel = -1
                    for (i in hsS until minOf(hsE, hs.size)) {
                        if (hs[i].toInt() == 0x2E) { dotRel = i - hsS; break }
                    }
                    val cut1 = if (dotRel > 0) hsS + dotRel + 1 else (hsS + hsE) / 2
                    val cut2 = maxOf(2, hsE - cut1)
                    reframeHandshakeChunks(hs, listOf(cut1, cut2), vec.outerVersion)
                } else {
                    reframeHandshakeChunks(hs, listOf(44, 32), vec.outerVersion)
                }
            }
            "sni_mid_2rec" -> {
                if (sni != null) {
                    val mid = maxOf(8, ((sni.hostStartOffset + sni.hostEndOffset) / 2) - 5)
                    reframeHandshakeChunks(hs, listOf(mid), vec.outerVersion)
                } else {
                    reframeHandshakeChunks(hs, listOf(maxOf(16, hs.size / 3)), vec.outerVersion)
                }
            }
            "fibonacci_7rec" -> {
                if (sni != null) {
                    val pre = maxOf(4, sni.hostStartOffset - 5)
                    reframeHandshakeChunks(hs, listOf(pre, 1, 2, 3, 5, 8, 13), vec.outerVersion)
                } else {
                    reframeHandshakeChunks(hs, listOf(37, 2, 3, 5, 8, 13), vec.outerVersion)
                }
            }
            else -> listOf(payload)
        }
    }

    fun sliceAsymmetricAppFlight(
        payload: ByteArray,
        flightIndex: Int,
        stride: Int = 400,
        jitter: Int = 20
    ): List<ByteArray> {
        val total = payload.size
        if (total <= 32) return listOf(payload)
        val pattern = when (flightIndex) {
            2 -> intArrayOf(19, 53, 127)
            3 -> intArrayOf(29, 71, 163)
            else -> intArrayOf(37, 97)
        }
        val chunks = ArrayList<ByteArray>()
        var pos = 0
        for (pSz in pattern) {
            if (pos >= total) break
            val jit = if (jitter > 0) Random.nextInt(-4, 7) else 0
            val step = maxOf(8, minOf(total - pos, pSz + jit))
            chunks.add(payload.copyOfRange(pos, pos + step))
            pos += step
        }
        val baseStep = maxOf(220, minOf(920, stride * 2))
        while (pos < total) {
            val jit = if (jitter > 0) {
                val cap = minOf(32, jitter)
                Random.nextInt(-cap, cap + 1)
            } else 0
            val step = maxOf(140, minOf(total - pos, baseStep + jit))
            chunks.add(payload.copyOfRange(pos, pos + step))
            pos += step
        }
        return chunks
    }

    private fun joinFrames(frames: List<ByteArray>, prefix: ByteArray = ByteArray(0)): ByteArray {
        val out = ByteArrayOutputStream(prefix.size + frames.sumOf { it.size })
        if (prefix.isNotEmpty()) out.write(prefix)
        for (f in frames) out.write(f)
        return out.toByteArray()
    }

    private fun sendOobSegment(sink: RawTcpSink, segment: ByteArray, oobByte: Int, vecId: String) {
        if (segment.isEmpty()) return
        sink.sendAll(segment)
        val ok = sink.sendOobByte(oobByte)
        if (!ok) {
            LogBus.log("Alan-RIP-Dpi", "$vecId MSG_OOB injection unsupported/failed on segment(${segment.size}B); continued cleanly", "DEBUG")
        }
    }

    @Throws(IOException::class)
    fun transmitMutatedFlight(
        sink: RawTcpSink,
        payload: ByteArray,
        vec: BypassVector,
        flightIndex: Int = 1,
        customStride: Int = 400,
        jitterBytes: Int = 20,
        verboseLog: Boolean = false
    ) {
        if (payload.isEmpty()) return

        if (vec.family == "DIRECT") {
            sink.sendAll(payload)
            return
        }

        if (flightIndex >= 2 && vec.hybridMode in setOf("multiflight_asymmetric_0x17", "anti_16kb_flow_stall")) {
            val slices = sliceAsymmetricAppFlight(payload, flightIndex, customStride, jitterBytes)
            if (verboseLog) {
                LogBus.log("Alan-RIP-Dpi", "${vec.vectorId} flight#$flightIndex asymmetric 0x17 slices=${slices.size} total=${payload.size}B", "DEBUG")
            }
            slices.forEachIndexed { idx, sl ->
                sink.sendAll(sl)
                if (idx < 2 && slices.size > 1) Thread.sleep(1)
            }
            return
        }

        if (vec.family == "FRAGMENT" || (vec.fragSliceMax > 0 && flightIndex <= vec.fragFlights)) {
            val pre = buildPreambleBytes(vec.preamble, vec.outerVersion)
            val buf = if (flightIndex == 1 && pre.isNotEmpty()) pre + payload else payload
            val sMin = maxOf(1, if (vec.fragSliceMin > 0) vec.fragSliceMin else 5)
            val sMax = maxOf(sMin, if (vec.fragSliceMax > 0) vec.fragSliceMax else 16)
            val dMin = maxOf(0, vec.fragDelayMinMs)
            val dMax = maxOf(dMin, vec.fragDelayMaxMs)

            if (flightIndex == 1 && (payload[0].toInt() and 0xFF) == 0x16 && payload.size > 5 && vec.coalesceFlight2) {
                val hs = payload.copyOfRange(5, payload.size)
                val sizes = ArrayList<Int>()
                var rem = hs.size
                while (rem > 0) {
                    val step = Random.nextInt(sMin, sMax + 1)
                    sizes.add(minOf(rem, step))
                    rem -= minOf(rem, step)
                }
                val frames = reframeHandshakeChunks(hs, sizes, vec.outerVersion)
                if (verboseLog) {
                    LogBus.log("Alan-RIP-Dpi", "${vec.vectorId} coalesced fragment records=${frames.size} (${sMin}..${sMax}B)", "DEBUG")
                }
                sink.sendAll(joinFrames(frames, pre))
                return
            }

            var pos = 0
            val n = buf.size
            while (pos < n) {
                val step = minOf(n - pos, Random.nextInt(sMin, sMax + 1))
                sink.sendAll(buf, pos, step)
                pos += step
                if (pos < n && dMax > 0) {
                    val sleepMs = if (dMax > dMin) Random.nextInt(dMin, dMax + 1) else dMin
                    if (sleepMs > 0) Thread.sleep(sleepMs.toLong())
                }
            }
            return
        }

        if (flightIndex > 1) {
            sink.sendAll(payload)
            return
        }

        val isTlsHandshake = (payload[0].toInt() and 0xFF) == 0x16 && payload.size > 48
        val sniInfo = if (isTlsHandshake) locateSni(payload) else null

        if (vec.hybridMode == "fastpath_nic_offload_bypass" && isTlsHandshake) {
            val hs = payload.copyOfRange(5, payload.size)
            val alt = intArrayOf(0x0301, 0x0303)
            val frames = if (sniInfo != null) {
                val hsS = maxOf(4, sniInfo.hostStartOffset - 5)
                val hsE = maxOf(hsS + 2, sniInfo.hostEndOffset - 5)
                val mid = (hsS + hsE) / 2
                reframeHandshakeChunks(hs, listOf(hsS, maxOf(1, mid - hsS), maxOf(1, hsE - mid)), vec.outerVersion, alt)
            } else {
                reframeHandshakeChunks(hs, listOf(37, 19, 29), vec.outerVersion, alt)
            }
            sink.setSndBuf(4096)
            sink.sendAll(frames[0])
            sink.sendOobByte(Random.nextInt(0x41, 0x5B))
            for (i in 1 until frames.size) sink.sendAll(frames[i])
            if (verboseLog) {
                LogBus.log("Alan-RIP-Dpi", "${vec.vectorId} fastpath_nic_offload_bypass frames=${frames.size} sndBuf=4096 sni=${sniInfo != null}", "DEBUG")
            }
            return
        }

        if (vec.hybridMode in setOf("phantom_seam_oob", "sni_microcell_pincer", "chameleon_interleave") && isTlsHandshake) {
            val hs = payload.copyOfRange(5, payload.size)
            val alt = if (vec.hybridMode == "chameleon_interleave") intArrayOf(0x0301, 0x0303) else null
            val frames = if (sniInfo != null) {
                val hsS = maxOf(4, sniInfo.hostStartOffset - 5)
                val hsE = maxOf(hsS + 2, sniInfo.hostEndOffset - 5)
                val half = (hsE - hsS) / 2
                reframeHandshakeChunks(hs, listOf(hsS, maxOf(1, half), maxOf(1, (hsE - hsS) - half)), vec.outerVersion, alt)
            } else {
                reframeHandshakeChunks(hs, listOf(37, 24, 32), vec.outerVersion, alt)
            }
            if (vec.hybridMode == "phantom_seam_oob" || vec.hybridMode == "sni_microcell_pincer") {
                sink.sendAll(frames[0])
                sink.sendOobByte(Random.nextInt(0x61, 0x7B))
                if (frames.size > 1) sink.sendAll(joinFrames(frames.subList(1, frames.size)))
            } else {
                sink.sendAll(joinFrames(frames))
            }
            if (verboseLog) {
                LogBus.log("Alan-RIP-Dpi", "${vec.vectorId} ${vec.hybridMode} frames=${frames.size} sni=${sniInfo != null}", "DEBUG")
            }
            return
        }

        if (vec.recordEnvelope != "none") {
            val frames = buildRecordEnvelopeFrames(payload, vec)
            val pre = buildPreambleBytes(vec.preamble, vec.outerVersion)
            if (verboseLog) {
                LogBus.log("Alan-RIP-Dpi", "${vec.vectorId} envelope=${vec.recordEnvelope} frames=${frames.size} sizes=${frames.map { it.size }}", "DEBUG")
            }
            if (vec.recordEnvelope == "rfc_dot_keyshare_4rec" && frames.size >= 2) {
                sink.sendAll(joinFrames(frames.subList(0, 2), pre))
                if (frames.size > 2) sink.sendAll(joinFrames(frames.subList(2, frames.size)))
            } else {
                sink.sendAll(joinFrames(frames, pre))
            }
            return
        }

        val pre = buildPreambleBytes(vec.preamble, vec.outerVersion)
        val mutated = payload.copyOf()
        if (mutated.size >= 5 && (mutated[0].toInt() and 0xFF) == 0x16) {
            mutated[1] = ((vec.outerVersion shr 8) and 0xFF).toByte()
            mutated[2] = (vec.outerVersion and 0xFF).toByte()
        }

        if (vec.splitMode == "1pkt_midsni" && (mutated[0].toInt() and 0xFF) == 0x16 && mutated.size > 48) {
            val hs = mutated.copyOfRange(5, mutated.size)
            val sniM = locateSni(mutated)
            val cutPt = if (sniM != null) ((sniM.hostStartOffset + sniM.hostEndOffset) / 2) - 5 else hs.size / 2
            val frames = reframeHandshakeChunks(hs, listOf(maxOf(8, cutPt)), vec.outerVersion)
            sink.sendAll(joinFrames(frames, pre))
            return
        }

        val sniM = locateSni(mutated)
        var urgCut = 0
        if (vec.urgentMode != "none") {
            urgCut = if (sniM != null) {
                when (vec.urgentMode) {
                    "sni_tag" -> sniM.extTypeOffset + 2
                    "sni_len" -> sniM.extLenOffset + 2
                    "mid_host" -> (sniM.hostStartOffset + sniM.hostEndOffset) / 2
                    "dual", "triple" -> sniM.hostStartOffset + 1
                    "cipher_pivot" -> minOf(mutated.size - 8, 47)
                    else -> 0
                }
            } else {
                minOf(mutated.size / 2, 52)
            }
        }

        val fullWire = if (pre.isNotEmpty()) pre + mutated else mutated
        val urgCutShifted = if (urgCut > 0) urgCut + pre.size else 0

        if (urgCutShifted > 0 && urgCutShifted < fullWire.size) {
            if (verboseLog) {
                LogBus.log("Alan-RIP-Dpi", "${vec.vectorId} urgent=${vec.urgentMode} cut=$urgCutShifted/${fullWire.size}B", "DEBUG")
            }
            sendOobSegment(sink, fullWire.copyOfRange(0, urgCutShifted), Random.nextInt(0x41, 0x5B), vec.vectorId)
            val remWire = fullWire.copyOfRange(urgCutShifted, fullWire.size)
            val jit = if (jitterBytes > 0) Random.nextInt(-jitterBytes, jitterBytes + 1) else 0
            val strideVal = maxOf(120, customStride + jit)
            if (remWire.size > strideVal) {
                if (vec.secondUrgentDelta > 0) {
                    sendOobSegment(sink, remWire.copyOfRange(0, strideVal), Random.nextInt(0x61, 0x7B), vec.vectorId)
                } else {
                    sink.sendAll(remWire, 0, strideVal)
                }
                sink.sendAll(remWire, strideVal, remWire.size - strideVal)
            } else {
                sink.sendAll(remWire)
            }
        } else {
            val strideVal = maxOf(160, customStride)
            if (vec.forwardCuts.isNotEmpty() && fullWire.size > strideVal) {
                sink.sendAll(fullWire, 0, strideVal)
                sink.sendAll(fullWire, strideVal, fullWire.size - strideVal)
            } else {
                sink.sendAll(fullWire)
            }
        }
    }
}

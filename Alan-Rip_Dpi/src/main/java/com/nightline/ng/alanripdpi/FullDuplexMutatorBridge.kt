/*
 * Copyright (c) 2026 DrAlanK (https://github.com/DrAlanK/Alan-RIP-Dpi-Android)
 * Low-level full-duplex TCP mutator bridge for V2Ray/Xray traffic on Android.
 * Uses libalan_rip_dpi.so for kernel MSG_OOB, TCP_MAXSEG & dynamic SO_SNDBUF control.
 */
package com.nightline.ng.alanripdpi

import com.nightline.ng.engines.api.LogBus
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** Reusable 32KB relay buffer pool (mirrors bridge.py _RelayBufferPool to reduce GC/CPU). */
private class RelayBufferPool(private val bufSize: Int = 32768, private val maxItems: Int = 24) {
    private val pool = ArrayDeque<ByteArray>(maxItems)

    @Synchronized
    fun acquire(): ByteArray = if (pool.isNotEmpty()) pool.removeLast() else ByteArray(bufSize)

    @Synchronized
    fun release(buf: ByteArray) {
        if (buf.size == bufSize && pool.size < maxItems) pool.addLast(buf)
    }

    @Synchronized
    fun clear() = pool.clear()
}

class FullDuplexMutatorBridge(
    private val protector: SocketProtector? = null
) {
    companion object {
        const val RX_SOCK_BUF = 262_144
        const val TX_ASYMMETRIC_BUF = 98_304
        const val TX_BULK_FASTPATH_BUF = 131_072
    }

    @Volatile var listenPort: Int = 0
        private set
    @Volatile var remoteHost: String = ""
        private set
    @Volatile var remotePort: Int = 443
        private set
    @Volatile var activeVector: BypassVector = AlanRipDpiRegistry.findVector("VEC-27")
        private set
    @Volatile var customStride: Int = 400
    @Volatile var jitterBytes: Int = 20
    @Volatile var rawPassthrough: Boolean = false
    @Volatile var verboseLogging: Boolean = false

    val txBytesTotal = AtomicLong(0L)
    val rxBytesTotal = AtomicLong(0L)
    val activeSessions = AtomicInteger(0)

    private val running = AtomicBoolean(false)
    private val generation = AtomicInteger(0)
    private val lastDiagMs = AtomicLong(0L)
    private val bufferPool = RelayBufferPool()
    private val activeClientSockets = Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())
    private val activeRemoteFds = Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var executor: ExecutorService? = null

    fun isRunning(): Boolean = running.get()

    fun start(
        preferredPort: Int,
        targetHost: String,
        targetPort: Int,
        vector: BypassVector,
        stride: Int = 400,
        jitter: Int = 20,
        passthrough: Boolean = false,
        verbose: Boolean = false
    ): Int {
        stop()
        if (!AlanRipDpiNative.isAvailable()) {
            throw IllegalStateException("libalan_rip_dpi.so is not loaded on this device.")
        }
        remoteHost = targetHost.trim()
        remotePort = targetPort
        activeVector = vector
        customStride = stride.coerceAtLeast(64)
        jitterBytes = jitter.coerceAtLeast(0)
        rawPassthrough = passthrough || vector.family == "DIRECT"
        verboseLogging = verbose
        txBytesTotal.set(0L)
        rxBytesTotal.set(0L)

        val srv = runCatching {
            ServerSocket(preferredPort, 128, InetAddress.getByName("127.0.0.1"))
        }.getOrElse {
            ServerSocket(0, 128, InetAddress.getByName("127.0.0.1"))
        }
        srv.reuseAddress = true
        serverSocket = srv
        listenPort = srv.localPort
        val pool = Executors.newCachedThreadPool { r ->
            Thread(r, "AlanRipDpi-Worker").apply { isDaemon = true }
        }
        executor = pool
        running.set(true)
        generation.incrementAndGet()

        LogBus.log(
            "Alan-RIP-Dpi",
            "Bridge started on 127.0.0.1:$listenPort -> $remoteHost:$remotePort | " +
                "vector=${vector.vectorId} (${vector.codeName}) family=${vector.family} " +
                "hybrid=${vector.hybridMode} envelope=${vector.recordEnvelope} mss=${vector.uplinkMssClamp} " +
                "passthrough=$rawPassthrough"
        )

        pool.execute { acceptLoop(srv, pool) }
        return listenPort
    }

    fun updateRoute(
        targetHost: String,
        targetPort: Int,
        vector: BypassVector,
        passthrough: Boolean = false,
        flushExisting: Boolean = false
    ) {
        remoteHost = targetHost.trim()
        remotePort = targetPort
        activeVector = vector
        rawPassthrough = passthrough || vector.family == "DIRECT"
        if (flushExisting) {
            generation.incrementAndGet()
            dropActiveConnections()
        }
        LogBus.log(
            "Alan-RIP-Dpi",
            "Route updated -> $remoteHost:$remotePort | ${vector.vectorId} (${vector.codeName}) flush=$flushExisting"
        )
    }

    fun dropActiveConnections() {
        for (sock in activeClientSockets.toList()) {
            runCatching { sock.close() }
        }
        activeClientSockets.clear()
        for (fd in activeRemoteFds.toList()) {
            runCatching {
                AlanRipDpiNative.nativeShutdown(fd, 2)
                AlanRipDpiNative.nativeClose(fd)
            }
        }
        activeRemoteFds.clear()
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        generation.incrementAndGet()
        runCatching { serverSocket?.close() }
        serverSocket = null
        dropActiveConnections()
        runCatching { executor?.shutdownNow() }
        executor = null
        bufferPool.clear()
        LogBus.log(
            "Alan-RIP-Dpi",
            "Bridge stopped (127.0.0.1:$listenPort, tx=${txBytesTotal.get()}B, rx=${rxBytesTotal.get()}B)"
        )
        listenPort = 0
    }

    private fun acceptLoop(srv: ServerSocket, pool: ExecutorService) {
        while (running.get() && !srv.isClosed) {
            val client = try {
                srv.accept()
            } catch (_: Exception) {
                if (!running.get()) break
                continue
            }
            val gen = generation.get()
            pool.execute { handleSession(client, gen, pool) }
        }
    }

    private fun handleSession(client: Socket, myGen: Int, pool: ExecutorService) {
        val host = remoteHost
        val port = remotePort
        val vec = activeVector
        val stride = customStride
        val jitter = jitterBytes
        val passthrough = rawPassthrough
        val verbose = verboseLogging
        if (host.isBlank()) {
            runCatching { client.close() }
            return
        }

        var remoteFd = -1
        val upBuf = bufferPool.acquire()
        try {
            client.tcpNoDelay = true
            client.soTimeout = 180_000
            val mss = when {
                vec.hybridMode == "regional_pmtu_1180" -> 1140
                vec.hybridMode == "anti_16kb_flow_stall" -> 920
                vec.uplinkMssClamp in 536..1460 -> vec.uplinkMssClamp
                else -> 1220
            }
            val dialStart = System.nanoTime()
            remoteFd = AlanRipDpiNative.nativeConnect(
                host = host,
                port = port,
                timeoutMs = 7000,
                rcvBuf = RX_SOCK_BUF,
                sndBuf = TX_ASYMMETRIC_BUF,
                mss = mss,
                keepAlive = true,
                noDelay = true,
                protector = protector
            )
            if (remoteFd < 0) {
                LogBus.log(
                    "Alan-RIP-Dpi",
                    "Upstream connect failed -> $host:$port (${AlanRipDpiNative.nativeLastError()})",
                    "WARN"
                )
                return
            }
            AlanRipDpiNative.nativeSetTimeouts(remoteFd, 180_000, 30_000)

            if (myGen != generation.get() || !running.get()) return

            activeClientSockets.add(client)
            activeRemoteFds.add(remoteFd)
            activeSessions.incrementAndGet()

            val dialMs = (System.nanoTime() - dialStart) / 1_000_000L
            val nowMs = System.currentTimeMillis()
            if (verbose || nowMs - lastDiagMs.get() > 8000L) {
                lastDiagMs.set(nowMs)
                LogBus.log(
                    "Alan-RIP-Dpi",
                    "Upstream TCP connected in ${dialMs}ms -> $host:$port | fd=$remoteFd mss=$mss vec=${vec.vectorId} (${vec.codeName})",
                    if (verbose) "DEBUG" else "INFO"
                )
            }

            val fdCopy = remoteFd
            val sink = object : RawTcpSink {
                override fun sendAll(data: ByteArray, offset: Int, length: Int) {
                    val rc = AlanRipDpiNative.nativeSendAll(fdCopy, data, offset, length)
                    if (rc < 0) throw IOException("nativeSendAll failed rc=$rc (${AlanRipDpiNative.nativeLastError()})")
                }

                override fun sendOobByte(oobByte: Int): Boolean =
                    AlanRipDpiNative.nativeSendOobByte(fdCopy, oobByte) == 1

                override fun setSndBuf(bytes: Int) {
                    AlanRipDpiNative.nativeSetSndBuf(fdCopy, bytes)
                }
            }

            val downTask = pool.submit { pipeRemoteToClient(fdCopy, client) }

            val input = client.getInputStream()
            var flight = 0
            var sessionTx = 0L
            var fastpathUnlocked = false

            while (running.get() && myGen == generation.get()) {
                val read = input.read(upBuf)
                if (read <= 0) break
                flight++
                sessionTx += read
                txBytesTotal.addAndGet(read.toLong())

                if (passthrough || vec.family == "DIRECT") {
                    sink.sendAll(upBuf, 0, read)
                } else if (
                    flight == 1 ||
                    (flight <= vec.fragFlights && vec.family == "FRAGMENT") ||
                    (flight <= vec.fragFlights && vec.hybridMode in setOf("multiflight_asymmetric_0x17", "anti_16kb_flow_stall"))
                ) {
                    val payload = upBuf.copyOf(read)
                    TlsByteMutator.transmitMutatedFlight(
                        sink = sink,
                        payload = payload,
                        vec = vec,
                        flightIndex = flight,
                        customStride = stride,
                        jitterBytes = jitter,
                        verboseLog = verbose
                    )
                } else {
                    fastpathUnlocked = transmitUplinkStream(
                        sink = sink,
                        payload = upBuf,
                        totalLen = read,
                        vec = vec,
                        flightNo = flight,
                        sessionTxBytes = sessionTx,
                        stride = stride,
                        jitter = jitter,
                        fastpathUnlocked = fastpathUnlocked
                    )
                }
            }

            runCatching { AlanRipDpiNative.nativeShutdown(fdCopy, 1) }
            runCatching { downTask.get() }
        } catch (err: Exception) {
            if (verbose && running.get()) {
                LogBus.log("Alan-RIP-Dpi", "Session ended (${err.javaClass.simpleName}: ${err.message})", "DEBUG")
            }
        } finally {
            bufferPool.release(upBuf)
            activeClientSockets.remove(client)
            runCatching { client.close() }
            if (remoteFd >= 0) {
                activeRemoteFds.remove(remoteFd)
                runCatching { AlanRipDpiNative.nativeClose(remoteFd) }
                activeSessions.decrementAndGet().coerceAtLeast(0)
            }
        }
    }

    private fun transmitUplinkStream(
        sink: RawTcpSink,
        payload: ByteArray,
        totalLen: Int,
        vec: BypassVector,
        flightNo: Int,
        sessionTxBytes: Long,
        stride: Int,
        jitter: Int,
        fastpathUnlocked: Boolean
    ): Boolean {
        if (totalLen <= 0) return fastpathUnlocked
        var unlocked = fastpathUnlocked

        // VEC-27 / VEC-28: Strict Regional PMTU & Anti-16KB Flow-Stall Ceiling on ALL flights
        if (vec.hybridMode == "regional_pmtu_1180" || vec.hybridMode == "anti_16kb_flow_stall") {
            val maxCap = if (vec.hybridMode == "regional_pmtu_1180") 1140 else 880
            if (totalLen > maxCap) {
                var pos = 0
                var cIdx = 0
                while (pos < totalLen) {
                    val jit = Random.nextInt(-40, 21)
                    val step = maxOf(360, minOf(maxCap, maxCap + jit))
                    val len = minOf(totalLen - pos, step)
                    sink.sendAll(payload, pos, len)
                    pos += len
                    cIdx++
                    if (pos < totalLen && cIdx % 4 == 0) Thread.sleep(1)
                }
            } else {
                sink.sendAll(payload, 0, totalLen)
            }
            return unlocked
        }

        // VEC-26: Zero-Copy Bulk Fast-Path unlock after initial 16KB
        if (vec.hybridMode == "fastpath_nic_offload_bypass") {
            if (!unlocked && (sessionTxBytes >= 16_384L || flightNo >= 4)) {
                sink.setSndBuf(TX_BULK_FASTPATH_BUF)
                unlocked = true
            }
            if (unlocked) {
                sink.sendAll(payload, 0, totalLen)
                return true
            }
        }

        // VEC-24: Token-Bucket CWND Pacing on first 48KB
        if (vec.hybridMode == "cwnd_token_bucket") {
            if (sessionTxBytes <= 49_152L && totalLen > 900) {
                var pos = 0
                var segCnt = 0
                while (pos < totalLen) {
                    val step = minOf(totalLen - pos, Random.nextInt(880, 1121))
                    sink.sendAll(payload, pos, step)
                    pos += step
                    segCnt++
                    if (pos < totalLen && segCnt % 3 == 0) Thread.sleep(1)
                }
                return unlocked
            }
        }

        var startOff = 0
        var remLen = totalLen
        if (vec.uplinkOobShield && flightNo == 2 && remLen > 64) {
            val splitPt = minOf(remLen / 2, maxOf(64, stride / 2))
            sink.sendAll(payload, 0, splitPt)
            sink.sendOobByte(Random.nextInt(0x41, 0x5B))
            startOff = splitPt
            remLen -= splitPt
        }

        val clamp = vec.uplinkMssClamp
        if (flightNo in 2..5 && remLen > 360 && sessionTxBytes <= 32_768L) {
            val baseStep = minOf(if (clamp > 0) clamp else 860, maxOf(280, stride * 2))
            var pos = startOff
            val endLimit = startOff + remLen
            var segIdx = 0
            while (pos < endLimit) {
                val jit = if (jitter > 0) {
                    val c = minOf(40, jitter)
                    Random.nextInt(-c, c + 1)
                } else 0
                val step = minOf(endLimit - pos, maxOf(200, minOf(1280, baseStep + jit)))
                sink.sendAll(payload, pos, step)
                pos += step
                segIdx++
                if (pos < endLimit && segIdx % 3 == 0) Thread.sleep(1)
            }
            return unlocked
        }

        if (remLen > 1420 && clamp > 0) {
            val maxSeg = maxOf(512, minOf(1380, clamp))
            var pos = startOff
            val endLimit = startOff + remLen
            var burst = 0
            while (pos < endLimit) {
                val chunk = minOf(endLimit - pos, maxOf(420, minOf(1380, maxSeg + Random.nextInt(-28, 29))))
                sink.sendAll(payload, pos, chunk)
                pos += chunk
                burst++
                if (pos < endLimit && burst % 8 == 0) Thread.sleep(1)
            }
        } else {
            sink.sendAll(payload, startOff, remLen)
        }
        return unlocked
    }

    private fun pipeRemoteToClient(remoteFd: Int, client: Socket) {
        val downBuf = bufferPool.acquire()
        try {
            val out = client.getOutputStream()
            while (running.get()) {
                val n = AlanRipDpiNative.nativeRecv(remoteFd, downBuf, 0, downBuf.size)
                if (n <= 0) break
                rxBytesTotal.addAndGet(n.toLong())
                out.write(downBuf, 0, n)
                out.flush()
            }
        } catch (_: Exception) {
        } finally {
            bufferPool.release(downBuf)
            runCatching { client.shutdownOutput() }
        }
    }
}

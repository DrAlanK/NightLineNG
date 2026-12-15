/*
 * Native Android OOB HTTP/1.1 + TLS Client & Cloudflare WARP/MASQUE Registration.
 * Mirrors oob.rs:
 *  - Android method order: disoob-byte0-ttl1 -> oob-insni+5-ttl1 -> oob-byte0-nottl ->
 *    disoob-byte0-ttl1-plain -> disoob-byte0-ttl1-andr -> disoob-byte0-ttl1-split
 *  - TTL=1 with strict getsockopt readback restoration verification
 *  - Android TLS variant order: TLS 1.2 (no ALPN) first, then TLS 1.3
 *  - Fresh Connection: close per request on Android
 *
 * Credit: https://github.com/Floxu1/UAC-SNI-Spoofer-Android
 */
package com.nightline.ng.oob

import com.nightline.ng.engines.api.LogBus
import com.nightline.ng.engines.api.NightLineBase64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class OobApiRequest(
    val method: String,
    val host: String,
    val path: String,
    val headers: List<Pair<String, String>>,
    val body: ByteArray? = null
)

data class OobApiResponse(
    val status: Int,
    val body: String,
    val route: String,
    val methodUsed: OobMethod
)

data class OobWarpAccount(
    val id: String,
    val accessToken: String,
    val wireGuardPrivateKey: String,
    val wireGuardPublicKey: String,
    val peerPublicKey: String,
    val ipv4: String,
    val ipv6: String,
    val endpointV4: String,
    val endpointV6: String,
    val reserved: List<Int>,
    val oobMethod: String,
    val route: String,
    val log: String
) {
    fun toWireGuardIni(name: String = "WARP (OOB)"): String = buildString {
        appendLine("[Interface]")
        appendLine("Name = $name")
        appendLine("PrivateKey = $wireGuardPrivateKey")
        val addrs = listOfNotNull(
            ipv4.ifBlank { null }?.let { if ('/' in it) it else "$it/32" },
            ipv6.ifBlank { null }?.let { if ('/' in it) it else "$it/128" }
        ).joinToString(", ")
        appendLine("Address = $addrs")
        appendLine("DNS = 1.1.1.1")
        appendLine("MTU = 1280")
        appendLine()
        appendLine("[Peer]")
        appendLine("PublicKey = $peerPublicKey")
        appendLine("Endpoint = $endpointV4")
        appendLine("AllowedIPs = 0.0.0.0/0, ::/0")
        appendLine("PersistentKeepalive = 25")
        if (reserved.size == 3) appendLine("Reserved = ${reserved.joinToString(",")}")
    }.trim()
}

data class OobMasqueAccount(
    val rawUsqueJson: String,
    val id: String,
    val endpointPubKey: String,
    val ipv4: String,
    val ipv6: String,
    val endpointV4: String,
    val endpointV6: String,
    val endpointH2V4: String,
    val endpointH2V6: String,
    val oobMethod: String,
    val log: String
)

private class OobFirstWriteSocket(
    private val fd: Int,
    private val ipLiteral: String,
    private val remotePort: Int,
    private val method: OobMethod,
    private val sniHost: String,
    private val logOut: StringBuilder
) : Socket() {

    private val isIpv6 = ipLiteral.contains(':')
    private val remoteAddr = InetAddress.getByName(ipLiteral)
    @Volatile private var closed = false
    @Volatile private var firstWriteDone = false
    @Volatile private var timeoutMs = 8000

    private fun note(msg: String) {
        logOut.append(msg).append('\n')
        LogBus.log("OOB", msg, "DEBUG")
    }

    override fun getInetAddress(): InetAddress = remoteAddr
    override fun getPort(): Int = remotePort
    override fun isConnected(): Boolean = !closed
    override fun isClosed(): Boolean = closed
    override fun getSoTimeout(): Int = timeoutMs
    override fun setSoTimeout(timeout: Int) {
        timeoutMs = timeout
        if (!closed) OobNative.nativeSetTimeouts(fd, timeout, timeout)
    }

    override fun getInputStream(): InputStream = object : InputStream() {
        private val single = ByteArray(1)
        override fun read(): Int = if (read(single, 0, 1) == 1) single[0].toInt() and 0xFF else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (closed) return -1
            val n = OobNative.nativeRecv(fd, b, off, len)
            if (n < 0) throw IOException("oob recv failed rc=$n (${OobNative.nativeLastError()})")
            return if (n == 0) -1 else n
        }
    }

    override fun getOutputStream(): OutputStream = object : OutputStream() {
        private val single = ByteArray(1)
        override fun write(b: Int) {
            single[0] = b.toByte()
            write(single, 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (closed) throw IOException("socket closed")
            if (len <= 0) return
            if (!firstWriteDone) {
                firstWriteDone = true
                val hello = b.copyOfRange(off, off + len)
                sendDesyncClientHello(hello)
            } else {
                val rc = OobNative.nativeSendAll(fd, b, off, len)
                if (rc < 0) throw IOException("oob send failed rc=$rc (${OobNative.nativeLastError()})")
            }
        }
    }

    private fun sendDesyncClientHello(hello: ByteArray) {
        if (hello.size < 2) throw IOException("oob: ClientHello too short (${hello.size})")
        val off = OobMethod.splitOffset(hello, method, sniHost)
        val savedTtl = OobNative.nativeGetTtl(fd, isIpv6)
        note("OOB ${method.wireName} start: hello=${hello.size}B off=$off saved_ttl=$savedTtl ttl1=${method.usesTtl1} peer=$ipLiteral:$remotePort")

        fun setTtl1Checked() {
            if (!OobNative.nativeSetTtl(fd, isIpv6, 1)) {
                throw IOException("oob: set TTL=1 failed (${OobNative.nativeLastError()})")
            }
            val got = OobNative.nativeGetTtl(fd, isIpv6)
            note("OOB ${method.wireName}: TTL=1 set (readback=$got)")
            if (got != 1) throw IOException("oob: TTL=1 readback mismatch (got $got)")
        }

        fun restoreTtlChecked() {
            if (!OobNative.nativeSetTtl(fd, isIpv6, savedTtl)) {
                throw IOException("oob: restore TTL=$savedTtl failed (${OobNative.nativeLastError()})")
            }
            val now = OobNative.nativeGetTtl(fd, isIpv6)
            note("OOB ${method.wireName}: TTL restored want=$savedTtl readback=$now")
            if (now != savedTtl) throw IOException("oob: TTL not restored (is $now, want $savedTtl)")
        }

        if (method.plainTtlDesync) {
            setTtl1Checked()
            try {
                if (OobNative.nativeSendAll(fd, hello, 0, 1) != 1) {
                    throw IOException("oob: plain byte0 send failed (${OobNative.nativeLastError()})")
                }
            } finally {
                restoreTtlChecked()
            }
            Thread.sleep(method.pauseMs())
            val rc = OobNative.nativeSendAll(fd, hello, 0, hello.size)
            if (rc != hello.size) throw IOException("oob: full hello send failed rc=$rc")
            return
        }

        if (method.usesTtl1) setTtl1Checked()
        var sendErr: IOException? = null
        try {
            if (off > 0) {
                val pRc = OobNative.nativeSendAll(fd, hello, 0, off)
                if (pRc != off) throw IOException("oob: prefix send failed rc=$pRc")
            }
            val uRc = OobNative.nativeSendOob(fd, hello, off)
            if (uRc != 1) throw IOException("oob: urgent byte failed rc=$uRc (${OobNative.nativeLastError()})")
            note("OOB ${method.wireName}: sent prefix=${off}B + urgent 1B")
            if (method.usesTtl1 && method.waitBeforeRestoreTtl) {
                Thread.sleep(method.pauseMs())
            }
        } catch (e: IOException) {
            sendErr = e
        } finally {
            if (method.usesTtl1) {
                val restoreErr = runCatching { restoreTtlChecked() }.exceptionOrNull()
                if (sendErr != null) throw sendErr
                if (restoreErr != null) throw IOException(restoreErr.message, restoreErr)
            } else if (sendErr != null) {
                throw sendErr
            }
        }

        val resume = if (method.splitAfterOob && off == 0) {
            if (OobNative.nativeSendAll(fd, hello, 0, 1) != 1) {
                throw IOException("oob: split byte0 send failed")
            }
            note("OOB ${method.wireName}: sent normal byte0 (split); resume=1")
            1
        } else {
            off
        }

        if (!method.waitBeforeRestoreTtl) {
            Thread.sleep(method.pauseMs())
        }
        val rem = hello.size - resume
        if (rem > 0) {
            val rc = OobNative.nativeSendAll(fd, hello, resume, rem)
            if (rc != rem) throw IOException("oob: remaining hello send failed rc=$rc")
        }
    }

    @Synchronized
    override fun close() {
        if (!closed) {
            closed = true
            OobNative.nativeClose(fd)
        }
    }
}

object OobWarpClient {

    private const val API_HOST = "api.cloudflareclient.com"
    private const val API_PREFIX = "/v0a4471"
    private const val CONNECT_TIMEOUT_MS = 8000
    private const val EXCHANGE_TIMEOUT_MS = 4500

    private data class Winner(val method: OobMethod, val variant: OobTlsVariant, val ip: String)
    private val lastWinner = AtomicReference<Winner?>(null)

    suspend fun fetch(request: OobApiRequest, logBuf: StringBuilder = StringBuilder()): Result<OobApiResponse> =
        withContext(Dispatchers.IO) {
            if (!OobNative.isAvailable()) {
                return@withContext Result.failure(IllegalStateException("libnightline_oob.so is not bundled."))
            }
            val edges = CloudflareApiEdges.API_EDGES.toMutableList()
            runCatching {
                InetAddress.getAllByName(request.host)
                    .filter { CloudflareApiEdges.isCloudflareIp(it) }
                    .mapNotNull { it.hostAddress?.substringBefore('%') }
                    .forEach { ip -> if (ip !in edges) edges.add(ip) }
            }

            fun note(msg: String) {
                logBuf.append(msg).append('\n')
                LogBus.log("OOB", msg)
            }

            lastWinner.get()?.let { w ->
                note("OOB: trying remembered winner ${w.method.wireName} / ${w.variant.label} via ${w.ip}")
                executeOne(w.ip, w.method, w.variant, request, logBuf).onSuccess { return@withContext Result.success(it) }
            }

            val failures = mutableListOf<String>()
            var skipTtl1Rest = false
            val variants = listOf(OobTlsVariant.OOB_TLS12, OobTlsVariant.MODERN_TLS13)

            for (method in OobMethod.ANDROID_ORDER) {
                if (skipTtl1Rest && method.usesTtl1) {
                    note("OOB android: skipping ${method.wireName} after nottl exchange hang")
                    continue
                }
                for (variant in variants) {
                    var handshakePassed = false
                    for (ip in edges) {
                        val res = executeOne(ip, method, variant, request, logBuf)
                        if (res.isSuccess) {
                            val ans = res.getOrThrow()
                            lastWinner.set(Winner(method, variant, ip))
                            note("OOB WON: ${method.wireName} / ${variant.label} via $ip -> HTTP ${ans.status}")
                            return@withContext Result.success(ans)
                        }
                        val errMsg = res.exceptionOrNull()?.message.orEmpty()
                        failures.add("${method.wireName}/${variant.label}@$ip: $errMsg")
                        if (errMsg.contains("exchange")) {
                            handshakePassed = true
                            if (method == OobMethod.OOB_BYTE0_NOTTL) {
                                skipTtl1Rest = true
                            }
                            break
                        }
                    }
                    if (!handshakePassed) break
                }
            }

            val summary = "All OOB methods failed (${failures.takeLast(4).joinToString("; ")})"
            LogBus.log("OOB", summary, "ERROR")
            Result.failure(IOException(summary))
        }

    private fun executeOne(
        ip: String,
        method: OobMethod,
        variant: OobTlsVariant,
        request: OobApiRequest,
        logBuf: StringBuilder
    ): Result<OobApiResponse> {
        val started = System.nanoTime()
        val fd = OobNative.nativeConnectIp(ip, 443, CONNECT_TIMEOUT_MS)
        if (fd < 0) {
            return Result.failure(IOException("connect $ip failed: ${OobNative.nativeLastError()}"))
        }
        val rawSocket = OobFirstWriteSocket(fd, ip, 443, method, request.host, logBuf)
        var tls: SSLSocket? = null
        return try {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = factory.createSocket(rawSocket, request.host, 443, true) as SSLSocket
            tls = ssl
            ssl.enabledProtocols = variant.protocols.filter { it in ssl.supportedProtocols }.toTypedArray()
            val params = ssl.sslParameters
            params.serverNames = listOf(SNIHostName(request.host))
            params.endpointIdentificationAlgorithm = "HTTPS"
            ssl.sslParameters = params
            ssl.soTimeout = CONNECT_TIMEOUT_MS
            ssl.startHandshake()
            val hsMs = (System.nanoTime() - started) / 1_000_000L
            LogBus.log("OOB", "Handshake OK: ${method.wireName}/${variant.label} @$ip in ${hsMs}ms", "DEBUG")

            ssl.soTimeout = EXCHANGE_TIMEOUT_MS
            val body = request.body ?: ByteArray(0)
            val head = renderHttp1Head(request, body.size)
            val out = ssl.outputStream
            out.write(head.toByteArray(Charsets.US_ASCII))
            if (body.isNotEmpty()) out.write(body)
            out.flush()

            val rawResp = readHttpResponse(ssl.inputStream)
            val parsed = parseHttpResponse(rawResp, "$ip / ${variant.label} / ${method.wireName}", method)
            Result.success(parsed)
        } catch (err: Exception) {
            val stage = if (tls?.session?.isValid == true) "exchange" else "handshake"
            Result.failure(IOException("$stage failed (${err.javaClass.simpleName}: ${err.message})"))
        } finally {
            runCatching { tls?.close() }
            runCatching { rawSocket.close() }
        }
    }

    internal fun renderHttp1Head(request: OobApiRequest, bodyLen: Int): String = buildString {
        append("${request.method} ${request.path} HTTP/1.1\r\n")
        append("Host: ${request.host}\r\n")
        val hasConn = request.headers.any { it.first.equals("Connection", ignoreCase = true) }
        for ((k, v) in request.headers) {
            append("$k: $v\r\n")
        }
        if (!hasConn) append("Connection: close\r\n")
        append("Content-Length: $bodyLen\r\n\r\n")
    }

    private fun readHttpResponse(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < 256 * 1024) {
            val n = try {
                input.read(buf)
            } catch (e: IOException) {
                if (out.size() > 0 && isHttpComplete(out.toByteArray())) break
                throw e
            }
            if (n < 0) break
            out.write(buf, 0, n)
            if (isHttpComplete(out.toByteArray())) break
        }
        return out.toByteArray()
    }

    internal fun isHttpComplete(raw: ByteArray): Boolean {
        val sep = findHeaderEnd(raw) ?: return false
        val headerText = String(raw, 0, sep, Charsets.ISO_8859_1).lowercase(Locale.US)
        for (line in headerText.split("\r\n").drop(1)) {
            if (line.startsWith("content-length:")) {
                val expected = line.substringAfter(':').trim().toIntOrNull() ?: return false
                return raw.size >= sep + 4 + expected
            }
        }
        if (headerText.contains("transfer-encoding: chunked")) {
            val bodyStr = String(raw, sep + 4, raw.size - sep - 4, Charsets.ISO_8859_1)
            return bodyStr.endsWith("0\r\n\r\n")
        }
        val status = headerText.substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull() ?: 0
        return status in 100..199 || status == 204 || status == 304
    }

    internal fun parseHttpResponse(raw: ByteArray, route: String, method: OobMethod): OobApiResponse {
        val sep = findHeaderEnd(raw) ?: throw IOException("exchange returned ${raw.size}B without HTTP headers")
        val headers = String(raw, 0, sep, Charsets.ISO_8859_1)
        val statusLine = headers.lineSequence().firstOrNull().orEmpty()
        val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
            ?: throw IOException("bad HTTP status line: $statusLine")
        var body = String(raw, sep + 4, raw.size - sep - 4, Charsets.UTF_8)
        if (headers.lowercase(Locale.US).contains("transfer-encoding: chunked")) {
            body = dechunk(body)
        }
        return OobApiResponse(status, body, route, method)
    }

    private fun findHeaderEnd(raw: ByteArray): Int? {
        for (i in 0..(raw.size - 4)) {
            if (raw[i] == '\r'.code.toByte() && raw[i + 1] == '\n'.code.toByte() &&
                raw[i + 2] == '\r'.code.toByte() && raw[i + 3] == '\n'.code.toByte()
            ) return i
        }
        return null
    }

    internal fun dechunk(input: String): String {
        val out = StringBuilder()
        var pos = 0
        while (pos < input.length) {
            val crlf = input.indexOf("\r\n", pos)
            if (crlf < 0) break
            val size = input.substring(pos, crlf).substringBefore(';').trim().toIntOrNull(16) ?: break
            if (size == 0) break
            val start = crlf + 2
            val end = minOf(input.length, start + size)
            out.append(input, start, end)
            pos = end + 2
        }
        return out.toString()
    }

    private fun isoNowUtc(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())

    private fun defaultHeaders(authToken: String? = null): List<Pair<String, String>> = buildList {
        add("CF-Client-Version" to "a-6.35-4471")
        add("User-Agent" to "WARP for Android")
        add("Content-Type" to "application/json; charset=UTF-8")
        add("Accept" to "application/json")
        if (!authToken.isNullOrBlank()) add("Authorization" to "Bearer $authToken")
    }

    suspend fun registerWarpWireGuard(): Result<OobWarpAccount> = withContext(Dispatchers.IO) {
        val logBuf = StringBuilder()
        val kp = X25519KeyGen.generateKeyPair()
        val payload = buildJsonObject {
            put("key", kp.publicKeyBase64)
            put("install_id", "")
            put("fcm_token", "")
            put("tos", isoNowUtc())
            put("type", "Android")
            put("model", "PC")
            put("locale", "en_US")
        }.toString().toByteArray(Charsets.UTF_8)

        val resp = fetch(
            OobApiRequest("POST", API_HOST, "$API_PREFIX/reg", defaultHeaders(), payload),
            logBuf
        ).getOrElse { return@withContext Result.failure(it) }

        if (resp.status !in 200..299) {
            return@withContext Result.failure(IOException("Cloudflare /reg returned HTTP ${resp.status}"))
        }
        val root = runCatching { Json.parseToJsonElement(resp.body) as JsonObject }.getOrNull()
            ?: return@withContext Result.failure(IOException("Cloudflare /reg returned non-JSON"))

        val id = root.str("id")
        val token = root.str("token")
        val cfg = root["config"] as? JsonObject
        val iface = cfg?.get("interface") as? JsonObject
        val addrs = iface?.get("addresses") as? JsonObject
        val peer = (cfg?.get("peers") as? JsonArray)?.firstOrNull() as? JsonObject
        val ep = peer?.get("endpoint") as? JsonObject
        val clientId = cfg?.str("client_id").orEmpty()
        val reserved = NightLineBase64.decode(clientId)?.take(3)?.map { it.toInt() and 0xFF }.orEmpty()

        val peerKey = peer?.str("public_key").orEmpty()
        val v4 = addrs?.str("v4").orEmpty()
        val v6 = addrs?.str("v6").orEmpty()
        val epV4 = ep?.str("v4").orEmpty().ifBlank { "162.159.192.1:2408" }
        val epV6 = ep?.str("v6").orEmpty()

        if (id.isBlank() || token.isBlank() || peerKey.isBlank() || v4.isBlank()) {
            return@withContext Result.failure(IOException("WARP registration JSON missing required fields"))
        }

        Result.success(
            OobWarpAccount(
                id = id,
                accessToken = token,
                wireGuardPrivateKey = kp.privateKeyBase64,
                wireGuardPublicKey = kp.publicKeyBase64,
                peerPublicKey = peerKey,
                ipv4 = v4,
                ipv6 = v6,
                endpointV4 = epV4,
                endpointV6 = epV6,
                reserved = reserved,
                oobMethod = resp.methodUsed.wireName,
                route = resp.route,
                log = LogBus.redact(logBuf.toString())
            )
        )
    }

    suspend fun registerMasqueAccount(): Result<OobMasqueAccount> = withContext(Dispatchers.IO) {
        val logBuf = StringBuilder()
        val warp = registerWarpWireGuard().getOrElse { return@withContext Result.failure(it) }
        logBuf.append(warp.log)

        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val ecPair = kpg.generateKeyPair()
        val ecPrivB64 = NightLineBase64.encode(ecPair.private.encoded)
        val ecPubB64 = NightLineBase64.encode(ecPair.public.encoded)

        val enrollBody = buildJsonObject {
            put("key", ecPubB64)
            put("key_type", "secp256r1")
            put("tunnel_type", "masque")
        }.toString().toByteArray(Charsets.UTF_8)

        val patchResp = fetch(
            OobApiRequest(
                "PATCH",
                API_HOST,
                "$API_PREFIX/reg/${warp.id}",
                defaultHeaders(warp.accessToken),
                enrollBody
            ),
            logBuf
        ).getOrElse { return@withContext Result.failure(it) }

        if (patchResp.status !in 200..299) {
            return@withContext Result.failure(IOException("Cloudflare MASQUE enroll returned HTTP ${patchResp.status}"))
        }
        val patchRoot = runCatching { Json.parseToJsonElement(patchResp.body) as JsonObject }.getOrNull()
        val cfg = patchRoot?.get("config") as? JsonObject
        val peer = (cfg?.get("peers") as? JsonArray)?.firstOrNull() as? JsonObject
        val ep = peer?.get("endpoint") as? JsonObject
        val epPubPem = peer?.str("public_key").orEmpty().ifBlank { warp.peerPublicKey }
        val epV4Host = ep?.str("v4").orEmpty().substringBefore(':').ifBlank { warp.endpointV4.substringBefore(':') }
        val epV6Host = ep?.str("v6").orEmpty().removePrefix("[").substringBefore("]").ifBlank { warp.endpointV6.removePrefix("[").substringBefore("]") }
        val h2V4 = epV4Host.ifBlank { "162.159.198.1" }
        val h2V6 = epV6Host.ifBlank { "2606:4700:103::1" }

        val usqueJson = buildJsonObject {
            put("private_key", ecPrivB64)
            put("endpoint_v4", epV4Host)
            put("endpoint_v6", epV6Host)
            put("endpoint_h2_v4", h2V4)
            put("endpoint_h2_v6", h2V6)
            put("endpoint_pub_key", epPubPem)
            put("license", "")
            put("id", warp.id)
            put("access_token", warp.accessToken)
            put("ipv4", warp.ipv4)
            put("ipv6", warp.ipv6)
        }.toString()

        Result.success(
            OobMasqueAccount(
                rawUsqueJson = usqueJson,
                id = warp.id,
                endpointPubKey = epPubPem,
                ipv4 = warp.ipv4,
                ipv6 = warp.ipv6,
                endpointV4 = epV4Host,
                endpointV6 = epV6Host,
                endpointH2V4 = h2V4,
                endpointH2V6 = h2V6,
                oobMethod = patchResp.methodUsed.wireName,
                log = LogBus.redact(logBuf.toString())
            )
        )
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.content?.trim().orEmpty()
}

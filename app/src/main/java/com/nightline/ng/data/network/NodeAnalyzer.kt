package com.nightline.ng.data.network

import com.nightline.ng.data.parser.UniversalConfigParser
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileKind
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Request
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Measurements only, no guessing: the country is the one already stored on the
 * profile (from an explicit lookup the user enabled) or "--", never a word in
 * the node name. Probes go to the user's own profile servers, the connectivity
 * URL the user configured, or endpoints the user typed; nothing here scans an
 * address range or tries other names.
 */
object NodeAnalyzer {

    const val MAX_USER_ENDPOINTS = 32

    data class EndpointCheckResult(
        val endpoint: String,
        val host: String,
        val port: Int,
        /** TCP connect time in ms, -1 when it did not connect. */
        val tcpMs: Int,
        val reachable: Boolean,
        val error: String? = null
    )

    fun detectCountryCode(profile: ProfileConfig): String {
        val stored = profile.countryCode?.trim()?.uppercase().orEmpty()
        return if (stored.length == 2 && stored.all { it in 'A'..'Z' }) stored else "--"
    }

    /** UDP-only or serverless (Tor/Aether) profiles: a TCP connect proves nothing. */
    fun isUdpOnly(profile: ProfileConfig): Boolean {
        if (profile.kind == ProfileKind.WIREGUARD || profile.kind == ProfileKind.MASQUE ||
            profile.kind == ProfileKind.AMNEZIAWG ||
            profile.kind == ProfileKind.PSIPHON || profile.kind == ProfileKind.TOR || profile.kind == ProfileKind.AETHER) return true
        val raw = profile.rawConfig.trim().lowercase()
        return raw.startsWith("hysteria2://") || raw.startsWith("hy2://") || raw.startsWith("tuic://")
    }

    /**
     * TCP connect time to the profile's own server: DNS resolved once and
     * separately, then two connects timed with a monotonic clock, best one
     * returned. -1 when the server is unknown, UDP-only, or neither connect
     * succeeded (Blueprint 3.4.4).
     */
    suspend fun measureTcpPing(profile: ProfileConfig, timeoutMs: Int = 2500): Int = withContext(Dispatchers.IO) {
        if (isUdpOnly(profile)) return@withContext -1
        val (host, port) = extractHostPort(profile) ?: return@withContext -1
        // Every resolved address, IPv4 first: a broken AAAA record listed
        // first must not report a healthy node unreachable. DNS is outside
        // the timed connects; the first address that answers gets a second
        // sample and the better one is the number.
        val addresses = runCatching { InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList())
            .distinctBy { it.hostAddress }.sortedBy { it.address.size }.take(4)
        for (address in addresses) {
            val first = tcpConnectMs(address, port, timeoutMs)
            if (first > 0) {
                val second = tcpConnectMs(address, port, timeoutMs)
                return@withContext if (second > 0) minOf(first, second) else first
            }
        }
        -1
    }

    /** Batch TCP ping with bounded concurrency; result keyed by profile id. */
    suspend fun measureTcpPings(
        profiles: List<ProfileConfig>,
        concurrency: Int = 8,
        timeoutMs: Int = 2500,
        onResult: (String, Int) -> Unit = { _, _ -> }
    ): Map<String, Int> = coroutineScope {
        val semaphore = Semaphore(concurrency.coerceIn(1, 16))
        val jobs: List<Deferred<Pair<String, Int>>> = profiles.map { profile ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val ms = measureTcpPing(profile, timeoutMs)
                    // Each result reaches the UI as it lands (ZedSecure), not at the end.
                    runCatching { onResult(profile.id, ms) }
                    profile.id to ms
                }
            }
        }
        jobs.awaitAll().toMap()
    }

    data class TcpMeasurement(val dnsMs: Long, val tcpMs: Int, val ip: String?)

    /**
     * DNS timed separately and every resolved address tried (at most four, two
     * connects each), so the number is a TCP time and the winning IP is known.
     * ZedSecure folds DNS into a wall-clock ping; the blueprint says not to copy
     * that. UDP-only profiles get no TCP probe at all.
     */
    suspend fun measureTcpDetailed(profile: ProfileConfig, timeoutMs: Int = 2500): TcpMeasurement =
        withContext(Dispatchers.IO) {
            if (isUdpOnly(profile)) return@withContext TcpMeasurement(0L, -1, null)
            val (host, port) = extractHostPort(profile) ?: return@withContext TcpMeasurement(0L, -1, null)
            val dnsStart = System.nanoTime()
            val addresses = runCatching { InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList())
                .distinctBy { it.hostAddress }.take(4)
            val dnsMs = (System.nanoTime() - dnsStart) / 1_000_000L
            var bestMs = -1
            var bestIp: String? = null
            for (address in addresses) {
                val ms = List(2) { tcpConnectMs(address, port, timeoutMs) }.filter { it > 0 }.minOrNull()
                if (ms != null && (bestMs < 0 || ms < bestMs)) {
                    bestMs = ms
                    bestIp = address.hostAddress
                }
            }
            TcpMeasurement(dnsMs, bestMs, bestIp)
        }

    /**
     * List order a user can explain: pinned, then fresh healthy nodes by delay
     * and recorded success rate, then untested, then failed. No hidden score.
     */
    fun sortByTestResults(profiles: List<ProfileConfig>): List<ProfileConfig> {
        fun category(p: ProfileConfig): Int = when {
            p.pinned -> 0
            (p.lastPingMs ?: 0) > 0 -> 1
            p.lastPingMs == null -> 2
            else -> 3
        }
        fun rate(p: ProfileConfig): Double {
            val total = p.successCount + p.failureCount
            return if (total <= 0) 0.5 else p.successCount.toDouble() / total.toDouble()
        }
        return profiles.sortedWith(
            compareBy<ProfileConfig> { category(it) }
                .thenBy { it.lastPingMs?.takeIf { ms -> ms > 0 } ?: Int.MAX_VALUE }
                .thenByDescending { rate(it) }
                .thenBy { it.name.lowercase() }
        )
    }

    data class RealDelayResult(val coldMs: Int, val warmMs: Int)

    /**
     * Two 204 requests on one client: cold (CONNECT+TLS+204) and warm (the
     * second). AetherST reports only the warm number and accepts 200; keeping
     * both apart, 204 only, is the blueprint correction.
     */
    suspend fun measureColdWarmRealDelay(
        socksPort: Int = 10808,
        url: String = "https://www.gstatic.com/generate_204",
        timeoutMs: Long = 6000
    ): RealDelayResult = withContext(Dispatchers.IO) {
        val target = url.trim()
        if (socksPort !in 1..65535 || !isHttpUrl(target)) return@withContext RealDelayResult(-1, -1)
        fun once(): Int = socks204Delay(socksPort, target, timeoutMs)
        val cold = once()
        RealDelayResult(cold, if (cold > 0) once() else -1)
    }

    // Online country is opt-in only: it sends an address to a third party.
    private val countryCache = mutableMapOf<String, Pair<Long, String?>>()

    data class ExitLocation(val address: String, val countryCode: String)

    // Port numbers are reused across sessions. Never key an exit cache by port.
    internal fun parseExit(text: String): ExitLocation? = runCatching {
        if (text.length > 16384) return null
        val root = Json.parseToJsonElement(text) as? JsonObject ?: return null
        fun field(key: String) = (root[key] as? JsonPrimitive)?.content?.trim().orEmpty()
        if (field("success") != "true") return null
        val ip = field("ip")
        val code = field("country_code").uppercase(java.util.Locale.ROOT)
        if (code.length != 2 || !code.all { it in 'A'..'Z' }) return null
        // Validate literal addresses only. Never resolve text supplied by the service.
        if (':' in ip) {
            if (ip.length > 45 || !ip.all { it in "0123456789abcdefABCDEF:." }) return null
            InetAddress.getByName(ip)
        } else {
            val parts = ip.split('.')
            if (parts.size != 4 || parts.any { p ->
                p.length !in 1..3 || !p.all { it in '0'..'9' } || p.toInt() > 255
            }) return null
        }
        ExitLocation(ip, code)
    }.getOrNull()

    /** Explicit, session-bound lookup. No direct fallback if SOCKS is unavailable. */
    suspend fun lookupExit(socksPort: Int, enabled: Boolean): ExitLocation? = withContext(Dispatchers.IO) {
        if (!enabled || socksPort !in 1024..65534) return@withContext null
        runCatching {
            val request = Request.Builder().url("https://ipwho.is/?fields=success,ip,country_code")
                .header("Cache-Control", "no-store").build()
            socksClient(socksPort, 6000).newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                parseExit(response.peekBody(16385L).string())
            }
        }.getOrNull()
    }

    /** Country of the server IP, which is not the exit country. Null unless [enabled]. */
    suspend fun lookupServerCountryCode(profile: ProfileConfig, enabled: Boolean): String? =
        withContext(Dispatchers.IO) {
            if (!enabled) return@withContext null
            val host = extractHostPort(profile)?.first ?: return@withContext null
            val ip = runCatching { InetAddress.getByName(host).hostAddress }.getOrNull()
                ?: return@withContext null
            countryLookup("server:$ip", "https://ipwho.is/$ip", plainClient(4000))
        }

    private suspend fun countryLookup(key: String, url: String, client: OkHttpClient): String? =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            synchronized(countryCache) {
                countryCache[key]?.let { (at, value) ->
                    val ttl = if (value == null) 10L * 60_000L else 24L * 3_600_000L
                    if (now - at < ttl) return@withContext value
                }
            }
            val value = runCatching {
                client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val root = Json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject
                    val code = (root?.get("country_code") as? JsonPrimitive)?.content?.trim()?.uppercase()
                    code?.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
                }
            }.getOrNull()
            synchronized(countryCache) { countryCache[key] = now to value }
            value
        }

    data class DohCheckResult(val url: String, val ms: Int, val ok: Boolean)

    /**
     * DoH endpoints the user listed (Alan/ZedSecure scan resolvers; here the
     * list is the user's, at most 16, HTTPS only, one RFC 8484 query each and
     * the answer must be a real DNS response, not just an HTTP 200).
     */
    suspend fun checkUserDohEndpoints(
        urls: List<String>,
        timeoutMs: Long = 4000
    ): List<DohCheckResult> = coroutineScope {
        val targets = urls.map { it.trim() }.distinct()
            .filter { it.startsWith("https://") && isHttpUrl(it) }.take(16)
        val semaphore = Semaphore(4)
        targets.map { url ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val start = System.nanoTime()
                    val ok = runCatching {
                        val body = dnsQueryExampleCom()
                            .toRequestBody("application/dns-message".toMediaType())
                        plainClient(timeoutMs).newCall(
                            Request.Builder().url(url)
                                .header("Accept", "application/dns-message").post(body).build()
                        ).execute().use { resp ->
                            val bytes = resp.body?.bytes() ?: ByteArray(0)
                            resp.isSuccessful && bytes.size >= 12 &&
                                bytes[0] == 0x12.toByte() && bytes[1] == 0x34.toByte() &&
                                (bytes[2].toInt() and 0x80) != 0 && (bytes[3].toInt() and 0x0F) == 0
                        }
                    }.getOrDefault(false)
                    DohCheckResult(url, if (ok) elapsedMs(start) else -1, ok)
                }
            }
        }.awaitAll()
    }

    private fun dnsQueryExampleCom(): ByteArray {
        val out = mutableListOf<Byte>()
        out += listOf(0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0).map { it.toByte() }
        for (label in listOf("example", "com")) {
            out += label.length.toByte()
            out += label.toByteArray(Charsets.US_ASCII).toList()
        }
        out += listOf(0, 0, 1, 0, 1).map { it.toByte() }
        return out.toByteArray()
    }

    /**
     * Capped download through the tunnel, bytes per second or -1. The URL is
     * the caller's choice and at most [maxBytes] are read, so a speed test
     * cannot quietly eat the user's data (Aether's micro-download, bounded).
     */
    suspend fun measureDownloadThroughSocks(
        socksPort: Int,
        url: String,
        maxBytes: Long = 1_000_000L,
        timeoutMs: Long = 15000
    ): Long = withContext(Dispatchers.IO) {
        if (socksPort !in 1..65535 || !isHttpUrl(url.trim())) return@withContext -1L
        val cap = maxBytes.coerceIn(1L, 10_000_000L)
        runCatching {
            val start = System.nanoTime()
            var total = 0L
            socksClient(socksPort, timeoutMs).newCall(Request.Builder().url(url.trim()).build())
                .execute().use { resp ->
                    if (!resp.isSuccessful) return@use -1L
                    resp.body?.byteStream()?.use { input ->
                        val buffer = ByteArray(32 * 1024)
                        while (total < cap) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                        }
                    }
                    val seconds = (System.nanoTime() - start) / 1_000_000_000.0
                    if (total == 0L || seconds <= 0.0) -1L else (total / seconds).toLong()
                }
        }.getOrDefault(-1L)
    }

    private fun isHttpUrl(text: String): Boolean = runCatching {
        val uri = URI(text)
        (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()
    }.getOrDefault(false)

    /** Shared base client so Dispatcher & ConnectionPool threads are reused instead of leaked per call. */
    private val sharedBaseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .cache(null)
            .build()
    }

    private fun plainClient(timeoutMs: Long): OkHttpClient = sharedBaseClient.newBuilder()
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(timeoutMs * 2, TimeUnit.MILLISECONDS)
        .build()

    private fun socksClient(socksPort: Int, timeoutMs: Long): OkHttpClient = sharedBaseClient.newBuilder()
        .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort)))
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(timeoutMs * 2, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .build()

    /**
     * Real delay through the running local SOCKS5 listener: one request to the
     * configured URL, redirects not followed, and only an exact 204 counts.
     * -1 for anything else, including an unusable URL (Blueprint 3.4.3).
     */
    suspend fun measureRealHttp204Delay(
        socksPort: Int = 10808,
        url: String = "https://www.gstatic.com/generate_204",
        timeoutMs: Long = 6000
    ): Int = withContext(Dispatchers.IO) {
        if (socksPort !in 1..65535 || !isHttpUrl(url.trim())) -1
        else socks204Delay(socksPort, url.trim(), timeoutMs)
    }

    /**
     * One HTTP(S) request over a hand-written SOCKS5 CONNECT whose address
     * type is the domain name, so the name is resolved inside the tunnel.
     * OkHttp over a SOCKS proxy resolves locally first; on a network whose
     * resolver is slow or poisoned that local lookup, not the node, was the
     * roughly three-second "ping". One overall deadline covers connect,
     * handshake and response, TLS keeps SNI and hostname verification, and
     * only an exact 204 counts. Core startup is never inside this number:
     * callers start the core and wait for its listener first.
     */
    private fun socks204Delay(socksPort: Int, url: String, timeoutMs: Long): Int = runCatching {
        val uri = URI(url)
        val host = uri.host ?: return -1
        val https = uri.scheme == "https"
        val port = if (uri.port > 0) uri.port else if (https) 443 else 80
        val hostBytes = host.toByteArray(Charsets.US_ASCII)
        if (hostBytes.isEmpty() || hostBytes.size > 255) return -1
        val deadline = System.nanoTime() + timeoutMs.coerceIn(500L, 30000L) * 1_000_000L
        fun remainingMs(): Int = ((deadline - System.nanoTime()) / 1_000_000L).toInt()
        val start = System.nanoTime()
        Socket().use { plain ->
            plain.tcpNoDelay = true
            plain.connect(InetSocketAddress("127.0.0.1", socksPort), remainingMs().coerceAtLeast(1))
            plain.soTimeout = remainingMs().coerceAtLeast(1)
            val out = plain.getOutputStream()
            val input = plain.getInputStream()
            fun readExact(n: Int): ByteArray {
                val bytes = ByteArray(n); var got = 0
                while (got < n) {
                    if (remainingMs() <= 0) error("deadline")
                    plain.soTimeout = remainingMs().coerceAtLeast(1)
                    val read = input.read(bytes, got, n - got)
                    if (read < 0) error("closed")
                    got += read
                }
                return bytes
            }
            out.write(byteArrayOf(5, 1, 0)); out.flush()
            val greeting = readExact(2)
            if (greeting[0].toInt() != 5 || greeting[1].toInt() != 0) return -1
            out.write(byteArrayOf(5, 1, 0, 3, hostBytes.size.toByte()))
            out.write(hostBytes)
            out.write(byteArrayOf((port shr 8).toByte(), port.toByte())); out.flush()
            val head = readExact(4)
            if (head[0].toInt() != 5 || head[1].toInt() != 0) return -1
            val bound = when (head[3].toInt()) {
                1 -> 4; 4 -> 16; 3 -> readExact(1)[0].toInt() and 0xFF; else -> return -1
            }
            readExact(bound + 2)
            val socket: Socket = if (!https) plain else {
                val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                    .createSocket(plain, host, port, true) as SSLSocket
                tls.sslParameters = tls.sslParameters.apply {
                    endpointIdentificationAlgorithm = "HTTPS"
                }
                tls.soTimeout = remainingMs().coerceAtLeast(1)
                tls.startHandshake()
                tls
            }
            val path = (uri.rawPath?.takeIf { it.isNotBlank() } ?: "/") +
                (uri.rawQuery?.let { "?$it" } ?: "")
            val hostHeader = if (host.contains(':')) "[$host]" else host
            socket.soTimeout = remainingMs().coerceAtLeast(1)
            socket.getOutputStream().apply {
                write(("GET $path HTTP/1.1\r\nHost: $hostHeader\r\n" +
                    "Cache-Control: no-cache\r\nConnection: close\r\n\r\n")
                    .toByteArray(Charsets.US_ASCII))
                flush()
            }
            val line = StringBuilder()
            val stream = socket.getInputStream()
            while (line.length < 256) {
                if (remainingMs() <= 0) return -1
                val b = stream.read()
                if (b < 0 || b == '\n'.code) break
                if (b != '\r'.code) line.append(b.toChar())
            }
            val code = line.toString().split(' ').getOrNull(1)?.toIntOrNull()
            if (code == 204) elapsedMs(start) else -1
        }
    }.getOrDefault(-1)

    /**
     * Checks endpoints the user listed themselves ("host:port" or
     * "[ipv6]:port"), at most [MAX_USER_ENDPOINTS] distinct entries, one TCP
     * connect each. CIDR blocks, wildcards and ranges are not host:port pairs
     * and are dropped, so this cannot be turned into a range scan.
     */
    suspend fun checkUserEndpoints(
        endpoints: List<String>,
        timeoutMs: Int = 2500,
        concurrency: Int = 4
    ): List<EndpointCheckResult> = coroutineScope {
        val parsed = endpoints.map { it.trim() }
            .filter { it.isNotEmpty() && !it.contains('*') }
            .mapNotNull { text -> UniversalConfigParser.splitHostPort(text)?.let { text to it } }
            .distinctBy { it.second }
            .take(MAX_USER_ENDPOINTS)
        val semaphore = Semaphore(concurrency.coerceIn(1, 8))
        parsed.map { (text, hostPort) ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val (host, port) = hostPort
                    val address = runCatching { InetAddress.getByName(host) }.getOrNull()
                    if (address == null) {
                        EndpointCheckResult(text, host, port, -1, false, "DNS")
                    } else {
                        val ms = tcpConnectMs(address, port, timeoutMs)
                        EndpointCheckResult(text, host, port, ms, ms > 0, if (ms > 0) null else "TCP")
                    }
                }
            }
        }.awaitAll()
    }

    private fun tcpConnectMs(address: InetAddress, port: Int, timeoutMs: Int): Int = runCatching {
        val startNs = System.nanoTime()
        Socket().use { socket ->
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(address, port), timeoutMs.coerceIn(200, 15000))
        }
        elapsedMs(startNs)
    }.getOrDefault(-1)

    private fun elapsedMs(startNs: Long): Int =
        ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)

    /** The profile's own server, or null when the config does not name one plainly. */
    fun extractHostPort(profile: ProfileConfig): Pair<String, Int>? {
        profile.masqueConfig?.let {
            return if (it.endpointHost.isNotBlank()) it.endpointHost to it.endpointPort else null
        }
        profile.wireGuard?.let { return UniversalConfigParser.splitHostPort(it.endpoint) }
        val raw = profile.rawConfig.trim()
        val lower = raw.lowercase()
        return when {
            lower.startsWith("vmess://") -> UniversalConfigParser.vmessFields(raw)?.let { fields ->
                val host = fields["add"].orEmpty()
                val port = fields["port"]?.toIntOrNull() ?: return@let null
                if (host.isBlank()) null else host to port
            }
            lower.startsWith("ss://") -> UniversalConfigParser.shadowsocksHostPort(raw)
            raw.startsWith("{") -> jsonHostPort(raw)
            else -> runCatching {
                val uri = URI(raw)
                val host = uri.host
                if (host.isNullOrBlank()) null else host to (if (uri.port > 0) uri.port else 443)
            }.getOrNull()
        }
    }

    /** First real outbound/endpoint of a stored Xray or sing-box document. */
    private fun jsonHostPort(raw: String): Pair<String, Int>? = runCatching {
        val root = Json.parseToJsonElement(raw) as? JsonObject ?: return null
        val entries = listOf("outbounds", "endpoints")
            .flatMap { (root[it] as? JsonArray)?.mapNotNull { e -> e as? JsonObject }.orEmpty() }
        for (entry in entries) {
            val type = ((entry["type"] ?: entry["protocol"]) as? JsonPrimitive)?.content?.lowercase().orEmpty()
            if (type in setOf("direct", "block", "freedom", "blackhole", "dns", "selector", "urltest")) continue
            val settings = entry["settings"] as? JsonObject
            val host = listOf(entry["server"], entry["address"], settings?.get("address"))
                .firstNotNullOfOrNull { (it as? JsonPrimitive)?.content?.trim()?.ifBlank { null } }
            val port = listOf(entry["server_port"], entry["port"], settings?.get("port"))
                .firstNotNullOfOrNull { (it as? JsonPrimitive)?.content?.toIntOrNull() }
            if (!host.isNullOrBlank() && port != null && port in 1..65535) return host to port
            val peer = (entry["peers"] as? JsonArray)?.firstOrNull() as? JsonObject
            val peerHost = (peer?.get("address") as? JsonPrimitive)?.content?.trim()
            val peerPort = (peer?.get("port") as? JsonPrimitive)?.content?.toIntOrNull()
            if (!peerHost.isNullOrBlank() && peerPort != null && peerPort in 1..65535) return peerHost to peerPort
        }
        null
    }.getOrNull()
}


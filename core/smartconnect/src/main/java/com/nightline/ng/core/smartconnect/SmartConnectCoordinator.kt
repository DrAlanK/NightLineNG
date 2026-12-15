package com.nightline.ng.core.smartconnect

import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import com.nightline.ng.engines.api.NightLineBase64
import kotlin.coroutines.coroutineContext

/**
 * Bounded smart check over the user's own profiles only (Blueprint Section 6).
 *
 * One run: a TCP connect to at
 * most [MAX_TCP_PROBES] profile servers (three at a time, UDP profiles skipped),
 * then a real tunnel test of at most [MAX_CANDIDATES] candidates, one after
 * another. No address range, no other server name and no third-party service is
 * ever tried, a 429 ends that destination for the run, and nothing is retried
 * in a loop. A second run cannot start while one is in flight, and cancelling
 * the calling coroutine cancels the run.
 *
 * Ranking before any probe covers every profile, from its recorded history
 * (success/failure counts, last ping, pin, recent failure). The score only
 * orders candidates: the recommendation is whichever candidate actually passed
 * the tunnel test, and if none did the state is Failed with the reason, never a
 * guess dressed up as a recommendation.
 */
class SmartConnectCoordinator {

    private val _state = MutableStateFlow<SmartState>(SmartState.Idle)
    val state: StateFlow<SmartState> = _state.asStateFlow()

    private val runMutex = Mutex()

    /**
     * [tunnelTester] starts a temporary core for one profile and measures a real
     * request inside it: it receives the profile and whether the fragment
     * variant is wanted, and returns the delay in ms, or -1 (or any non-positive
     * value) when the tunnel did not work. It must clean its core up in a finally
     * block, because each attempt is capped at [TUNNEL_TEST_TIMEOUT_MS] and the
     * whole run can be cancelled. The default tester measures nothing and always
     * returns -1, so a caller that does not supply one gets Failed, not a fake
     * recommendation.
     */
    suspend fun runBoundedCheck(
        profiles: List<ProfileConfig>,
        tunnelTester: suspend (ProfileConfig, Boolean) -> Int = { _, _ -> -1 }
    ) {
        if (!runMutex.tryLock()) return
        try {
            withContext(Dispatchers.IO) { run(profiles, tunnelTester) }
        } catch (cancelled: CancellationException) {
            _state.value = SmartState.Idle
            throw cancelled
        } finally {
            runMutex.unlock()
        }
    }

    private suspend fun run(
        profiles: List<ProfileConfig>,
        tunnelTester: suspend (ProfileConfig, Boolean) -> Int
    ) {
        // AmneziaWG has no SOCKS port to test; Tor/Aether have no bounded test.
        val profiles = profiles.filter {
            it.kind != ProfileKind.AMNEZIAWG &&
                it.kind != ProfileKind.TOR && it.kind != ProfileKind.AETHER
        }
        if (profiles.isEmpty()) {
            _state.value = SmartState.Failed(
                "No smart-testable profiles (AmneziaWG, Tor and Aether have no bounded SOCKS test here).", emptyList()
            )
            return
        }
        val probes = mutableListOf<ProbeResult>()
        _state.value = SmartState.Probing(probes.toList())

        // No public DNS or HTTPS pre-probe: on a filtered network it is slow,
        // its result changed no decision, and the real tunnel test below is
        // the only measurement that can recommend anything.
        // Every profile ranked on recorded history first, then a capped probe.
        val ranked = profiles.sortedWith(
            compareByDescending<ProfileConfig> { preScore(it) }
                .thenBy { it.lastPingMs?.takeIf { ping -> ping > 0 } ?: Int.MAX_VALUE }
                .thenBy { it.name.lowercase() }
        )
        val shortlist = ranked.take(MAX_TCP_PROBES)
        val tcpById: Map<String, Int?> = coroutineScope {
            val semaphore = Semaphore(MAX_CONCURRENCY)
            shortlist.map { profile ->
                async(Dispatchers.IO) { semaphore.withPermit { profile.id to tcpProbe(profile) } }
            }.awaitAll().toMap()
        }
        for (profile in shortlist) {
            val tcp = tcpById[profile.id]
            probes.add(
                ProbeResult(
                    ProbeKind.TCP,
                    when {
                        tcp == null -> ProbeStatus.SKIPPED
                        tcp > 0 -> ProbeStatus.OK
                        else -> ProbeStatus.FAIL
                    },
                    tcp?.takeIf { it > 0 }?.toLong(),
                    when {
                        tcp == null -> "tcp_skipped_${profile.id}"
                        tcp > 0 -> "tcp_ok_${profile.id}"
                        else -> "tcp_fail_${profile.id}"
                    }
                )
            )
        }
        _state.value = SmartState.Probing(probes.toList())
        coroutineContext.ensureActive()

        val candidates = shortlist.map { profile -> candidate(profile, tcpById[profile.id]) }
            .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.tcpMs ?: Int.MAX_VALUE })
            .take(MAX_CANDIDATES)
        if (candidates.isEmpty()) {
            _state.value = SmartState.Failed("No candidate could be built from your profiles.", probes.toList())
            return
        }

        // Real tunnel tests, sequentially, with fallback to the next candidate.
        // A slow pass is kept but the next candidate still gets its chance.
        val passed = mutableListOf<Candidate>()
        val failures = mutableListOf<String>()
        var tested = 0
        for (candidate in candidates) {
            coroutineContext.ensureActive()
            val profile = profiles.find { it.id == candidate.profileId } ?: continue
            tested++
            var delay = testTunnel(tunnelTester, profile, useFragment = false)
            var fragment = false
            if (delay <= 0 && fragmentEligible(profile)) {
                coroutineContext.ensureActive()
                delay = testTunnel(tunnelTester, profile, useFragment = true)
                fragment = delay > 0
            }
            if (delay > 0) {
                passed.add(
                    candidate.copy(
                        variant = if (fragment) "fragment" else "as-is",
                        experimental = fragment,
                        realDelayMs = delay,
                        reasons = candidate.reasons + "real delay ${delay}ms" +
                            if (fragment) listOf("fragment variant") else emptyList()
                    )
                )
                if (delay <= GOOD_DELAY_MS) break
            } else {
                failures.add("${candidate.profileName}: tunnel test failed")
            }
            _state.value = SmartState.Probing(probes.toList())
        }

        val best = passed.minByOrNull { it.realDelayMs ?: Int.MAX_VALUE }
        if (best == null) {
            _state.value = SmartState.Failed(
                "None of the $tested tested candidate(s) passed a real tunnel test. " +
                    failures.joinToString("; "),
                probes.toList()
            )
            return
        }
        val failedIds = candidates.map { it.profileId }.toSet() -
            passed.map { it.profileId }.toSet() -
            candidates.drop(tested).map { it.profileId }.toSet()
        val alternatives = (passed.filter { it.profileId != best.profileId } +
            candidates.filter { it.profileId != best.profileId && it.profileId !in failedIds && passed.none { p -> p.profileId == it.profileId } })
            .sortedBy { it.realDelayMs ?: Int.MAX_VALUE }
        _state.value = SmartState.Recommended(
            best = best,
            probes = probes.toList(),
            realDelayMs = best.realDelayMs,
            alternatives = alternatives
        )
    }

    fun reset() {
        _state.value = SmartState.Idle
    }

    // ------------------------------------------------------------------ pieces

    private suspend fun testTunnel(
        tunnelTester: suspend (ProfileConfig, Boolean) -> Int,
        profile: ProfileConfig,
        useFragment: Boolean
    ): Int = try {
        withTimeoutOrNull(TUNNEL_TEST_TIMEOUT_MS) { tunnelTester(profile, useFragment) } ?: -1
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        -1
    }

    private fun candidate(profile: ProfileConfig, tcpMs: Int?): Candidate {
        val rate = historyRate(profile)
        val total = profile.successCount + profile.failureCount
        val reasons = mutableListOf<String>()
        when {
            tcpMs == null -> reasons.add(if (isUdpOnly(profile)) "UDP, no TCP probe" else "server not probed")
            tcpMs > 0 -> reasons.add("TCP ${tcpMs}ms")
            else -> reasons.add("TCP unreachable")
        }
        reasons.add(
            if (total == 0) "no test history"
            else "history ${profile.successCount}/$total ok"
        )
        if (profile.pinned) reasons.add("pinned")
        if (recentFailure(profile)) reasons.add("failed recently")
        return Candidate(
            id = profile.id,
            profileId = profile.id,
            profileName = profile.name,
            engine = profile.preferredEngine,
            variant = "as-is",
            experimental = false,
            score = CandidateScorer.score(
                reachable = tcpMs?.let { it > 0 },
                // TLS is proven by the tunnel test; no separate handshake is made.
                tlsOk = null,
                historySuccessRate = rate,
                rttMs = (tcpMs?.takeIf { it > 0 } ?: profile.lastPingMs?.takeIf { it > 0 } ?: 600).toLong(),
                userPinned = profile.pinned,
                recentFailure = recentFailure(profile)
            ),
            reasons = reasons,
            tcpMs = tcpMs?.takeIf { it > 0 }
        )
    }

    private fun preScore(profile: ProfileConfig): Int = CandidateScorer.score(
        reachable = null,
        tlsOk = null,
        historySuccessRate = historyRate(profile),
        rttMs = (profile.lastPingMs?.takeIf { it > 0 } ?: 600).toLong(),
        userPinned = profile.pinned,
        recentFailure = recentFailure(profile)
    )

    /** Recorded outcomes only; an untested profile is neutral, not perfect. */
    private fun historyRate(profile: ProfileConfig): Double {
        val total = profile.successCount + profile.failureCount
        return if (total <= 0) 0.5 else profile.successCount.toDouble() / total.toDouble()
    }

    private fun recentFailure(profile: ProfileConfig): Boolean {
        val testedAt = profile.lastTestedMillis ?: return false
        return (profile.lastPingMs ?: 0) < 0 &&
            System.currentTimeMillis() - testedAt in 0..RECENT_FAILURE_MS
    }

    private fun isUdpOnly(profile: ProfileConfig): Boolean {
        if (profile.kind == ProfileKind.WIREGUARD || profile.kind == ProfileKind.MASQUE ||
            profile.kind == ProfileKind.AMNEZIAWG ||
            profile.kind == ProfileKind.TOR || profile.kind == ProfileKind.AETHER) return true
        val raw = profile.rawConfig.trim().lowercase()
        return raw.startsWith("hysteria2://") || raw.startsWith("hy2://") || raw.startsWith("tuic://")
    }

    /**
     * Fragment only where the compiler emits it: an Xray VLESS/Trojan/VMess
     * profile on a TCP transport carrying TLS or REALITY, never KCP/QUIC and
     * never security=none. Trojan without a security field is TLS.
     */
    private fun fragmentEligible(profile: ProfileConfig): Boolean {
        val raw = profile.rawConfig.trim()
        val lower = raw.lowercase()
        if (lower.startsWith("vmess://")) {
            val text = NightLineBase64.decode(raw.substringAfter("://").substringBefore('#').trim())
                ?.let { String(it, Charsets.UTF_8) } ?: return false
            fun field(k: String) = Regex("\"" + k + "\"\\s*:\\s*\"([^\"]*)\"")
                .find(text)?.groupValues?.get(1)?.lowercase().orEmpty()
            return field("tls") == "tls" && field("net") !in setOf("kcp", "quic")
        }
        if (!lower.startsWith("vless://") && !lower.startsWith("trojan://")) return false
        val query = runCatching { URI(raw).rawQuery.orEmpty() }.getOrDefault("")
            .split('&').mapNotNull { pair ->
                val i = pair.indexOf('=')
                if (i <= 0) null else pair.substring(0, i).lowercase() to pair.substring(i + 1).lowercase()
            }.toMap()
        if (query["type"] in setOf("kcp", "quic")) return false
        val security = query["security"] ?: if (lower.startsWith("trojan://")) "tls" else "none"
        return security == "tls" || security == "reality"
    }

    /** Connect time in ms, -1 when it did not connect, null when not probed. */
    private fun tcpProbe(profile: ProfileConfig): Int? {
        if (isUdpOnly(profile)) return null
        val (host, port) = extractHostPort(profile) ?: return null
        val addresses = runCatching { InetAddress.getAllByName(host).toList() }
            .getOrDefault(emptyList()).distinctBy { it.hostAddress }
            .sortedBy { it.address.size }.take(4)
        if (addresses.isEmpty()) return -1
        for (address in addresses) {
            val ms = runCatching {
                val start = System.nanoTime()
                Socket().use { socket ->
                    socket.tcpNoDelay = true
                    socket.connect(InetSocketAddress(address, port), TCP_TIMEOUT_MS)
                }
                elapsedMs(start).toInt().coerceAtLeast(1)
            }.getOrDefault(-1)
            if (ms > 0) return ms
        }
        return -1
    }

    private fun extractHostPort(profile: ProfileConfig): Pair<String, Int>? {
        profile.masqueConfig?.let { return if (it.endpointHost.isNotBlank()) it.endpointHost to it.endpointPort else null }
        profile.wireGuard?.let { return splitHostPort(it.endpoint) }
        val raw = profile.rawConfig.trim()
        if (raw.lowercase().startsWith("vmess://")) return vmessHostPort(raw)
        if (raw.lowercase().startsWith("ss://") && !raw.substringAfter("://").substringBefore('#').contains('@')) {
            val decoded = NightLineBase64.decode(
                raw.substringAfter("://").substringBefore('#').substringBefore('?')
            )?.let { String(it, Charsets.UTF_8) } ?: return null
            return splitHostPort(decoded.substringAfterLast('@', ""))
        }
        if (raw.startsWith("{")) return null // a stored document: the tunnel test decides
        return runCatching {
            val uri = URI(raw)
            val host = uri.host
            if (host.isNullOrBlank()) null else host to (if (uri.port > 0) uri.port else 443)
        }.getOrNull()
    }

    private fun vmessHostPort(raw: String): Pair<String, Int>? = runCatching {
        val body = raw.substringAfter("://").substringBefore('#').trim()
        val text = String(NightLineBase64.decode(body) ?: return null, Charsets.UTF_8)
        val host = Regex("\"add\"\\s*:\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1)
        val port = Regex("\"port\"\\s*:\\s*\"?(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
        if (host.isNullOrBlank() || port == null || port !in 1..65535) null else host to port
    }.getOrNull()

    private fun splitHostPort(text: String): Pair<String, Int>? {
        val value = text.trim()
        if (value.isEmpty() || value.contains('/')) return null
        if (value.startsWith("[")) {
            val close = value.indexOf(']')
            if (close <= 1 || close + 1 >= value.length || value[close + 1] != ':') return null
            val port = value.substring(close + 2).toIntOrNull() ?: return null
            return if (port in 1..65535) value.substring(1, close) to port else null
        }
        val colon = value.lastIndexOf(':')
        if (colon <= 0 || value.substring(0, colon).contains(':')) return null
        val port = value.substring(colon + 1).toIntOrNull() ?: return null
        return if (port in 1..65535) value.substring(0, colon) to port else null
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L

    private companion object {
        const val MAX_TCP_PROBES = 8
        const val MAX_CANDIDATES = 3
        const val MAX_CONCURRENCY = 3
        const val TCP_TIMEOUT_MS = 2500
        const val TUNNEL_TEST_TIMEOUT_MS = 12_000L
        const val GOOD_DELAY_MS = 800
        const val RECENT_FAILURE_MS = 30L * 60L * 1000L
    }
}

package com.nightline.ng.engines.manager

import android.content.Context
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.label
import com.nightline.ng.engines.api.LogBus
import com.nightline.ng.engines.api.ProfileKind
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.RuntimeOptions
import com.nightline.ng.alanripdpi.SocketProtector
import com.nightline.ng.engines.api.VpnEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns the live session: one main core, plus at most one chain hop.
 *
 * A chain is real and narrow. The chain profile runs first, as its own core on
 * its own loopback SOCKS port, and the main Xray outbound dials its server
 * through that port (Xray `streamSettings.sockopt.dialerProxy`, sing-box `detour`, Psiphon `UpstreamProxyURL`). So the chain
 * profile is the first hop and the main profile is the exit. Anything that
 * cannot be built that way — a MASQUE or WireGuard main profile, a raw JSON
 * main config that must not be rewritten, a raw JSON chain config whose
 * inbound port we do not control — fails with a clear message instead of
 * quietly connecting without the chain.
 */
class MultiCoreEngineManager(
    context: Context,
    private val socketProtector: SocketProtector? = null
) {

    private val appContext: Context = context.applicationContext

    private val psiphon = PsiphonEngineAdapter(appContext)
    private val adapters: Map<EngineType, VpnEngine> =
        listOf(EngineType.XRAY, EngineType.SINGBOX, EngineType.MASQUE, EngineType.TOR, EngineType.AETHER)
            .associateWith { type -> ProcessEngineAdapter(appContext, type, "main", socketProtector) } + (EngineType.PSIPHON to psiphon)

    val engines: Map<EngineType, VpnEngine> = adapters

    @Volatile private var activeEngine: VpnEngine? = null
    @Volatile private var chainEngine: VpnEngine? = null

    /**
     * Never throws but cancellation, and a failure leaves no half-started
     * main core or chain hop behind: the service turns the Result into the
     * session error and must not also have to guess what is still running.
     */
    suspend fun startSession(
        profile: ProfileConfig,
        options: RuntimeOptions,
        socksPort: Int = options.socksPort,
        chainProfile: ProfileConfig? = null
    ): Result<EngineType> = runCatching {
        startSessionInternal(profile, options, socksPort, chainProfile).also {
            if (it.isFailure) stopSession()
        }
    }.getOrElse { err ->
        if (err is CancellationException) {
            // The caller was stopped or superseded mid-start; whatever this
            // attempt opened is stopped before the cancellation travels on.
            withContext(NonCancellable) { stopSession() }
            throw err
        }
        LogBus.log(
            "EngineManager",
            "Session start failed (${err.javaClass.simpleName}: ${err.message})",
            "ERROR"
        )
        runCatching { stopSession() }
        Result.failure(err)
    }

    private suspend fun startSessionInternal(
        profile: ProfileConfig,
        options: RuntimeOptions,
        socksPort: Int,
        chainProfile: ProfileConfig?
    ): Result<EngineType> {
        stopSession()
        if (profile.kind == ProfileKind.AMNEZIAWG || profile.preferredEngine == EngineType.AMNEZIAWG) {
            return Result.failure(IllegalStateException(
                "AmneziaWG consumes the TUN fd in the VPN service; it has no SOCKS session here."
            ))
        }
        if (profile.chainProfileId != null && chainProfile?.id != profile.chainProfileId)
            return Result.failure(IllegalStateException("Requested chain hop is missing."))
        var chainPort: Int? = null
        if (chainProfile != null) {
            val problem = chainProblem(profile, chainProfile)
            if (problem != null) {
                LogBus.log("EngineManager", problem, "ERROR")
                return Result.failure(IllegalStateException(problem))
            }
            val hopPort = chainPortFor(socksPort)
            chainPort = hopPort
            val hop: VpnEngine = if (chainProfile.preferredEngine == EngineType.PSIPHON) {
                PsiphonEngineAdapter(appContext)
            } else {
                ProcessEngineAdapter(appContext, chainProfile.preferredEngine, "chain", socketProtector)
            }
            val hopOptions = options.copy(
                routingPreset = "ALL_PROXY",
                customDirect = "",
                customProxy = "",
                customBlock = "",
                socksPort = hopPort,
                chainProfileId = ""
            )
            chainEngine = hop
            val hopStart = if (hop is PsiphonEngineAdapter) {
                hop.startVia(chainProfile, hopPort, null, options.deepLogging)
            } else {
                hop.start(chainProfile, hopOptions, hopPort)
            }
            if (hopStart.isFailure) {
                return Result.failure(
                    IllegalStateException(
                        "Chain hop failed to start: ${hopStart.exceptionOrNull()?.message}"
                    )
                )
            }
            if (!hop.verifyLocalListener(hopPort)) {
                hop.stop()
                val err = IllegalStateException(
                    "Chain hop ${chainProfile.label} did not open its local SOCKS port."
                )
                LogBus.log("EngineManager", err.message!!, "ERROR")
                return Result.failure(err)
            }
            LogBus.log("EngineManager", "Chain hop up on 127.0.0.1:$chainPort (${chainProfile.label})")
        }

        val chosen = adapters[profile.preferredEngine] ?: return Result.failure(
            IllegalStateException("No SOCKS engine for ${profile.preferredEngine.displayName}.")
        )
        if ((chosen.type == EngineType.TOR || chosen.type == EngineType.AETHER || chosen.type == EngineType.PSIPHON) &&
            (options.routingPreset != "ALL_PROXY" || options.customDirect.isNotBlank() ||
                options.customProxy.isNotBlank() || options.customBlock.isNotBlank())
        ) {
            LogBus.log("EngineManager", "Routing preset and custom rules do not apply to ${chosen.type.displayName}; it decides its own routing.", "ERROR")
        }
        // Own the engine before starting. Cancellation during bootstrap must
        // stop the process even if it never reached the ready state.
        activeEngine = chosen
        val startResult = if (chosen is ProcessEngineAdapter) {
            chosen.start(profile, options, socksPort, chainPort)
        } else if (chosen is PsiphonEngineAdapter) {
            chosen.startVia(profile, socksPort, chainPort, options.deepLogging)
        } else {
            chosen.start(profile, options, socksPort)
        }
        if (startResult.isFailure) {
            stopChain()
            return Result.failure(startResult.exceptionOrNull()!!)
        }

        if (!chosen.verifyLocalListener(socksPort)) {
            chosen.stop()
            stopChain()
            val err = IllegalStateException(
                "Local data path verification failed for ${chosen.type.displayName}"
            )
            LogBus.log("EngineManager", err.message!!, "ERROR")
            return Result.failure(err)
        }
        return Result.success(chosen.type)
    }

    /** Legacy overload kept for existing callers. */
    suspend fun startSession(
        profile: ProfileConfig,
        routingPreset: String,
        socksPort: Int = 10808,
        enableFragment: Boolean = false
    ): Result<EngineType> = startSession(
        profile,
        RuntimeOptions(
            routingPreset = routingPreset,
            socksPort = socksPort,
            enableFragment = enableFragment
        ),
        socksPort
    )

    /**
     * Runs [profile] alone on [port], waits for its SOCKS listener, hands the
     * port to [probe] and always stops the test core again.
     *
     * Returns whatever [probe] returns, or -1 when the core could not be
     * started or never listened. The live session is not touched, so [port]
     * must be one the session is not using (nor port+1, Xray's HTTP inbound).
     * A raw Xray/sing-box JSON config is refused with -1: its inbound port is
     * whatever the user wrote, not [port], and probing it would measure
     * something else. A usque config is fine, its SOCKS port is a flag.
     */
    suspend fun testProfile(
        profile: ProfileConfig,
        options: RuntimeOptions,
        port: Int,
        probe: suspend (Int) -> Int
    ): Int {
        if (profile.preferredEngine == EngineType.PSIPHON) return -1
        if (profile.kind == ProfileKind.AMNEZIAWG ||
            profile.preferredEngine == EngineType.AMNEZIAWG ||
            profile.kind == ProfileKind.TOR || profile.kind == ProfileKind.AETHER ||
            profile.preferredEngine == EngineType.TOR ||
            profile.preferredEngine == EngineType.AETHER
        ) {
            LogBus.log(
                "EngineManager",
                "Delay test skipped for ${profile.name}: AmneziaWG has no SOCKS port, and Tor bootstrap / an Aether scan are not a delay probe.",
                "ERROR"
            )
            return -1
        }
        if (profile.rawConfig.trim().startsWith("{") &&
            profile.preferredEngine != EngineType.MASQUE &&
            profile.wireGuard == null
        ) {
            LogBus.log(
                "EngineManager",
                "Delay test skipped for ${profile.name}: a raw JSON config sets its own inbound port.",
                "ERROR"
            )
            return -1
        }
        if (port !in 1024..65534 || port in (options.socksPort - 1)..(options.socksPort + 1)) return -1
        val engine = ProcessEngineAdapter(appContext, profile.preferredEngine, "test-$port")
        return try {
            val testOptions = options.copy(socksPort = port, chainProfileId = "")
            val started = engine.start(profile, testOptions, port)
            if (started.isFailure) {
                LogBus.log(
                    "EngineManager",
                    "Delay test core failed for ${profile.name}: ${started.exceptionOrNull()?.message}",
                    "ERROR"
                )
                -1
            } else if (!engine.verifyLocalListener(port)) {
                -1
            } else {
                runCatching { probe(port) }.getOrElse { err ->
                    LogBus.log("EngineManager", "Delay probe failed: ${err.message}", "ERROR")
                    -1
                }
            }
        } finally {
            engine.stop()
        }
    }

    /**
     * Batch delay test: at most [concurrency] cores at once (3 by default, as
     * in the best pattern the blueprint read), each on its own port, results
     * reported through [onResult] as they land. A failure that came back in
     * under three seconds is retried once. Ports are [firstPort] + 2*index so
     * an Xray HTTP inbound on port+1 never collides.
     */
    suspend fun testProfiles(
        profiles: List<ProfileConfig>,
        options: RuntimeOptions,
        firstPort: Int = 10900,
        concurrency: Int = 3,
        probe: suspend (ProfileConfig, Int) -> Int,
        onResult: (ProfileConfig, Int) -> Unit = { _, _ -> }
    ): Map<String, Int> {
        val results = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val gate = Semaphore(concurrency.coerceIn(1, 16))
        coroutineScope {
            profiles.forEachIndexed { index, profile ->
                launch(Dispatchers.IO) {
                    gate.withPermit {
                        val port = firstPort + index * 2
                        val started = System.nanoTime()
                        var delayMs = testProfile(profile, options, port) { p -> probe(profile, p) }
                        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
                        if (delayMs < 0 && elapsedMs < 3000L) {
                            delayMs = testProfile(profile, options, port) { p -> probe(profile, p) }
                        }
                        results[profile.id] = delayMs
                        onResult(profile, delayMs)
                    }
                }
            }
        }
        return results
    }

    /** True while the main core (and the chain hop, when there is one) lives. */
    fun isSessionAlive(): Boolean {
        fun alive(engine: VpnEngine?): Boolean = when (engine) {
            is ProcessEngineAdapter -> engine.isProcessAlive()
            is PsiphonEngineAdapter -> engine.state.value == com.nightline.ng.engines.api.ConnectionState.CONNECTED
            else -> false
        }
        val mainAlive = alive(activeEngine)
        val hopAlive = chainEngine?.let { alive(it) } ?: true
        return mainAlive && hopAlive
    }

    suspend fun stopSession() {
        activeEngine?.stop()
        activeEngine = null
        stopChain()
    }

    fun stopSessionNow() {
        when (val engine = activeEngine) {
            is ProcessEngineAdapter -> engine.destroyProcessNow()
            is PsiphonEngineAdapter -> engine.stopNow()
        }
        activeEngine = null
        when (val hop = chainEngine) {
            is ProcessEngineAdapter -> hop.destroyProcessNow()
            is PsiphonEngineAdapter -> hop.stopNow()
        }
        chainEngine = null
    }

    private suspend fun stopChain() {
        chainEngine?.stop()
        chainEngine = null
    }

    /** Ten ports away, so Xray's HTTP inbound on port+1 is never in the way. */
    private fun chainPortFor(socksPort: Int): Int =
        if (socksPort <= 65520) socksPort + 10 else socksPort - 10

    private fun chainProblem(profile: ProfileConfig, chainProfile: ProfileConfig): String? {
        if (chainProfile.chainProfileId != null) return "Only one chain hop is supported."
        if (profile.preferredEngine == EngineType.PSIPHON && chainProfile.preferredEngine == EngineType.PSIPHON) {
            return "Cannot chain Psiphon through another Psiphon profile."
        }
        if (profile.id == chainProfile.id) {
            return "A profile cannot be its own chain hop."
        }
        if (profile.kind == ProfileKind.AMNEZIAWG || chainProfile.kind == ProfileKind.AMNEZIAWG ||
            profile.preferredEngine == EngineType.AMNEZIAWG ||
            chainProfile.preferredEngine == EngineType.AMNEZIAWG
        ) {
            return "AmneziaWG owns the TUN fd and cannot be a chain main profile or hop."
        }
        if (profile.kind == ProfileKind.TOR || profile.kind == ProfileKind.AETHER ||
            profile.preferredEngine == EngineType.TOR ||
            profile.preferredEngine == EngineType.AETHER
        ) {
            return "Tor and Aether have no verified upstream-proxy contract here, so neither " +
                "can be the main profile of a chain; either can be the hop."
        }
        if (profile.preferredEngine == EngineType.MASQUE) {
            return "usque has no upstream proxy flag in the source we verified, so MASQUE " +
                "cannot be the main profile of a chain; it can be the hop."
        }
        if (profile.wireGuard != null) {
            return "A WireGuard endpoint cannot be chained here; endpoint detour is not in the sing-box schema we verified."
        }
        if (profile.preferredEngine != EngineType.PSIPHON && profile.rawConfig.trim().startsWith("{")) {
            return "A chain cannot be added to a raw JSON config, which is used exactly as supplied."
        }
        if (chainProfile.rawConfig.trim().startsWith("{") &&
            chainProfile.preferredEngine != EngineType.MASQUE &&
            chainProfile.wireGuard == null
        ) {
            return "The chain hop cannot be a raw JSON config: its local SOCKS port is not ours to set."
        }
        return null
    }
}

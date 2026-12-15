package com.nightline.ng.engines.manager

import android.content.Context
import android.os.Build
import com.nightline.ng.engines.api.AetherConfig
import com.nightline.ng.engines.api.ConnectionState
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.LogBus
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileOptionRules
import com.nightline.ng.engines.api.RuntimeOptions
import com.nightline.ng.alanripdpi.AlanRipDpiNative
import com.nightline.ng.alanripdpi.AlanRipDpiRegistry
import com.nightline.ng.alanripdpi.FullDuplexMutatorBridge
import com.nightline.ng.alanripdpi.SocketProtector
import com.nightline.ng.engines.api.VpnEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Runs one bundled core as a child process exposing a loopback SOCKS5 port.
 *
 * [instanceTag] keeps parallel instances apart (the live session, a chain hop
 * and a delay test can all be the same core at once), because each one writes
 * its own config file.
 */
class ProcessEngineAdapter(
    private val context: Context,
    override val type: EngineType,
    private val instanceTag: String = "main",
    private val socketProtector: SocketProtector? = null
) : VpnEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private var activeProcess: Process? = null
    private var lastConfigFile: File? = null
    private var logPumpJob: Job? = null
    private var alanBridge: FullDuplexMutatorBridge? = null

    /** Tor bootstrapped / Aether serving, from the core's own output. Both
     *  bind their SOCKS port long before they can carry anything, so an open
     *  port is not readiness for either (QW-AI-Code/Aether AetherProcess.kt
     *  documents exactly that failure for Aether). */
    @Volatile
    private var coreReady = false

    @Volatile
    private var cachedVersion: String? = null

    private fun binaryFile(): File {
        val nativeBin = File(context.applicationInfo.nativeLibraryDir, type.binaryName)
        if (nativeBin.exists()) return nativeBin
        return File(context.filesDir, "cores/${type.binaryName}")
    }

    /**
     * Copies the bundled rule files out of assets, when the build put them
     * there: Xray geo data and the sing-box Iran .srs rule-sets. A file that
     * is not in the APK simply stays absent, and the compiler then says only
     * what it can say without it.
     */
    private companion object { val rulesLock = Any() }

    private fun ensureBundledRuleData(): File = synchronized(rulesLock) {
        val rulesDir = File(context.filesDir, "rules").apply { mkdirs() }
        listOf(
            "geoip.dat", "geosite.dat", "geosite-ir.srs", "geoip-ir.srs",
            "geosite-category-ads-all.srs", "geosite-malware.srs", "geosite-phishing.srs",
            "geosite-cryptominers.srs", "geoip-malware.srs", "geoip-phishing.srs"
        ).forEach { fileName ->
            val target = File(rulesDir, fileName)
            if (!target.exists() || target.length() == 0L) {
                runCatching {
                    context.assets.open("rules/$fileName").use { input ->
                        val temp = File.createTempFile("bundle-", ".tmp", rulesDir)
                        try {
                            temp.outputStream().use { output -> input.copyTo(output) }
                            if (target.length() == 0L) check(temp.length() > 0L && temp.renameTo(target))
                        } finally { temp.delete() }
                    }
                }
            }
        }
        return rulesDir
    }

    /** File presence only, and cheap enough for the UI. It proves no version. */
    override fun isBinaryInstalled(): Boolean = binaryFile().let { it.exists() && it.canExecute() }

    /**
     * The version the binary itself prints, run once and cached, with a short
     * timeout so a core that hangs cannot hang the caller. Blocking: call it
     * off the main thread.
     */
    override fun reportedVersion(): String {
        if (type == EngineType.AMNEZIAWG || type == EngineType.PSIPHON) {
            return "In-process library, not an executable (${type.binaryName})"
        }
        cachedVersion?.let { return it }
        val bin = binaryFile()
        if (!bin.exists()) return "Not bundled (${type.binaryName})"
        if (!bin.canExecute()) return "Bundled but not executable (${type.binaryName})"

        // Aether is never probed for a version: with no flags it prompts,
        // and no --version contract was verified at the pinned commit.
        if (type == EngineType.AETHER) return "Installed (Aether, QW-AI-Code e8f06f2, version not probed)"
        val args = if (type == EngineType.TOR) listOf("--version") else listOf("version")
        val line = runCatching { runForFirstLine(bin, args) }.getOrNull()
        val version = line?.takeIf { it.isNotBlank() }
            ?: "Installed (${type.displayName}, version not reported)"
        cachedVersion = version
        return version
    }

    private fun runForFirstLine(bin: File, args: List<String>): String? {
        val proc = ProcessBuilder(listOf(bin.absolutePath) + args)
            .redirectErrorStream(true)
            .start()
        var firstLine: String? = null
        val reader = Thread {
            runCatching {
                proc.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (type == EngineType.MASQUE && !line.startsWith("usque version:", true)) continue
                        if (firstLine == null && line.isNotBlank()) firstLine = line.trim()
                    }
                }
            }
        }
        reader.isDaemon = true
        reader.start()
        reader.join(2000L)
        if (isAlive(proc)) {
            runCatching { proc.destroy() }
            return null
        }
        // A non-zero exit means the flag is not one this core knows; its error
        // text is not a version.
        if (runCatching { proc.exitValue() }.getOrDefault(-1) != 0) return null
        return firstLine?.let { LogBus.redact(it) }
    }

    private fun isAlive(proc: Process): Boolean =
        runCatching { proc.exitValue(); false }.getOrDefault(true)

    /** Whether the core process this adapter started is still running. */
    fun isProcessAlive(): Boolean = activeProcess?.let { isAlive(it) } ?: false

    override suspend fun start(
        profile: ProfileConfig,
        options: RuntimeOptions,
        socksPort: Int
    ): Result<Unit> = start(profile, options, socksPort, chainSocksPort = null)

    /**
     * Never throws but cancellation: config writing, command building and
     * asset copying all sat outside the old runCatching, so an IOException
     * there escaped into the service instead of becoming the session error.
     */
    suspend fun start(
        profile: ProfileConfig,
        options: RuntimeOptions,
        socksPort: Int,
        chainSocksPort: Int?
    ): Result<Unit> = runCatching {
        startInternal(profile, options, socksPort, chainSocksPort)
    }.getOrElse { err ->
        if (err is CancellationException) throw err
        _state.value = ConnectionState.ERROR
        LogBus.log(
            type.displayName,
            "Start failed (${err.javaClass.simpleName}: ${err.message})",
            "ERROR"
        )
        Result.failure(err)
    }

    private suspend fun startInternal(
        profile: ProfileConfig,
        options: RuntimeOptions,
        socksPort: Int,
        chainSocksPort: Int?
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (type == EngineType.AMNEZIAWG || type == EngineType.PSIPHON) {
            _state.value = ConnectionState.ERROR
            return@withContext Result.failure(
                IllegalStateException("${type.displayName} is an in-process library and must never be executed as a process.")
            )
        }
        if (type == EngineType.AETHER && Build.VERSION.SDK_INT < 26) {
            _state.value = ConnectionState.ERROR
            val msg = "Aether needs Android 8 (API 26) or newer; this device is API ${Build.VERSION.SDK_INT}."
            LogBus.log(type.displayName, msg, "ERROR")
            return@withContext Result.failure(IllegalStateException(msg))
        }
        if (chainSocksPort != null && (type == EngineType.TOR || type == EngineType.AETHER)) {
            _state.value = ConnectionState.ERROR
            val msg = "${type.displayName} has no verified upstream-proxy contract here, so it cannot be the main profile of a chain; it can be the hop."
            LogBus.log(type.displayName, msg, "ERROR")
            return@withContext Result.failure(IllegalStateException(msg))
        }
        stop()
        coreReady = false
        _state.value = ConnectionState.CONNECTING
        val bin = binaryFile()
        if (!bin.exists()) {
            _state.value = ConnectionState.ERROR
            val msg = "Runtime binary ${type.binaryName} not found."
            LogBus.log(type.displayName, msg, "ERROR")
            return@withContext Result.failure(IllegalStateException(msg))
        }
        if (socksPort !in 1024..65534) {
            _state.value = ConnectionState.ERROR
            val msg = "Local SOCKS port $socksPort is out of range."
            LogBus.log(type.displayName, msg, "ERROR")
            return@withContext Result.failure(IllegalArgumentException(msg))
        }

        val rulesDir = if (type == EngineType.XRAY || type == EngineType.SINGBOX)
            ensureBundledRuleData() else context.filesDir
        val hasGeo = File(rulesDir, "geoip.dat").length() > 0L &&
            File(rulesDir, "geosite.dat").length() > 0L

        val safeTagEarly = instanceTag.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            .ifBlank { "main" }

        // Alan-RIP-Dpi VEC Bridge: STRICTLY V2Ray/Xray only (never WARP/WireGuard/MASQUE/Psiphon/Tor/Aether).
        var alanTargetOverride: Pair<String, Int>? = null
        if (options.enableAlanRipDpi && chainSocksPort == null) {
            if (type == EngineType.XRAY && AlanRipDpiRegistry.isV2RayVecEligible(profile)) {
                val target = ConfigCompiler.extractV2RayTargetHostPort(profile.rawConfig)
                if (target != null && AlanRipDpiNative.isAvailable()) {
                    val vec = AlanRipDpiRegistry.findVector(options.alanRipDpiVector)
                    val preferredBridgePort = if (socksPort <= 65500) socksPort + 20 else socksPort - 20
                    val bridge = FullDuplexMutatorBridge(socketProtector)
                    val boundPort = runCatching {
                        bridge.start(
                            preferredPort = preferredBridgePort,
                            targetHost = target.first,
                            targetPort = target.second,
                            vector = vec,
                            passthrough = vec.family == "DIRECT",
                            verbose = options.deepLogging || options.logLevel == "debug"
                        )
                    }.getOrElse { err ->
                        LogBus.log("Alan-RIP-Dpi", "Bridge start failed, continuing direct Xray: ${err.message}", "WARN")
                        0
                    }
                    if (boundPort > 0) {
                        alanBridge = bridge
                        alanTargetOverride = "127.0.0.1" to boundPort
                    }
                } else {
                    LogBus.log("Alan-RIP-Dpi", "Native libalan_rip_dpi.so unavailable or target unresolved; falling back to direct Xray.", "WARN")
                }
            } else {
                LogBus.log(
                    "Alan-RIP-Dpi",
                    "VEC bypassed for ${type.displayName}/${profile.kind} (strictly V2Ray/Xray only).",
                    "DEBUG"
                )
            }
        }

        val compiledConfig = runCatching {
            when (type) {
                EngineType.TOR -> torrc(profile, socksPort, safeTagEarly)
                EngineType.AETHER -> {
                    validatedAether(profile)
                    ""
                }
                else -> ConfigCompiler.compile(
                    profile = profile,
                    engine = type,
                    routingPreset = options.routingPreset,
                    socksPort = socksPort,
                    hasGeoData = hasGeo,
                    enableFragment = options.enableFragment,
                    options = options,
                    rulesDir = rulesDir.absolutePath,
                    chainSocksPort = chainSocksPort,
                    overrideTarget = alanTargetOverride
                )
            }
        }.getOrElse { err ->
            alanBridge?.stop()
            alanBridge = null
            _state.value = ConnectionState.ERROR
            LogBus.log(type.displayName, "Config compile error: ${err.message}", "ERROR")
            return@withContext Result.failure(err)
        }

        // Private app storage: for MASQUE this file is the account secret.
        val safeTag = instanceTag.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            .ifBlank { "main" }
        val configFile = File(context.filesDir, "runtime_${type.name.lowercase()}_$safeTag.json")
        configFile.writeText(compiledConfig)
        lastConfigFile = configFile

        val command = when (type) {
            EngineType.XRAY, EngineType.SINGBOX ->
                listOf(bin.absolutePath, "run", "-c", configFile.absolutePath)
            EngineType.MASQUE -> usqueCommand(bin, configFile, profile, options, socksPort)
            EngineType.TOR -> listOf(bin.absolutePath, "-f", configFile.absolutePath)
            EngineType.AETHER -> aetherCommand(bin, profile, options, socksPort)
            // Unreachable: start() refuses the in-process library above.
            EngineType.AMNEZIAWG, EngineType.PSIPHON ->
                error("${type.displayName} must never be executed")
        }

        return@withContext runCatching {
            LogBus.log(
                type.displayName,
                "Launching ${bin.name} [$safeTag] (port=$socksPort, preset=${options.routingPreset}" +
                    ", frag=${options.enableFragment}, alanVec=${if (alanTargetOverride != null) options.alanRipDpiVector else "off"}" +
                    ", chain=${chainSocksPort ?: "none"}, logLevel=${options.logLevel}, GOMEMLIMIT=96MiB, GOGC=50)"
            )
            // Aether keeps its WARP identity (aether*.toml, private key
            // included) in its working directory; give it a persistent
            // app-private one of its own, never the shared filesDir root.
            val workDir = if (type == EngineType.AETHER) {
                File(context.filesDir, "aether").apply { mkdirs() }
            } else context.filesDir
            val pb = ProcessBuilder(command)
                .directory(workDir)
                .redirectErrorStream(true)
            if (type == EngineType.AETHER) {
                pb.environment()["HOME"] = workDir.absolutePath
                pb.environment()["TMPDIR"] = workDir.absolutePath
                // The engine links the NDK C++ runtime shipped beside it; an
                // executable (unlike a dlopen'ed library) only finds it here.
                pb.environment()["LD_LIBRARY_PATH"] = context.applicationInfo.nativeLibraryDir
                pb.environment()["AETHER_MASQUE_HTTP2"] =
                    if (profile.aether?.http2 == true) "1" else "0"
            }
            pb.environment()["XRAY_LOCATION_ASSET"] = rulesDir.absolutePath
            pb.environment()["GOMAXPROCS"] = "2"
            pb.environment()["GOGC"] = "50"
            pb.environment()["GOMEMLIMIT"] = "96MiB"

            val proc = pb.start()
            activeProcess = proc

            logPumpJob = scope.launch {
                runCatching {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (type == EngineType.TOR && line.contains("Bootstrapped 100%")) coreReady = true
                            if (type == EngineType.AETHER && line.contains("socks5 server listening")) coreReady = true
                            if (line.isNotBlank()) {
                                val low = line.lowercase()
                                val lvl = when {
                                    "error" in low || "fatal" in low || "panic" in low || "failed" in low -> "ERROR"
                                    "warn" in low -> "WARN"
                                    "debug" in low -> "DEBUG"
                                    else -> "INFO"
                                }
                                LogBus.log(type.displayName, line, lvl)
                            }
                        }
                    }
                }
                // The stream ending is the core ending. Its exit code belongs
                // in the persistent log now, not only in a watchdog line up
                // to two seconds later -- and a core that died during start
                // is explained by its own last lines above this one.
                if (!isAlive(proc)) {
                    LogBus.log(
                        type.displayName,
                        "Process exited with code ${runCatching { proc.exitValue() }.getOrNull()}.",
                        "ERROR"
                    )
                }
            }
            _state.value = ConnectionState.VERIFYING_DATAPATH
        }.onFailure { err ->
            _state.value = ConnectionState.ERROR
            LogBus.log(type.displayName, "Launch failed: ${err.message}", "ERROR")
        }
    }

    /**
     * usque socks, with the flags its own source defines: loopback bind (its
     * default is 0.0.0.0), connect port, keepalive, MTU, --http2 for the H2
     * transport, -6 only when IPv6 is on, and an SNI only when one is set.
     * The endpoint itself comes from the registered config, not from a flag.
     */
    private fun usqueCommand(
        bin: File,
        configFile: File,
        profile: ProfileConfig,
        options: RuntimeOptions,
        socksPort: Int
    ): List<String> {
        val masque = profile.masqueConfig
        val mtu = (masque?.mtu?.takeIf { it > 0 } ?: options.mtu).coerceIn(576, 1500)
        val connectPort = (masque?.connectPort?.takeIf { it > 0 } ?: 443).coerceIn(1, 65535)
        val keepalive = (masque?.keepaliveSeconds?.takeIf { it > 0 } ?: 30).coerceIn(1, 600)
        val command = mutableListOf(
            bin.absolutePath, "-c", configFile.absolutePath,
            "socks",
            "-b", "127.0.0.1",
            "-p", socksPort.toString(),
            "-P", connectPort.toString(),
            "-k", "${keepalive}s",
            "-m", mtu.toString(),
            "-r", "1s",
            "--udp-timeout", "60s"
        )
        if (masque?.transport?.uppercase() == "H2") command.add("--http2")
        if (options.enableIpv6 || masque?.enableIpv6 == true) command.add("-6")
        masque?.sni?.takeIf { it.isNotBlank() }?.let { command.addAll(listOf("-s", it.trim())) }
        return command
    }

    /**
     * torrc for the bundled libtor.so: loopback SOCKS only, persistent data
     * directory (consensus and guards survive restarts), no control port, no
     * bridges (no pluggable transport is bundled). Tor carries TCP only;
     * DNS in VPN mode is hev's mapdns, and UDP simply does not go through Tor.
     */
    private fun torrc(profile: ProfileConfig, socksPort: Int, tag: String): String {
        val dataDir = File(context.filesDir, "tor-$tag").apply { mkdirs() }
        val lines = mutableListOf(
            "SocksPort 127.0.0.1:$socksPort",
            "DataDirectory ${dataDir.absolutePath}",
            "ClientOnly 1",
            "AvoidDiskWrites 0",
            "Log notice stdout"
        )
        // geoip/geoip6 ride in the tor-android AAR when CI found them there.
        listOf("geoip" to "GeoIPFile", "geoip6" to "GeoIPv6File").forEach { (name, key) ->
            val target = File(dataDir, name)
            if (!target.exists() || target.length() == 0L) {
                runCatching {
                    context.assets.open("tor/$name").use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            if (target.length() > 0L) lines.add("$key ${target.absolutePath}")
        }
        val country = profile.tor?.exitCountry?.trim()?.lowercase().orEmpty()
        if (country.isNotEmpty()) {
            require(country.length == 2 && country.all { it in 'a'..'z' }) {
                "Tor exit country must be two letters."
            }
            require(File(dataDir, "geoip").length() > 0L) {
                "Tor exit country needs the geoip file, which is not in this build."
            }
            lines.add("ExitNodes {$country}")
            lines.add("StrictNodes 1")
        }
        return lines.joinToString("\n") + "\n"
    }

    /** Stored Aether options re-checked; a missing block is the old defaults. */
    private fun validatedAether(profile: ProfileConfig): AetherConfig =
        ProfileOptionRules.normalizedAether(profile.aether ?: AetherConfig())
            ?: throw IllegalArgumentException(
                "Stored Aether options are not valid (protocol, IP version, manual endpoint, " +
                    "ECH or a seconds value). Create the profile again in Settings."
            )

    /**
     * Only flags read in QW-AI-Code/Aether Profile.kt at the pinned commit.
     * One manual --peer endpoint replaces the scan-mode flag, so a pinned
     * endpoint is never also a scan; no range, CIDR or list can reach here
     * (ProfileOptionRules). Zero seconds omits that flag and leaves the
     * engine's own value. Fragment size/delay are not passed: their value
     * format at the pinned commit was not verified. The command itself is
     * never logged, because --peer and --ech carry user values.
     */
    private fun aetherCommand(
        bin: File,
        profile: ProfileConfig,
        options: RuntimeOptions,
        socksPort: Int
    ): List<String> {
        val cfg = validatedAether(profile)
        val command = mutableListOf(bin.absolutePath, "--bind", "127.0.0.1:$socksPort")
        command.add(
            when (cfg.protocol) {
                "WG", "WIREGUARD" -> "--wg"
                "GOOL" -> "--gool"
                "GOOL_CLASSIC" -> "--gool-classic"
                "MIM" -> "--mim"
                else -> "--masque"
            }
        )
        if (cfg.manualEndpoint.isNotEmpty()) {
            command.addAll(listOf("--peer", cfg.manualEndpoint))
        } else {
            command.add(
                when (cfg.scanMode) {
                    "TURBO" -> "--turbo"
                    "THOROUGH" -> "--thorough"
                    "STEALTH" -> "--stealth"
                    "IRONCLAD" -> "--ironclad"
                    else -> "--balanced"
                }
            )
        }
        command.add(
            when (cfg.ipVersion) {
                "IPV4" -> "-4"
                "IPV6" -> "-6"
                "DUAL" -> "--dual"
                // AUTO is what a profile stored before this field did.
                else -> if (options.enableIpv6) "--dual" else "-4"
            }
        )
        command.add(if (cfg.quickReconnect) "--quick-reconnect" else "--no-quick-reconnect")
        cfg.noize.lowercase().takeIf { it in setOf("light", "firewall", "balanced", "gfw", "aggressive") }
            ?.let { command.addAll(listOf("--noize", it)) }
        if (cfg.fragment) command.add("--fragment")
        when (cfg.echMode) {
            "AUTO" -> command.addAll(listOf("--ech", "auto"))
            "CONFIG" -> command.addAll(listOf("--ech", cfg.echConfig))
            else -> Unit
        }
        if (cfg.keepaliveSeconds > 0) {
            command.addAll(listOf("--keepalive", cfg.keepaliveSeconds.toString()))
        }
        if (cfg.validateSeconds > 0) {
            command.addAll(listOf("--validate-secs", cfg.validateSeconds.toString()))
        }
        if (cfg.reconnectSeconds > 0) {
            command.addAll(listOf("--reconnect-secs", cfg.reconnectSeconds.toString()))
        }
        if (cfg.noProfileRetry) command.add("--no-profile-retry")
        options.dnsServer.trim().takeIf { it.matches(Regex("[0-9a-fA-F.:]+")) }
            ?.let { command.addAll(listOf("--dns", it)) }
        // Shape only: never the endpoint, the ECH config or the command line.
        LogBus.log(
            "Aether",
            "Options protocol=${cfg.protocol}" +
                ", endpoint=${if (cfg.manualEndpoint.isEmpty()) "scan:${cfg.scanMode}" else "manual"}" +
                ", ip=${cfg.ipVersion}, quickReconnect=${cfg.quickReconnect}" +
                ", noize=${cfg.noize}, fragment=${cfg.fragment}, ech=${cfg.echMode}" +
                ", keepalive=${cfg.keepaliveSeconds}, validate=${cfg.validateSeconds}" +
                ", reconnect=${cfg.reconnectSeconds}, noProfileRetry=${cfg.noProfileRetry}"
        )
        return command
    }

    override suspend fun verifyLocalListener(socksPort: Int): Boolean = withContext(Dispatchers.IO) {
        val proc = activeProcess ?: return@withContext false
        // Tor bootstrap and an Aether endpoint scan take minutes, not the
        // six seconds a local Xray listener needs.
        val attempts = if (type == EngineType.TOR || type == EngineType.AETHER) 900 else 15
        repeat(attempts) {
            if (!isAlive(proc)) {
                LogBus.log(
                    type.displayName,
                    "Process exited with code ${runCatching { proc.exitValue() }.getOrNull()} before ready.",
                    "ERROR"
                )
                _state.value = ConnectionState.ERROR
                return@withContext false
            }
            val reachable = localSocksReady(socksPort)

            if (reachable && (coreReady || (type != EngineType.TOR && type != EngineType.AETHER))) {
                _state.value = ConnectionState.CONNECTED
                LogBus.log(type.displayName, "Verified local SOCKS5 listener on 127.0.0.1:$socksPort")
                return@withContext true
            }
            delay(400L)
        }
        LogBus.log(type.displayName, "Timed out waiting for 127.0.0.1:$socksPort", "ERROR")
        _state.value = ConnectionState.ERROR
        false
    }

    // NonCancellable: a cancelled start still has a process and a config
    // file that can be an account secret; both must go, every time.
    override suspend fun stop() = withContext(NonCancellable + Dispatchers.IO) {
        val proc = activeProcess
        activeProcess = null
        if (proc != null) {
            _state.value = ConnectionState.STOPPING
            runCatching { proc.destroy() }
            var waited = 0
            while (isAlive(proc) && waited < 1000) {
                delay(50L)
                waited += 50
            }
            if (isAlive(proc)) {
                // destroyForcibly is API 26+; below that destroy() is all there is.
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) proc.destroyForcibly()
                    else proc.destroy()
                }
                var forced = 0
                while (isAlive(proc) && forced < 500) {
                    delay(50L)
                    forced += 50
                }
                if (isAlive(proc)) {
                    LogBus.log(type.displayName, "Core process did not exit after kill.", "ERROR")
                }
            }
        }
        runCatching { alanBridge?.stop() }
        alanBridge = null
        logPumpJob?.cancel()
        logPumpJob = null
        runCatching { lastConfigFile?.delete() }
        lastConfigFile = null
        _state.value = ConnectionState.DISCONNECTED
    }

    /**
     * Synchronous best-effort destroy for Service.onDestroy, where no
     * coroutine can be trusted to run again. destroy() is SIGTERM, which
     * Xray (main/run.go) and sing-box (cmd/sing-box/cmd_run.go) both handle
     * as a clean shutdown at the pinned SHAs; the normal stop() above waits
     * and escalates, this one cannot.
     */
    fun destroyProcessNow() {
        val proc = activeProcess
        activeProcess = null
        if (proc != null) runCatching { proc.destroy() }
        runCatching { alanBridge?.stop() }
        alanBridge = null
        logPumpJob?.cancel()
        logPumpJob = null
        runCatching { lastConfigFile?.delete() }
        lastConfigFile = null
        _state.value = ConnectionState.DISCONNECTED
    }
}

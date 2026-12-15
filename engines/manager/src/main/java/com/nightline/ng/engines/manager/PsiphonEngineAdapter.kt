package com.nightline.ng.engines.manager

import android.content.Context
import android.content.SharedPreferences
import ca.psiphon.PsiphonTunnel
import com.nightline.ng.engines.api.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.security.MessageDigest

/** Only public two-letter region codes are retained. Never persist raw notices. */
object PsiphonRegions {
    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("exit-regions", Context.MODE_PRIVATE)
    fun read(context: Context, id: String) =
        PsiphonSettings.availableRegions(prefs(context).getStringSet(id, emptySet()).orEmpty())
    internal fun remember(context: Context, id: String, codes: List<String>) {
        prefs(context).edit().putStringSet(id, PsiphonSettings.availableRegions(codes).toSet()).apply()
    }
}

/**
 * In-process Psiphon 2.0.44 core adapter with deep diagnostic logging and
 * full bidirectional chain support (as exit OR as first hop).
 */
internal class PsiphonEngineAdapter(private val context: Context) : VpnEngine {
    override val type = EngineType.PSIPHON
    private val status = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val state = status.asStateFlow()
    @Volatile private var tunnel: PsiphonTunnel? = null
    @Volatile private var host: Host? = null

    override fun isBinaryInstalled() = File(context.applicationInfo.nativeLibraryDir, type.binaryName).isFile
    override fun reportedVersion() = if (isBinaryInstalled()) "Psiphon Tunnel Core 2.0.44" else "Missing libgojni.so"

    private inner class Host(val config: String, val profileId: String) : PsiphonTunnel.HostService {
        @Volatile var listening = 0
        override fun getContext(): Context = context
        override fun getPsiphonConfig(): String = config

        override fun onListeningSocksProxyPort(port: Int) {
            listening = port
            LogBus.log("Psiphon", "Local SOCKS5 listening on 127.0.0.1:$port")
        }

        override fun onAvailableEgressRegions(regions: List<String>) {
            if (host === this) {
                PsiphonRegions.remember(context, profileId, regions)
                LogBus.log("Psiphon", "Available egress regions (${regions.size}): ${regions.joinToString(",")}")
            }
        }

        override fun onClientRegion(region: String) {
            if (host === this) LogBus.log("Psiphon", "Detected client region: $region")
        }

        override fun onDiagnosticMessage(message: String) {
            if (host === this && message.isNotBlank()) {
                val low = message.lowercase()
                val lvl = when {
                    "error" in low || "fail" in low -> "WARN"
                    else -> "DEBUG"
                }
                LogBus.log("Psiphon", message, lvl)
            }
        }

        override fun onUpstreamProxyError(message: String) {
            if (host === this) LogBus.log("Psiphon", "Upstream chain proxy error: $message", "ERROR")
        }

        private fun update(value: ConnectionState) {
            if (host === this) status.value = value
        }

        override fun onConnected() {
            LogBus.log("Psiphon", "Tunnel CONNECTED (socksPort=$listening)")
            update(ConnectionState.CONNECTED)
        }

        override fun onConnecting() {
            LogBus.log("Psiphon", "Connecting to Psiphon network...")
            update(ConnectionState.CONNECTING)
        }

        override fun onExiting() {
            LogBus.log("Psiphon", "Core exiting.", "WARN")
            update(ConnectionState.ERROR)
        }

        override fun onSocksProxyPortInUse(port: Int) {
            LogBus.log("Psiphon", "Local SOCKS5 port $port is already in use.", "ERROR")
            update(ConnectionState.ERROR)
        }
    }

    override suspend fun start(profile: ProfileConfig, options: RuntimeOptions, socksPort: Int): Result<Unit> =
        startVia(profile, socksPort, null, options.deepLogging)

    suspend fun startVia(
        profile: ProfileConfig,
        socksPort: Int,
        upstream: Int?,
        diagnostics: Boolean = true
    ): Result<Unit> = withContext(Dispatchers.IO) {
        stop()
        val settings = PsiphonSettings.parse(profile.rawConfig)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid Psiphon configuration."))
        val key = MessageDigest.getInstance("SHA-256").digest(profile.rawConfig.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val root = File(context.noBackupFilesDir, "psiphon/$key")
        check(root.isDirectory || root.mkdirs()) { "Could not prepare Psiphon storage." }
        LogBus.log(
            "Psiphon",
            "Starting Psiphon 2.0.44 (port=$socksPort, upstream=${upstream ?: "direct"}, " +
                "region=${profile.psiphonRegion ?: settings.defaultRegion.ifBlank { "AUTO" }}, diagnostics=$diagnostics)"
        )
        val callbacks = Host(
            settings.runtimeJson(socksPort, root.absolutePath, upstream, profile.psiphonRegion, diagnostics),
            profile.id
        )
        host = callbacks
        status.value = ConnectionState.CONNECTING
        try {
            val instance = PsiphonTunnel.newPsiphonTunnel(callbacks)
            tunnel = instance
            instance.setVpnMode(false)
            instance.startTunneling(settings.entries)
            Result.success(Unit)
        } catch (err: Throwable) {
            stopNow()
            if (err is CancellationException) throw err
            LogBus.log("Psiphon", "Startup exception: ${err.javaClass.simpleName}: ${err.message}", "ERROR")
            Result.failure(IllegalStateException("Psiphon startup failed. Check the supplied configuration."))
        }
    }

    override suspend fun verifyLocalListener(socksPort: Int): Boolean = withContext(Dispatchers.IO) {
        withTimeoutOrNull(90_000L) {
            while (host != null && status.value != ConnectionState.ERROR) {
                if (status.value == ConnectionState.CONNECTED && host?.listening == socksPort &&
                    localSocksReady(socksPort)
                ) {
                    LogBus.log("Psiphon", "Verified local SOCKS5 listener on 127.0.0.1:$socksPort")
                    return@withTimeoutOrNull true
                }
                delay(250L)
            }
            false
        } ?: false
    }

    @Synchronized
    fun stopNow() {
        host = null
        val old = tunnel
        tunnel = null
        runCatching { old?.stop() }
        status.value = ConnectionState.DISCONNECTED
    }

    override suspend fun stop() = withContext(NonCancellable + Dispatchers.IO) { stopNow() }
}

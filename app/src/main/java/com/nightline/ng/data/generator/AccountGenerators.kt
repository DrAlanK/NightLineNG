package com.nightline.ng.data.generator

import android.content.Context
import com.nightline.ng.engines.api.LogBus
import com.nightline.ng.engines.api.MasqueConfig
import com.nightline.ng.oob.OobNative
import com.nightline.ng.oob.OobWarpAccount
import com.nightline.ng.oob.OobWarpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.UUID
import kotlin.coroutines.coroutineContext

data class MasqueRegistration(
    val rawConfig: String,
    val metadata: MasqueConfig,
    val configPath: String,
    val log: String,
    val oobMethod: String = ""
)

/**
 * Account key generators using the native :oob library (credit:
 * https://github.com/Floxu1/UAC-SNI-Spoofer-Android) for Cloudflare WARP
 * WireGuard & MASQUE key registration, with libusque.so fallback.
 */
object AccountGenerators {

    private const val REGISTER_TIMEOUT_MS = 60_000L

    /**
     * Registers a Cloudflare WARP WireGuard key over the native OOB route
     * (TTL=1 + MSG_OOB ClientHello desync).
     */
    suspend fun generateWarpWireGuardAccount(): Result<OobWarpAccount> = withContext(Dispatchers.IO) {
        LogBus.log("WARP-OOB", "Starting WARP WireGuard key registration via native :oob library")
        OobWarpClient.registerWarpWireGuard().onSuccess { acc ->
            LogBus.log("WARP-OOB", "WARP key obtained via ${acc.oobMethod} (${acc.route}), endpoint=${acc.endpointV4}")
        }.onFailure { err ->
            LogBus.log("WARP-OOB", "WARP OOB registration failed: ${err.message}", "ERROR")
        }
    }

    /**
     * Registers a MASQUE account. Tries native :oob first (works on filtered
     * networks where api.cloudflareclient.com SNI is blocked), then falls back
     * to bundled libusque.so register -a.
     */
    suspend fun generateMasqueAccount(
        context: Context,
        transport: String = "H3",
        sni: String = "",
        connectPort: Int = 443
    ): Result<MasqueRegistration> = withContext(Dispatchers.IO) {
        val normalizedTransport = transport.trim().uppercase()
        if (normalizedTransport != "H3" && normalizedTransport != "H2") {
            return@withContext Result.failure(IllegalArgumentException("MASQUE transport must be H3 or H2."))
        }
        if (connectPort !in 1..65535) {
            return@withContext Result.failure(IllegalArgumentException("MASQUE connect port out of range."))
        }

        val combinedLog = StringBuilder()

        // 1. Primary: Native :oob library (disoob-byte0-ttl1 / oob-insni+5-ttl1 / ...)
        if (OobNative.isAvailable()) {
            LogBus.log("MASQUE-Gen", "Trying native OOB key route (UAC-SNI-Spoofer-Android)...")
            val oobResult = OobWarpClient.registerMasqueAccount()
            if (oobResult.isSuccess) {
                val acc = oobResult.getOrThrow()
                LogBus.log("MASQUE-Gen", "MASQUE key registered via OOB method=${acc.oobMethod}, ep=${acc.endpointV4}")
                return@withContext Result.success(
                    MasqueRegistration(
                        rawConfig = acc.rawUsqueJson,
                        metadata = MasqueConfig(
                            endpointPublicKey = acc.endpointPubKey,
                            tunnelIpv4 = acc.ipv4,
                            tunnelIpv6 = acc.ipv6,
                            endpointHost = acc.endpointV4,
                            endpointPort = connectPort,
                            transport = normalizedTransport,
                            sni = sni.trim(),
                            mtu = 1280,
                            endpointIpv6 = acc.endpointV6,
                            endpointH2Ipv4 = acc.endpointH2V4,
                            endpointH2Ipv6 = acc.endpointH2V6,
                            connectPort = connectPort,
                            keepaliveSeconds = 30,
                            enableIpv6 = false
                        ),
                        configPath = "",
                        log = "OOB (${acc.oobMethod}) succeeded\n${acc.log}",
                        oobMethod = acc.oobMethod
                    )
                )
            } else {
                val errText = oobResult.exceptionOrNull()?.message.orEmpty()
                combinedLog.append("OOB route failed: ").append(errText).append("\nFalling back to libusque.so...\n")
                LogBus.log("MASQUE-Gen", "OOB route failed ($errText); falling back to libusque.so", "WARN")
            }
        }

        // 2. Fallback: bundled libusque.so register -a
        val usqueBin = File(context.applicationInfo.nativeLibraryDir, "libusque.so")
        if (!usqueBin.exists()) {
            return@withContext Result.failure(
                IllegalStateException("${combinedLog}libusque.so not bundled.")
            )
        }

        val accountDir = File(File(context.filesDir, "usque"), UUID.randomUUID().toString())
        if (!accountDir.mkdirs() && !accountDir.isDirectory) {
            return@withContext Result.failure(IllegalStateException("Could not create the MASQUE account directory."))
        }
        val configFile = File(accountDir, "config.json")
        LogBus.log("MASQUE-Gen", "Running libusque.so -c <app-private>/config.json register -a")

        var process: Process? = null
        try {
            val started = ProcessBuilder(usqueBin.absolutePath, "-c", configFile.absolutePath, "register", "-a")
                .directory(accountDir)
                .redirectErrorStream(true)
                .start()
            process = started
            val output = StringBuffer()
            val reader = Thread {
                runCatching {
                    started.inputStream.bufferedReader().forEachLine { line -> output.append(line).append('\n') }
                }
            }.apply { isDaemon = true; start() }

            val exitCode = awaitExit(started, REGISTER_TIMEOUT_MS)
            if (exitCode == null) {
                started.destroy()
                reader.join(500)
                val log = combinedLog.toString() + redact(output.toString(), emptyList())
                LogBus.log("MASQUE-Gen", "register timed out after ${REGISTER_TIMEOUT_MS / 1000}s\n$log", "ERROR")
                accountDir.deleteRecursively()
                return@withContext Result.failure(
                    IllegalStateException("usque register timed out after ${REGISTER_TIMEOUT_MS / 1000}s.\n$log")
                )
            }
            reader.join(2000)

            val raw = if (configFile.isFile) configFile.readText() else ""
            val root = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            val secrets = listOf("private_key", "access_token", "id", "endpoint_pub_key")
                .mapNotNull { root?.string(it)?.ifBlank { null } }
            val log = combinedLog.toString() + redact(output.toString(), secrets)
            if (log.isNotBlank()) LogBus.log("MASQUE-Gen", log.trimEnd())

            if (exitCode != 0 || root == null) {
                accountDir.deleteRecursively()
                return@withContext Result.failure(
                    IllegalStateException("usque register failed (exit=$exitCode).\n$log")
                )
            }

            val required = mutableListOf("private_key", "endpoint_pub_key", "ipv4", "endpoint_v4", "id", "access_token")
            if (normalizedTransport == "H2") required.add("endpoint_h2_v4")
            val missing = required.filter { root.string(it).isNullOrBlank() }
            if (missing.isNotEmpty()) {
                accountDir.deleteRecursively()
                return@withContext Result.failure(
                    IllegalStateException("usque config is missing ${missing.joinToString(", ")}.\n$log")
                )
            }

            Result.success(
                MasqueRegistration(
                    rawConfig = raw,
                    metadata = MasqueConfig(
                        endpointPublicKey = root.string("endpoint_pub_key").orEmpty(),
                        tunnelIpv4 = root.string("ipv4").orEmpty(),
                        tunnelIpv6 = root.string("ipv6").orEmpty(),
                        endpointHost = root.string("endpoint_v4").orEmpty(),
                        endpointPort = connectPort,
                        transport = normalizedTransport,
                        sni = sni.trim(),
                        mtu = 1280,
                        endpointIpv6 = root.string("endpoint_v6").orEmpty(),
                        endpointH2Ipv4 = root.string("endpoint_h2_v4").orEmpty(),
                        endpointH2Ipv6 = root.string("endpoint_h2_v6").orEmpty(),
                        connectPort = connectPort,
                        keepaliveSeconds = 30,
                        enableIpv6 = false
                    ),
                    configPath = configFile.absolutePath,
                    log = log
                )
            )
        } catch (cancelled: CancellationException) {
            process?.destroy()
            accountDir.deleteRecursively()
            throw cancelled
        } catch (error: Exception) {
            process?.destroy()
            accountDir.deleteRecursively()
            val message = combinedLog.toString() + redact(error.message ?: error.javaClass.simpleName, emptyList())
            LogBus.log("MASQUE-Gen", "Failed: $message", "ERROR")
            Result.failure(IllegalStateException(message))
        }
    }

    private suspend fun awaitExit(process: Process, timeoutMs: Long): Int? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            try {
                return process.exitValue()
            } catch (_: IllegalThreadStateException) {
                if (System.currentTimeMillis() >= deadline) return null
                coroutineContext.ensureActive()
                delay(100)
            }
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.content

    private fun redact(text: String, secrets: List<String>): String {
        var clean = text
        for (secret in secrets) {
            if (secret.isNotBlank()) clean = clean.replace(secret, "***")
        }
        clean = clean.replace(Regex("(?s)-----BEGIN[^-]*-----.*?-----END[^-]*-----"), "***")
        clean = clean.replace(Regex("[A-Za-z0-9+/=_-]{40,}"), "***")
        return LogBus.redact(clean)
    }
}

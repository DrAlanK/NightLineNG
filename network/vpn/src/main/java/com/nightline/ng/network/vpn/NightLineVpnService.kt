package com.nightline.ng.network.vpn

import com.nightline.ng.engines.api.label
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats as AndroidTrafficStats
import android.net.VpnService
import com.nightline.ng.alanripdpi.SocketProtector
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.nightline.ng.engines.api.ConnectionState
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.LogBus
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileKind
import com.nightline.ng.engines.api.RuntimeOptions
import com.nightline.ng.engines.api.TrafficStats
import com.nightline.ng.engines.manager.AmneziaWgUapi
import com.nightline.ng.engines.manager.MultiCoreEngineManager
import hev.htproxy.TProxyService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger

/**
 * The one session service, and the only owner of session state.
 *
 * Two modes, never mixed in state, notification or log ([sessionMode]
 * says which, every stage line names it):
 *  - VPN: core on a loopback SOCKS port, then the Android TUN, then the
 *    bridge (hev by default, tun2socks only when picked) -- or AmneziaWG
 *    direct on the TUN fd, with no core and no bridge.
 *  - PROXY_ONLY: the core and its loopback ports only. No TUN, no routes,
 *    no VPN consent; apps not pointed at the port are not proxied.
 *
 * Order is deliberate and the opposite of v2rayNG's: there Xray is
 * in-process and the TUN comes first; here the core is a child process, so
 * its listener is verified BEFORE a TUN exists and a dead core can never
 * blackhole the device. Our own package is outside the TUN in every
 * per-app mode (disallowed, or absent from the allowed list), and the core
 * is a child with our UID, so the core's own sockets need no protect() and
 * no underlying-network callback: they dial the default network directly,
 * before and after a network change. AmneziaWG sockets are protect()ed
 * anyway, as Amnezia's GoBackend does. See docs/research-tunnel.md.
 *
 * Concurrency contract, the part 1.0.0 got wrong by omission:
 *  - Every start, stop and failure is one job under [sessionMutex], off the
 *    main thread. onStartCommand only posts the foreground notification,
 *    captures the request and queues it.
 *  - Every request carries a generation. A newer start or a stop cancels
 *    the connecting job and makes older generations stale; a stale job
 *    cleans up what it opened and never touches state, the notification
 *    or stopSelf.
 *  - Cancellation is honoured between stages and inside every wait; the
 *    blocking native calls themselves are not cancellable, so the stage
 *    after one re-checks the generation before anything is called up.
 *  - No stage throws out of the service. Expected refusals are
 *    [SessionFailure]; anything else, including Errors from a missing or
 *    misdeclared native library, is logged with its stack and becomes the
 *    session error. A native crash below Kotlin cannot be caught, which
 *    is why a stage line is logged (and on disk) BEFORE each native call.
 */
abstract class NightLineVpnService : VpnService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()
    private val generation = AtomicInteger(0)
    private lateinit var engineManager: MultiCoreEngineManager

    // Session resources. Only touched under sessionMutex, except the
    // synchronous teardown in onDestroy, which runs when no job can be
    // trusted to run again.
    private var tunInterface: ParcelFileDescriptor? = null
    private var hevRunning = false
    private var hevLogOffset = 0L
    private var tun2SocksRunning = false
    private var awgHandle: Int? = null
    private var awgHandshakeLogged = false

    private var connectJob: Job? = null
    private var trafficJob: Job? = null
    private var watchdogJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var cachedContentPending: PendingIntent? = null
    private var cachedStopPending: PendingIntent? = null

    /** An expected, user-visible refusal; the message is the session error. */
    private class SessionFailure(message: String) : Exception(message)

    protected data class StartRequest(
        val profile: ProfileConfig,
        val options: RuntimeOptions,
        val chain: ProfileConfig?
    )

    companion object {
        const val ACTION_START = "com.nightline.ng.action.START_VPN"
        const val ACTION_STOP = "com.nightline.ng.action.STOP_VPN"
        const val EXTRA_ID = "profile_id"
        const val EXTRA_PROXY = "proxy_only"
        const val EXTRA_FRAGMENT = "extra_fragment"
        private val _runningProfile = MutableStateFlow<ProfileConfig?>(null)
        val runningProfile = _runningProfile.asStateFlow()
        private val _runningPort = MutableStateFlow<Int?>(null)
        val runningPort = _runningPort.asStateFlow()
        const val CHANNEL_ID = "nightline_vpn_channel"
        const val NOTIFICATION_ID = 1001

        const val MODE_VPN = "VPN"
        const val MODE_PROXY_ONLY = "PROXY_ONLY"

        private const val HISTORY_SIZE = 60

        // The TUN addresses v2rayNG's first interface option uses; the hev
        // config and the Builder must agree on them exactly.
        private const val TUN_IPV4 = "10.10.14.1"
        private const val TUN_IPV6 = "fc00::10:10:14:1"
        private const val MAPDNS_ADDRESS = "198.18.0.2"
        private const val FALLBACK_DNS = "1.1.1.1"

        private val _serviceState = MutableStateFlow(ConnectionState.DISCONNECTED)
        val serviceState: StateFlow<ConnectionState> = _serviceState.asStateFlow()

        /**
         * [MODE_VPN] or [MODE_PROXY_ONLY] for the session being started,
         * running or last failed; null when no session was asked for or the
         * last one was stopped cleanly. CONNECTED alone never says whether
         * a TUN exists; this does.
         */
        private val _sessionMode = MutableStateFlow<String?>(null)
        val sessionMode: StateFlow<String?> = _sessionMode.asStateFlow()

        private val _trafficStats = MutableStateFlow(TrafficStats())
        val trafficStats: StateFlow<TrafficStats> = _trafficStats.asStateFlow()

        private val _downlinkHistory = MutableStateFlow(List(HISTORY_SIZE) { 0L })
        val downlinkHistory: StateFlow<List<Long>> = _downlinkHistory.asStateFlow()

        private val _uplinkHistory = MutableStateFlow(List(HISTORY_SIZE) { 0L })
        val uplinkHistory: StateFlow<List<Long>> = _uplinkHistory.asStateFlow()

        /** elapsedRealtime when the current session reached CONNECTED, or null. */
        private val _connectedSince = MutableStateFlow<Long?>(null)
        val connectedSince: StateFlow<Long?> = _connectedSince.asStateFlow()

        private val _lastError = MutableStateFlow<String?>(null)
        val lastError: StateFlow<String?> = _lastError.asStateFlow()

        /**
         * Always-on / lockdown as last reported by the running service
         * (API 29+ VpnService.isAlwaysOn/isLockdownEnabled). Null = not
         * knowable here: older Android, or the service has not run. There
         * is no public API for a normal app to query or set this while the
         * service is off; DevicePolicyManager.setAlwaysOnVpnPackage is for
         * device/profile owners only and is deliberately not used.
         */
        private val _alwaysOn = MutableStateFlow<Boolean?>(null)
        val alwaysOn: StateFlow<Boolean?> = _alwaysOn.asStateFlow()
        private val _lockdown = MutableStateFlow<Boolean?>(null)
        val lockdown: StateFlow<Boolean?> = _lockdown.asStateFlow()

        /** A start that never reached the service (e.g. boot without consent). */
        fun reportStartError(message: String) {
            _lastError.value = message
            _serviceState.value = ConnectionState.ERROR
            LogBus.log("VpnService", message, "ERROR")
        }
    }

    protected abstract fun loadRequest(intent: Intent?): StartRequest

    private fun refreshSystemMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            _alwaysOn.value = runCatching { isAlwaysOn }.getOrNull()
            _lockdown.value = runCatching { isLockdownEnabled }.getOrNull()
        }
    }

    override fun onCreate() {
        super.onCreate()
        LogBus.init(this)
        engineManager = MultiCoreEngineManager(applicationContext, SocketProtector { fd -> protect(fd) })
        createNotificationChannel()
        registerDeepNetworkMonitor()
    }

    private fun registerDeepNetworkMonitor() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                LogBus.log("Network", "Active network available: net=$network", "DEBUG")
            }

            override fun onLost(network: Network) {
                LogBus.log("Network", "Active network lost: net=$network", "WARN")
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val transport = buildList {
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("WIFI")
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("CELL")
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("ETH")
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
                }.joinToString("+").ifBlank { "OTHER" }
                val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                LogBus.log(
                    "Network",
                    "Caps net=$network transport=$transport validated=$validated metered=$metered downKbps=${caps.linkDownstreamBandwidthKbps} upKbps=${caps.linkUpstreamBandwidthKbps}",
                    "DEBUG"
                )
            }

            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
                val dns = lp.dnsServers.mapNotNull { it.hostAddress }.joinToString(",")
                val privateDns = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    "privateDns=${lp.isPrivateDnsActive}/${lp.privateDnsServerName ?: "auto"}"
                } else ""
                val mtu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "mtu=${lp.mtu}" else ""
                LogBus.log(
                    "Network",
                    "Link iface=${lp.interfaceName ?: "?"} $mtu dns=[$dns] $privateDns".trim(),
                    "DEBUG"
                )
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        }.onFailure {
            LogBus.log("Network", "Network monitor unavailable: ${it.javaClass.simpleName}", "DEBUG")
        }
    }

    private fun unregisterDeepNetworkMonitor() {
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LogBus.init(this)
        if (intent?.action == ACTION_STOP) {
            requestStop("stop requested")
            return START_NOT_STICKY
        }

        // The caller used startForegroundService: post the notification
        // before any decoding or coroutine work, even on a bad intent. A
        // refused foreground start (API 34/35 type rules, an OEM battery
        // manager) is a reported error, never an uncaught crash.
        val ownIntent = intent?.takeIf { it.action == ACTION_START }
        val proxyOnly = ownIntent?.getBooleanExtra(EXTRA_PROXY, false) == true
        if (!startForegroundCompat(buildNotification("Connecting..."), proxyOnly)) {
            stopSelf()
            return START_NOT_STICKY
        }
        refreshSystemMode()

        val gen = generation.incrementAndGet()
        // Cancelled now, not in cleanup: a watchdog holding the mutex for a
        // core restart must not make this start wait out its backoff.
        connectJob?.cancel()
        watchdogJob?.cancel()
        trafficJob?.cancel()
        connectJob = serviceScope.launch {
            sessionMutex.withLock {
                if (gen != generation.get()) return@withLock
                runSession(gen) { loadRequest(ownIntent) }
            }
        }
        return if (proxyOnly) START_NOT_STICKY else START_STICKY
    }

    private fun startForegroundCompat(notification: Notification, proxyOnly: Boolean): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Proxy-only does not request VPN consent, so it cannot
                // rely on the VPN exemption for a foreground service.
                startForeground(
                    NOTIFICATION_ID, notification,
                    if (proxyOnly) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    else ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure { err ->
            val message = "The system refused the foreground service " +
                "(${err.javaClass.simpleName}: ${err.message})."
            _lastError.value = message
            _serviceState.value = ConnectionState.ERROR
            LogBus.log("VpnService", message, "ERROR")
        }.isSuccess

    private fun ensureCurrent(gen: Int) {
        if (gen != generation.get()) throw CancellationException("session superseded")
    }

    private fun stage(gen: Int, mode: String, message: String) =
        LogBus.log("VpnService", "[$mode #$gen] $message")

    /**
     * One whole start, under the session mutex. Every exit is accounted
     * for: connected, a [SessionFailure] the user can read, cancellation
     * by a newer request (which cleans up and says nothing), or an
     * unexpected throwable logged with its stack and reported by name.
     */
    private suspend fun runSession(gen: Int, produce: () -> StartRequest) {
        var mode = MODE_VPN
        try {
            // A previous TUN/bridge/AmneziaWG handle and the old cores are
            // gone first, in this job, not in a racing async stop.
            cleanupLocked()
            val request = produce()
            val options = request.options
            mode = when (options.operatingMode) {
                MODE_VPN -> MODE_VPN
                MODE_PROXY_ONLY -> MODE_PROXY_ONLY
                else -> throw SessionFailure("Unknown operating mode '${options.operatingMode}'.")
            }
            _sessionMode.value = mode
            _lastError.value = null
            _serviceState.value = ConnectionState.CONNECTING

            if (options.socksPort !in 1024..65534) {
                throw SessionFailure(
                    "Local SOCKS port ${options.socksPort} is out of range (1024-65534; " +
                        "the HTTP inbound and a chain hop need room beside it)."
                )
            }
            if (options.tunBridge !in setOf("HEV", "TUN2SOCKS")) {
                throw SessionFailure("Unknown TUN bridge '${options.tunBridge}'.")
            }
            val mtu = options.mtu.coerceIn(576, 1500)
            if (mtu != options.mtu) {
                LogBus.log(
                    "VpnService",
                    "[$mode #$gen] MTU ${options.mtu} is out of range; using $mtu.", "ERROR"
                )
            }
            if (mode == MODE_VPN && VpnService.prepare(this) != null) {
                throw SessionFailure(
                    "VPN consent is missing; open the app once and approve it."
                )
            }

            val profile = request.profile
            val chainProfile = request.chain
            _runningProfile.value = profile
            _runningPort.value = options.socksPort
            val name = profile.label.trim().ifBlank { "NightLineNG" }.take(80)
            stage(
                gen, mode,
                "start: profile=$name engine=${profile.preferredEngine.displayName} " +
                    "kind=${profile.kind} port=${options.socksPort} mtu=$mtu " +
                    "ipv6=${options.enableIpv6} bridge=${options.tunBridge} " +
                    "perApp=${options.perAppMode} chain=${chainProfile != null} " +
                    "api=${Build.VERSION.SDK_INT}"
            )
            updateNotification("Connecting to $name...")
            ensureCurrent(gen)

            if (profile.kind == ProfileKind.AMNEZIAWG ||
                profile.preferredEngine == EngineType.AMNEZIAWG
            ) {
                startAmneziaSession(gen, profile, name, options, chainProfile)
                return
            }
            startSocksSession(gen, mode, profile, name, options, mtu, chainProfile)
        } catch (err: CancellationException) {
            // A stop or a newer start owns what happens next; this job only
            // leaves nothing of its own behind.
            withContext(NonCancellable) { cleanupLocked() }
            LogBus.log("VpnService", "[$mode #$gen] start cancelled.")
            throw err
        } catch (err: SessionFailure) {
            failLocked(gen, mode, err.message ?: "Session failed.")
        } catch (err: Throwable) {
            // Includes Errors: a missing .so, a misdeclared JNI signature
            // (the 1.0.0 tunnel), a Builder refusal nobody predicted. The
            // stack goes to the persistent log; the user gets the name.
            LogBus.log(
                "VpnService",
                "[$mode #$gen] unexpected ${err.javaClass.name}: ${err.message}\n" +
                    err.stackTraceToString(),
                "ERROR"
            )
            failLocked(
                gen, mode,
                "Session failed (${err.javaClass.simpleName}: ${err.message}). " +
                    "The full log is in Settings."
            )
        }
    }

    /** Core first, listener verified, then -- VPN only -- TUN and bridge. */
    private suspend fun startSocksSession(
        gen: Int,
        mode: String,
        profile: ProfileConfig,
        name: String,
        options: RuntimeOptions,
        mtu: Int,
        chainProfile: ProfileConfig?
    ) {
        val proxyOnly = mode == MODE_PROXY_ONLY
        val tcpOnly = profile.preferredEngine == EngineType.TOR || profile.preferredEngine == EngineType.PSIPHON
        val useTun2Socks = options.tunBridge == "TUN2SOCKS"
        if (tcpOnly && useTun2Socks && !proxyOnly) {
            // Tor's SOCKS carries no UDP and tun2socks has no mapdns, so
            // DNS would simply die. Refused, not silently switched.
            throw SessionFailure(
                "This profile needs the hev bridge (mapdns). The SOCKS listener is TCP only and tun2socks " +
                    "cannot resolve DNS through it. Pick hev in Connection settings."
            )
        }
        if (useTun2Socks && !proxyOnly && !Tun2SocksNative.isAvailable()) {
            throw SessionFailure(
                "The tun2socks bridge (libnightline-tun2socks.so) is not in this build; pick hev."
            )
        }

        // 1. The core (and its chain hop), and the local SOCKS5 listener
        //    only. A listener is not a verified Internet path; the UI says
        //    so and the 204 test is a separate user action.
        _serviceState.value = ConnectionState.VERIFYING_DATAPATH
        stage(gen, mode, "core: starting ${profile.preferredEngine.displayName} on 127.0.0.1:${options.socksPort}")
        val engineResult = engineManager.startSession(profile, options, options.socksPort, chainProfile)
        engineResult.exceptionOrNull()?.let { err ->
            throw SessionFailure(err.message ?: "Engine start failed.")
        }
        ensureCurrent(gen)
        stage(gen, mode, "core: local SOCKS5 listener verified on 127.0.0.1:${options.socksPort}")

        if (proxyOnly) {
            // No TUN, no routes: only the loopback ports the core opened.
            _serviceState.value = ConnectionState.CONNECTED
            stage(gen, mode, "connected: proxy only on 127.0.0.1:${options.socksPort}, no TUN.")
            updateNotification("Proxy only · 127.0.0.1:${options.socksPort} · $name")
            startTrafficSampler(gen, mode, name)
            startWatchdog(gen, mode, profile, options, chainProfile)
            return
        }

        // 2. The Android TUN. A kernel that refuses IPv6 gets one IPv4-only
        //    retry, said out loud (PattNG's establishFallingBackToIpv4);
        //    a configuration problem (per-app) is not retried, because the
        //    same settings would refuse again.
        var ipv6Used = options.enableIpv6
        var tun = establishTun(name, mtu, options, ipv6Used, tcpOnly)
        tun.problem?.let { throw SessionFailure(it) }
        if (tun.pfd == null && ipv6Used) {
            LogBus.log(
                "VpnService",
                "[$mode #$gen] TUN with IPv6 failed (${tun.failure}); retrying IPv4 only. " +
                    "IPv6 stays blocked for tunnelled apps, not leaked.",
                "ERROR"
            )
            ipv6Used = false
            tun = establishTun(name, mtu, options, false, tcpOnly)
            tun.problem?.let { throw SessionFailure(it) }
        }
        val pfd = tun.pfd ?: throw SessionFailure(
            "Failed to establish the Android TUN interface (${tun.failure ?: "establish() returned null"})."
        )
        tunInterface = pfd
        ensureCurrent(gen)
        stage(gen, mode, "TUN: established fd=${pfd.fd} mtu=$mtu ipv6=$ipv6Used")

        // 3. The bridge. The stage line comes first: if native code dies,
        //    it is the last thing the persistent log can prove.
        if (useTun2Socks) {
            stage(gen, mode, "bridge: starting tun2socks (fd=${pfd.fd}, mtu=$mtu, socks=127.0.0.1:${options.socksPort})")
            val rc = Tun2SocksNative.start(pfd.fd, mtu, options.socksPort)
            if (rc != 0) {
                throw SessionFailure(
                    "tun2socks bridge failed to start: " +
                        (runCatching { Tun2SocksNative.lastError() }.getOrNull()?.ifBlank { null }
                            ?: "refused fd=${pfd.fd}, mtu=$mtu, port=${options.socksPort}")
                )
            }
            tun2SocksRunning = true
            ensureCurrent(gen)
            LogBus.log(
                "tun2socks",
                "[$mode #$gen] running. No mapdns: DNS is UDP to the configured server through the core."
            )
        } else {
            startHev(gen, mode, pfd.fd, mtu, options, ipv6Used, tcpOnly)
        }

        _serviceState.value = ConnectionState.CONNECTED
        stage(gen, mode, "connected: TUN up through ${if (useTun2Socks) "tun2socks" else "hev"} to 127.0.0.1:${options.socksPort}.")
        updateNotification("VPN · $name")
        startTrafficSampler(gen, mode, name)
        startWatchdog(gen, mode, profile, options, chainProfile)
    }

    /**
     * hev, with both checks its JNI contract needs: Start's boolean (a
     * tunnel already running, or no worker thread) and, after a moment,
     * IsRunning -- the config is parsed on hev's thread, so a rejected
     * config ends that thread silently and only this look tells (PattNG
     * checks the same flag at the end of its start). hev's own log file is
     * imported into LogBus on stop and failure, so its warnings are in the
     * one log the user can copy.
     */
    private suspend fun startHev(
        gen: Int,
        mode: String,
        fd: Int,
        mtu: Int,
        options: RuntimeOptions,
        ipv6Used: Boolean,
        tcpOnly: Boolean
    ) {
        val hevLog = File(filesDir, "hev_tproxy.log")
        if (hevLog.length() > 128L * 1024L) runCatching { hevLog.delete() }
        hevLogOffset = hevLog.length()

        // The minimal config v2rayNG/PattNG write, plus hev's log file:
        // upstream defaults for stack, buffers and timeouts (hev-config.c
        // hev_config_reset), not numbers of our own. 1.0.0 also set a
        // legacy read-write-timeout that cut TCP to 60s.
        val lines = mutableListOf(
            "tunnel:",
            "  mtu: $mtu",
            "  ipv4: $TUN_IPV4"
        )
        if (ipv6Used) lines.add("  ipv6: '$TUN_IPV6'")
        lines.addAll(
            listOf(
                "socks5:",
                "  port: ${options.socksPort}",
                "  address: 127.0.0.1",
                "  udp: 'udp'"
            )
        )
        if (tcpOnly) {
            // Exact keys from hev conf/main.yml at the pinned SHA.
            lines.addAll(
                listOf(
                    "mapdns:",
                    "  address: $MAPDNS_ADDRESS",
                    "  port: 53",
                    "  network: 100.64.0.0",
                    "  netmask: 255.192.0.0",
                    "  cache-size: 10000"
                )
            )
            LogBus.log("hev", "TCP only. DNS uses mapdns. Other UDP is unavailable.")
        }
        val hevLevel = when (options.logLevel.lowercase()) {
            "debug" -> "debug"
            "info" -> "info"
            "error", "none" -> "error"
            else -> if (options.deepLogging) "info" else "warn"
        }
        lines.addAll(
            listOf(
                "misc:",
                "  log-file: ${hevLog.absolutePath}",
                "  log-level: $hevLevel"
            )
        )
        val hevConfig = File(filesDir, "hev_tproxy.yml")
        runCatching { hevConfig.writeText(lines.joinToString("\n") + "\n") }
            .getOrElse { err -> throw SessionFailure("Could not write the hev config: ${err.message}") }

        stage(gen, mode, "bridge: starting hev-socks5-tunnel (fd=$fd, mtu=$mtu, socks=127.0.0.1:${options.socksPort})")
        if (!TProxyService.TProxyStartService(hevConfig.absolutePath, fd)) {
            throw SessionFailure(
                "hev refused to start (a tunnel is already running, or its worker " +
                    "thread could not be created)."
            )
        }
        hevRunning = true
        delay(350L)
        ensureCurrent(gen)
        if (!runCatching { TProxyService.TProxyIsRunning() }.getOrDefault(false)) {
            throw SessionFailure(
                "hev stopped while setting itself up; its own log lines are in the app log."
            )
        }
        LogBus.log("hev-tunnel", "[$mode #$gen] running (fd=$fd, mtu=$mtu).")
    }

    /** New hev log lines since this session started it, into the one log. */
    private fun importHevLog() {
        runCatching {
            val file = File(filesDir, "hev_tproxy.log")
            val length = file.length()
            if (length <= hevLogOffset) return
            val from = maxOf(hevLogOffset, length - 8192L)
            val bytes = ByteArray((length - from).toInt())
            RandomAccessFile(file, "r").use { it.seek(from); it.readFully(bytes) }
            hevLogOffset = length
            val lines = String(bytes, Charsets.UTF_8).lines().filter { it.isNotBlank() }.takeLast(40)
            for (ln in lines) {
                val low = ln.lowercase()
                val lvl = when {
                    "error" in low || "fail" in low -> "ERROR"
                    "warn" in low -> "WARN"
                    "debug" in low -> "DEBUG"
                    else -> "INFO"
                }
                LogBus.log("hev-tunnel", ln, lvl)
            }
        }
    }

    /**
     * AmneziaWG direct TUN path: no SOCKS core, no bridge, no local port and
     * no process watchdog. The profile owns addresses, routes (AllowedIPs),
     * DNS and MTU. Anything this path cannot honour is refused before a TUN
     * exists, never ignored quietly. Builder shape follows Amnezia's own
     * GoBackend: blocking TUN, protect() after turnOn, and allowFamily for
     * a split tunnel, without which Android blocks the families that have
     * no route instead of letting them bypass.
     */
    private fun startAmneziaSession(
        gen: Int,
        profile: ProfileConfig,
        name: String,
        options: RuntimeOptions,
        chainProfile: ProfileConfig?
    ) {
        val mode = MODE_VPN
        val wg = profile.wireGuard
        val awg = profile.amneziaWg
        val problem = when {
            wg == null || awg == null -> "This AmneziaWG profile is incomplete; import the .conf again."
            options.operatingMode == MODE_PROXY_ONLY ->
                "AmneziaWG needs the VPN TUN; proxy-only mode has no TUN to give it."
            chainProfile != null || options.chainProfileId.isNotBlank() ->
                "AmneziaWG cannot be chained: it owns the TUN fd."
            options.routingPreset != "ALL_PROXY" ->
                "AmneziaWG routes by the profile's AllowedIPs only. Set routing to All Proxy first; Iran presets do not apply."
            options.customDirect.isNotBlank() || options.customProxy.isNotBlank() ||
                options.customBlock.isNotBlank() ->
                "Custom direct/proxy/block rules do not apply to AmneziaWG; clear them or pick another node."
            options.enableFragment || options.enableNoise || options.enableMux ->
                "Xray fragment/noise/multiplex do not apply to AmneziaWG; turn them off or pick another node."
            !AmneziaWgNative.isAvailable() ->
                "The AmneziaWG library (libnightline-awg.so) is not in this build."
            else -> null
        }
        if (problem != null || wg == null || awg == null) {
            throw SessionFailure(problem ?: "This AmneziaWG profile is incomplete.")
        }

        // Resolve and build BEFORE establish(): DNS must not go into a TUN
        // with no peer yet. The settings string holds keys and is never logged.
        stage(gen, mode, "core: resolving the AmneziaWG endpoint")
        val settings = runCatching {
            AmneziaWgUapi.build(wg, awg, AmneziaWgUapi.resolveEndpoint(wg.endpoint))
        }.getOrElse { err -> throw SessionFailure(err.message ?: "Bad AmneziaWG profile.") }
        ensureCurrent(gen)

        fun cidrs(text: String): List<Pair<String, Int>>? {
            val parts = text.split(",").map { it.trim() }.filter { it.isNotBlank() }
            if (parts.isEmpty()) return null
            return parts.map { part ->
                val address = part.substringBefore("/")
                val prefix = part.substringAfter("/", "").toIntOrNull()
                    ?: if ("/" in part) return null else if (address.contains(":")) 128 else 32
                if (address.isBlank() || prefix !in 0..128) return null
                address to prefix
            }
        }
        val addresses = cidrs(wg.addresses.ifBlank { wg.address })
        val routes = cidrs(wg.allowedIps)
        if (addresses == null || routes == null) {
            throw SessionFailure("Bad AmneziaWG address or AllowedIPs in this profile.")
        }
        val hasIpv6 = addresses.any { it.first.contains(":") }
        if (routes.any { it.first.contains(":") } && !hasIpv6) {
            LogBus.log("AmneziaWG", "Profile has an IPv6 AllowedIP but no IPv6 address; Android may refuse the TUN.", "ERROR")
        }
        LogBus.log("AmneziaWG", "Profile addresses/routes/DNS/MTU win over app TUN settings.")

        val builder = Builder().setSession(name).setBlocking(true)
        val built = runCatching {
            builder.setMtu(wg.mtu)
            addresses.forEach { (address, prefix) -> builder.addAddress(address, prefix) }
            routes.forEach { (address, prefix) -> builder.addRoute(address, prefix) }
            val dns = wg.dns.split(",").map { it.trim() }.filter { it.isNotBlank() }
                // An IPv6 DNS server on a tunnel with no IPv6 address allows
                // the family (addDnsServer) and IPv6 would go around the VPN.
                .filter { server ->
                    val keep = hasIpv6 || !server.contains(":")
                    if (!keep) LogBus.log("AmneziaWG", "IPv6 DNS $server skipped: the profile has no IPv6 address.", "ERROR")
                    keep
                }
            if (dns.isEmpty()) {
                val fallback = options.dnsServer.trim()
                    .takeIf { it.isNotBlank() && (hasIpv6 || !it.contains(":")) } ?: FALLBACK_DNS
                builder.addDnsServer(fallback)
            } else {
                dns.forEach { builder.addDnsServer(it) }
            }
            // Split tunnel: without a default route the unrouted families
            // bypass, as in Amnezia's GoBackend; with one, they are the
            // tunnel's and nothing is allowed around it.
            if (routes.none { it.second == 0 }) {
                builder.allowFamily(android.system.OsConstants.AF_INET)
                builder.allowFamily(android.system.OsConstants.AF_INET6)
            }
        }
        if (built.isFailure) {
            throw SessionFailure(
                "Android refused the AmneziaWG TUN settings (MTU ${wg.mtu}, addresses, " +
                    "routes or DNS): ${built.exceptionOrNull()?.message}"
            )
        }
        applyPerApp(builder, options)?.let { throw SessionFailure(it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        val established = runCatching { builder.establish() }
        val pfd = established.getOrNull() ?: throw SessionFailure(
            "Failed to establish the AmneziaWG TUN interface " +
                "(${established.exceptionOrNull()?.message ?: "establish() returned null"})."
        )
        stage(gen, mode, "TUN: established fd=${pfd.fd} mtu=${wg.mtu}; starting AmneziaWG")
        // Ownership transfers in every native outcome; never close this fd
        // here. The one outcome native never sees is a linkage Error before
        // the call, and then the detached fd is still ours to close.
        val detached = pfd.detachFd()
        val handle = try {
            AmneziaWgNative.turnOn("nightline-awg", detached, settings)
        } catch (err: LinkageError) {
            runCatching { ParcelFileDescriptor.adoptFd(detached).close() }
            throw err
        }
        if (handle < 0) {
            throw SessionFailure(
                runCatching { AmneziaWgNative.lastError() }.getOrNull()?.ifBlank { null }
                    ?: "AmneziaWG failed to start."
            )
        }
        awgHandle = handle
        awgHandshakeLogged = false
        ensureCurrent(gen)
        // Our UID is already outside the TUN in every per-app mode; protect()
        // is belt-and-braces and a missing family (-1) is not an error.
        listOf(
            runCatching { AmneziaWgNative.socketV4(handle) }.getOrDefault(-1),
            runCatching { AmneziaWgNative.socketV6(handle) }.getOrDefault(-1)
        ).filter { it >= 0 }.forEach { runCatching { protect(it) } }
        _serviceState.value = ConnectionState.CONNECTED
        LogBus.log(
            "AmneziaWG",
            "[$mode #$gen] tunnel up from the profile (MTU ${wg.mtu}). Handshake is not " +
                "verified yet; WireGuard-family handshakes wait for traffic or keepalive."
        )
        updateNotification("VPN · AmneziaWG · $name")
        startTrafficSampler(gen, mode, name)
    }

    private data class TunResult(
        val pfd: ParcelFileDescriptor? = null,
        /** A settings problem to show the user; retrying cannot fix it. */
        val problem: String? = null,
        /** Why the Builder or establish() refused; IPv6 may fall back. */
        val failure: String? = null
    )

    /**
     * The whole Builder is inside the guard, not only establish(): a
     * setting Android refuses (an address, a route, a DNS server) must end
     * the start like a failed establish, not escape as a crash. PattNG made
     * the same change to v2rayNG's configureVpnService.
     */
    private fun establishTun(
        profileName: String,
        mtu: Int,
        options: RuntimeOptions,
        withIpv6: Boolean,
        torMapDns: Boolean = false
    ): TunResult {
        val builder = Builder()
        val built = runCatching {
            builder.setSession(profileName)
                .setMtu(mtu)
                .addAddress(TUN_IPV4, 30)
                .addRoute("0.0.0.0", 0)
            if (withIpv6) {
                builder.addAddress(TUN_IPV6, 126)
                builder.addRoute("::", 0)
            }
            // Without an IPv6 route or DNS server, Android blocks IPv6 for
            // tunnelled apps. An IPv6 DNS server would allow the family
            // (addDnsServer) and leak it around the VPN, so it is skipped.
            // Tor: DNS goes to hev's mapdns address (fake IPs, resolved by
            // domain through Tor's SOCKS), never as UDP Tor cannot carry.
            var dnsServer = if (torMapDns) MAPDNS_ADDRESS else options.dnsServer.trim()
            if (!withIpv6 && dnsServer.contains(":")) {
                LogBus.log(
                    "VpnService",
                    "IPv6 DNS $dnsServer skipped on an IPv4 tunnel; using $FALLBACK_DNS.",
                    "ERROR"
                )
                dnsServer = FALLBACK_DNS
            }
            val dnsAdded = dnsServer.isNotBlank() &&
                runCatching { builder.addDnsServer(dnsServer) }.isSuccess
            if (!dnsAdded) {
                if (dnsServer.isNotBlank()) {
                    LogBus.log("VpnService", "DNS server '$dnsServer' is not an IP address; using $FALLBACK_DNS.", "ERROR")
                }
                builder.addDnsServer(FALLBACK_DNS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        }
        if (built.isFailure) {
            val err = built.exceptionOrNull()
            return TunResult(failure = "${err?.javaClass?.simpleName}: ${err?.message}")
        }
        applyPerApp(builder, options)?.let { return TunResult(problem = it) }
        val established = runCatching { builder.establish() }
        val pfd = established.getOrNull()
        return if (pfd != null) TunResult(pfd = pfd) else TunResult(
            failure = established.exceptionOrNull()
                ?.let { "${it.javaClass.simpleName}: ${it.message}" }
                ?: "establish() returned null"
        )
    }

    /**
     * Per-app routing. Android allows an allowed list or a disallowed list,
     * never both, and our own package is never in the tunnel: the core is a
     * child process with our UID, so tunnelling ourselves would loop it.
     *
     * Packages that are not installed are skipped with a log line. ALLOW with
     * nothing left is an error, because an empty allowed list would quietly
     * tunnel everything instead of nothing.
     *
     * @return a problem to show the user, or null when the builder is ready.
     */
    private fun applyPerApp(builder: Builder, options: RuntimeOptions): String? {
        val packages = options.perAppPackages
            .split(Regex("[\\n\\r,;]+"))
            .map { it.trim() }
            .filter { it.isNotBlank() && it != packageName }
            .distinct()

        return when (options.perAppMode) {
            "ALLOW" -> {
                var added = 0
                for (pkg in packages) {
                    if (runCatching { builder.addAllowedApplication(pkg) }.isSuccess) added++
                    else LogBus.log("VpnService", "Per-app: $pkg is not installed, skipped.", "ERROR")
                }
                if (added == 0) {
                    "Per-app mode is on, but none of the selected apps is installed."
                } else {
                    LogBus.log("VpnService", "Per-app: only $added app(s) use the tunnel.")
                    null
                }
            }
            "DENY" -> {
                runCatching { builder.addDisallowedApplication(packageName) }
                var added = 0
                for (pkg in packages) {
                    if (runCatching { builder.addDisallowedApplication(pkg) }.isSuccess) added++
                    else LogBus.log("VpnService", "Per-app: $pkg is not installed, skipped.", "ERROR")
                }
                LogBus.log("VpnService", "Per-app: $added app(s) bypass the tunnel.")
                null
            }
            "OFF" -> {
                runCatching { builder.addDisallowedApplication(packageName) }
                null
            }
            else -> "Unknown per-app mode '${options.perAppMode}'."
        }
    }

    /**
     * Bounded supervision of a SOCKS session. A bridge that died is a failed
     * session, not a connected tunnel nothing reads. A core that died is
     * restarted up to five times with backoff, TUN in place, so traffic is
     * not silently sent outside it while the core is down; after five
     * failures the session ends with an error. Failures go through the
     * session mutex like everything else, never from inside this job.
     */
    private fun startWatchdog(
        gen: Int,
        mode: String,
        profile: ProfileConfig,
        options: RuntimeOptions,
        chainProfile: ProfileConfig?
    ) {
        watchdogJob?.cancel()
        watchdogJob = serviceScope.launch {
            while (isActive && gen == generation.get() &&
                _serviceState.value == ConnectionState.CONNECTED
            ) {
                delay(2000L)
                if (gen != generation.get() ||
                    _serviceState.value != ConnectionState.CONNECTED
                ) break
                if (hevRunning &&
                    !runCatching { TProxyService.TProxyIsRunning() }.getOrDefault(false)
                ) {
                    requestFailure(gen, mode, "The hev TUN bridge stopped; the session was ended instead of left connected over a dead tunnel.")
                    break
                }
                if (tun2SocksRunning &&
                    !runCatching { Tun2SocksNative.isRunning() }.getOrDefault(false)
                ) {
                    requestFailure(gen, mode, "The tun2socks bridge stopped; the session was ended instead of left connected over a dead tunnel.")
                    break
                }
                if (engineManager.isSessionAlive()) continue
                // Reflect downtime instead of claiming that the session is connected.
                // The restart is a session transition like any other: under
                // the mutex, so a stop cannot clean up halfway through it.
                // A stop or newer start cancels this job first, so holding
                // the mutex through the backoff cannot delay either.
                val recovered = sessionMutex.withLock {
                    if (gen != generation.get() ||
                        _serviceState.value != ConnectionState.CONNECTED
                    ) return@withLock true
                    _serviceState.value = ConnectionState.VERIFYING_DATAPATH
                    var ok = false
                    for (attempt in 1..5) {
                        if (gen != generation.get()) break
                        LogBus.log("VpnService", "[$mode #$gen] core died; reconnect attempt $attempt of 5.", "ERROR")
                        delay(1000L * attempt)
                        val result = runCatching {
                            engineManager.startSession(profile, options, options.socksPort, chainProfile)
                        }.getOrElse { err ->
                            if (err is CancellationException) throw err
                            Result.failure(err)
                        }
                        if (result.isSuccess) {
                            ensureCurrent(gen)
                            _serviceState.value = ConnectionState.CONNECTED
                            ok = true
                            LogBus.log("VpnService", "[$mode #$gen] core reconnected on attempt $attempt.")
                            break
                        }
                        LogBus.log(
                            "VpnService",
                            "[$mode #$gen] reconnect $attempt failed: ${result.exceptionOrNull()?.message}",
                            "ERROR"
                        )
                    }
                    ok
                }
                if (!recovered && gen == generation.get()) {
                    requestFailure(gen, mode, "The core stopped and five reconnect attempts failed.")
                    break
                }
            }
        }
    }

    private fun requestFailure(gen: Int, mode: String, message: String) {
        serviceScope.launch {
            sessionMutex.withLock {
                if (gen == generation.get()) failLocked(gen, mode, message)
            }
        }
    }

    /**
     * Release everything a session can hold, in the one safe order: bridge
     * first (hev's stop joins its thread; the fd is still ours), then the
     * TUN so the network is restored, then the cores. AmneziaWG's turnOff
     * closes the TUN it owns. Idempotent; decides no final state, so an
     * error survives it. Caller holds the session mutex.
     */
    private suspend fun cleanupLocked() {
        trafficJob?.cancel()
        trafficJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        awgHandle?.let { handle ->
            runCatching { AmneziaWgNative.turnOff(handle) }
                .onFailure { LogBus.log("AmneziaWG", "turnOff failed: ${it.message}", "ERROR") }
        }
        awgHandle = null
        if (hevRunning) {
            runCatching { TProxyService.TProxyStopService() }
                .onFailure { LogBus.log("hev-tunnel", "stop failed: ${it.message}", "ERROR") }
            hevRunning = false
            importHevLog()
        }
        if (tun2SocksRunning) {
            runCatching { Tun2SocksNative.stop() }
                .onFailure { LogBus.log("tun2socks", "stop failed: ${it.message}", "ERROR") }
            tun2SocksRunning = false
        }
        runCatching { tunInterface?.close() }
        tunInterface = null
        if (::engineManager.isInitialized) {
            runCatching { engineManager.stopSession() }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    LogBus.log("VpnService", "core stop failed: ${err.message}", "ERROR")
                }
        }
        _runningProfile.value = null
        _runningPort.value = null
        _trafficStats.value = TrafficStats()
        _connectedSince.value = null
        _downlinkHistory.value = List(HISTORY_SIZE) { 0L }
        _uplinkHistory.value = List(HISTORY_SIZE) { 0L }
    }

    /** Caller holds the session mutex and [gen] is current. */
    private suspend fun failLocked(gen: Int, mode: String, message: String) {
        cleanupLocked()
        if (gen != generation.get()) return
        _lastError.value = message
        _serviceState.value = ConnectionState.ERROR
        LogBus.log("VpnService", "[$mode #$gen] $message", "ERROR")
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun requestStop(reason: String) {
        val gen = generation.incrementAndGet()
        connectJob?.cancel()
        watchdogJob?.cancel()
        trafficJob?.cancel()
        serviceScope.launch {
            sessionMutex.withLock {
                if (gen != generation.get()) return@withLock
                val mode = _sessionMode.value ?: MODE_VPN
                _serviceState.value = ConnectionState.STOPPING
                cleanupLocked()
                if (gen != generation.get()) return@withLock
                _serviceState.value = ConnectionState.DISCONNECTED
                _sessionMode.value = null
                LogBus.log("VpnService", "[$mode] session stopped ($reason).")
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
        }
    }

    override fun onRevoke() {
        // Another VPN took over, or the user revoked consent: the TUN is
        // already gone system-side, everything of ours still stops in order.
        LogBus.log("VpnService", "VPN consent revoked by the system.", "ERROR")
        requestStop("revoked")
        // The default implementation calls stopSelf() immediately, racing
        // requestStop's async TUN teardown. requestStop stops us on completion.
    }

    override fun onDestroy() {
        // No job can be trusted to run after this, so teardown is
        // synchronous and best-effort: native bridges and the TUN here,
        // core processes destroyed without waiting. The normal stop path
        // has already done all of it in order and this finds nothing.
        generation.incrementAndGet()
        connectJob?.cancel()
        trafficJob?.cancel()
        watchdogJob?.cancel()
        awgHandle?.let { runCatching { AmneziaWgNative.turnOff(it) } }
        awgHandle = null
        if (hevRunning) {
            runCatching { TProxyService.TProxyStopService() }
            hevRunning = false
            importHevLog()
        }
        if (tun2SocksRunning) {
            runCatching { Tun2SocksNative.stop() }
            tun2SocksRunning = false
        }
        runCatching { tunInterface?.close() }
        tunInterface = null
        unregisterDeepNetworkMonitor()
        if (::engineManager.isInitialized) runCatching { engineManager.stopSessionNow() }
        serviceScope.cancel()
        _runningProfile.value = null
        _runningPort.value = null
        _downlinkHistory.value = List(HISTORY_SIZE) { 0L }
        _uplinkHistory.value = List(HISTORY_SIZE) { 0L }
        _sessionMode.value = null
        _connectedSince.value = null
        _trafficStats.value = TrafficStats()
        if (_serviceState.value != ConnectionState.ERROR) _serviceState.value = ConnectionState.DISCONNECTED
        super.onDestroy()
    }

    private fun startTrafficSampler(gen: Int, mode: String, profileName: String) {
        _connectedSince.value = SystemClock.elapsedRealtime()
        trafficJob?.cancel()
        trafficJob = serviceScope.launch {
            val uid = Process.myUid()
            var prevRx = AndroidTrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
            var prevTx = AndroidTrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
            val startRx = prevRx
            val startTx = prevTx
            var sampleAt = SystemClock.elapsedRealtime()

            var tick = 0
            var lastNotifText = ""
            while (isActive && gen == generation.get()) {
                delay(1000L)
                tick++
                runCatching {
                    val curRx = AndroidTrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
                    val curTx = AndroidTrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
                    val now = SystemClock.elapsedRealtime()
                    val interval = (now - sampleAt).coerceAtLeast(1L)
                    sampleAt = now
                    val dl = (curRx - prevRx).coerceAtLeast(0L) * 1000L / interval
                    val ul = (curTx - prevTx).coerceAtLeast(0L) * 1000L / interval
                    prevRx = curRx
                    prevTx = curTx

                    _trafficStats.value = TrafficStats(
                        uplinkBytesPerSec = ul,
                        downlinkBytesPerSec = dl,
                        totalUplinkBytes = (curTx - startTx).coerceAtLeast(0L),
                        totalDownlinkBytes = (curRx - startRx).coerceAtLeast(0L)
                    )
                    awgHandle?.let { handle ->
                        if (!awgHandshakeLogged) {
                            val stats = AmneziaWgNative.parsedStats(handle)
                            if (stats != null && stats.handshakeSec > 0L) {
                                awgHandshakeLogged = true
                                LogBus.log(
                                    "AmneziaWG",
                                    "Handshake seen (rx=${stats.rxBytes} tx=${stats.txBytes})."
                                )
                            }
                        }
                    }
                    _downlinkHistory.value = (_downlinkHistory.value.drop(1) + dl)
                    _uplinkHistory.value = (_uplinkHistory.value.drop(1) + ul)

                    // Stream hev log live every 4 seconds while connected
                    if (hevRunning && tick % 4 == 0) importHevLog()

                    // Throttle notification IPC to every 2 seconds & skip identical updates (saves CPU)
                    if (tick % 2 == 0) {
                        val label = if (mode == MODE_PROXY_ONLY) "Proxy only" else "VPN"
                        val nextText = if (_serviceState.value == ConnectionState.CONNECTED) {
                            "$label · $profileName · ↓${dl / 1024}KB/s ↑${ul / 1024}KB/s"
                        } else {
                            "Reconnecting · $profileName"
                        }
                        if (nextText != lastNotifText) {
                            lastNotifText = nextText
                            updateNotification(nextText)
                        }
                    }
                }
            }
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val contentPending = cachedContentPending ?: packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(
                this, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ).also { p -> cachedContentPending = p }
        }
        val stopPending = cachedStopPending ?: PendingIntent.getService(
            this, 1, Intent(this, javaClass).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ).also { cachedStopPending = it }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("NightLineNG")
            .setContentText(statusText)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(contentPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    private fun updateNotification(statusText: String) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildNotification(statusText))
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID, "NightLineNG VPN", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }
    }
}

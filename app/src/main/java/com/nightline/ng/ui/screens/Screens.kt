package com.nightline.ng.ui.screens

import com.nightline.ng.engines.api.label
import com.nightline.ng.engines.api.displayLabel
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nightline.ng.core.design.components.NightSky
import com.nightline.ng.core.design.components.TrafficGraph
import com.nightline.ng.network.vpn.NightLineVpnService
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import com.nightline.ng.core.design.components.LinkButtonState
import com.nightline.ng.core.design.components.NLCard
import com.nightline.ng.core.design.components.PingChip
import com.nightline.ng.core.design.components.formatBytes
import com.nightline.ng.core.design.components.formatSpeed
import com.nightline.ng.core.design.theme.LocalStatusColors
import com.nightline.ng.core.design.theme.MonoSmallStyle
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.core.smartconnect.SmartConnectCoordinator
import com.nightline.ng.core.smartconnect.SmartState
import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.data.network.NodeAnalyzer
import com.nightline.ng.data.store.NightLineStore
import com.nightline.ng.engines.api.ConnectionState
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileKind
import com.nightline.ng.engines.api.TrafficStats
import com.nightline.ng.engines.manager.MultiCoreEngineManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Home has one job: connect or disconnect the selected node. Status, the
 * button, session time and traffic, the node, the mode, and - only while
 * disconnected - smart check. Routing and advanced controls live
 * on the page that owns them.
 *
 * The mode line names what is actually running: proxy-only never says TUN,
 * and an AmneziaWG session shows no SOCKS address because it has none.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    store: NightLineStore,
    settings: AppSettings,
    connectionState: ConnectionState,
    sessionMode: String?,
    sessionPort: Int,
    activeProfile: ProfileConfig?,
    allProfiles: List<ProfileConfig>,
    trafficStats: TrafficStats,
    lastError: String?,
    connectedSince: Long? = null,
    smartCoordinator: SmartConnectCoordinator,
    engineManager: MultiCoreEngineManager,
    onToggleConnection: () -> Unit,
    onConnectProfile: (ProfileConfig, Boolean) -> Unit,
    onOpenEngine: (SettingsPage) -> Unit,
    onOpenNodes: () -> Unit
) {
    val isFa = settings.isPersian
    val scope = rememberCoroutineScope()
    val smartState by smartCoordinator.state.collectAsState()
    var realDelayMs by remember { mutableStateOf<Int?>(null) }
    var delayBusy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var fallbackTriedFor by remember { mutableStateOf<String?>(null) }
    var nowElapsed by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    val connected = connectionState == ConnectionState.CONNECTED
    val active = connected ||
        connectionState == ConnectionState.CONNECTING ||
        connectionState == ConnectionState.VERIFYING_DATAPATH ||
        connectionState == ConnectionState.STOPPING
    // While a session exists its own mode is the truth; CONNECTED alone
    // never says whether a TUN is up, and a setting changed mid-session
    // must not relabel the running session.
    val shownMode = if (active) sessionMode else settings.operatingMode

    LaunchedEffect(connectedSince, connected) {
        while (connectedSince != null && connected) {
            nowElapsed = SystemClock.elapsedRealtime()
            delay(1000L)
        }
    }

    // A new session or node must never inherit the last session's numbers.
    LaunchedEffect(connectedSince, activeProfile?.id) {
        realDelayMs = null
    }

    suspend fun runSmartCheck() {
        smartCoordinator.runBoundedCheck(store.profiles.value.filter { !isUntestableRawJson(it) && it.chainProfileId == null }) { profile, useFragment ->
            if (isUntestableRawJson(profile) || profile.chainProfileId != null) {
                -1
            } else {
                val current = store.settings.value
                val port = withContext(Dispatchers.IO) { findFreeTestPort(current.socksPort) }
                if (port == null) {
                    -1
                } else {
                    val options = current.toRuntimeOptions()
                        .copy(enableFragment = useFragment || current.enableFragment)
                    val measured = engineManager.testProfile(profile, options, port) { testPort ->
                        NodeAnalyzer.measureRealHttp204Delay(testPort, options.realDelayUrl)
                    }
                    store.recordTestResult(profile.id, measured)
                    measured
                }
            }
        }
    }

    // Opt-in automatic check on opening Home; it only measures, never connects.
    LaunchedEffect(Unit) {
        if (store.settings.value.smartAutoCheck && store.profiles.value.isNotEmpty() &&
            !active && smartCoordinator.state.value is SmartState.Idle
        ) {
            runSmartCheck()
        }
    }

    // Opt-in fallback: at most one bounded check per distinct session error,
    // and a connection only to a candidate that passed a real tunnel test.
    LaunchedEffect(connectionState, lastError) {
        if (connectionState == ConnectionState.ERROR && store.settings.value.autoFallback &&
            lastError != null && fallbackTriedFor != lastError && store.profiles.value.isNotEmpty()
        ) {
            fallbackTriedFor = lastError
            runSmartCheck()
            val recommended = smartCoordinator.state.value as? SmartState.Recommended
            val profile = recommended?.let { rec ->
                store.profiles.value.find { it.id == rec.best.profileId }
            }
            if (recommended != null && profile != null) {
                store.selectProfile(profile.id)
                onConnectProfile(profile, recommended.best.experimental)
            }
        }
    }

    val action = when (connectionState) {
        ConnectionState.STOPPING -> L(isFa, "در حال توقف…", "Stopping…")
        ConnectionState.CONNECTING, ConnectionState.VERIFYING_DATAPATH -> L(isFa, "لغو اتصال", "Cancel connection")
        ConnectionState.CONNECTED -> L(isFa, "قطع اتصال", "Disconnect")
        else -> when {
            activeProfile == null -> L(isFa, "انتخاب سرور", "Choose a server")
            connectionState == ConnectionState.ERROR -> L(isFa, "تلاش دوباره", "Try again")
            else -> L(isFa, "برای اتصال بزنید", "Tap to connect")
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(NL.pagePadding),
        verticalArrangement = Arrangement.spacedBy(NL.space16)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            NightSky(
                state = when (connectionState) {
                    ConnectionState.CONNECTED -> LinkButtonState.ON
                    ConnectionState.CONNECTING, ConnectionState.VERIFYING_DATAPATH,
                    ConnectionState.STOPPING -> LinkButtonState.CONNECTING
                    ConnectionState.ERROR -> LinkButtonState.ERROR
                    ConnectionState.DISCONNECTED -> LinkButtonState.OFF
                },
                action = action,
                enabled = connectionState != ConnectionState.STOPPING,
                reducedMotion = settings.reducedMotion,
                onClick = {
                    if (!active && activeProfile == null) {
                        onOpenNodes()
                    } else {
                        notice = null
                        onToggleConnection()
                    }
                }
            )
            if (active) {
                Spacer(Modifier.height(NL.space8))
                val mode = if (shownMode == "PROXY_ONLY") "127.0.0.1:$sessionPort" else "VPN"
                val elapsed = if (connectedSince != null) {
                    val sec = ((nowElapsed - connectedSince) / 1000L).coerceAtLeast(0L)
                    String.format(java.util.Locale.US, "  ·  %02d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60)
                } else ""
                Text(mode + elapsed, style = MonoSmallStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (notice != null) {
                Spacer(modifier = Modifier.height(NL.space8))
                Text(
                    notice!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }
            if (lastError != null && connectionState == ConnectionState.ERROR) {
                Spacer(modifier = Modifier.height(NL.space8))
                Text(
                    lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }
        }

        if (connected && activeProfile != null) {
            androidx.compose.runtime.key(connectedSince, activeProfile.id, sessionPort) {
                ExitInfo(store, settings, sessionPort, activeProfile.kind == ProfileKind.AMNEZIAWG)
            }
        }
        NLCard(onClick = onOpenNodes) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = NL.touch),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (activeProfile != null) {
                    CountryBadge(profileBadge(activeProfile))
                } else {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.padding(end = NL.space12).size(44.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Add, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f).padding(end = NL.space12)) {
                    Text(
                        text = activeProfile?.label ?: L(isFa, "افزودن اولین سرور", "Add your first server"),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (activeProfile == null) {
                        Text(L(isFa, "کد QR، فایل یا لینک اتصال", "QR code, file or link"),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val hop = activeProfile.chainProfileId
                            ?.let { id -> allProfiles.find { it.id == id }?.label }
                        Text(
                            text = "${activeProfile.preferredEngine.displayName} · ${activeProfile.group.displayLabel()}" +
                                (hop?.let { " · ${L(isFa, "زنجیره", "chain")}: $it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (activeProfile != null) PingChip(ms = realDelayMs ?: activeProfile.lastPingMs)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (!active) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("VPN" to "VPN", "PROXY_ONLY" to L(isFa, "فقط پروکسی", "Proxy only"))
                    .forEachIndexed { i, (mode, label) ->
                        SegmentedButton(
                            selected = mode == shownMode,
                            onClick = { store.updateSettings { it.copy(operatingMode = mode) } },
                            shape = SegmentedButtonDefaults.itemShape(i, 2),
                            modifier = Modifier.heightIn(min = NL.touch)
                        ) { Text(label) }
                    }
            }
        }
        if (!active && allProfiles.isEmpty()) {
            SectionLabel(L(isFa, "روش‌های اتصال", "Connection methods"))
            val choices = listOf(
                Triple(SettingsPage.PSIPHON, L(isFa, "سایفون", "Psiphon"), Icons.Rounded.Public),
                Triple(SettingsPage.TOR_AETHER, "Tor / Aether", Icons.Rounded.Layers),
                Triple(SettingsPage.WIREGUARD, "WireGuard", Icons.Rounded.Shield),
                Triple(SettingsPage.MASQUE, "MASQUE", Icons.Rounded.Cloud)
            )
            choices.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NL.space12)) {
                    pair.forEach { (page, label, icon) ->
                        Surface(onClick = { onOpenEngine(page) }, shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .2f))) {
                            Row(Modifier.heightIn(min = 60.dp).padding(horizontal = NL.space12),
                                verticalAlignment = Alignment.CenterVertically) {
                                if (page == SettingsPage.PSIPHON) PsiphonIcon(Modifier.size(26.dp))
                                else Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(NL.space8))
                                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (connected) {
            val down by NightLineVpnService.downlinkHistory.collectAsState()
            val up by NightLineVpnService.uplinkHistory.collectAsState()
            NLCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(L(isFa, "ترافیک زنده", "Live traffic"), style = MaterialTheme.typography.titleMedium)
                    Text(L(isFa, "۶۰ ثانیهٔ اخیر", "Last 60 seconds"), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(NL.space8))
                TrafficGraph(down, up, trafficStats.downlinkBytesPerSec, trafficStats.uplinkBytesPerSec)
                Spacer(Modifier.height(NL.space8))
                Text("↓ ${formatBytes(trafficStats.totalDownlinkBytes)}   ↑ ${formatBytes(trafficStats.totalUplinkBytes)}",
                    style = MonoSmallStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (connected && activeProfile != null && activeProfile.kind != ProfileKind.AMNEZIAWG) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                OutlinedButton(
                    enabled = !delayBusy,
                    onClick = {
                        delayBusy = true
                        scope.launch {
                            val measured = NodeAnalyzer.measureRealHttp204Delay(
                                sessionPort,
                                settings.toRuntimeOptions().realDelayUrl
                            )
                            realDelayMs = measured
                            store.recordTestResult(activeProfile.id, measured)
                            notice = if (measured > 0) null
                            else L(isFa, "پاسخ نگرفت.", "No response.")
                            delayBusy = false
                        }
                    },
                    modifier = Modifier.heightIn(min = NL.touch)
                ) {
                    Text(
                        if (delayBusy) L(isFa, "در حال تست…", "Testing…")
                        else L(isFa, "تست پینگ", "Test ping")
                    )
                }
            }
        }

        if (!active && allProfiles.any { !isUntestableRawJson(it) && it.chainProfileId == null }) {
            when (val state = smartState) {
                is SmartState.Idle -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    OutlinedButton(
                        onClick = { scope.launch { runSmartCheck() } },
                        modifier = Modifier.heightIn(min = NL.touch)
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(L(isFa, "  بهترین نود", "  Best node"))
                    }
                }
                is SmartState.Probing -> Column(
                    verticalArrangement = Arrangement.spacedBy(NL.space8)
                ) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        L(
                            isFa,
                            "در حال تست… ${state.done.size}",
                            "Testing… ${state.done.size}"
                        ),
                        style = MonoSmallStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                is SmartState.Recommended -> NLCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = NL.space12)) {
                            Text(
                                state.best.profileName,
                                style = MaterialTheme.typography.titleMedium,
                                color = LocalStatusColors.current.success,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (state.realDelayMs != null) {
                                Text("${state.realDelayMs} ms", style = MonoSmallStyle)
                            }
                        }
                        TextButton(onClick = { smartCoordinator.reset() }) {
                            Text(L(isFa, "بستن", "Close"))
                        }
                    }
                    Spacer(modifier = Modifier.height(NL.space8))
                    Button(
                        onClick = {
                            val profile = store.profiles.value
                                .find { it.id == state.best.profileId }
                            if (profile == null) {
                                smartCoordinator.reset()
                            } else {
                                store.selectProfile(profile.id)
                                onConnectProfile(profile, state.best.experimental)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    ) { Text(L(isFa, "اتصال", "Connect")) }
                    state.alternatives.forEach { candidate ->
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = NL.touch),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                candidate.profileName,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = NL.space8)
                            )
                            PingChip(ms = candidate.realDelayMs)
                            TextButton(
                                onClick = {
                                    val profile = store.profiles.value
                                        .find { it.id == candidate.profileId }
                                    if (profile != null) {
                                        store.selectProfile(profile.id)
                                        onConnectProfile(profile, candidate.experimental)
                                    }
                                }
                            ) { Text(L(isFa, "اتصال", "Connect")) }
                        }
                    }
                }
                is SmartState.Failed -> Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(NL.space8)
                ) {
                    Text(
                        state.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                    OutlinedButton(
                        onClick = {
                            smartCoordinator.reset()
                            scope.launch { runSmartCheck() }
                        },
                        modifier = Modifier.heightIn(min = NL.touch)
                    ) { Text(L(isFa, "تلاش دوباره", "Try again")) }
                }
            }
        }

    }
}

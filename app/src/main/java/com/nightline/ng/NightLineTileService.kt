package com.nightline.ng

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.nightline.ng.data.store.NightLineStore
import com.nightline.ng.engines.api.ConnectionState
import com.nightline.ng.engines.api.LogBus
import com.nightline.ng.network.vpn.NightLineVpnService

/**
 * Quick Settings tile (TileService is API 24, this app's floor).
 *
 * A tile cannot complete the VPN consent flow, so consent missing, no
 * selected profile, a broken chain or a refused foreground-service start
 * all open the app instead of pretending. Direct start only when consent
 * already exists (or proxy-only) and [SessionLauncher] accepts the same
 * session Home would. State is the live in-process service state: if the
 * process died the VPN died with it, so the tile never shows a stale
 * "connected" from storage.
 */
class NightLineTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        LogBus.init(this)
        val state = NightLineVpnService.serviceState.value
        if (state == ConnectionState.CONNECTED || state == ConnectionState.CONNECTING ||
            state == ConnectionState.VERIFYING_DATAPATH
        ) {
            // A background start can be refused even to stop a service;
            // that opens the app instead of crashing the tile.
            val stopped = runCatching {
                startService(
                    Intent(this, NightLineAppVpnService::class.java)
                        .apply { action = NightLineVpnService.ACTION_STOP }
                )
            }.onFailure { err ->
                LogBus.log("Tile", "Stop was refused by the system (${err.javaClass.simpleName}).", "ERROR")
            }.isSuccess
            if (stopped) updateTile() else openApp()
            return
        }
        val store = NightLineStore.get(applicationContext)
        val profile = store.profiles.value.find { it.id == store.selectedProfileId.value }
        val prepared = profile?.let { SessionLauncher.prepare(this, store, it).getOrNull() }
        if (prepared == null) {
            openApp()
            return
        }
        if (!prepared.proxyOnly && VpnService.prepare(this) != null) {
            // Consent needs an Activity.
            openApp()
            return
        }
        val started = runCatching {
            ContextCompat.startForegroundService(this, prepared.intent)
        }.isSuccess
        if (!started) openApp() else updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val state = NightLineVpnService.serviceState.value
        tile.label = "NightLineNG"
        tile.state = when (state) {
            ConnectionState.CONNECTED -> Tile.STATE_ACTIVE
            ConnectionState.CONNECTING, ConnectionState.VERIFYING_DATAPATH,
            ConnectionState.STOPPING -> Tile.STATE_ACTIVE
            ConnectionState.ERROR, ConnectionState.DISCONNECTED -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // No server name on a possibly locked screen.
            tile.subtitle = when (state) {
                // The mode is part of the truth: proxy-only has no TUN.
                ConnectionState.CONNECTED ->
                    if (NightLineVpnService.sessionMode.value == NightLineVpnService.MODE_PROXY_ONLY) {
                        "Proxy only"
                    } else {
                        "VPN up"
                    }
                ConnectionState.ERROR -> "Error"
                ConnectionState.DISCONNECTED -> "Off"
                else -> "Working"
            }
        }
        tile.updateTile()
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // The Intent overload throws for apps targeting API 34+.
            val pending = PendingIntent.getActivity(
                this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

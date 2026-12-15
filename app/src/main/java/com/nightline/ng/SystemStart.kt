package com.nightline.ng

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.nightline.ng.data.store.NightLineStore
import com.nightline.ng.engines.api.LogBus
import com.nightline.ng.network.vpn.NightLineVpnService

/** All callers use the same validated snapshot, including always-on and sticky starts. */
class NightLineAppVpnService : NightLineVpnService() {
    override fun loadRequest(intent: Intent?): StartRequest {
        val store = NightLineStore.get(applicationContext)
        val id = if (intent == null) store.selectedProfileId.value else intent.getStringExtra(EXTRA_ID)
        val profiles = store.profiles.value
        val profile = profiles.firstOrNull { it.id == id } ?: error("No profile selected.")
        store.chainError(profile.id)?.let { error(it) }
        val chain = profile.chainProfileId?.let { hopId ->
            profiles.find { it.id == hopId } ?: error("The chain node no longer exists.")
        }
        var options = store.settings.value.toRuntimeOptions(profile.chainProfileId)
        val proxy = options.operatingMode == MODE_PROXY_ONLY
        if (intent == null) check(!proxy) { "Always-on needs VPN mode." }
        else {
            check(proxy == intent.getBooleanExtra(EXTRA_PROXY, false)) { "Mode changed. Please reconnect." }
            if (intent.getBooleanExtra(EXTRA_FRAGMENT, false)) options = options.copy(enableFragment = true)
        }
        return StartRequest(profile, options, chain)
    }
}

/**
 * Start on boot, only when the user turned it on. BOOT_COMPLETED is one of
 * the documented background foreground-service exemptions and the service
 * type is systemExempted (not in Android 15's boot-blocked list), but OEM
 * battery managers can still refuse; that is reported, not hidden. No
 * MY_PACKAGE_REPLACED: starting after an update was not asked for.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        // Boot can be the first thing in the process; the log and crash
        // handler come first, and a store that throws is a reported start
        // error, not a crash in a broadcast receiver.
        LogBus.init(context)
        runCatching { startOnBoot(context) }.onFailure { err ->
            NightLineVpnService.reportStartError(
                "Start on boot failed (${err.javaClass.simpleName}: ${err.message})."
            )
        }
    }

    private fun startOnBoot(context: Context) {
        val store = NightLineStore.get(context)
        if (!store.settings.value.startOnBoot) return
        val profile = store.profiles.value.find { it.id == store.selectedProfileId.value }
        if (profile == null) {
            NightLineVpnService.reportStartError("Start on boot: no profile is selected.")
            return
        }
        val prepared = SessionLauncher.prepare(context, store, profile).getOrElse { err ->
            NightLineVpnService.reportStartError(
                "Start on boot: ${err.message ?: "session refused."}"
            )
            return
        }
        if (!prepared.proxyOnly && VpnService.prepare(context) != null) {
            NightLineVpnService.reportStartError(
                "Start on boot: VPN consent is missing; open the app once and approve it."
            )
            return
        }
        runCatching { ContextCompat.startForegroundService(context, prepared.intent) }
            .onFailure { err ->
                NightLineVpnService.reportStartError(
                    "Start on boot was refused by the system (${err.javaClass.simpleName})."
                )
            }
    }
}

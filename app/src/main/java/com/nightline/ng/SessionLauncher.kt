package com.nightline.ng

import android.content.Context
import android.content.Intent
import com.nightline.ng.data.store.NightLineStore
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.network.vpn.NightLineVpnService

/** Pass only a small reference through Binder. Large profiles, subscription
 * secrets and routing rules remain in app storage until the service starts. */
object SessionLauncher {
    data class Prepared(val intent: Intent, val proxyOnly: Boolean)

    fun prepare(
        context: Context,
        store: NightLineStore,
        profile: ProfileConfig,
        forceFragment: Boolean = false
    ): Result<Prepared> = runCatching {
        store.chainError(profile.id)?.let { error(it) }
        val proxy = store.settings.value.operatingMode == NightLineVpnService.MODE_PROXY_ONLY
        val intent = Intent(context, NightLineAppVpnService::class.java).apply {
            action = NightLineVpnService.ACTION_START
            putExtra(NightLineVpnService.EXTRA_ID, profile.id)
            putExtra(NightLineVpnService.EXTRA_FRAGMENT, forceFragment)
            putExtra(NightLineVpnService.EXTRA_PROXY, proxy)
        }
        Prepared(intent, proxy)
    }
}

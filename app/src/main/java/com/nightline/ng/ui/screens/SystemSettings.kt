package com.nightline.ng.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.nightline.ng.SubscriptionScheduler
import com.nightline.ng.core.design.components.NLCard
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.data.store.NightLineStore
import com.nightline.ng.network.vpn.NightLineVpnService

/**
 * Boot / always-on / background subscription update. Every control writes a
 * stored field its backend really reads: BootReceiver reads startOnBoot, the
 * scheduler is applied in the same click that saves the period. Always-on
 * has no in-app switch on purpose: Android only lets the user set it in
 * system settings, and a normal app cannot even query it while its service
 * is off (API 29+ reports it to the running service only).
 */
@Composable
internal fun SystemSettings(store: NightLineStore, settings: AppSettings) {
    val isFa = settings.isPersian
    val context = LocalContext.current
    val alwaysOn by NightLineVpnService.alwaysOn.collectAsState()
    val lockdown by NightLineVpnService.lockdown.collectAsState()
    var notice by remember { mutableStateOf<String?>(null) }

    NLCard(title = L(isFa, "شروع خودکار", "Automatic start")) {
        SettingSwitch(
            title = L(isFa, "شروع بعد از روشن‌شدن گوشی", "Start after boot"),
            checked = settings.startOnBoot,
            onCheckedChange = { value -> store.updateSettings { it.copy(startOnBoot = value) } }
        )
        Spacer(modifier = Modifier.height(NL.space8))
        if (alwaysOn != null) {
            Text(
                "Always-on · " + if (alwaysOn == true) {
                    if (lockdown == true) "lockdown" else L(isFa, "روشن", "on")
                } else {
                    L(isFa, "خاموش", "off")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(NL.space8))
        OutlinedButton(
            onClick = {
                notice = try {
                    context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
                    null
                } catch (e: ActivityNotFoundException) {
                    L(
                        isFa,
                        "باز نشد.", "Could not open."
                    )
                }
            },
            modifier = Modifier.heightIn(min = NL.touch)
        ) { Text("Always-on") }
        notice?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }

}

@Composable
internal fun SubscriptionUpdateSettings(store: NightLineStore, settings: AppSettings) {
    val isFa = settings.isPersian
    val context = LocalContext.current
    NLCard(title = L(isFa, "به‌روزرسانی پس‌زمینهٔ اشتراک", "Background subscription update")) {
        ChoiceChips(
            options = listOf(
                "0" to L(isFa, "خاموش", "Off"),
                "6" to L(isFa, "هر ۶ ساعت", "Every 6 h"),
                "12" to L(isFa, "هر ۱۲ ساعت", "Every 12 h"),
                "24" to L(isFa, "روزانه", "Daily"),
                "72" to L(isFa, "هر ۳ روز", "Every 3 days")
            ),
            selected = settings.subscriptionUpdateIntervalHours.toString(),
            onSelected = { value ->
                store.updateSettings { it.copy(subscriptionUpdateIntervalHours = value.toInt()) }
                SubscriptionScheduler.apply(context)
            }
        )
        SettingSwitch(
            title = L(isFa, "فقط شبکهٔ بدون هزینه (وای‌فای)", "Unmetered network only"),
            checked = settings.subscriptionUpdateUnmeteredOnly,
            onCheckedChange = { value ->
                store.updateSettings { it.copy(subscriptionUpdateUnmeteredOnly = value) }
                SubscriptionScheduler.apply(context)
            }
        )
    }
}

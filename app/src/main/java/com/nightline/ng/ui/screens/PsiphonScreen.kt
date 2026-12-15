package com.nightline.ng.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nightline.ng.R
import com.nightline.ng.core.design.components.NLCard
import com.nightline.ng.core.design.theme.MonoSmallStyle
import com.nightline.ng.core.design.theme.MonoStyle
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.data.store.NightLineStore
import com.nightline.ng.engines.api.*
import com.nightline.ng.engines.manager.PsiphonRegions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.UUID

@Composable
internal fun PsiphonIcon(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.ic_nl_psiphon), null, modifier)
}

private fun decodePsiphonInput(rawInput: String): String {
    val trimmed = rawInput.removePrefix("\uFEFF").trim()
    if (trimmed.startsWith("{")) return trimmed
    val compact = trimmed.replace(Regex("\\s"), "")
    val decoded = NightLineBase64.decode(compact)?.let { String(it, Charsets.UTF_8).trim() }
    return if (decoded != null && decoded.startsWith("{")) decoded else trimmed
}

@Composable
internal fun PsiphonScreen(store: NightLineStore, settings: AppSettings) {
    val fa = settings.isPersian
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("Psiphon") }
    var pastedJson by remember { mutableStateOf("") }
    var showPasteBox by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val profiles by store.profiles.collectAsState()
    val selected by store.selectedProfileId.collectAsState()

    fun importPsiphonText(rawInput: String) {
        scope.launch {
            busy = true
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = decodePsiphonInput(rawInput)
                    requireNotNull(PsiphonSettings.parse(raw))
                    val profile = ProfileConfig(
                        id = UUID.randomUUID().toString(),
                        name = name.trim().ifBlank { "Psiphon" },
                        group = "Psiphon",
                        kind = ProfileKind.PSIPHON,
                        preferredEngine = EngineType.PSIPHON,
                        rawConfig = raw
                    )
                    val existing = store.profiles.value.firstOrNull {
                        it.kind == ProfileKind.PSIPHON && it.rawConfig == raw
                    }
                    if (existing == null) store.addProfile(profile)
                    val id = existing?.id ?: profile.id
                    store.selectProfile(id)
                    check(store.selectedProfileId.value == id)
                }.isSuccess
            }
            busy = false
            if (ok) {
                pastedJson = ""
                showPasteBox = false
                message = L(fa, "پروفایل سایفون ذخیره و انتخاب شد. برای اتصال یا زنجیره‌سازی آماده است.", "Psiphon profile saved and selected. Ready for direct or hybrid chain.")
            } else {
                message = L(
                    fa,
                    "قالب JSON معتبر نیست (فیلدهای SponsorId، PropagationChannelId و EmbeddedServerEntries یا RemoteServerList با کلید امضا لازم است).",
                    "Invalid Psiphon JSON (requires SponsorId, PropagationChannelId, and EmbeddedServerEntries or signed RemoteServerList)."
                )
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        val result = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            require(result.size() + n <= PsiphonSettings.MAX_BYTES)
                            result.write(buf, 0, n)
                        }
                        result.toString("UTF-8")
                    }
                }.getOrNull()
            }
            busy = false
            if (raw == null) {
                message = L(fa, "خواندن فایل ممکن نشد یا حجم بیش از ۵۱۲ کیلوبایت است.", "Could not read file or size exceeds 512 KiB.")
            } else {
                importPsiphonText(raw)
            }
        }
    }

    // Eligible first hops INTO Psiphon (Xray/V2Ray, sing-box, MASQUE, WireGuard, Tor, Aether)
    val eligibleFirstHops = remember(profiles) {
        profiles.filter { hop ->
            hop.kind != ProfileKind.PSIPHON &&
                hop.kind != ProfileKind.AMNEZIAWG &&
                hop.preferredEngine != EngineType.AMNEZIAWG &&
                hop.chainProfileId == null &&
                !(hop.rawConfig.trim().startsWith("{") && hop.preferredEngine != EngineType.MASQUE && hop.wireGuard == null)
        }
    }

    // Eligible exit nodes when Psiphon acts as the FIRST HOP (Psiphon -> V2Ray/Xray or sing-box URI)
    val eligibleExitsAfterPsiphon = remember(profiles) {
        profiles.filter { exit ->
            exit.preferredEngine in setOf(EngineType.XRAY, EngineType.SINGBOX) &&
                exit.wireGuard == null &&
                exit.kind == ProfileKind.STANDARD_PROXY &&
                !exit.rawConfig.trim().startsWith("{")
        }
    }

    val psiphonProfiles = remember(profiles) { profiles.filter { it.kind == ProfileKind.PSIPHON } }

    NLCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PsiphonIcon(Modifier.padding(end = NL.space12).size(38.dp))
            Column(Modifier.weight(1f)) {
                Text("Psiphon · 2.0.44", style = MaterialTheme.typography.titleMedium)
                Text(
                    L(fa, "پشتیبانی از اتصال مستقیم و زنجیرهٔ ترکیبی دوطرفه", "Supports direct & bidirectional hybrid chaining"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(NL.space12))
        Text(
            L(
                fa,
                "فایل JSON مجاز سایفون (تا ۵۱۲ کیلوبایت) را انتخاب کنید یا مستقیم متن JSON / Base64 را پیست کنید. سپس می‌توانید آن را با هر نود V2Ray/Xray، Aether، Tor، MASQUE یا sing-box زنجیره کنید.",
                "Pick an authorized Psiphon JSON file (up to 512 KiB) or paste JSON / Base64 directly. You can chain it in either direction with V2Ray/Xray, Aether, Tor, MASQUE or sing-box."
            ),
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(NL.space8))
        Text(
            L(fa, "در حالت VPN از پل hev استفاده کنید (سایفون TCP است).", "Use the hev bridge in VPN mode (Psiphon is TCP-only)."),
            style = MonoSmallStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(NL.space12))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(80) },
            label = { Text(L(fa, "نام اتصال", "Connection name")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(NL.space8))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NL.space8)) {
            Button(
                onClick = { picker.launch(arrayOf("*/*")) },
                enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = NL.touch)
            ) {
                Text(L(fa, "انتخاب فایل JSON", "Choose JSON file"), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = { showPasteBox = !showPasteBox },
                enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = NL.touch)
            ) {
                Text(L(fa, "پیست متن JSON", "Paste JSON"), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (showPasteBox) {
            Spacer(Modifier.height(NL.space8))
            OutlinedTextField(
                value = pastedJson,
                onValueChange = { pastedJson = it },
                label = { Text("JSON / Base64") },
                textStyle = MonoStyle,
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(NL.space8))
            Button(
                onClick = { importPsiphonText(pastedJson) },
                enabled = !busy && pastedJson.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = NL.touch)
            ) {
                Text(L(fa, "ثبت پیکربندی سایفون", "Import Psiphon config"))
            }
        }
        message?.let {
            Spacer(Modifier.height(NL.space8))
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
    }

    if (psiphonProfiles.isEmpty()) {
        NLCard(title = L(fa, "متد ترکیبی (Hybrid Chain)", "Hybrid Chain Method")) {
            Text(
                L(
                    fa,
                    "پس از وارد کردن پیکربندی سایفون، دو حالت زنجیرهٔ ترکیبی فعال می‌شود:\n" +
                        "۱) نود اولیه → سایفون: عبور سایفون از روی Xray (با متدهای VEC)، Aether، Tor، MASQUE یا WireGuard.\n" +
                        "۲) سایفون → نود خروجی: استفاده از سایفون به عنوان لایهٔ اول برای رساندن ترافیک به سرور V2Ray/Xray یا sing-box.",
                    "Once a Psiphon config is imported, both hybrid chain modes unlock:\n" +
                        "1) First Hop -> Psiphon: tunnel Psiphon over Xray (+ Alan-RIP-Dpi VEC), Aether, Tor, MASQUE or WireGuard.\n" +
                        "2) Psiphon -> Exit Node: use Psiphon as the entry hop into any V2Ray/Xray or sing-box URI server."
                ),
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(NL.space8))
            Text(
                L(
                    fa,
                    "نودهای آماده برای زنجیره در مخزن فعلی: ${eligibleFirstHops.size} هاپ اول · ${eligibleExitsAfterPsiphon.size} خروجی V2Ray/sing-box",
                    "Ready nodes in store: ${eligibleFirstHops.size} first-hop(s) · ${eligibleExitsAfterPsiphon.size} V2Ray/sing-box exit(s)"
                ),
                style = MonoSmallStyle,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }

    psiphonProfiles.forEach { profile ->
        NLCard(onClick = { store.selectProfile(profile.id) }) {
            val configRegion = remember(profile.rawConfig) {
                PsiphonSettings.parse(profile.rawConfig)?.defaultRegion.orEmpty()
            }
            val exit = profile.psiphonRegion ?: configRegion
            val regions = remember(profile.id, exit) {
                PsiphonSettings.availableRegions(PsiphonRegions.read(context, profile.id) + listOf(configRegion, exit))
            }
            var showRegions by remember { mutableStateOf(false) }

            Row(verticalAlignment = Alignment.CenterVertically) {
                CountryBadge(exit)
                Column(Modifier.weight(1f)) {
                    Text(profile.label, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (profile.id == selected) L(fa, "انتخاب‌شده (آماده اتصال)", "Selected (ready)")
                        else L(fa, "برای انتخاب بزنید", "Tap to select"),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            Spacer(Modifier.height(NL.space12))
            Text(
                L(fa, "حالت ۱ · مسیر اول تا سایفون (Node → Psiphon)", "Mode 1 · First hop into Psiphon (Node → Psiphon)"),
                style = MaterialTheme.typography.titleSmall
            )
            val extra = profiles.filter { it.id == profile.chainProfileId && it !in eligibleFirstHops }
            ChoiceChips(
                options = listOf("" to L(fa, "مستقیم", "Direct")) +
                    (eligibleFirstHops + extra).map { it.id to "${it.label} (${it.preferredEngine.displayName})" },
                selected = profile.chainProfileId.orEmpty(),
                onSelected = { hopId ->
                    val err = store.setChainProfile(profile.id, hopId.ifEmpty { null })
                    message = err ?: L(
                        fa,
                        if (hopId.isEmpty()) "زنجیرهٔ ورودی سایفون برداشته شد." else "زنجیرهٔ Node → Psiphon ذخیره شد.",
                        if (hopId.isEmpty()) "Psiphon first hop cleared." else "Saved Node → Psiphon chain."
                    )
                }
            )

            Spacer(Modifier.height(NL.space12))
            Text(
                L(fa, "حالت ۲ · عبور نود V2Ray/sing-box از روی سایفون (Psiphon → Node)", "Mode 2 · Tunnel V2Ray/sing-box over Psiphon (Psiphon → Node)"),
                style = MaterialTheme.typography.titleSmall
            )
            if (eligibleExitsAfterPsiphon.isEmpty()) {
                Text(
                    L(fa, "برای حالت ۲ حداقل یک سرور VLESS/VMess/Trojan/sing-box در تب نودها اضافه کنید.", "Add a VLESS/VMess/Trojan/sing-box node in Nodes to use Mode 2."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val currentlyChainedExit = eligibleExitsAfterPsiphon.firstOrNull { it.chainProfileId == profile.id }
                ChoiceChips(
                    options = listOf("" to L(fa, "هیچ‌کدام", "None")) +
                        eligibleExitsAfterPsiphon.map { it.id to "${it.label} (${it.preferredEngine.displayName})" },
                    selected = currentlyChainedExit?.id.orEmpty(),
                    onSelected = { exitId ->
                        if (exitId.isEmpty()) {
                            if (currentlyChainedExit != null) {
                                store.setChainProfile(currentlyChainedExit.id, null)
                                message = L(fa, "زنجیرهٔ Psiphon → Node غیرفعال شد.", "Psiphon → Node chain cleared.")
                            }
                        } else {
                            // Clear Psiphon's own inbound chain if set, since only 1 hop is supported
                            if (profile.chainProfileId != null) store.setChainProfile(profile.id, null)
                            val err = store.setChainProfile(exitId, profile.id)
                            if (err == null) {
                                store.selectProfile(exitId)
                                message = L(
                                    fa,
                                    "زنجیرهٔ ترکیبی Psiphon → Node فعال و به عنوان نود فعال انتخاب شد.",
                                    "Hybrid Psiphon → Node chain saved and selected as active."
                                )
                            } else {
                                message = err
                            }
                        }
                    }
                )
            }

            Spacer(Modifier.height(NL.space12))
            val locale = if (fa) Locale("fa") else Locale.ENGLISH
            fun regionTitle(code: String) = if (code.isEmpty()) L(fa, "خودکار", "Automatic")
                else Locale("", code).getDisplayCountry(locale)
            Box {
                OutlinedButton(onClick = { showRegions = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(L(fa, "کشور خروجی سایفون", "Psiphon exit country") + " · " + regionTitle(exit))
                }
                DropdownMenu(expanded = showRegions, onDismissRequest = { showRegions = false }) {
                    (listOf("") + regions).forEach { code ->
                        DropdownMenuItem(
                            text = { Text(regionTitle(code)) },
                            leadingIcon = { CountryBadge(code) },
                            onClick = {
                                showRegions = false
                                if (!store.setPsiphonRegion(profile.id, code)) {
                                    message = L(fa, "ذخیره نشد", "Could not save")
                                }
                            }
                        )
                    }
                }
            }
            if (regions.isEmpty()) {
                Text(
                    L(fa, "بعد از اولین اتصال و گزارش کشورها از هسته، لیست کشورها اینجا ظاهر می‌شود.", "Reopen after connecting to see core-reported countries."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

package com.nightline.ng.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.nightline.ng.core.design.components.NLCard
import com.nightline.ng.core.design.theme.MonoStyle
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.data.manual.ManualProfileBuilder
import com.nightline.ng.data.manual.ManualProfileFields
import com.nightline.ng.data.manual.ManualProtocol
import com.nightline.ng.data.parser.UniversalConfigParser
import com.nightline.ng.data.store.NightLineStore

/**
 * Build one profile by hand. The fields are exactly the ones
 * [ManualProfileBuilder] turns into a URI or INI and the backend consumes;
 * the result still goes through the import parser, so the form can never
 * store what an import would refuse, and a duplicate is reported instead of
 * added twice. Secrets start masked.
 */
@Composable
internal fun ManualProfileScreen(
    store: NightLineStore,
    isFa: Boolean,
    onBack: () -> Unit,
    onSaved: (String) -> Unit
) {
    var protocol by remember { mutableStateOf(ManualProtocol.VLESS) }
    var fields by remember { mutableStateOf(ManualProfileFields()) }
    var error by remember { mutableStateOf<String?>(null) }

    fun set(next: ManualProfileFields) {
        fields = next
        error = null
    }

    BackHandler { onBack() }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(NL.pagePadding),
        verticalArrangement = Arrangement.spacedBy(NL.space12)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = NL.touch),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = L(isFa, "بازگشت", "Back")
                )
            }
            Text(
                L(isFa, "ساخت دستی", "By hand"),
                style = MaterialTheme.typography.headlineSmall
            )
        }

        NLCard {
            ChoiceChips(
                options = ManualProtocol.entries.map { it.name to it.label },
                selected = protocol.name,
                onSelected = { name ->
                    val next = ManualProtocol.entries.first { it.name == name }
                    protocol = next
                    set(
                        fields.copy(
                            port = next.defaultPort.toString(),
                            network = if (next == ManualProtocol.VMESS && fields.network == "kcp") {
                                "tcp"
                            } else {
                                fields.network
                            },
                            security = when (next) {
                                ManualProtocol.TROJAN -> if (fields.security == "none") "tls" else fields.security
                                ManualProtocol.VMESS -> if (fields.security == "reality") "tls" else fields.security
                                else -> fields.security
                            }
                        )
                    )
                }
            )
            Spacer(modifier = Modifier.height(NL.space8))
            ManualField(L(isFa, "نام", "Name"), fields.name, mono = false) { set(fields.copy(name = it)) }
            ManualField(
                if (protocol == ManualProtocol.WIREGUARD) "Endpoint host" else L(isFa, "سرور", "Server"),
                fields.host
            ) { set(fields.copy(host = it)) }
            ManualField(L(isFa, "پورت", "Port"), fields.port, numeric = true) { set(fields.copy(port = it)) }
        }

        NLCard(title = protocol.label) {
            when (protocol) {
                ManualProtocol.VLESS -> {
                    ManualField("ID / UUID", fields.uuid, secret = true) {
                        set(fields.copy(uuid = it))
                    }
                    ManualField("Encryption", fields.encryption) { set(fields.copy(encryption = it)) }
                    Text("Flow", style = MaterialTheme.typography.bodyLarge)
                    ChoiceChips(
                        options = ManualProfileBuilder.FLOWS.map {
                            it to it.ifBlank { L(isFa, "بدون", "none") }
                        },
                        selected = fields.flow,
                        onSelected = { set(fields.copy(flow = it)) }
                    )
                    StreamFields(fields, isFa, ::set)
                }
                ManualProtocol.TROJAN -> {
                    ManualField(
                        L(isFa, "رمز", "Password"), fields.password, secret = true
                    ) { set(fields.copy(password = it)) }
                    StreamFields(fields, isFa, ::set)
                }
                ManualProtocol.VMESS -> {
                    ManualField("UUID", fields.uuid, secret = true) {
                        set(fields.copy(uuid = it))
                    }
                    Text(L(isFa, "امنیت VMess", "VMess security"), style = MaterialTheme.typography.bodyLarge)
                    ChoiceChips(
                        options = ManualProfileBuilder.VMESS_SECURITIES.map { it to it },
                        selected = fields.vmessSecurity,
                        onSelected = { set(fields.copy(vmessSecurity = it)) }
                    )
                    Text(L(isFa, "ترنسپورت", "Transport"), style = MaterialTheme.typography.bodyLarge)
                    ChoiceChips(
                        options = ManualProfileBuilder.VMESS_NETWORKS.map { it to it },
                        selected = fields.network,
                        onSelected = { set(fields.copy(network = it)) }
                    )
                    Text("TLS", style = MaterialTheme.typography.bodyLarge)
                    ChoiceChips(
                        options = listOf("none" to "none", "tls" to "tls"),
                        selected = if (fields.security == "tls") "tls" else "none",
                        onSelected = { set(fields.copy(security = it)) }
                    )
                    if (fields.network == "grpc") {
                        ManualField("gRPC serviceName", fields.serviceName) { set(fields.copy(serviceName = it)) }
                    } else if (fields.network != "tcp") {
                        ManualField("Path", fields.path) { set(fields.copy(path = it)) }
                        ManualField("Host", fields.headerHost) { set(fields.copy(headerHost = it)) }
                    }
                    if (fields.security == "tls") {
                        ManualField("SNI", fields.sni) { set(fields.copy(sni = it)) }
                        Text("Fingerprint", style = MaterialTheme.typography.bodyLarge)
                        ChoiceChips(
                            options = ManualProfileBuilder.FINGERPRINTS.map {
                                it to it.ifBlank { L(isFa, "پیش‌فرض", "default") }
                            },
                            selected = fields.fingerprint,
                            onSelected = { set(fields.copy(fingerprint = it)) }
                        )
                        ManualField("ALPN", fields.alpn) { set(fields.copy(alpn = it)) }
                    }
                }
                ManualProtocol.SHADOWSOCKS -> {
                    Text(L(isFa, "روش", "Method"), style = MaterialTheme.typography.bodyLarge)
                    ChoiceChips(
                        options = ManualProfileBuilder.SS_METHODS.map { it to it },
                        selected = fields.method,
                        onSelected = { set(fields.copy(method = it)) }
                    )
                    ManualField(
                        L(isFa, "رمز یا کلید", "Password or key"), fields.password,
                        secret = true
                    ) { set(fields.copy(password = it)) }
                }
                ManualProtocol.SOCKS, ManualProtocol.HTTP, ManualProtocol.HTTPS_PROXY -> {
                    ManualField(L(isFa, "نام کاربری (اختیاری)", "Username (optional)"), fields.username) {
                        set(fields.copy(username = it))
                    }
                    ManualField(
                        L(isFa, "رمز (اختیاری)", "Password (optional)"), fields.password,
                        secret = true
                    ) { set(fields.copy(password = it)) }
                }
                ManualProtocol.ANYTLS -> {
                    ManualField(L(isFa, "رمز", "Password"), fields.password, secret = true) {
                        set(fields.copy(password = it))
                    }
                    ManualField("SNI", fields.sni) { set(fields.copy(sni = it)) }
                    ManualField("ALPN", fields.alpn) { set(fields.copy(alpn = it)) }
                }
                ManualProtocol.HYSTERIA2 -> {
                    ManualField(
                        L(isFa, "رمز", "Password"), fields.password, secret = true
                    ) { set(fields.copy(password = it)) }
                    ManualField("SNI", fields.sni) { set(fields.copy(sni = it)) }
                    ManualField("ALPN", fields.alpn) { set(fields.copy(alpn = it)) }
                    Text("Obfs", style = MaterialTheme.typography.bodyLarge)
                    ChoiceChips(
                        options = listOf("" to L(isFa, "بدون", "none"), "salamander" to "salamander"),
                        selected = fields.obfs,
                        onSelected = { set(fields.copy(obfs = it)) }
                    )
                    if (fields.obfs.isNotEmpty()) {
                        ManualField(
                            "Obfs password", fields.obfsPassword, secret = true
                        ) { set(fields.copy(obfsPassword = it)) }
                    }
                    InsecureSwitch(fields, isFa, ::set)
                }
                ManualProtocol.TUIC -> {
                    ManualField("UUID", fields.uuid, secret = true) {
                        set(fields.copy(uuid = it))
                    }
                    ManualField(
                        L(isFa, "رمز", "Password"), fields.password, secret = true
                    ) { set(fields.copy(password = it)) }
                    ManualField("SNI", fields.sni) { set(fields.copy(sni = it)) }
                    Text("Congestion control", style = MaterialTheme.typography.bodyLarge)
                    ChoiceChips(
                        options = listOf("bbr", "cubic", "new_reno").map { it to it },
                        selected = fields.congestionControl,
                        onSelected = { set(fields.copy(congestionControl = it)) }
                    )
                    Text("UDP relay", style = MaterialTheme.typography.bodyLarge)
                    ChoiceChips(
                        options = listOf("native", "quic").map { it to it },
                        selected = fields.udpRelayMode,
                        onSelected = { set(fields.copy(udpRelayMode = it)) }
                    )
                    InsecureSwitch(fields, isFa, ::set)
                }
                ManualProtocol.WIREGUARD -> {
                    ManualField("PrivateKey", fields.privateKey, secret = true) {
                        set(fields.copy(privateKey = it))
                    }
                    ManualField("Peer PublicKey", fields.peerPublicKey) { set(fields.copy(peerPublicKey = it)) }
                    ManualField("Address", fields.addresses) { set(fields.copy(addresses = it)) }
                    ManualField("AllowedIPs", fields.allowedIps) { set(fields.copy(allowedIps = it)) }
                    ManualField("DNS", fields.dns) { set(fields.copy(dns = it)) }
                    ManualField(
                        "PresharedKey", fields.presharedKey, secret = true
                    ) { set(fields.copy(presharedKey = it)) }
                    ManualField("MTU", fields.mtu, numeric = true) { set(fields.copy(mtu = it)) }
                    ManualField("PersistentKeepalive", fields.keepalive, numeric = true) {
                        set(fields.copy(keepalive = it))
                    }
                    ManualField("Reserved (1,2,3)", fields.reserved) { set(fields.copy(reserved = it)) }
                }
            }
        }

        if (error != null) {
            NLCard {
                Text(error!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
        }
        Button(
            onClick = {
                val group = if (protocol == ManualProtocol.WIREGUARD) "WireGuard" else "Manual"
                val raw = try {
                    ManualProfileBuilder.build(protocol, fields)
                } catch (problem: IllegalArgumentException) {
                    error = problem.message ?: L(isFa, "فرم معتبر نیست.", "The form is not valid.")
                    null
                }
                if (raw == null) {
                    // The builder message above is already showing.
                } else if (UniversalConfigParser.parsePayload(raw, group).singleOrNull() == null) {
                    error = L(
                        isFa,
                        "قبول نشد.",
                        "The parser refused it: check the keys, addresses or credential; nothing was saved."
                    )
                } else if (store.importRawText(raw, group) == 0) {
                    error = L(isFa, "همین نود در همین گروه هست.", "This node is already in this group.")
                } else {
                    store.profiles.value.find { it.rawConfig == raw && it.group == group }
                        ?.let { store.selectProfile(it.id) }
                    onSaved(
                        L(
                            isFa,
                            "${protocol.label} ذخیره و انتخاب شد. هنوز تست نشده است.",
                            "${protocol.label} saved and selected. It has not been tested yet."
                        )
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
        ) { Text(L(isFa, "ساخت و ذخیره", "Build and save")) }
    }
}

/** Xray transport and security, shared by VLESS and Trojan. */
@Composable
private fun StreamFields(
    fields: ManualProfileFields,
    isFa: Boolean,
    set: (ManualProfileFields) -> Unit
) {
    Text(L(isFa, "ترنسپورت", "Transport"), style = MaterialTheme.typography.bodyLarge)
    ChoiceChips(
        options = ManualProfileBuilder.NETWORKS.map { it to it },
        selected = fields.network,
        onSelected = { set(fields.copy(network = it)) }
    )
    Text(L(isFa, "امنیت", "Security"), style = MaterialTheme.typography.bodyLarge)
    ChoiceChips(
        options = listOf("none", "tls", "reality").map { it to it },
        selected = fields.security,
        onSelected = { set(fields.copy(security = it)) }
    )
    if (fields.security == "tls" || fields.security == "reality") {
        ManualField("SNI", fields.sni) { set(fields.copy(sni = it)) }
        Text("Fingerprint", style = MaterialTheme.typography.bodyLarge)
        ChoiceChips(
            options = ManualProfileBuilder.FINGERPRINTS.map {
                it to it.ifBlank { L(isFa, "پیش‌فرض", "default") }
            },
            selected = fields.fingerprint,
            onSelected = { set(fields.copy(fingerprint = it)) }
        )
        ManualField("ALPN", fields.alpn) { set(fields.copy(alpn = it)) }
        if (fields.security == "tls") InsecureSwitch(fields, isFa, set)
        if (fields.security == "reality") {
            ManualField("REALITY public key (pbk)", fields.publicKey) { set(fields.copy(publicKey = it)) }
            ManualField("Short ID (sid)", fields.shortId) { set(fields.copy(shortId = it)) }
            ManualField("SpiderX (spx)", fields.spiderX) { set(fields.copy(spiderX = it)) }
        }
    }
    when (fields.network) {
        "ws", "httpupgrade", "xhttp" -> {
            ManualField("Path", fields.path) { set(fields.copy(path = it)) }
            ManualField("Host", fields.headerHost) { set(fields.copy(headerHost = it)) }
            if (fields.network == "xhttp") {
                Text("XHTTP mode", style = MaterialTheme.typography.bodyLarge)
                ChoiceChips(
                    options = ManualProfileBuilder.XHTTP_MODES.map {
                        it to it.ifBlank { L(isFa, "پیش‌فرض", "default") }
                    },
                    selected = fields.mode,
                    onSelected = { set(fields.copy(mode = it)) }
                )
            }
        }
        "grpc" -> {
            ManualField("gRPC serviceName", fields.serviceName) { set(fields.copy(serviceName = it)) }
            SettingSwitch(
                title = "gRPC multiMode",
                checked = fields.mode == "multi",
                onCheckedChange = { set(fields.copy(mode = if (it) "multi" else "")) }
            )
        }
        "kcp" -> {
            ManualField("Seed", fields.seed) { set(fields.copy(seed = it)) }
            Text("Header type", style = MaterialTheme.typography.bodyLarge)
            ChoiceChips(
                options = ManualProfileBuilder.KCP_HEADER_TYPES.map { it to it },
                selected = fields.headerType,
                onSelected = { set(fields.copy(headerType = it)) }
            )
        }
    }
}

@Composable
private fun InsecureSwitch(
    fields: ManualProfileFields,
    isFa: Boolean,
    set: (ManualProfileFields) -> Unit
) {
    SettingSwitch(
        title = L(isFa, "پذیرش گواهی نامعتبر", "Allow insecure certificate"),
        checked = fields.insecure,
        onCheckedChange = { set(fields.copy(insecure = it)) }
    )
}

@Composable
private fun ManualField(
    label: String,
    value: String,
    mono: Boolean = true,
    numeric: Boolean = false,
    secret: Boolean = false,
    show: Boolean = false,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = { entered ->
            val oneLine = entered.replace("\n", "").replace("\r", "")
            onChange(if (numeric) oneLine.filter { it.isDigit() }.take(9) else oneLine)
        },
        label = { Text(label) },
        singleLine = true,
        textStyle = if (mono) MonoStyle else MaterialTheme.typography.bodyLarge,
        visualTransformation = if (secret && !show) PasswordVisualTransformation()
        else VisualTransformation.None,
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number)
        else KeyboardOptions.Default,
        modifier = Modifier.fillMaxWidth().padding(vertical = NL.space4)
    )
}

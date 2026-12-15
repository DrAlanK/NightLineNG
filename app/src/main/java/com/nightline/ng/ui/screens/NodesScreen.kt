package com.nightline.ng.ui.screens

import com.nightline.ng.engines.api.label
import com.nightline.ng.engines.api.displayLabel
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.nightline.ng.core.design.components.NLCard
import com.nightline.ng.core.design.components.PingChip
import com.nightline.ng.core.design.theme.LocalStatusColors
import com.nightline.ng.core.design.theme.MonoSmallStyle
import com.nightline.ng.core.design.theme.MonoStyle
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.data.network.NodeAnalyzer
import com.nightline.ng.data.parser.UniversalConfigParser
import com.nightline.ng.data.store.NightLineStore
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.manager.MultiCoreEngineManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private const val REAL_BATCH_LIMIT = 12

/**
 * Nodes has one job: pick a node. The list is the page; adding is one menu,
 * tests and housekeeping are one menu, and everything about a single node is
 * in that node's own menu (the v2rayNG/NekoBox layout). Tapping a row selects
 * it. Country comes from the stored profile, filled in at import; there is no
 * country button. A stored config is never shown back, so editing is the name.
 */
@Composable
fun NodesScreen(
    store: NightLineStore,
    settings: AppSettings,
    profiles: List<ProfileConfig>,
    selectedProfileId: String?,
    engineManager: MultiCoreEngineManager
) {
    val isFa = settings.isPersian
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf<String?>(null) }
    var sortMode by remember { mutableStateOf("TEST") }
    var banner by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var importInput by remember { mutableStateOf("") }
    var editId by remember { mutableStateOf<String?>(null) }
    var chainId by remember { mutableStateOf<String?>(null) }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var showExport by remember { mutableStateOf(false) }
    var confirmDuplicates by remember { mutableStateOf(false) }
    // QR/file text is untrusted: parsed and previewed by name/engine only,
    // imported solely on explicit confirmation, never auto-connected.
    var pendingImport by remember { mutableStateOf<String?>(null) }
    var showManual by remember { mutableStateOf(false) }
    var autoRunning by remember { mutableStateOf(false) }
    val autoCancel = remember { AtomicBoolean(false) }
    val qrLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents
        if (!text.isNullOrBlank()) pendingImport = text.take(1_000_000)
    }
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(16 * 1024)
                            var total = 0
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > 1_000_000) return@runCatching null
                                out.write(buffer, 0, read)
                            }
                            String(out.toByteArray(), Charsets.UTF_8)
                        }
                    }.getOrNull()
                }
                if (text.isNullOrBlank()) {
                    banner = L(isFa, "فایل خوانده نشد.", "The file could not be read.")
                } else {
                    pendingImport = text
                }
            }
        }
    }

    if (showManual) {
        ManualProfileScreen(
            store = store,
            isFa = isFa,
            onBack = { showManual = false },
            onSaved = { message ->
                showManual = false
                banner = message
            }
        )
        return
    }

    val groups = remember(profiles) { profiles.map { it.group }.distinct().sorted() }
    val activeGroup = group?.takeIf { it in groups }
    val visible = remember(profiles, activeGroup, query, sortMode) {
        val q = query.trim().lowercase()
        val filtered = profiles.filter { profile ->
            (activeGroup == null || profile.group == activeGroup) &&
                (q.isEmpty() || profile.name.lowercase().contains(q) ||
                    profile.group.lowercase().contains(q) ||
                    profile.preferredEngine.displayName.lowercase().contains(q) ||
                    profileBadge(profile).lowercase().contains(q))
        }
        when (sortMode) {
            "NAME" -> filtered.sortedWith(
                compareByDescending<ProfileConfig> { it.pinned }.thenBy { it.name.lowercase() }
            )
            "GROUP" -> filtered.sortedWith(
                compareBy<ProfileConfig> { it.group.lowercase() }.thenBy { it.name.lowercase() }
            )
            else -> NodeAnalyzer.sortByTestResults(filtered)
        }
    }

    fun imported(count: Int) {
        banner = if (count > 0) L(isFa, "$count نود اضافه شد.", "Imported $count node(s).")
        else L(isFa, "کانفیگ معتبر تازه‌ای نبود.", "No new valid config.")
    }

    fun tcpTest() {
        busy = true
        banner = L(isFa, "پینگ TCP…", "TCP ping…")
        scope.launch {
            NodeAnalyzer.measureTcpPings(visible, concurrency = 8) { id, ms ->
                store.updateProfilePing(id, ms)
            }
            busy = false
            banner = null
        }
    }

    fun realTest() {
        val targets = visible.filter { !isUntestableRawJson(it) }.take(REAL_BATCH_LIMIT)
        if (targets.isEmpty()) {
            banner = L(isFa, "نود قابل تست نیست.", "No node here can be tested.")
            return
        }
        busy = true
        banner = L(isFa, "تست واقعی ${targets.size} نود…", "Real delay, ${targets.size} node(s)…")
        scope.launch {
            val current = store.settings.value
            val base = withContext(Dispatchers.IO) {
                findFreeTestPortBlock(targets.size, current.socksPort)
            }
            if (base == null) {
                banner = L(isFa, "پورت آزاد برای تست پیدا نشد.", "No free test ports found.")
            } else {
                val options = current.toRuntimeOptions()
                engineManager.testProfiles(
                    profiles = targets,
                    options = options,
                    firstPort = base,
                    concurrency = 3,
                    probe = { _, port ->
                        NodeAnalyzer.measureRealHttp204Delay(port, options.realDelayUrl)
                    },
                    onResult = { profile, ms -> store.recordTestResult(profile.id, ms) }
                )
                banner = null
            }
            busy = false
        }
    }

    fun autoSelect() {
        autoCancel.set(false)
        busy = true
        autoRunning = true
        scope.launch {
            try {
                val outcome = runAutoSelect(
                    store = store,
                    engineManager = engineManager,
                    profiles = profiles,
                    shouldCancel = { autoCancel.get() },
                    onProgress = { done, total ->
                        banner = L(isFa, "تست واقعی $done از $total…", "Real delay $done of $total…")
                    }
                )
                banner = when {
                    outcome.cancelled -> L(isFa, "لغو شد.", "Cancelled.")
                    outcome.noPorts ->
                        L(isFa, "پورت آزاد برای تست پیدا نشد.", "No free test ports found.")
                    outcome.selectedName != null -> "${outcome.selectedName} · ${outcome.delayMs} ms"
                    outcome.tested == 0 -> L(isFa, "نود قابل تست نیست.", "No node can be tested.")
                    else -> L(isFa, "هیچ نودی جواب نداد.", "No node answered.")
                }
            } finally {
                busy = false
                autoRunning = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(NL.pagePadding),
        verticalArrangement = Arrangement.spacedBy(NL.space12)
    ) {
        PageHeader(L(isFa, "نودها", "Nodes")) {
            IconMenu(
                icon = Icons.Rounded.Add,
                description = L(isFa, "افزودن نود", "Add node"),
                entries = listOf(
                    MenuEntry(L(isFa, "کلیپ‌بورد", "Clipboard")) {
                        val clip = clipboard.getText()?.text.orEmpty()
                        imported(if (clip.isBlank()) 0 else store.importRawText(clip))
                    },
                    MenuEntry("QR") {
                        qrLauncher.launch(
                            ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        )
                    },
                    MenuEntry(L(isFa, "فایل", "File")) {
                        fileLauncher.launch(arrayOf("text/*", "application/json", "*/*"))
                    },
                    MenuEntry(L(isFa, "متن کانفیگ", "Config text")) { showImport = true },
                    null,
                    MenuEntry(L(isFa, "ساخت دستی", "By hand")) { showManual = true }
                )
            )
            OverflowMenu(
                description = L(isFa, "ابزار نودها", "Node tools"),
                entries = listOf(
                    MenuEntry("TCP", enabled = !busy && visible.isNotEmpty()) { tcpTest() },
                    MenuEntry(
                        L(isFa, "تست واقعی", "Real delay"),
                        enabled = !busy && visible.isNotEmpty()
                    ) { realTest() },
                    MenuEntry(
                        L(isFa, "انتخاب خودکار", "Auto-select"),
                        enabled = !busy && profiles.isNotEmpty()
                    ) { autoSelect() },
                    null,
                    MenuEntry(
                        L(isFa, "مرتب‌سازی: تست", "Sort: test results"),
                        checked = sortMode == "TEST"
                    ) { sortMode = "TEST" },
                    MenuEntry(
                        L(isFa, "مرتب‌سازی: نام", "Sort: name"),
                        checked = sortMode == "NAME"
                    ) { sortMode = "NAME" },
                    MenuEntry(
                        L(isFa, "مرتب‌سازی: گروه", "Sort: group"),
                        checked = sortMode == "GROUP"
                    ) { sortMode = "GROUP" },
                    null,
                    MenuEntry(
                        L(isFa, "خروجی کانفیگ‌ها", "Export configs"),
                        enabled = profiles.isNotEmpty()
                    ) { showExport = true },
                    MenuEntry(
                        L(isFa, "حذف تکراری‌ها", "Remove duplicates"),
                        enabled = profiles.isNotEmpty()
                    ) { confirmDuplicates = true }
                )
            )
        }

        SearchField(
            value = query,
            placeholder = L(isFa, "جست‌وجو", "Search"),
            clearDescription = L(isFa, "پاک کردن جست‌وجو", "Clear search"),
            onValueChange = { query = it }
        )

        if (groups.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(NL.space8)
            ) {
                FilterChip(
                    selected = activeGroup == null,
                    onClick = { group = null },
                    label = { Text(L(isFa, "همه", "All")) }
                )
                groups.forEach { name ->
                    FilterChip(
                        selected = activeGroup == name,
                        onClick = { group = name },
                        label = { Text(name.displayLabel(), maxLines = 1, softWrap = false) }
                    )
                }
            }
        }

        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (banner != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    banner!!,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
                if (autoRunning) {
                    TextButton(onClick = { autoCancel.set(true) }) {
                        Text(L(isFa, "لغو", "Cancel"))
                    }
                } else if (!busy) {
                    IconButton(onClick = { banner = null }) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = L(isFa, "بستن", "Close"),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        if (profiles.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = NL.space48),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(NL.space12)
            ) {
                Text(
                    L(isFa, "نودی نیست", "No nodes"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = {
                        val clip = clipboard.getText()?.text.orEmpty()
                        if (clip.isBlank()) showImport = true else imported(store.importRawText(clip))
                    },
                    modifier = Modifier.heightIn(min = 52.dp)
                ) { Text(L(isFa, "افزودن کانفیگ", "Add a config")) }
            }
        } else if (visible.isEmpty()) {
            Text(
                L(isFa, "نودی نیست.", "No nodes."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = NL.space24)
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(NL.space8),
                modifier = Modifier.fillMaxSize()
            ) {
                items(visible, key = { it.id }) { profile ->
                    val selected = profile.id == selectedProfileId
                    val chainError = store.chainError(profile.id)
                    NLCard(onClick = { store.selectProfile(profile.id) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CountryBadge(profileBadge(profile))
                            Column(modifier = Modifier.weight(1f).padding(end = NL.space8)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        profile.label,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (profile.pinned) {
                                        Icon(
                                            Icons.Rounded.PushPin,
                                            contentDescription = L(isFa, "پین", "Pinned"),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(start = 6.dp).size(16.dp)
                                        )
                                    }
                                }
                                Text(
                                    "${profile.preferredEngine.displayName} · ${profile.group.displayLabel()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (profile.chainProfileId != null) {
                                    Text(
                                        L(isFa, "زنجیره: ", "Chain: ") +
                                            (profiles.find { it.id == profile.chainProfileId }?.label
                                                ?: "--"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            PingChip(ms = profile.lastPingMs)
                            if (selected) {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = L(isFa, "انتخاب‌شده", "Selected"),
                                    tint = LocalStatusColors.current.success,
                                    modifier = Modifier.padding(start = 6.dp)
                                )
                            }
                            OverflowMenu(
                                description = profile.label,
                                entries = listOf(
                                    MenuEntry(
                                        if (profile.pinned) L(isFa, "برداشتن پین", "Unpin")
                                        else L(isFa, "پین", "Pin")
                                    ) { store.setPinned(profile.id, !profile.pinned) },
                                    MenuEntry(L(isFa, "تغییر نام", "Rename")) {
                                        editId = profile.id
                                    },
                                    MenuEntry(L(isFa, "زنجیره", "Chain")) { chainId = profile.id },
                                    null,
                                    MenuEntry(L(isFa, "حذف", "Delete")) { deleteId = profile.id }
                                )
                            )
                        }
                        if (chainError != null) {
                            Text(
                                chainError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text(L(isFa, "افزودن کانفیگ", "Add a config")) },
            text = {
                OutlinedTextField(
                    value = importInput,
                    onValueChange = { importInput = it },
                    label = { Text("URI / Base64 / JSON / WireGuard") },
                    textStyle = MonoStyle,
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = importInput.isNotBlank(),
                    onClick = {
                        imported(store.importRawText(importInput))
                        importInput = ""
                        showImport = false
                    }
                ) { Text(L(isFa, "افزودن", "Add")) }
            },
            dismissButton = {
                TextButton(onClick = { showImport = false }) { Text(L(isFa, "لغو", "Cancel")) }
            }
        )
    }

    val pending = pendingImport
    if (pending != null) {
        val parsed = remember(pending) { UniversalConfigParser.parsePayload(pending) }
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(L(isFa, "افزودن نود", "Add nodes")) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(NL.space4)
                ) {
                    if (parsed.isEmpty()) {
                        Text(
                            L(isFa, "کانفیگ معتبری نیست.", "No valid config."),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        Text(
                            L(isFa, "${parsed.size} نود", "${parsed.size} node(s)"),
                            style = MaterialTheme.typography.titleSmall
                        )
                        parsed.take(10).forEach { profile ->
                            Text(
                                "${profile.label} · ${profile.preferredEngine.displayName}",
                                style = MonoSmallStyle,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = parsed.isNotEmpty(),
                    onClick = {
                        imported(store.importRawText(pending))
                        pendingImport = null
                    }
                ) { Text(L(isFa, "افزودن", "Add")) }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) { Text(L(isFa, "لغو", "Cancel")) }
            }
        )
    }

    if (showExport) {
        AlertDialog(
            onDismissRequest = { showExport = false },
            title = { Text(L(isFa, "خروجی کانفیگ‌ها", "Export configs")) },
            text = {
                Text(
                    L(isFa, "${profiles.size} نود", "${profiles.size} node(s)"),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        clipboard.setText(
                            AnnotatedString(store.exportRawConfigs(includeSecrets = true))
                        )
                        banner = L(isFa, "کپی شد.", "Copied.")
                        showExport = false
                    }) { Text(L(isFa, "با کلیدها", "With keys")) }
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(store.exportRawConfigs()))
                        banner = L(isFa, "کپی شد.", "Copied.")
                        showExport = false
                    }) { Text(L(isFa, "کپی", "Copy")) }
                }
            },
            dismissButton = {
                TextButton(onClick = { showExport = false }) { Text(L(isFa, "لغو", "Cancel")) }
            }
        )
    }

    if (confirmDuplicates) {
        AlertDialog(
            onDismissRequest = { confirmDuplicates = false },
            title = { Text(L(isFa, "حذف تکراری‌ها", "Remove duplicates")) },
            confirmButton = {
                TextButton(onClick = {
                    val removed = store.removeDuplicateProfiles()
                    banner = L(isFa, "$removed تکراری حذف شد.", "Removed $removed duplicate(s).")
                    confirmDuplicates = false
                }) { Text(L(isFa, "حذف", "Remove")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDuplicates = false }) {
                    Text(L(isFa, "لغو", "Cancel"))
                }
            }
        )
    }

    val editing = profiles.find { it.id == editId }
    if (editing != null) {
        var name by remember(editing.id) { mutableStateOf(editing.name) }
        AlertDialog(
            onDismissRequest = { editId = null },
            title = { Text(L(isFa, "تغییر نام", "Rename")) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(L(isFa, "نام", "Name")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        store.updateProfile(editing.copy(name = name.trim()))
                        editId = null
                    }
                ) { Text(L(isFa, "ذخیره", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = { editId = null }) { Text(L(isFa, "لغو", "Cancel")) }
            }
        )
    }

    val chaining = profiles.find { it.id == chainId }
    if (chaining != null) {
        AlertDialog(
            onDismissRequest = { chainId = null },
            title = { Text(L(isFa, "زنجیره", "Chain")) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(NL.space4)
                ) {
                    Text(
                        chaining.label,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(
                        onClick = {
                            banner = store.setChainProfile(chaining.id, null)
                            chainId = null
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = NL.touch)
                    ) { Text(L(isFa, "بدون زنجیره", "No chain")) }
                    profiles.filter { it.id != chaining.id }.forEach { hop ->
                        TextButton(
                            onClick = {
                                banner = store.setChainProfile(chaining.id, hop.id)
                                chainId = null
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = NL.touch)
                        ) {
                            Text(
                                (if (chaining.chainProfileId == hop.id) L(isFa, "انتخاب‌شده · ", "Selected · ") else "") +
                                    "${hop.label} · ${hop.preferredEngine.displayName}",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { chainId = null }) { Text(L(isFa, "بستن", "Close")) }
            }
        )
    }

    val deleting = profiles.find { it.id == deleteId }
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text(L(isFa, "حذف نود", "Delete node")) },
            text = { Text(deleting.label, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = {
                    store.deleteProfile(deleting.id)
                    deleteId = null
                }) { Text(L(isFa, "حذف", "Delete")) }
            },
            dismissButton = {
                TextButton(onClick = { deleteId = null }) { Text(L(isFa, "لغو", "Cancel")) }
            }
        )
    }
}

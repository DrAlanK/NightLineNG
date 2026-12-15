package com.nightline.ng.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import com.nightline.ng.core.design.theme.LocalStatusColors
import com.nightline.ng.core.design.theme.MonoSmallStyle
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.engines.api.ConnectionState
import com.nightline.ng.engines.api.LogBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun LogScreen(
    settings: AppSettings,
    connectionState: ConnectionState,
    modifier: Modifier = Modifier
) {
    val isFa = settings.isPersian
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val logs by LogBus.entries.collectAsState()
    var levelFilter by remember { mutableStateOf("ALL") }
    var tagFilter by remember { mutableStateOf("ALL") }
    var query by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    val levels = remember(logs) { logs.map { it.level }.distinct().sorted() }
    val tags = remember(logs) { logs.map { it.tag }.distinct().sorted() }
    val hasCrash = remember(logs) { logs.any { it.tag == "Crash" } }
    val visible = remember(logs, levelFilter, tagFilter, query) {
        val q = query.trim()
        logs.filter { entry ->
            val levelOk = when (levelFilter) {
                "ALL" -> true
                "CRASH" -> entry.tag == "Crash"
                else -> entry.level == levelFilter
            }
            val tagOk = tagFilter == "ALL" || entry.tag == tagFilter
            val queryOk = q.isEmpty() ||
                entry.tag.contains(q, true) ||
                entry.level.contains(q, true) ||
                entry.message.contains(q, true)
            levelOk && tagOk && queryOk
        }.asReversed()
    }

    fun exportText(): String = LogBus.redact(
        visible.asReversed().joinToString("\n") {
            "[${it.timestamp}] ${it.level}/${it.tag}: ${it.message}"
        }
    )

    val saveFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                            out.write(exportText().toByteArray(Charsets.UTF_8))
                            out.flush()
                        } != null
                    }.getOrDefault(false)
                }
                notice = if (ok) L(isFa, "فایل لاگ ذخیره شد (${visible.size} خط).", "Log saved (${visible.size} lines).")
                else L(isFa, "ذخیره فایل لاگ ناموفق بود.", "Could not save log file.")
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(NL.space8)
    ) {
        Text(
            "${connectionState.name} · 127.0.0.1:${settings.socksPort} · ${visible.size}/${logs.size} · Deep=${if (settings.deepLogging) "ON" else "OFF"}",
            style = MonoSmallStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = NL.space8)) {
                SearchField(
                    value = query,
                    placeholder = L(isFa, "جست‌وجو در لاگ‌ها", "Search logs"),
                    clearDescription = L(isFa, "پاک کردن جست‌وجو", "Clear search"),
                    onValueChange = { query = it }
                )
            }
            IconButton(
                enabled = visible.isNotEmpty(),
                onClick = {
                    clipboard.setText(AnnotatedString(exportText()))
                    notice = L(isFa, "${visible.size} خط کپی شد.", "Copied ${visible.size} line(s).")
                }
            ) { Icon(Icons.Rounded.ContentCopy, contentDescription = L(isFa, "کپی", "Copy")) }
            IconButton(
                enabled = visible.isNotEmpty(),
                onClick = {
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    saveFileLauncher.launch("nightline-log-$stamp.txt")
                }
            ) { Icon(Icons.Rounded.SaveAlt, contentDescription = L(isFa, "ذخیره فایل", "Save file")) }
            IconButton(
                enabled = visible.isNotEmpty(),
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "NightLineNG deep log")
                        putExtra(Intent.EXTRA_TEXT, exportText())
                    }
                    runCatching {
                        context.startActivity(
                            Intent.createChooser(send, L(isFa, "اشتراک لاگ", "Share log"))
                        )
                    }.onFailure { notice = L(isFa, "برنامه‌ای برای اشتراک نیست.", "No app to share with.") }
                }
            ) { Icon(Icons.Rounded.Share, contentDescription = L(isFa, "اشتراک", "Share")) }
            IconButton(enabled = logs.isNotEmpty(), onClick = { confirmClear = true }) {
                Icon(Icons.Rounded.Delete, contentDescription = L(isFa, "پاک کردن لاگ", "Clear log"))
            }
        }
        // Level filter row
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(NL.space8)
        ) {
            FilterChip(
                selected = levelFilter == "ALL",
                onClick = { levelFilter = "ALL" },
                label = { Text(L(isFa, "همه سطوح", "All levels")) }
            )
            if (hasCrash) {
                FilterChip(
                    selected = levelFilter == "CRASH",
                    onClick = { levelFilter = "CRASH" },
                    label = { Text(L(isFa, "کرش", "Crash")) }
                )
            }
            levels.forEach { level ->
                FilterChip(
                    selected = levelFilter == level,
                    onClick = { levelFilter = level },
                    label = { Text(level) }
                )
            }
        }
        // Module / Subsystem filter row (Network, Alan-RIP-Dpi, OOB, Psiphon, Xray, hev, etc.)
        if (tags.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(NL.space8)
            ) {
                FilterChip(
                    selected = tagFilter == "ALL",
                    onClick = { tagFilter = "ALL" },
                    label = { Text(L(isFa, "همه بخش‌ها", "All modules")) }
                )
                tags.forEach { tag ->
                    FilterChip(
                        selected = tagFilter == tag,
                        onClick = { tagFilter = tag },
                        label = { Text(tag) }
                    )
                }
            }
        }
        if (notice != null) {
            Text(notice!!, style = MaterialTheme.typography.bodySmall)
        }
        if (visible.isEmpty()) {
            Text(
                L(isFa, "خطی نیست.", "No lines."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = NL.space24)
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(visible, key = { it.id }) { entry ->
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = NL.space8)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(NL.space8)) {
                            Text(
                                if (entry.timestamp.length >= 23) entry.timestamp.substring(5, 23)
                                else entry.timestamp,
                                style = MonoSmallStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                entry.level,
                                style = MonoSmallStyle,
                                color = when (entry.level) {
                                    "ERROR" -> MaterialTheme.colorScheme.error
                                    "WARN", "WARNING" -> LocalStatusColors.current.warning
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            Text(
                                entry.tag,
                                style = MonoSmallStyle,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        SelectionContainer {
                            Text(
                                entry.message,
                                style = MonoSmallStyle,
                                color = if (entry.level == "ERROR") MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(L(isFa, "پاک کردن لاگ", "Clear log")) },
            text = {
                Text(
                    L(isFa, "${logs.size} خط", "${logs.size} line(s)"),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    LogBus.clear()
                    levelFilter = "ALL"
                    tagFilter = "ALL"
                    notice = null
                    confirmClear = false
                }) { Text(L(isFa, "پاک کردن", "Clear")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(L(isFa, "لغو", "Cancel")) }
            }
        )
    }
}

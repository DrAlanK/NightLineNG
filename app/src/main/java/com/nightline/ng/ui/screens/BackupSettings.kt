package com.nightline.ng.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nightline.ng.core.design.components.NLCard
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.data.store.BackupCodec
import com.nightline.ng.data.store.NightLineStore
import com.nightline.ng.data.store.ValidatedBackup
import com.nightline.ng.engines.api.ConnectionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full backup and restore through the system document picker.
 *
 * The file is unencrypted and holds every secret the app has, so export asks
 * first and says exactly that, the contents are never logged or shown, and
 * restore shows only counts and the date before a second explicit
 * confirmation replaces everything. A live session must be stopped first:
 * swapping the profile under a running tunnel would leave the UI describing
 * a node that is not running.
 */
@Composable
internal fun BackupSettings(
    store: NightLineStore,
    settings: AppSettings,
    connectionState: ConnectionState
) {
    val isFa = settings.isPersian
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profiles by store.profiles.collectAsState()
    val subscriptions by store.subscriptions.collectAsState()
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmExport by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<ValidatedBackup?>(null) }
    val sessionLive = connectionState != ConnectionState.DISCONNECTED &&
        connectionState != ConnectionState.ERROR

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) {
            status = L(isFa, "لغو شد.", "Cancelled.")
        } else {
            busy = true
            scope.launch {
                val written = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = store.exportBackupJson().toByteArray(Charsets.UTF_8)
                        val out = context.contentResolver.openOutputStream(uri, "wt")
                            ?: return@runCatching false
                        out.use { stream ->
                            stream.write(bytes)
                            stream.flush()
                        }
                        true
                    }.getOrDefault(false)
                }
                busy = false
                status = if (written) {
                    L(
                        isFa,
                        "بکاپ نوشته شد.", "Backup written."
                    )
                } else {
                    L(isFa, "فایل نوشته نشد.", "The file could not be written.")
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: throw IllegalArgumentException("The file could not be opened.")
                        val bytes = input.use { stream ->
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(16 * 1024)
                            var total = 0
                            while (true) {
                                val read = stream.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > BackupCodec.MAX_BACKUP_BYTES) {
                                    throw IllegalArgumentException("The file is larger than 16 MB.")
                                }
                                out.write(buffer, 0, read)
                            }
                            out.toByteArray()
                        }
                        store.decodeBackup(String(bytes, Charsets.UTF_8))
                    }
                }
                busy = false
                result.fold(
                    onSuccess = { pending = it },
                    onFailure = { problem ->
                        // Validation messages name a field, never a value;
                        // anything else is reported without its message.
                        status = (problem as? IllegalArgumentException)?.message
                            ?: L(isFa, "فایل خوانده نشد.", "The file could not be read.")
                    }
                )
            }
        }
    }

    NLCard(title = L(isFa, "بکاپ و بازیابی", "Backup and restore")) {
        Text(
            L(
                isFa,
                "${profiles.size} نود · ${subscriptions.size} اشتراک", "${profiles.size} node(s) · ${subscriptions.size} subscription(s)"
            ),
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(modifier = Modifier.height(NL.space12))
        Button(
            enabled = !busy,
            onClick = { confirmExport = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
        ) { Text(L(isFa, "گرفتن بکاپ", "Write a backup")) }
        Spacer(modifier = Modifier.height(NL.space8))
        OutlinedButton(
            enabled = !busy && !sessionLive,
            onClick = { importLauncher.launch(arrayOf("application/json", "text/*", "*/*")) },
            modifier = Modifier.fillMaxWidth().heightIn(min = NL.touch)
        ) { Text(L(isFa, "بازیابی از فایل", "Restore from a file")) }
        if (sessionLive) {
            Text(
                L(
                    isFa,
                    "برای بازیابی اول اتصال را قطع کنید.",
                    "Disconnect first to restore."
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (busy) {
            Text(
                L(isFa, "در حال انجام…", "Working…"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (status != null) {
            Spacer(modifier = Modifier.height(NL.space8))
            Text(status!!, style = MaterialTheme.typography.bodyMedium)
        }
    }

    if (confirmExport) {
        AlertDialog(
            onDismissRequest = { confirmExport = false },
            title = { Text(L(isFa, "بکاپ رمزنگاری‌نشده", "Unencrypted backup")) },
            text = {
                Text(
                    L(
                        isFa,
                        "شامل همهٔ کلیدها و اشتراک‌هاست.", "Includes every key and subscription."
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmExport = false
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    exportLauncher.launch("nightline-ng-backup-$stamp.json")
                }) { Text(L(isFa, "انتخاب فایل", "Pick the file")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmExport = false }) { Text(L(isFa, "لغو", "Cancel")) }
            }
        )
    }

    val restoring = pending
    if (restoring != null) {
        val backup = restoring.backup
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(L(isFa, "جایگزینی همه‌چیز؟", "Replace everything?")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(NL.space4)) {
                    Text(
                        L(
                            isFa,
                            "${formatDateTime(backup.createdAtMillis)} · ${backup.profiles.size} نود · ${backup.subscriptions.size} اشتراک", "${formatDateTime(backup.createdAtMillis)} · ${backup.profiles.size} node(s) · ${backup.subscriptions.size} subscription(s)"
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (restoring.clearedChains > 0) {
                        Text(
                            L(
                                isFa,
                                "${restoring.clearedChains} زنجیرهٔ نامعتبر در فایل پاک می‌شود.",
                                "${restoring.clearedChains} invalid chain(s) in the file will be cleared."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && !sessionLive,
                    onClick = {
                        pending = null
                        busy = true
                        scope.launch {
                            val problem = withContext(Dispatchers.IO) { store.restoreBackup(restoring) }
                            busy = false
                            status = problem ?: L(
                                isFa,
                                "بازیابی شد.", "Restored."
                            )
                        }
                    }
                ) { Text(L(isFa, "بازیابی", "Restore")) }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text(L(isFa, "لغو", "Cancel")) }
            }
        )
    }
}

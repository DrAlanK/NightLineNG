package com.nightline.ng.ui.screens

import com.nightline.ng.engines.api.displayLabel
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nightline.ng.core.design.components.NLCard
import com.nightline.ng.core.design.components.formatBytes
import com.nightline.ng.core.design.theme.MonoSmallStyle
import com.nightline.ng.core.design.theme.MonoStyle
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.data.model.SubscriptionItem
import com.nightline.ng.data.store.NightLineStore
import kotlinx.coroutines.launch

/**
 * Subscriptions: the list, one add action, refresh on the row and the rest in
 * the row's menu. The address is a secret and is never printed here, not even
 * its host; usage and expiry appear only where the panel sent them.
 */
@Composable
fun SubscriptionsScreen(
    store: NightLineStore,
    isPersian: Boolean,
    subscriptions: List<SubscriptionItem>
) {
    val isFa = isPersian
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showAdd by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var editId by remember { mutableStateOf<String?>(null) }

    fun openLink(link: String) {
        val opened = runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        }.isSuccess
        if (!opened) status = L(isFa, "مرورگری نیست.", "No browser.")
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(NL.pagePadding),
        verticalArrangement = Arrangement.spacedBy(NL.space12)
    ) {
        PageHeader(L(isFa, "اشتراک‌ها", "Subscriptions")) {
            IconButton(onClick = { showAdd = true }) {
                Icon(Icons.Rounded.Add, contentDescription = L(isFa, "افزودن اشتراک", "Add subscription"))
            }
            OverflowMenu(
                description = L(isFa, "ابزار اشتراک", "Subscription tools"),
                entries = listOf(
                    MenuEntry(
                        L(isFa, "به‌روزرسانی موعدرسیده‌ها", "Refresh due"),
                        enabled = !busy && subscriptions.isNotEmpty()
                    ) {
                        busy = true
                        scope.launch {
                            val results = store.refreshDueSubscriptions()
                            busy = false
                            status = if (results.isEmpty()) {
                                L(isFa, "اشتراک موعدرسیده‌ای نیست.", "No subscription is due.")
                            } else {
                                results.values.joinToString("\n")
                            }
                        }
                    }
                )
            )
        }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (status != null) {
            Text(status!!, style = MaterialTheme.typography.bodySmall)
        }

        if (subscriptions.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = NL.space48),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(NL.space12)
            ) {
                Text(
                    L(isFa, "اشتراکی نیست", "No subscriptions"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = { showAdd = true }, modifier = Modifier.heightIn(min = 52.dp)) {
                    Text(L(isFa, "افزودن اشتراک", "Add subscription"))
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(NL.space8),
                modifier = Modifier.fillMaxSize()
            ) {
                items(subscriptions, key = { it.id }) { sub ->
                    NLCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = NL.space8)) {
                                Text(
                                    (sub.title?.ifBlank { null } ?: sub.name).displayLabel(),
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    L(isFa, "${sub.nodeCount} نود", "${sub.nodeCount} nodes") +
                                        " · " + formatDateTime(sub.lastUpdatedMillis) +
                                        if (sub.updateIntervalHours > 0) {
                                            " · " + L(
                                                isFa,
                                                "هر ${sub.updateIntervalHours} ساعت",
                                                "every ${sub.updateIntervalHours} h"
                                            )
                                        } else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                enabled = !busy,
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        status = store.refreshSubscription(sub.id)
                                        busy = false
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = L(isFa, "به‌روزرسانی", "Refresh")
                                )
                            }
                            OverflowMenu(
                                description = sub.name.displayLabel(),
                                entries = listOf(
                                    MenuEntry(L(isFa, "ویرایش", "Edit"), enabled = !busy) {
                                        editId = sub.id
                                    },
                                    sub.webPageUrl?.takeIf { isHttpUrl(it) }?.let { link ->
                                        MenuEntry(L(isFa, "صفحهٔ پنل", "Panel page")) {
                                            openLink(link)
                                        }
                                    },
                                    sub.supportUrl?.takeIf { isHttpUrl(it) }?.let { link ->
                                        MenuEntry(L(isFa, "پشتیبانی", "Support")) { openLink(link) }
                                    },
                                    null,
                                    MenuEntry(L(isFa, "حذف", "Delete")) { deleteId = sub.id }
                                )
                            )
                        }

                        val used = (sub.uploadBytes ?: 0L) + (sub.downloadBytes ?: 0L)
                        val total = sub.totalBytes ?: 0L
                        if (sub.uploadBytes != null || sub.downloadBytes != null || total > 0L) {
                            Spacer(modifier = Modifier.height(NL.space8))
                            if (total > 0L) {
                                LinearProgressIndicator(
                                    progress = { (used.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(6.dp)
                                )
                                Spacer(modifier = Modifier.height(NL.space4))
                            }
                            Text(
                                "↑ ${formatBytes(sub.uploadBytes ?: 0L)} · " +
                                    "↓ ${formatBytes(sub.downloadBytes ?: 0L)}" +
                                    if (total > 0L) " · ${formatBytes(used)} / ${formatBytes(total)}"
                                    else "",
                                style = MonoSmallStyle
                            )
                        }
                        if (sub.expireEpochSeconds != null) {
                            val expireMillis = sub.expireEpochSeconds * 1000L
                            val days = (expireMillis - System.currentTimeMillis()) / 86_400_000L
                            Text(
                                L(isFa, "انقضا: ", "Expires: ") + formatDateTime(expireMillis) +
                                    " · " + if (days >= 0) {
                                        L(isFa, "$days روز", "$days day(s)")
                                    } else {
                                        L(isFa, "منقضی", "expired")
                                    },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (days < 0) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (sub.lastError != null) {
                            Text(
                                sub.lastError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text(L(isFa, "اشتراک جدید", "New subscription")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(NL.space8)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(L(isFa, "نام", "Name")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("URL") },
                        textStyle = MonoStyle,
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (url.trim().startsWith("http://")) {
                        Text(
                            L(
                                isFa,
                                "HTTP بدون رمزنگاری است.", "Plain HTTP."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = url.isNotBlank(),
                    onClick = {
                        val enteredName = name
                        val enteredUrl = url
                        showAdd = false
                        name = ""
                        url = ""
                        busy = true
                        scope.launch {
                            status = store.addAndSyncSubscription(enteredName, enteredUrl)
                            busy = false
                        }
                    }
                ) { Text(L(isFa, "ذخیره و همگام‌سازی", "Add and sync")) }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text(L(isFa, "لغو", "Cancel")) }
            }
        )
    }

    val editing = subscriptions.find { it.id == editId }
    if (editing != null) {
        EditSubscriptionDialog(
            store = store,
            sub = editing,
            isFa = isFa,
            onDismiss = { editId = null },
            onSaved = { refresh ->
                editId = null
                if (refresh) {
                    busy = true
                    scope.launch {
                        status = store.refreshSubscription(editing.id)
                        busy = false
                    }
                } else {
                    status = L(isFa, "اشتراک ذخیره شد.", "Subscription saved.")
                }
            }
        )
    }

    val deleting = subscriptions.find { it.id == deleteId }
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text(L(isFa, "حذف اشتراک", "Delete subscription")) },
            text = {
                Text(
                    deleting.name.displayLabel() + "\n" + L(
                        isFa,
                        "نودهایی که این اشتراک آورده هم حذف می‌شوند.",
                        "The nodes this subscription brought in are deleted too."
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    store.deleteSubscription(deleting.id)
                    status = L(isFa, "اشتراک حذف شد.", "Subscription deleted.")
                    deleteId = null
                }) { Text(L(isFa, "حذف", "Delete")) }
            },
            dismissButton = {
                TextButton(onClick = { deleteId = null }) { Text(L(isFa, "لغو", "Cancel")) }
            }
        )
    }
}

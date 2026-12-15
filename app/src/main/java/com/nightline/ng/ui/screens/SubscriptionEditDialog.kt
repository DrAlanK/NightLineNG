package com.nightline.ng.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.nightline.ng.core.design.theme.MonoStyle
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.data.model.SubscriptionItem
import com.nightline.ng.data.store.NightLineStore

/**
 * Edit one subscription: name, address, user agent and the due interval.
 * The address is a secret, so it starts masked; validation and the rename
 * of its nodes live in [NightLineStore.editSubscription] and its error is
 * shown here instead of closing on a guess.
 */
@Composable
internal fun EditSubscriptionDialog(
    store: NightLineStore,
    sub: SubscriptionItem,
    isFa: Boolean,
    onDismiss: () -> Unit,
    onSaved: (refresh: Boolean) -> Unit
) {
    var name by remember(sub.id) { mutableStateOf(sub.name) }
    var url by remember(sub.id) { mutableStateOf(sub.url) }
    var userAgent by remember(sub.id) { mutableStateOf(sub.userAgent) }
    var interval by remember(sub.id) { mutableStateOf(sub.updateIntervalHours.toString()) }
    var error by remember(sub.id) { mutableStateOf<String?>(null) }

    fun save(refresh: Boolean) {
        val hours = interval.trim().toIntOrNull()
        if (hours == null) {
            error = L(isFa, "بازه باید عدد ساعت باشد؛ ۰ یعنی بدون موعد خودکار.", "The interval must be hours; 0 means no due refresh.")
            return
        }
        val problem = store.editSubscription(sub.id, name, url, userAgent, hours)
        if (problem != null) error = problem else onSaved(refresh)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L(isFa, "ویرایش اشتراک", "Edit subscription")) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(NL.space8)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { Text(L(isFa, "نام", "Name")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.trim(); error = null },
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
                OutlinedTextField(
                    value = userAgent,
                    onValueChange = { userAgent = it.replace("\n", "").replace("\r", ""); error = null },
                    label = { Text(L(isFa, "User-Agent (خالی = پیش‌فرض)", "User-Agent (blank = default)")) },
                    textStyle = MonoStyle,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = interval,
                    onValueChange = { interval = it.filter { c -> c.isDigit() }.take(4); error = null },
                    label = { Text(L(isFa, "بازهٔ موعد (ساعت، ۰ = خاموش)", "Due interval (hours, 0 = off)")) },
                    textStyle = MonoStyle,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { save(refresh = true) }) {
                    Text(L(isFa, "ذخیره و به‌روزرسانی", "Save and refresh"))
                }
                TextButton(onClick = { save(refresh = false) }) {
                    Text(L(isFa, "ذخیره", "Save"))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(L(isFa, "لغو", "Cancel")) }
        }
    )
}

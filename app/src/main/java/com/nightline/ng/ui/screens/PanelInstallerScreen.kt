package com.nightline.ng.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.nightline.ng.core.design.components.NLCard
import com.nightline.ng.core.design.theme.MonoSmallStyle
import com.nightline.ng.core.design.theme.MonoStyle
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.data.installer.CloudflarePanelInstaller
import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.data.store.NightLineStore
import kotlinx.coroutines.launch

/**
 * Settings detail page: install a NightLine panel into the user's own
 * Cloudflare account, from the bundle inside this APK. Nothing is fetched
 * from the hosted installer or from GitHub at runtime.
 *
 * Token and result live in plain `remember`, never rememberSaveable: a
 * process death must not restore a Cloudflare token or an admin password
 * from saved instance state. The token field is cleared on success and the
 * user is told to revoke the token; it is kept on error only so the same
 * attempt can be retried idempotently.
 */
@Composable
internal fun PanelInstallerSettings(store: NightLineStore, settings: AppSettings) {
    val isFa = settings.isPersian
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val installer = remember { CloudflarePanelInstaller(context.applicationContext) }

    var token by remember { mutableStateOf("") }
    var accounts by remember { mutableStateOf<List<CloudflarePanelInstaller.Account>>(emptyList()) }
    var accountId by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf<CloudflarePanelInstaller.Attempt?>(null) }
    var progress by remember { mutableStateOf<CloudflarePanelInstaller.Progress?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<CloudflarePanelInstaller.Result?>(null) }
    var target by remember { mutableStateOf(CloudflarePanelInstaller.Target.WORKERS) }
    val pages = target == CloudflarePanelInstaller.Target.PAGES

    fun stepLabel(step: CloudflarePanelInstaller.Step): String = when (step) {
        CloudflarePanelInstaller.Step.ACCOUNT -> L(isFa, "حساب و زیردامنه", "Account and subdomain")
        CloudflarePanelInstaller.Step.PACKAGE -> L(isFa, "بستهٔ پنل داخل برنامه", "Bundled panel package")
        CloudflarePanelInstaller.Step.STORAGE -> L(isFa, "فضای KV اختصاصی", "Dedicated KV namespace")
        CloudflarePanelInstaller.Step.SECURITY -> L(isFa, "رمز مدیریت و قفل راه‌اندازی", "Admin password and setup lock")
        CloudflarePanelInstaller.Step.WORKER -> if (pages) L(isFa, "ساخت پروژهٔ Pages", "Pages project") else L(isFa, "ارسال Worker", "Worker upload")
        CloudflarePanelInstaller.Step.PUBLISH -> if (pages) L(isFa, "انتشار pages.dev", "pages.dev deployment") else L(isFa, "فعال‌سازی workers.dev", "workers.dev publish")
        CloudflarePanelInstaller.Step.VERIFY -> L(isFa, "بررسی پاسخ پنل", "Panel health check")
    }

    fun fail(e: Throwable) {
        error = (e as? CloudflarePanelInstaller.InstallException)?.message
            ?: L(isFa, "نصب کامل نشد؛ منابع حساب را بررسی کنید.", "Install did not finish; check the account resources.")
    }

    NLCard(
        title = L(isFa, "نصب پنل NightLine", "Install a NightLine panel"),
        subtitle = "Cloudflare Workers / Pages · ${CloudflarePanelInstaller.PANEL_VERSION}"
    ) {
        if (settings.panelUrl.isNotBlank()) {
            Spacer(modifier = Modifier.height(NL.space8))
            Text(settings.panelUrl, style = MonoSmallStyle)
            OutlinedButton(
                onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(settings.panelUrl)))
                },
                modifier = Modifier.heightIn(min = NL.touch)
            ) { Text(L(isFa, "باز کردن پنل ذخیره‌شده", "Open the saved panel")) }
        }
        Spacer(modifier = Modifier.height(NL.space8))
        if (result == null) {
            ChoiceChips(
                options = listOf("WORKERS" to "Workers — workers.dev", "PAGES" to "Pages — pages.dev"),
                selected = target.name,
                onSelected = { value ->
                    if (!busy && value != target.name) {
                        // Separate token template and seed: an attempt never
                        // crosses targets, and the old token lacks the new
                        // target's permission, so accounts are rechecked.
                        target = CloudflarePanelInstaller.Target.valueOf(value)
                        attempt = null; accounts = emptyList(); accountId = null
                        progress = null; error = null
                    }
                }
            )
            Spacer(modifier = Modifier.height(NL.space8))
        }
        Text(
            "Account Analytics · Read\nAccount Settings · Read\n" +
                (if (pages) "Cloudflare Pages · Edit" else "Workers Scripts · Edit") +
                "\nWorkers KV Storage · Edit",
            style = MonoSmallStyle
        )
        Spacer(modifier = Modifier.height(NL.space8))
        OutlinedButton(
            onClick = {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(
                        if (pages) CloudflarePanelInstaller.PAGES_TOKEN_TEMPLATE_URL
                        else CloudflarePanelInstaller.TOKEN_TEMPLATE_URL
                    ))
                )
            },
            modifier = Modifier.heightIn(min = NL.touch)
        ) { Text(L(isFa, "ساخت توکن با همین مجوزها", "Create the token with these permissions")) }

        if (result == null) {
            Spacer(modifier = Modifier.height(NL.space12))
            OutlinedTextField(
                value = token,
                onValueChange = {
                    token = it; error = null
                    // A different token is a different account set; an attempt
                    // must never cross tokens or accounts.
                    accounts = emptyList(); accountId = null; attempt = null
                },
                label = { Text(L(isFa, "توکن API کلادفلر", "Cloudflare API token")) },
                singleLine = true,
                enabled = !busy,
                visualTransformation = PasswordVisualTransformation(),
                textStyle = MonoStyle,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(NL.space8))
            if (accounts.isEmpty()) {
                Button(
                    onClick = {
                        when (installer.tokenProblem(token)) {
                            "github-token" -> error = L(
                                isFa, "این توکن GitHub است؛ توکن Cloudflare لازم است.",
                                "That is a GitHub token; a Cloudflare token is required."
                            )
                            "malformed-token" -> error = L(
                                isFa, "توکن Cloudflare نامعتبر یا ناقص است.",
                                "The Cloudflare token is malformed or incomplete."
                            )
                            else -> scope.launch {
                                busy = true; error = null
                                runCatching { installer.loadAccounts(token.trim()) }
                                    .onSuccess {
                                        accounts = it
                                        accountId = it.singleOrNull()?.id
                                    }
                                    .onFailure { fail(it) }
                                busy = false
                            }
                        }
                    },
                    enabled = !busy && token.isNotBlank(),
                    modifier = Modifier.heightIn(min = NL.touch)
                ) { Text(L(isFa, "بررسی توکن و حساب‌ها", "Check token and accounts")) }
            } else {
                Text(
                    L(isFa, "حساب مقصد", "Target account"),
                    style = MaterialTheme.typography.titleMedium
                )
                ChoiceChips(
                    options = accounts.map { it.id to it.name },
                    selected = accountId.orEmpty(),
                    onSelected = { if (it != accountId) { accountId = it; attempt = null } }
                )
                if (accounts.size >= 50) {
                    Text(
                        L(
                            isFa, "۵۰ حساب اول", "First 50 accounts"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(modifier = Modifier.height(NL.space8))
                Button(
                    onClick = {
                        val account = accounts.firstOrNull { it.id == accountId } ?: return@Button
                        val current = attempt ?: installer.newAttempt(target).also { attempt = it }
                        scope.launch {
                            busy = true; error = null; notice = null
                            runCatching {
                                installer.install(token.trim(), account, current) { progress = it }
                            }.onSuccess {
                                result = it
                                token = ""
                            }.onFailure { fail(it) }
                            busy = false
                        }
                    },
                    enabled = !busy && accountId != null,
                    modifier = Modifier.heightIn(min = NL.touch)
                ) {
                    Text(
                        if (attempt == null) L(isFa, "نصب پنل", "Install panel")
                        else L(isFa, "تلاش دوباره با همان نام‌ها", "Retry with the same names")
                    )
                }
                if (attempt != null && !busy) {
                }
            }
        }

        progress?.let {
            Spacer(modifier = Modifier.height(NL.space12))
            LinearProgressIndicator(
                progress = { it.percent / 100f },
                modifier = Modifier.fillMaxWidth()
            )
            Text("${stepLabel(it.step)} · ${it.percent}%", style = MonoSmallStyle)
        }
        error?.let {
            Spacer(modifier = Modifier.height(NL.space8))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        notice?.let {
            Spacer(modifier = Modifier.height(NL.space8))
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
    }

    result?.let { done ->
        Spacer(modifier = Modifier.height(NL.space12))
        NLCard(title = L(isFa, "پنل نصب شد", "Panel installed")) {
            Column(verticalArrangement = Arrangement.spacedBy(NL.space8)) {
                Text(
                    if (done.verified) {
                        L(isFa, "متصل شد.", "Verified.")
                    } else {
                        L(isFa, "هنوز پاسخ نمی‌دهد.", "Not answering yet.")
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Text(done.panelUrl, style = MonoSmallStyle)
                Text("${done.scriptName} · ${done.kvTitle} · ${done.version}", style = MonoSmallStyle)
                OutlinedTextField(
                    value = done.adminPassword,
                    onValueChange = {},
                    readOnly = true,
                    singleLine = true,
                    label = { Text(L(isFa, "رمز مدیریت", "Admin password")) },
                    visualTransformation = PasswordVisualTransformation(),
                    textStyle = MonoStyle,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(NL.space8)) {
                    OutlinedButton(
                        onClick = { clipboard.setText(AnnotatedString(done.adminPassword)) },
                        modifier = Modifier.heightIn(min = NL.touch)
                    ) { Text(L(isFa, "کپی رمز", "Copy password")) }
                    OutlinedButton(
                        onClick = { clipboard.setText(AnnotatedString(done.panelUrl)) },
                        modifier = Modifier.heightIn(min = NL.touch)
                    ) { Text(L(isFa, "کپی آدرس", "Copy URL")) }
                }
                Button(
                    onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(done.panelUrl)))
                    },
                    modifier = Modifier.heightIn(min = NL.touch)
                ) { Text(L(isFa, "باز کردن پنل", "Open panel")) }
                OutlinedButton(
                    onClick = {
                        store.updateSettings { it.copy(panelUrl = done.panelUrl) }
                        notice = L(isFa, "ذخیره شد.", "Saved.")
                    },
                    modifier = Modifier.heightIn(min = NL.touch)
                ) { Text(L(isFa, "ذخیرهٔ آدرس پنل", "Save the panel URL")) }
                // Explicit only: the subscription URL contains a user token,
                // so it is stored by the normal subscription store solely
                // when the user asks, and never shown in logs here.
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            notice = store.addAndSyncSubscription("NightLine", done.subscriptionUrl)
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = NL.touch)
                ) { Text(L(isFa, "افزودن اشتراک پنل به برنامه", "Add the panel subscription to the app")) }
            }
        }
    }
}

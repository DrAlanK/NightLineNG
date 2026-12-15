package com.nightline.ng.ui.screens

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nightline.ng.core.design.components.NLCard
import com.nightline.ng.core.design.theme.MonoSmallStyle
import com.nightline.ng.core.design.theme.MonoStyle
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.data.store.NightLineStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class InstalledApp(
    val label: String,
    val packageName: String,
    val system: Boolean,
    val icon: Bitmap?
)

private fun parsePackages(text: String): Set<String> =
    text.split(Regex("[\\n\\r,;]+")).map { it.trim() }.filter { it.isNotEmpty() }.toSet()

/**
 * The apps this device lets us see, with their real icons.
 *
 * No QUERY_ALL_PACKAGES: the manifest declares a launcher `<queries>` intent,
 * so on Android 11+ this is the launchable apps and a package without a
 * launcher activity is not here - the manual package field in Connection
 * settings stays for exactly that, and a selected package that is not
 * visible or no longer installed is kept and shown, never silently dropped.
 * Before Android 11 package visibility does not apply and the full
 * installed list is read. Nothing about the device's apps leaves the phone.
 */
private fun loadInstalledApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    val infos: List<ApplicationInfo> = if (Build.VERSION.SDK_INT >= 30) {
        listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)
            .flatMap { category ->
                runCatching {
                    pm.queryIntentActivities(
                        Intent(Intent.ACTION_MAIN).addCategory(category), 0
                    )
                }.getOrDefault(emptyList())
            }
            .mapNotNull { it.activityInfo?.applicationInfo }
    } else {
        runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
    }
    return infos
        .filter { it.packageName != context.packageName && it.enabled }
        .distinctBy { it.packageName }
        .map { info ->
            InstalledApp(
                label = runCatching { info.loadLabel(pm).toString() }
                    .getOrNull()?.ifBlank { null } ?: info.packageName,
                packageName = info.packageName,
                system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
                    info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0,
                icon = runCatching {
                    val drawable = info.loadIcon(pm)
                    val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                    drawable.setBounds(0, 0, 96, 96)
                    drawable.draw(Canvas(bitmap))
                    bitmap
                }.getOrNull()
            )
        }
        .sortedWith(compareBy({ it.label.lowercase() }, { it.packageName }))
}

@Composable
internal fun PerAppPicker(store: NightLineStore, settings: AppSettings, modifier: Modifier = Modifier) {
    val isFa = settings.isPersian
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }
    var selectedOnly by remember { mutableStateOf(false) }
    var manualPackage by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { loadInstalledApps(context.applicationContext) }
    }

    val selected = parsePackages(settings.perAppPackages)
    fun toggle(packageName: String) {
        store.updateSettings { current ->
            val now = parsePackages(current.perAppPackages)
            val next = if (packageName in now) now - packageName else now + packageName
            current.copy(perAppPackages = next.sorted().joinToString("\n"))
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(NL.space8)
    ) {
        NLCard(title = L(isFa, "برنامه‌ها", "Per-app routing")) {
            ChoiceChips(
                options = listOf(
                    "OFF" to L(isFa, "همه", "All apps"),
                    "ALLOW" to L(isFa, "فقط این‌ها", "Only these"),
                    "DENY" to L(isFa, "همه جز این‌ها", "All but these")
                ),
                selected = settings.perAppMode,
                onSelected = { mode -> store.updateSettings { it.copy(perAppMode = mode) } }
            )
            Text(
                L(
                    isFa,
                    "${selected.size} اپ", "${selected.size} apps"
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (settings.perAppMode == "ALLOW" && selected.isEmpty()) {
                Text(
                    L(
                        isFa,
                        "اپی انتخاب نشده.", "No app selected."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NL.space8)
            ) {
                OutlinedTextField(
                    value = manualPackage,
                    onValueChange = { manualPackage = it.trim() },
                    label = { Text(L(isFa, "نام پکیج", "Package name")) },
                    textStyle = MonoStyle,
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    enabled = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
                        .matches(manualPackage) && manualPackage !in selected,
                    onClick = {
                        toggle(manualPackage)
                        manualPackage = ""
                    }
                ) { Text(L(isFa, "افزودن", "Add")) }
            }
        }

        SearchField(
            value = query,
            placeholder = L(isFa, "جست‌وجو", "Search"),
            clearDescription = L(isFa, "پاک کردن جست‌وجو", "Clear search"),
            onValueChange = { query = it }
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NL.space8)) {
            Column(modifier = Modifier.weight(1f)) {
                SettingSwitch(
                    title = L(isFa, "اپ‌های سیستمی", "System apps"),
                    checked = showSystem,
                    onCheckedChange = { showSystem = it }
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                SettingSwitch(
                    title = L(isFa, "فقط انتخابی‌ها", "Selected only"),
                    checked = selectedOnly,
                    onCheckedChange = { selectedOnly = it }
                )
            }
        }

        val loaded = apps
        if (loaded == null) {
            NLCard {
                Text(
                    L(isFa, "در حال خواندن اپ‌های نصب‌شده…", "Reading the installed apps…"),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            val q = query.trim().lowercase()
            val visible = loaded.filter { app ->
                (showSystem || !app.system || app.packageName in selected) &&
                    (!selectedOnly || app.packageName in selected) &&
                    (q.isEmpty() || app.label.lowercase().contains(q) ||
                        app.packageName.lowercase().contains(q))
            }
            val notVisible = selected
                .filter { pkg -> loaded.none { it.packageName == pkg } }
                .filter { q.isEmpty() || it.lowercase().contains(q) }
                .sorted()
            if (visible.isEmpty() && notVisible.isEmpty()) {
                NLCard {
                    Text(
                        L(isFa, "با این جست‌وجو اپی نیست.", "No app matches this search."),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(NL.space4),
                    modifier = Modifier.weight(1f)
                ) {
                    if (notVisible.isNotEmpty()) {
                        item(key = "not-visible-header") {
                            Text(
                                L(
                                    isFa,
                                    "ناپیدا",
                                    "Not visible"
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        items(notVisible, key = { "missing-$it" }) { pkg ->
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = NL.touch),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(pkg, style = MonoSmallStyle, modifier = Modifier.weight(1f))
                                TextButton(
                                    onClick = { toggle(pkg) },
                                    modifier = Modifier.heightIn(min = NL.touch)
                                ) { Text(L(isFa, "برداشتن", "Remove")) }
                            }
                        }
                    }
                    items(visible, key = { it.packageName }) { app ->
                        val checked = app.packageName in selected
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable { toggle(app.packageName) }
                                .heightIn(min = 56.dp)
                                .padding(vertical = NL.space4),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (app.icon != null) {
                                Image(
                                    bitmap = app.icon.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.size(40.dp)
                                )
                            } else {
                                Spacer(modifier = Modifier.size(40.dp))
                            }
                            Column(modifier = Modifier.weight(1f).padding(horizontal = NL.space12)) {
                                Text(
                                    app.label + if (app.system) " · " + L(isFa, "سیستمی", "system") else "",
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    app.packageName,
                                    style = MonoSmallStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { toggle(app.packageName) }
                            )
                        }
                    }
                }
            }
        }
    }
}

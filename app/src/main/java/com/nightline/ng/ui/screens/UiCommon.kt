package com.nightline.ng.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material.icons.rounded.Public
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import com.nightline.ng.engines.api.flagHint
import com.nightline.ng.data.network.NodeAnalyzer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nightline.ng.core.design.theme.MonoStyle
import com.nightline.ng.core.design.theme.NL
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileKind
import java.net.ServerSocket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Persian or English copy. Persian is rendered by the theme typography (Vazirmatn). */
internal fun L(isFa: Boolean, fa: String, en: String): String = if (isFa) fa else en

internal fun formatDateTime(millis: Long?): String =
    if (millis == null || millis <= 0L) "--"
    else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(millis))

/**
 * A raw Xray/sing-box JSON document sets its own inbound port, so
 * MultiCoreEngineManager.testProfile refuses it with -1. The UI excludes it
 * from delay tests instead of recording an invented failure. A usque account
 * file and a WireGuard profile are fine, exactly as in the backend check.
 */
internal fun isUntestableRawJson(profile: ProfileConfig): Boolean =
    profile.kind == ProfileKind.AMNEZIAWG || profile.preferredEngine == EngineType.AMNEZIAWG ||
        profile.kind == ProfileKind.TOR || profile.kind == ProfileKind.AETHER ||
        profile.preferredEngine == EngineType.TOR ||
        profile.preferredEngine == EngineType.AETHER ||
        (profile.rawConfig.trim().startsWith("{") &&
            profile.preferredEngine != EngineType.MASQUE &&
            profile.wireGuard == null)

private fun isPortFree(port: Int): Boolean =
    port in 1024..65535 && runCatching { ServerSocket(port).use { true } }.getOrDefault(false)

/**
 * One free loopback port whose port+1 is free too (Xray's HTTP inbound), and
 * which is not the live session port or its chain port. Call off the main
 * thread. Returns null rather than a guessed port when nothing was free.
 */
internal fun findFreeTestPort(sessionPort: Int): Int? {
    val taken = setOf(sessionPort, sessionPort + 1, sessionPort + 10, sessionPort + 11, sessionPort - 10)
    repeat(60) {
        val candidate = runCatching { ServerSocket(0).use { it.localPort } }.getOrNull()
        if (candidate != null && candidate in 1024..65534 && candidate !in taken &&
            (candidate + 1) !in taken && isPortFree(candidate) && isPortFree(candidate + 1)
        ) {
            return candidate
        }
    }
    return null
}

/**
 * Base port for MultiCoreEngineManager.testProfiles, which uses
 * firstPort + 2*index (plus port+1 for Xray HTTP). The whole block is checked
 * before anything starts. Call off the main thread.
 */
internal fun findFreeTestPortBlock(count: Int, sessionPort: Int): Int? {
    if (count <= 0) return null
    val taken = setOf(sessionPort, sessionPort + 1, sessionPort + 10, sessionPort + 11, sessionPort - 10)
    val span = count * 2
    repeat(60) {
        val base = runCatching { ServerSocket(0).use { it.localPort } }.getOrNull()
        if (base != null && base in 1024..(65535 - span)) {
            val ports = (base until base + span).toList()
            if (ports.none { it in taken } && ports.all { isPortFree(it) }) return base
        }
    }
    return null
}

@Composable
internal fun SettingSwitch(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = NL.touch).padding(vertical = NL.space4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = NL.space12)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChoiceChips(
    options: List<Pair<String, String>>,
    selected: String,
    enabled: Boolean = true,
    onSelected: (String) -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(NL.space8),
        verticalArrangement = Arrangement.spacedBy(NL.space4)
    ) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = selected == value,
                enabled = enabled,
                onClick = { onSelected(value) },
                label = { Text(label) },
                modifier = Modifier.heightIn(min = NL.touch)
            )
        }
    }
}

/**
 * A text setting with its own draft and an explicit save button, so typing
 * does not write settings.json on every keystroke. [validate] returns an
 * error message or null; the saved value is the trimmed draft. Technical
 * values are mono and LTR through [MonoStyle].
 */
@Composable
internal fun SavedTextField(
    fieldKey: String,
    label: String,
    initial: String,
    isFa: Boolean,
    mono: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    helper: String? = null,
    validate: (String) -> String? = { null },
    onSave: (String) -> Unit
) {
    var draft by remember(fieldKey) { mutableStateOf(initial) }
    var error by remember(fieldKey) { mutableStateOf<String?>(null) }
    Column(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it; error = null },
            label = { Text(label) },
            singleLine = singleLine,
            minLines = minLines,
            isError = error != null,
            textStyle = if (mono) MonoStyle else MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth()
        )
        if (helper != null) {
            Text(
                helper,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (error != null) {
            Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (draft.trim() != initial.trim()) {
            Spacer(modifier = Modifier.height(NL.space4))
            OutlinedButton(
                onClick = {
                    val value = draft.trim()
                    val problem = validate(value)
                    if (problem != null) {
                        error = problem
                    } else {
                        error = null
                        draft = value
                        onSave(value)
                    }
                },
                modifier = Modifier.heightIn(min = NL.touch)
            ) { Text(L(isFa, "ذخیره", "Save")) }
        }
    }
}

/** A numeric setting: parsed, clamped into [range] and only then saved. */
@Composable
internal fun SavedIntField(
    fieldKey: String,
    label: String,
    initial: Int,
    range: IntRange,
    isFa: Boolean,
    helper: String? = null,
    onSave: (Int) -> Unit
) {
    var draft by remember(fieldKey) { mutableStateOf(initial.toString()) }
    var error by remember(fieldKey) { mutableStateOf<String?>(null) }
    Column(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it.filter { c -> c.isDigit() }.take(9); error = null },
            label = { Text(label) },
            singleLine = true,
            isError = error != null,
            textStyle = MonoStyle,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            helper ?: "${range.first}..${range.last}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (error != null) {
            Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (draft != initial.toString()) {
            Spacer(modifier = Modifier.height(NL.space4))
            OutlinedButton(
                onClick = {
                    val parsed = draft.toIntOrNull()
                    if (parsed == null) {
                        error = L(isFa, "عدد معتبر وارد کنید.", "Enter a valid number.")
                    } else {
                        val clamped = parsed.coerceIn(range)
                        draft = clamped.toString()
                        error = if (clamped != parsed) {
                            L(
                                isFa,
                                "مقدار به بازهٔ مجاز محدود شد: $clamped",
                                "Clamped to the allowed range: $clamped"
                            )
                        } else null
                        onSave(clamped)
                    }
                },
                modifier = Modifier.heightIn(min = NL.touch)
            ) { Text(L(isFa, "ذخیره", "Save")) }
        }
    }
}

internal fun isHttpUrl(text: String): Boolean {
    val value = text.trim()
    return (value.startsWith("https://") || value.startsWith("http://")) &&
        value.substringAfter("://").substringBefore('/').isNotBlank() &&
        !value.contains(' ')
}

internal fun isRangeText(text: String): Boolean {
    val parts = text.trim().split('-')
    if (parts.size !in 1..2) return false
    val numbers = parts.map { it.toIntOrNull() ?: return false }
    return numbers.all { it in 0..100000 } && (numbers.size == 1 || numbers[0] <= numbers[1])
}

/** One entry of an overflow or add menu: label, whether it can run, tick. */
internal data class MenuEntry(
    val label: String,
    val enabled: Boolean = true,
    val checked: Boolean = false,
    val onClick: () -> Unit
)

/**
 * The single menu shape of the app (v2rayNG/NekoBox pattern): one icon in the
 * page header or on a row, every secondary action inside it. A null entry is
 * a divider, so tests, sorting and housekeeping stay visibly grouped.
 */
@Composable
internal fun IconMenu(
    icon: ImageVector,
    description: String,
    entries: List<MenuEntry?>
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(icon, contentDescription = description)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            // An absent optional entry must not leave a stray divider.
            entries.filterIndexed { index, entry ->
                entry != null || (index > 0 && entries[index - 1] != null &&
                    entries.drop(index + 1).any { it != null })
            }.forEach { entry ->
                if (entry == null) {
                    HorizontalDivider()
                } else {
                    DropdownMenuItem(
                        text = { Text(entry.label) },
                        enabled = entry.enabled,
                        trailingIcon = if (entry.checked) {
                            { Icon(Icons.Rounded.Check, contentDescription = null) }
                        } else null,
                        onClick = {
                            open = false
                            entry.onClick()
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun OverflowMenu(description: String, entries: List<MenuEntry?>) =
    IconMenu(Icons.Rounded.MoreVert, description, entries)

/** Page title with its actions on the same line; nothing else in the header. */
@Composable
internal fun PageHeader(title: String, actions: @Composable () -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = NL.touch),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        actions()
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = NL.space8, bottom = NL.space4)
    )
}

/** A settings destination: name, current value, chevron. No description. */
@Composable
internal fun NavRow(title: String, value: String? = null, leading: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(onClick = onClick).padding(vertical = NL.space8),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leading?.invoke()
        Column(modifier = Modifier.weight(1f).padding(end = NL.space12)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (!value.isNullOrBlank()) {
                Text(
                    value,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun SearchField(
    value: String,
    placeholder: String,
    clearDescription: String,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = if (value.isEmpty()) null else {
            {
                IconButton(onClick = { onValueChange("") }) {
                    Icon(Icons.Rounded.Close, contentDescription = clearDescription)
                }
            }
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

// Imported flag hints are labels only. ExitInfo always uses the live result.
internal fun profileBadge(profile: ProfileConfig): String =
    NodeAnalyzer.detectCountryCode(profile).takeIf { flagImage(it) != null }
        ?: profile.name.flagHint() ?: "--"

@Composable
internal fun CountryBadge(code: String) {
    val resource = flagImage(code)
    Box(Modifier.padding(end = NL.space12).size(44.dp), contentAlignment = Alignment.Center) {
        if (resource != null) {
            // Preserve the full artwork, including the hoist and the canton.
            Surface(shape = RoundedCornerShape(8.dp), modifier = Modifier.size(44.dp, 33.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .35f))) {
                Image(painterResource(resource), code, contentScale = ContentScale.FillBounds)
            }
        } else {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.size(42.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Public, null, Modifier.size(26.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
        }
    }
}

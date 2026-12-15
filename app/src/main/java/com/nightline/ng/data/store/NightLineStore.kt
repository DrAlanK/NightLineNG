package com.nightline.ng.data.store

import android.content.Context
import com.nightline.ng.data.model.AppSettings
import com.nightline.ng.data.model.SubscriptionItem
import com.nightline.ng.data.parser.UniversalConfigParser
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.ProfileKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import com.nightline.ng.engines.api.NightLineBase64
import com.nightline.ng.data.network.OfflineCountry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * App-private JSON storage. Every write goes to a sibling temp file, is flushed
 * to disk, renamed over the target and then read back and decoded, so a crash
 * or a full disk cannot leave a half-written profiles/settings file behind and
 * a write that did not survive is not reported as state. Mutations are
 * serialised on one lock; the network part of a subscription refresh runs
 * outside it.
 *
 * Subscription nodes are matched to their subscription by group name, so
 * subscription names are kept unique here and an edit that renames one
 * renames its nodes in the same locked step.
 */
class NightLineStore(context: Context) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private val profilesFile = File(context.filesDir, "profiles.json")
    private val subsFile = File(context.filesDir, "subscriptions.json")
    private val settingsFile = File(context.filesDir, "settings.json")
    private val selectedFile = File(context.filesDir, "selected_profile_id.txt")
    private val rulesDir = File(context.filesDir, "rules")
    private val lock = Any()
    private val appContext = context.applicationContext
    private val countryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val countryAttempted = mutableSetOf<String>()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val _storageWarnings = MutableStateFlow<List<String>>(emptyList())
    /** Corrupt files that were quarantined instead of silently treated as empty. */
    val storageWarnings: StateFlow<List<String>> = _storageWarnings.asStateFlow()

    private val _profiles = MutableStateFlow(loadProfiles())
    val profiles: StateFlow<List<ProfileConfig>> = _profiles.asStateFlow()

    private val _subscriptions = MutableStateFlow(loadSubs())
    val subscriptions: StateFlow<List<SubscriptionItem>> = _subscriptions.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _selectedProfileId = MutableStateFlow(loadSelectedId(_profiles.value))
    val selectedProfileId: StateFlow<String?> = _selectedProfileId.asStateFlow()

    /** Re-read everything from disk (after a restore, or to check a write). */
    fun reloadFromDisk() = synchronized(lock) {
        _profiles.value = loadProfiles()
        _subscriptions.value = loadSubs()
        _settings.value = loadSettings()
        _selectedProfileId.value = loadSelectedId(_profiles.value)
    }

    fun selectProfile(id: String) = synchronized(lock) {
        if (_profiles.value.none { it.id == id }) return@synchronized
        _selectedProfileId.value = id
        saveSelectedId(id)
        _profiles.value.find { it.id == id }?.let { profile ->
            synchronized(countryAttempted) { countryAttempted.remove(profile.id + "\n" + profile.rawConfig.hashCode()) }
            scheduleCountryEnrichment(listOf(profile))
        }
    }

    /** Adds a profile; the same config already in the same group is replaced, not duplicated. */
    fun addProfile(profile: ProfileConfig) = synchronized(lock) {
        val key = duplicateKey(profile)
        val updated = _profiles.value.filterNot { it.id == profile.id || duplicateKey(it) == key } + profile
        applyProfiles(updated, preferredSelectedId = _selectedProfileId.value ?: profile.id)
    }

    /** Replaces a profile in place, keeping its position. False when the id is unknown. */
    fun updateProfile(profile: ProfileConfig): Boolean = synchronized(lock) {
        if (_profiles.value.none { it.id == profile.id }) return@synchronized false
        applyProfiles(_profiles.value.map { if (it.id == profile.id) profile else it })
        true
    }

    fun deleteProfile(id: String) = synchronized(lock) {
        applyProfiles(
            _profiles.value.filterNot { it.id == id }
                .map { if (it.chainProfileId == id) it.copy(chainProfileId = null) else it }
        )
    }

    fun setPinned(id: String, pinned: Boolean): Boolean = synchronized(lock) {
        if (_profiles.value.none { it.id == id }) return@synchronized false
        applyProfiles(_profiles.value.map { if (it.id == id) it.copy(pinned = pinned) else it })
        true
    }

    /**
     * Why this profile's chain cannot start, or null when it can. The typed
     * pre-start check ZedSecure's planner does, narrowed to what this backend
     * actually builds: one hop, Xray or sing-box URI main profile, no raw JSON on either
     * side (a MASQUE account file is fine), no self hop, no cycle, and a
     * missing member is an error rather than a silent direct connection.
     */
    fun chainError(profileId: String): String? = chainErrorIn(_profiles.value, profileId)

    private fun chainErrorIn(all: List<ProfileConfig>, profileId: String): String? {
        val profile = all.find { it.id == profileId } ?: return "Profile not found."
        val chainId = profile.chainProfileId ?: return null
        if (chainId == profile.id) return "A profile cannot be its own chain hop."
        val hop = all.find { it.id == chainId } ?: return "Chain member is missing."
        if (hop.kind == ProfileKind.AMNEZIAWG || hop.preferredEngine == EngineType.AMNEZIAWG) {
            return "AmneziaWG cannot be a chain hop here."
        }
        // Bidirectional Psiphon chain: Psiphon can be either the exit OR the first hop for Xray/sing-box.
        if (profile.preferredEngine == EngineType.PSIPHON && hop.preferredEngine == EngineType.PSIPHON) {
            return "Cannot chain Psiphon through another Psiphon profile."
        }
        if (profile.preferredEngine !in setOf(EngineType.XRAY, EngineType.SINGBOX, EngineType.PSIPHON)) {
            return "Choose Xray, sing-box URI or Psiphon as the exit."
        }
        if (profile.wireGuard != null || profile.kind == ProfileKind.WIREGUARD ||
            profile.kind == ProfileKind.AMNEZIAWG
        ) {
            return "A WireGuard or AmneziaWG profile cannot be the main profile of a chain."
        }
        if (profile.preferredEngine != EngineType.PSIPHON && profile.rawConfig.trim().startsWith("{")) {
            return "A chain cannot be added to a raw JSON config, which is used exactly as supplied."
        }
        if (hop.rawConfig.trim().startsWith("{") && hop.preferredEngine != EngineType.MASQUE && hop.wireGuard == null) {
            return "The chain hop cannot be a raw JSON config: its local SOCKS port is not ours to set."
        }
        if (hop.chainProfileId != null) return "Only one chain hop is supported."
        var next: ProfileConfig? = hop
        val seen = mutableSetOf(profile.id)
        while (next != null) {
            if (!seen.add(next.id)) return "Chain contains a cycle."
            next = next.chainProfileId?.let { id -> all.find { it.id == id } }
        }
        return null
    }

    fun setPsiphonRegion(id: String, code: String): Boolean = synchronized(lock) {
        if (code.isNotEmpty() && !com.nightline.ng.engines.api.PsiphonSettings.validRegion(code)) return@synchronized false
        val profile = _profiles.value.find { it.id == id && it.kind == ProfileKind.PSIPHON }
            ?: return@synchronized false
        val next = profile.copy(psiphonRegion = code)
        applyProfiles(_profiles.value.map { if (it.id == id) next else it })
        next in _profiles.value
    }

    /** Sets or clears the chain hop; returns the error instead of storing a broken chain. */
    fun setChainProfile(id: String, chainProfileId: String?): String? = synchronized(lock) {
        val profile = _profiles.value.find { it.id == id } ?: return@synchronized "Profile not found."
        if (chainProfileId != null && _profiles.value.any { it.chainProfileId == id })
            return@synchronized "This profile is already a chain hop."
        val candidate = _profiles.value.map { if (it.id == id) it.copy(chainProfileId = chainProfileId) else it }
        val error = if (chainProfileId == null) null else chainErrorIn(candidate, profile.id)
        if (error != null) return@synchronized error
        applyProfiles(candidate)
        if (_profiles.value == candidate) null else "Could not save the chain."
    }

    /** Raw configs for share/export, one per block; secrets, so only on explicit user action. */
    fun exportRawConfigs(group: String? = null, includeSecrets: Boolean = false): String =
        _profiles.value.filter { group == null || it.group == group }
            .filter {
                includeSecrets ||
                    (it.kind != ProfileKind.MASQUE && it.kind != ProfileKind.PSIPHON)
            }
            .joinToString("\n") { it.rawConfig.trim() }

    /** Drops same-group duplicates, keeping the first (and its history). Returns how many went. */
    fun removeDuplicateProfiles(): Int = synchronized(lock) {
        val seen = mutableSetOf<String>()
        val kept = _profiles.value.filter { seen.add(duplicateKey(it)) }
        val removed = _profiles.value.size - kept.size
        if (removed > 0) applyProfiles(kept)
        removed
    }

    /**
     * Records one test outcome: the measured value, when it happened, and the
     * running success/failure history smart connect ranks on. A non-positive
     * [delayMs] is a failure and is kept as -1 so the UI can show "unreachable"
     * rather than a stale good number.
     */
    fun recordTestResult(id: String, delayMs: Int, success: Boolean = delayMs > 0) = synchronized(lock) {
        if (_profiles.value.none { it.id == id }) return@synchronized
        val now = System.currentTimeMillis()
        applyProfiles(
            _profiles.value.map {
                if (it.id != id) it else it.copy(
                    lastPingMs = if (success && delayMs > 0) delayMs else -1,
                    successCount = it.successCount + if (success) 1 else 0,
                    failureCount = it.failureCount + if (success) 0 else 1,
                    lastTestedMillis = now
                )
            }
        )
    }

    /**
     * Kept for existing callers; a ping is a test result like any other. A
     * UDP-only profile is skipped: its TCP ping is -1 because no TCP probe was
     * made, and recording that would invent failures in its history.
     */
    fun updateProfilePing(id: String, pingMs: Int) {
        val profile = _profiles.value.find { it.id == id } ?: return
        val raw = profile.rawConfig.trim().lowercase()
        val udpOnly = profile.kind == ProfileKind.WIREGUARD || profile.kind == ProfileKind.MASQUE ||
            profile.kind == ProfileKind.AMNEZIAWG ||
            profile.kind == ProfileKind.TOR || profile.kind == ProfileKind.AETHER || profile.kind == ProfileKind.PSIPHON ||
            raw.startsWith("hysteria2://") || raw.startsWith("hy2://") || raw.startsWith("tuic://")
        if (!udpOnly) recordTestResult(id, pingMs)
    }

    /** Returns how many profiles were actually added (duplicates excluded). */
    fun importRawText(raw: String, group: String = "Manual"): Int = synchronized(lock) {
        val parsed = UniversalConfigParser.parsePayload(raw, group)
        if (parsed.isEmpty()) return@synchronized 0
        val seen = _profiles.value.map { duplicateKey(it) }.toMutableSet()
        val fresh = parsed.filter { seen.add(duplicateKey(it)) }
        if (fresh.isEmpty()) return@synchronized 0
        applyProfiles(_profiles.value + fresh, preferredSelectedId = _selectedProfileId.value ?: fresh.first().id)
        fresh.size
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) = synchronized(lock) {
        val next = transform(_settings.value)
        if (writeAtomically(settingsFile, json.encodeToString(next)) &&
            runCatching { json.decodeFromString<AppSettings>(settingsFile.readText()) }.isSuccess
        ) {
            _settings.value = next
        }
    }

    // ----------------------------------------------------------- subscriptions

    suspend fun addAndSyncSubscription(name: String, url: String): String {
        val cleanUrl = url.trim()
        if (!isValidSubscriptionUrl(cleanUrl)) return "Invalid subscription URL (http/https with a host is required)."
        val item = synchronized(lock) {
            if (_subscriptions.value.any { it.url == cleanUrl }) return "This subscription URL is already added."
            val created = SubscriptionItem(
                id = UUID.randomUUID().toString(),
                name = uniqueSubscriptionName(name.ifBlank { "Subscription" }.trim()),
                url = cleanUrl
            )
            applySubs(_subscriptions.value + created)
            created
        }
        return refreshSubscription(item.id)
    }

    suspend fun refreshSubscription(id: String): String = withContext(Dispatchers.IO) {
        val sub = _subscriptions.value.find { it.id == id } ?: return@withContext "Subscription not found."
        if (!isValidSubscriptionUrl(sub.url)) {
            recordSubscriptionError(id, "Invalid subscription URL.")
            return@withContext "Invalid subscription URL."
        }
        val fetched = runCatching {
            val builder = Request.Builder().url(sub.url).header("User-Agent", sub.userAgent.ifBlank { "NightLineNG/1.1.0" })
            sub.etag?.let { builder.header("If-None-Match", it) }
            httpClient.newCall(builder.build()).execute().use { resp ->
                when {
                    resp.code == 304 -> Fetched.NotModified
                    !resp.isSuccessful -> throw IllegalStateException("HTTP ${resp.code}")
                    else -> Fetched.Body(
                        resp.body?.let { body ->
                            if (body.contentLength() > 4_000_000L) throw IllegalStateException("Subscription response too large")
                            // Bounded stream read prevents OOM on chunked responses (contentLength == -1)
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(16 * 1024)
                            body.byteStream().use { input ->
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    if (out.size() + n > 4_000_000) {
                                        throw IllegalStateException("Subscription response too large")
                                    }
                                    out.write(buf, 0, n)
                                }
                            }
                            out.toString("UTF-8")
                        }.orEmpty(),
                        resp.header("ETag"),
                        listOf(
                            "subscription-userinfo", "profile-title", "profile-update-interval",
                            "support-url", "profile-web-page-url"
                        ).mapNotNull { name -> resp.header(name)?.let { name to it } }.toMap()
                    )
                }
            }
        }
        val error = fetched.exceptionOrNull()
        if (error != null) {
            // Never put the subscription address itself into stored metadata.
            val message = (error.message ?: error.javaClass.simpleName).replace(sub.url, "***")
                .replace(Regex("https?://\\S+"), "***").take(300)
            recordSubscriptionError(id, message)
            return@withContext "Sync failed: $message"
        }
        when (val result = fetched.getOrThrow()) {
            Fetched.NotModified -> synchronized(lock) {
                applySubs(_subscriptions.value.map {
                    if (it.id == id) it.copy(lastUpdatedMillis = System.currentTimeMillis(), lastError = null) else it
                })
                "Up to date (304)."
            }
            is Fetched.Body -> {
                val parsed = UniversalConfigParser.parsePayload(result.body, sub.name)
                if (parsed.isEmpty()) {
                    // An empty or unparseable answer must not wipe working nodes.
                    recordSubscriptionError(id, "No valid nodes in the response; existing nodes kept.")
                    return@withContext "Sync failed: no valid nodes in the response; existing nodes kept."
                }
                synchronized(lock) {
                    if (_subscriptions.value.none { it.id == id }) return@synchronized "Subscription was deleted."
                    val selectedRaw = _profiles.value.find { it.id == _selectedProfileId.value }?.rawConfig
                    val kept = _profiles.value.filterNot { it.group == sub.name }
                    // Merge, do not replace (Aether): a node that is still in
                    // the subscription keeps its id, pin, chain, country and
                    // whole test history, so a refresh never resets learning.
                    val previous = _profiles.value.filter { it.group == sub.name }
                        .associateBy { it.rawConfig.trim() }
                    val merged = parsed.map { node ->
                        previous[node.rawConfig.trim()]?.let { old ->
                            node.copy(
                                id = old.id, lastPingMs = old.lastPingMs, countryCode = old.countryCode,
                                successCount = old.successCount, failureCount = old.failureCount,
                                lastTestedMillis = old.lastTestedMillis, pinned = old.pinned,
                                chainProfileId = old.chainProfileId
                            )
                        } ?: node
                    }
                    val seen = kept.map { duplicateKey(it) }.toMutableSet()
                    val fresh = merged.filter { seen.add(duplicateKey(it)) }
                    val reselected = (kept + fresh).find { it.rawConfig == selectedRaw }?.id
                        ?: _selectedProfileId.value?.takeIf { current -> kept.any { it.id == current } }
                        ?: fresh.firstOrNull()?.id
                    applyProfiles(kept + fresh, preferredSelectedId = reselected)
                    applySubs(_subscriptions.value.map {
                        if (it.id == id) withPanelMetadata(it, result.headers).copy(
                            etag = result.etag,
                            nodeCount = fresh.size,
                            lastUpdatedMillis = System.currentTimeMillis(),
                            lastError = null
                        ) else it
                    })
                    "Synced ${fresh.size} node(s)."
                }
            }
        }
    }

    /** Deletes the subscription together with the nodes it brought in. */
    fun deleteSubscription(id: String) = synchronized(lock) {
        val sub = _subscriptions.value.find { it.id == id } ?: return@synchronized
        val kept = _profiles.value.filterNot { it.group == sub.name }
        val keptIds = kept.map { it.id }.toSet()
        applyProfiles(kept.map { if (it.chainProfileId?.let { hop -> hop in keptIds } ?: true) it else it.copy(chainProfileId = null) })
        applySubs(_subscriptions.value.filterNot { it.id == id })
    }

    /**
     * Edits one subscription in place: same id, same nodes, same test history.
     * Returns the error instead of storing anything, or null on success.
     *
     * Nodes are matched to a subscription by group name, so a rename renames
     * the nodes too and a name another subscription or group already uses is
     * refused - otherwise the next refresh would delete that group's nodes.
     * A changed address drops the ETag and the old panel's usage, expiry and
     * links, because they described the old address; the nodes stay until a
     * refresh replaces them, so a typo does not wipe a working list.
     */
    fun editSubscription(
        id: String,
        name: String,
        url: String,
        userAgent: String,
        updateIntervalHours: Int
    ): String? = synchronized(lock) {
        val old = _subscriptions.value.find { it.id == id }
            ?: return@synchronized "Subscription not found."
        val cleanName = name.trim()
        val cleanUrl = url.trim()
        val cleanAgent = userAgent.trim()
        if (cleanName.isEmpty() || cleanName.length > 200) {
            return@synchronized "A name is required (at most 200 characters)."
        }
        if (!isValidSubscriptionUrl(cleanUrl)) {
            return@synchronized "Invalid subscription URL (http/https with a host is required)."
        }
        if (cleanAgent.length > 200 || cleanAgent.any { it.isISOControl() }) {
            return@synchronized "The user agent must be one short line."
        }
        if (updateIntervalHours !in 0..24 * 30) {
            return@synchronized "Update interval must be 0..720 hours."
        }
        if (_subscriptions.value.any { it.id != id && it.url == cleanUrl }) {
            return@synchronized "Another subscription already uses this address."
        }
        if (cleanName != old.name &&
            (_subscriptions.value.any { it.id != id && it.name == cleanName } ||
                _profiles.value.any { it.group == cleanName })
        ) {
            return@synchronized "That name is already a subscription or a node group."
        }

        val addressChanged = cleanUrl != old.url
        val updated = old.copy(
            name = cleanName,
            url = cleanUrl,
            userAgent = cleanAgent,
            updateIntervalHours = updateIntervalHours,
            etag = if (addressChanged) null else old.etag,
            lastUpdatedMillis = if (addressChanged) null else old.lastUpdatedMillis,
            lastError = if (addressChanged) null else old.lastError,
            uploadBytes = if (addressChanged) null else old.uploadBytes,
            downloadBytes = if (addressChanged) null else old.downloadBytes,
            totalBytes = if (addressChanged) null else old.totalBytes,
            expireEpochSeconds = if (addressChanged) null else old.expireEpochSeconds,
            title = if (addressChanged) null else old.title,
            supportUrl = if (addressChanged) null else old.supportUrl,
            webPageUrl = if (addressChanged) null else old.webPageUrl,
            nodeCount = _profiles.value.count { it.group == old.name }
        )

        if (cleanName != old.name) {
            applyProfiles(_profiles.value.map {
                if (it.group == old.name) it.copy(group = cleanName) else it
            })
            if (_profiles.value.any { it.group == old.name }) {
                return@synchronized "The nodes could not be renamed; nothing was changed."
            }
        }
        applySubs(_subscriptions.value.map { if (it.id == id) updated else it })
        if (_subscriptions.value.find { it.id == id } != updated) {
            // The subscription write did not survive: put the group name back
            // so nodes and subscription still match.
            if (cleanName != old.name) {
                applyProfiles(_profiles.value.map {
                    if (it.group == cleanName) it.copy(group = old.name) else it
                })
            }
            return@synchronized "The subscription could not be written; nothing was changed."
        }
        null
    }

    // ----------------------------------------------------------------- backup

    /**
     * The full state as one unencrypted JSON document (see [NightLineBackup]).
     * A secret: the caller writes it only to the document the user picked and
     * never logs it, its length aside.
     */
    fun exportBackupJson(): String = synchronized(lock) {
        json.encodeToString(
            NightLineBackup(
                format = BackupCodec.FORMAT,
                version = BackupCodec.VERSION,
                createdAtMillis = System.currentTimeMillis(),
                profiles = _profiles.value,
                subscriptions = _subscriptions.value,
                settings = _settings.value,
                selectedProfileId = _selectedProfileId.value
            )
        )
    }

    /**
     * Decodes and validates an untrusted backup without touching any state.
     * A decode failure is reported plainly: the serialization message can
     * quote the input, which holds secrets.
     */
    fun decodeBackup(text: String): ValidatedBackup {
        require(text.isNotBlank()) { "The file is empty." }
        val document = runCatching { json.decodeFromString<NightLineBackup>(ProfileMigration.backupText(text)) }.getOrNull()
            ?: throw IllegalArgumentException("This file is not a readable NightLineNG backup.")
        return BackupCodec.validate(document, ::chainErrorIn)
    }

    /**
     * Replaces profiles, subscriptions, settings and the selection with a
     * validated backup. All four files are written and read back; if any
     * step fails the previous files are put back, so a restore is never half
     * a device. Returns the error, or null on success.
     */
    fun restoreBackup(validated: ValidatedBackup): String? = synchronized(lock) {
        val backup = validated.backup
        val files = listOf(profilesFile, subsFile, settingsFile, selectedFile)
        val before = mutableListOf<Pair<File, String?>>()
        for (file in files) {
            if (!file.exists()) {
                before.add(file to null)
            } else {
                val text = runCatching { file.readText() }.getOrNull()
                    ?: return@synchronized "The current state could not be read, so nothing was restored."
                before.add(file to text)
            }
        }
        val writes = listOf(
            profilesFile to json.encodeToString(backup.profiles),
            subsFile to json.encodeToString(backup.subscriptions),
            settingsFile to json.encodeToString(backup.settings),
            selectedFile to backup.selectedProfileId.orEmpty()
        )
        val written = writes.all { (file, text) -> writeAtomically(file, text) }
        val readable = written && runCatching {
            json.decodeFromString<List<ProfileConfig>>(profilesFile.readText())
            json.decodeFromString<List<SubscriptionItem>>(subsFile.readText())
            json.decodeFromString<AppSettings>(settingsFile.readText())
            true
        }.getOrDefault(false)
        if (!readable) {
            before.forEach { (file, text) ->
                if (text == null) runCatching { file.delete() } else writeAtomically(file, text)
            }
            reloadFromDisk()
            return@synchronized "The restore could not be written; the previous state was put back."
        }
        reloadFromDisk()
        if (_profiles.value.size != backup.profiles.size ||
            _subscriptions.value.size != backup.subscriptions.size
        ) {
            return@synchronized "The restore was written but did not read back as expected."
        }
        null
    }

    private sealed interface Fetched {
        data object NotModified : Fetched
        data class Body(val body: String, val etag: String?, val headers: Map<String, String>) : Fetched
    }

    private fun recordSubscriptionError(id: String, message: String) = synchronized(lock) {
        applySubs(_subscriptions.value.map { if (it.id == id) it.copy(lastError = message) else it })
    }

    private fun isValidSubscriptionUrl(url: String): Boolean = runCatching {
        val uri = URI(url)
        (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank() &&
            (uri.port == -1 || uri.port in 1..65535)
    }.getOrDefault(false)

    private fun uniqueSubscriptionName(base: String): String {
        val taken = _subscriptions.value.map { it.name }.toSet() + _profiles.value.map { it.group }.toSet()
        if (base !in taken) return base
        var n = 2
        while ("$base ($n)" in taken) n++
        return "$base ($n)"
    }

    /** Panel headers, only where the panel actually sent them. */
    private fun withPanelMetadata(item: SubscriptionItem, headers: Map<String, String>): SubscriptionItem {
        val info = headers["subscription-userinfo"].orEmpty()
            .split(';').mapNotNull { part ->
                val key = part.substringBefore('=').trim().lowercase()
                val value = part.substringAfter('=', "").trim().toLongOrNull()
                if (key.isEmpty() || value == null) null else key to value
            }.toMap()
        val rawTitle = headers["profile-title"]?.trim()?.ifBlank { null }
        val title = if (rawTitle != null && rawTitle.startsWith("base64:")) {
            runCatching {
                String(NightLineBase64.decode(rawTitle.removePrefix("base64:").trim()) ?: return@runCatching null, Charsets.UTF_8)
            }.getOrNull()?.ifBlank { null }
        } else rawTitle
        return item.copy(
            uploadBytes = info["upload"] ?: item.uploadBytes,
            downloadBytes = info["download"] ?: item.downloadBytes,
            totalBytes = info["total"] ?: item.totalBytes,
            expireEpochSeconds = info["expire"]?.takeIf { it > 0 } ?: item.expireEpochSeconds,
            title = title ?: item.title,
            updateIntervalHours = headers["profile-update-interval"]?.trim()?.toIntOrNull()
                ?.coerceIn(0, 24 * 30) ?: item.updateIntervalHours,
            supportUrl = headers["support-url"]?.trim()?.ifBlank { null } ?: item.supportUrl,
            webPageUrl = headers["profile-web-page-url"]?.trim()?.ifBlank { null } ?: item.webPageUrl
        )
    }

    /**
     * Refreshes only subscriptions whose panel interval has elapsed, one at a
     * time. Scheduling itself (WorkManager) is the caller's; the due rule and
     * the fetch live here. The caller must not call this over a bare network
     * while a tunnel is up if that is against the user's choice (Aether).
     */
    suspend fun refreshDueSubscriptions(nowMillis: Long = System.currentTimeMillis()): Map<String, String> {
        val due = _subscriptions.value.filter { sub ->
            sub.updateIntervalHours > 0 &&
                (sub.lastUpdatedMillis == null ||
                    nowMillis - sub.lastUpdatedMillis >= sub.updateIntervalHours * 3_600_000L)
        }
        return due.associate { it.id to refreshSubscription(it.id) }
    }

    // -------------------------------------------------------------- rule data

    data class RuleDataStatus(val fileName: String, val sizeBytes: Long, val modifiedMillis: Long?)

    /** Every file the backend really reads: Iran v2ray .dat and Iran sing-box .srs. */
    fun ruleDataStatus(): List<RuleDataStatus> = RULE_FILES.map { name ->
        val file = File(rulesDir, name)
        RuleDataStatus(name, if (file.isFile) file.length() else 0L,
            if (file.isFile) file.lastModified() else null)
    }

    /**
     * Manual rule-data update with the checksum v2rayNG does not have: HTTPS
     * only, a required SHA-256 the caller pinned at build time, a size cap, and
     * the old working file stays until the new one verified. No URL is hardcoded
     * here, because the release branches move and an unverified address would be
     * a fake guarantee.
     */
    suspend fun updateRuleFile(fileName: String, url: String, sha256: String): String =
        withContext(Dispatchers.IO) {
            if (fileName !in RULE_FILES) return@withContext "Unknown rule file."
            val expected = sha256.trim().lowercase()
            if (!expected.matches(Regex("[0-9a-f]{64}"))) return@withContext "A pinned SHA-256 is required."
            val uri = runCatching { URI(url.trim()) }.getOrNull()
            if (uri == null || uri.scheme != "https" || uri.host.isNullOrBlank()) {
                return@withContext "Rule data must come over HTTPS."
            }
            runCatching {
                httpClient.newCall(Request.Builder().url(url.trim()).build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                    val body = resp.body ?: throw IllegalStateException("Empty response")
                    val digest = MessageDigest.getInstance("SHA-256")
                    rulesDir.mkdirs()
                    val temp = File(rulesDir, "$fileName.tmp")
                    var total = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(temp).use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > MAX_RULE_BYTES) throw IllegalStateException("Rule file too large")
                                digest.update(buffer, 0, read)
                                out.write(buffer, 0, read)
                            }
                            out.flush()
                            runCatching { out.fd.sync() }
                        }
                    }
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (total == 0L || actual != expected) {
                        temp.delete()
                        throw IllegalStateException("SHA-256 mismatch; existing file kept")
                    }
                    val target = File(rulesDir, fileName)
                    if (!temp.renameTo(target)) {
                        temp.delete()
                        throw IllegalStateException("Could not install rule file")
                    }
                    "Updated $fileName ($total bytes, SHA-256 verified)."
                }
            }.getOrElse { "Rule update failed: ${it.message ?: it.javaClass.simpleName}" }
        }

    // ----------------------------------------------------------------- storage

    /**
     * Same group plus the same config text is the same node, whatever its
     * name. Aether is the one exception: its marker only carries the original
     * five options, so two profiles that differ in IP version, endpoint, ECH
     * or seconds must not collapse into one. The key is in memory only
     * and is never logged.
     */
    private fun duplicateKey(profile: ProfileConfig): String =
        profile.group.trim().lowercase() + "\n" + profile.rawConfig.trim() +
            if (profile.kind == ProfileKind.AETHER) "\n" + profile.aether.toString() else ""

    private fun applyProfiles(list: List<ProfileConfig>, preferredSelectedId: String? = _selectedProfileId.value) {
        if (!writeAtomically(profilesFile, json.encodeToString(list))) return
        val reread = runCatching { json.decodeFromString<List<ProfileConfig>>(profilesFile.readText()) }.getOrNull()
            ?: return
        _profiles.value = reread
        scheduleCountryEnrichment(reread)
        val selected = preferredSelectedId?.takeIf { id -> reread.any { it.id == id } } ?: reread.firstOrNull()?.id
        _selectedProfileId.value = selected
        saveSelectedId(selected)
    }


    /**
     * Server country from the offline table, in the background, whenever
     * profiles land (import, subscription, add, edit, restore). It never
     * blocks or fails the action that stored them, each config text is tried
     * once per process, chunks respect the lookup cap, and a result is
     * applied only when the profile still holds the same config. Hostnames
     * need the system resolver; no address goes to a geolocation service.
     */
    private fun scheduleCountryEnrichment(profiles: List<ProfileConfig>) {
        val targets = synchronized(countryAttempted) {
            profiles.filter { it.countryCode.isNullOrBlank() && it.kind != ProfileKind.PSIPHON }
                .filter { countryAttempted.add(it.id + "\n" + it.rawConfig.hashCode()) }
        }
        if (targets.isEmpty()) return
        countryScope.launch {
            for (chunk in targets.chunked(OfflineCountry.MAX_PROFILES)) {
                val codes = OfflineCountry.lookupProfiles(appContext, chunk).getOrNull()?.codes
                    ?: return@launch
                if (codes.isEmpty()) continue
                val byId = chunk.associateBy { it.id }
                synchronized(lock) {
                    val next = _profiles.value.map { current ->
                        val code = codes[current.id]
                        if (code == null || byId[current.id]?.rawConfig != current.rawConfig) current
                        else current.copy(countryCode = code)
                    }
                    if (next != _profiles.value) applyProfiles(next)
                }
            }
        }
    }

    private fun applySubs(list: List<SubscriptionItem>) {
        if (!writeAtomically(subsFile, json.encodeToString(list))) return
        runCatching { json.decodeFromString<List<SubscriptionItem>>(subsFile.readText()) }
            .getOrNull()?.let { _subscriptions.value = it }
    }

    private fun saveSelectedId(id: String?) {
        writeAtomically(selectedFile, id.orEmpty())
    }

    private fun loadSelectedId(profiles: List<ProfileConfig>): String? {
        val stored = runCatching { selectedFile.readText().trim() }.getOrNull()?.ifBlank { null }
        return stored?.takeIf { id -> profiles.any { it.id == id } } ?: profiles.firstOrNull()?.id
    }

    /**
     * Temp file in the same directory, fsync, rename. Rename within one
     * directory is atomic on Android's filesystems; if it refuses, the old
     * file is only removed once the new one is complete on disk.
     */
    private fun writeAtomically(target: File, text: String): Boolean = runCatching {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(temp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            runCatching { out.fd.sync() }
        }
        if (!temp.renameTo(target)) {
            temp.delete()
            return@runCatching false
        }
        true
    }.getOrDefault(false)

    /**
     * A corrupt file is moved aside and reported, never silently read as a
     * first launch that the next write would overwrite. Only the file name
     * is surfaced; its contents can hold secrets.
     */
    private fun <T> loadOrQuarantine(file: File, fallback: T, decode: (String) -> T): T {
        if (!file.exists()) return fallback
        return runCatching { decode(file.readText()) }.getOrElse {
            val quarantined = File(file.parentFile, file.name + ".corrupt-" + System.currentTimeMillis())
            val moved = runCatching { file.renameTo(quarantined) }.getOrDefault(false)
            val warning = if (moved) {
                "${file.name} was corrupt and was kept as ${quarantined.name}; starting that part empty."
            } else {
                "${file.name} was corrupt and could not be moved aside; starting that part empty."
            }
            if (warning !in _storageWarnings.value) _storageWarnings.value += warning
            fallback
        }
    }

    private fun loadProfiles(): List<ProfileConfig> =
        loadOrQuarantine(profilesFile, emptyList()) {
            json.decodeFromString<List<ProfileConfig>>(ProfileMigration.profilesText(it))
        }

    private fun loadSubs(): List<SubscriptionItem> =
        loadOrQuarantine(subsFile, emptyList()) { json.decodeFromString<List<SubscriptionItem>>(it) }

    private fun loadSettings(): AppSettings =
        loadOrQuarantine(settingsFile, AppSettings()) { json.decodeFromString<AppSettings>(it) }

    companion object {
        @Volatile private var instance: NightLineStore? = null

        /**
         * One store per process. UI, tile, boot receiver, VPN service and
         * WorkManager must share it, or a background refresh would be
         * overwritten by stale in-memory UI state on the next mutation.
         */
        fun get(context: Context): NightLineStore =
            instance ?: synchronized(this) {
                instance ?: NightLineStore(context.applicationContext).also { instance = it }
            }

        private val RULE_FILES = listOf(
            "geoip.dat", "geosite.dat", "geoip-ir.srs", "geosite-ir.srs",
            "geosite-category-ads-all.srs", "geosite-malware.srs", "geosite-phishing.srs",
            "geosite-cryptominers.srs", "geoip-malware.srs", "geoip-phishing.srs"
        )
        const val MAX_RULE_BYTES = 64L * 1024L * 1024L
    }
}

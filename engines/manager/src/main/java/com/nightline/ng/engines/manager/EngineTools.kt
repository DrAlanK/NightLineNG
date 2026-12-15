package com.nightline.ng.engines.manager

import android.content.Context
import com.nightline.ng.engines.api.LogBus
import com.nightline.ng.engines.api.ProfileConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/**
 * Iran rule data, fetched from the two Chocolate4U repositories the blueprint
 * read (GPL-3.0; credit them in the app) and installed atomically: a file is
 * downloaded to a temporary name, hashed, and only then moved over the old
 * one, so a failed or truncated download never destroys working rules.
 *
 * Nothing here runs on its own. Call it when the user asks, and show the
 * returned hash and date, because the data branches move and the main
 * branches are old.
 */
object RuleDataUpdater {

    data class RuleFile(val name: String, val url: String)

    data class UpdateResult(
        val name: String,
        val ok: Boolean,
        val bytes: Long = 0L,
        val sha256: String = "",
        val error: String = ""
    )

    private const val V2RAY =
        "https://raw.githubusercontent.com/Chocolate4U/Iran-v2ray-rules/release/"
    private const val SINGBOX =
        "https://raw.githubusercontent.com/Chocolate4U/Iran-sing-box-rules/rule-set/"

    val FILES: List<RuleFile> =
        listOf("geoip.dat", "geosite.dat").map { RuleFile(it, V2RAY + it) } +
            listOf(
                "geosite-ir.srs", "geoip-ir.srs", "geosite-category-ads-all.srs",
                "geosite-malware.srs", "geosite-phishing.srs", "geosite-cryptominers.srs",
                "geoip-malware.srs", "geoip-phishing.srs"
            ).map { RuleFile(it, SINGBOX + it) }

    private const val MAX_BYTES = 96L * 1024L * 1024L

    fun rulesDir(context: Context): File = File(context.filesDir, "rules").apply { mkdirs() }

    /** What is on disk now, for an honest "rules: date / size" line in the UI. */
    fun installed(context: Context): List<UpdateResult> {
        val dir = rulesDir(context)
        return FILES.map { rule ->
            val file = File(dir, rule.name)
            if (file.isFile && file.length() > 0L) {
                // A file that cannot be read is reported, not a crash in
                // whatever screen asked what is installed.
                val hash = runCatching { sha256(file) }.getOrDefault("")
                UpdateResult(rule.name, hash.isNotEmpty(), file.length(), hash,
                    if (hash.isEmpty()) "unreadable" else "")
            } else {
                UpdateResult(rule.name, false, error = "not installed")
            }
        }
    }

    suspend fun updateAll(context: Context): List<UpdateResult> = withContext(Dispatchers.IO) {
        val dir = rulesDir(context)
        FILES.map { rule -> download(dir, rule) }
    }

    private fun download(dir: File, rule: RuleFile): UpdateResult {
        val target = File(dir, rule.name)
        val temp = File(dir, rule.name + ".part")
        return runCatching {
            val connection = URL(rule.url).openConnection() as HttpsURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            try {
                val code = connection.responseCode
                require(code in 200..299) { "HTTP $code" }
                var total = 0L
                connection.inputStream.use { input ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            require(total <= MAX_BYTES) { "file is larger than expected" }
                            output.write(buffer, 0, read)
                        }
                    }
                }
                require(total > 0L) { "empty file" }
            } finally {
                connection.disconnect()
            }
            val hash = sha256(temp)
            val backup = File(dir, rule.name + ".bak")
            if (target.exists()) {
                backup.delete()
                target.renameTo(backup)
            }
            if (!temp.renameTo(target)) {
                if (backup.exists() && !target.exists()) backup.renameTo(target)
                error("could not install the downloaded file")
            }
            backup.delete()
            LogBus.log("Rules", "${rule.name} updated (${target.length()} bytes, sha256 ${hash.take(12)})")
            UpdateResult(rule.name, true, target.length(), hash)
        }.getOrElse { err ->
            temp.delete()
            LogBus.log("Rules", "${rule.name} update failed, old file kept: ${err.message}", "ERROR")
            UpdateResult(rule.name, false, target.length(), error = err.message ?: "download failed")
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * Node ordering and switch policy, as plain functions over measured results.
 * No measurement is invented here: a profile with no fresh delay is not a
 * candidate, and a switch needs a real improvement, so the connection does
 * not flap between two similar nodes.
 */
object NodePolicy {

    /** Pinned first, then measured delay ascending, unmeasured last. */
    fun sortByTestResults(profiles: List<ProfileConfig>): List<ProfileConfig> =
        profiles.sortedWith(
            compareByDescending<ProfileConfig> { it.pinned }
                .thenBy { it.lastPingMs?.takeIf { ms -> ms > 0 } ?: Int.MAX_VALUE }
                .thenByDescending { it.successCount - it.failureCount }
                .thenBy { it.name.lowercase() }
        )

    fun isFresh(profile: ProfileConfig, nowMillis: Long, maxAgeMillis: Long = 120_000L): Boolean {
        val tested = profile.lastTestedMillis ?: return false
        return profile.lastPingMs?.let { it > 0 } == true && nowMillis - tested in 0..maxAgeMillis
    }

    /**
     * The profile to switch to, or null to stay. Only fresh, healthy results
     * count; in steady state the improvement must be at least
     * max(50ms, 20%), right after a manual test max(20ms, 10%).
     */
    fun autoSelect(
        current: ProfileConfig?,
        candidates: List<ProfileConfig>,
        nowMillis: Long,
        afterManualTest: Boolean = false,
        excludedCountryCodes: Set<String> = emptySet()
    ): ProfileConfig? {
        val excluded = excludedCountryCodes.map { it.uppercase() }.toSet()
        val healthy = candidates.filter {
            isFresh(it, nowMillis) &&
                (it.countryCode?.uppercase()?.let { code -> code !in excluded } ?: true)
        }
        val best = healthy.minByOrNull { it.lastPingMs ?: Int.MAX_VALUE } ?: return null
        if (current == null || current.id == best.id) return if (current == null) best else null
        val currentMs = current.lastPingMs?.takeIf { it > 0 } ?: return best
        val bestMs = best.lastPingMs ?: return null
        val needed = if (afterManualTest) maxOf(20, currentMs / 10) else maxOf(50, currentMs / 5)
        return if (currentMs - bestMs >= needed) best else null
    }
}

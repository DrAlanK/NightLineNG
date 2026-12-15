package com.nightline.ng.data.installer

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Kotlin port of the pinned upstream first-run document (both targets;
 * Pages only changes the settings overrides noted below): src/storage.js initializePanelState/DEFAULT_SETTINGS/
 * normalizeUser, src/crypto.js hashPassword, and the empty-current branch of
 * src/state-commit.js mergeCommit (NightLine 2.6.3, commit pinned in CloudflarePanelInstaller).
 *
 * This is deliberately version-locked. If the bundled worker-single-file.js
 * pin moves, re-read those three files and update this port in the same
 * change; a silently stale state schema is worse than no installer.
 *
 * Everything here is generated on device. The Cloudflare API token is never
 * an input, so it cannot leak into KV (upstream test-installer.mjs asserts
 * the same property).
 */
internal object NightLineInitialState {

    const val STATE_KEY = "nl:state:v2"

    private val random = SecureRandom()

    /** One generated install identity. Held in memory for one attempt only. */
    class Seed(
        val adminPassword: String,
        val subscriptionToken: String,
        val stateJson: String
    )

    fun generate(nowMillis: Long = System.currentTimeMillis(), pages: Boolean = false): Seed {
        // Upstream: 24 random bytes as 48 lowercase hex characters.
        val password = randomBytes(24).toHex()
        val salt = randomBytes(16)
        val subToken = randomToken(16)
        val trojanPassword = randomPassword(14)

        val auth = buildJsonObject {
            put("salt", salt.toHex())
            put("hash", pbkdf2Sha256(password, salt, iterations = 10_000).toHex())
            put("iter", 10_000)
            put("secret", randomBytes(32).toHex())
            put("ver", 1)
            put("createdAt", nowMillis)
        }
        val user = buildJsonObject {
            put("id", "u_" + randomToken(10))
            put("name", "مدیر NIGHTLINE رایگان")
            put("note", "حسابِ پیش‌فرض مدیریت")
            put("enabled", true)
            put("uuid", UUID.randomUUID().toString())
            put("trojanPassword", trojanPassword)
            put("trojanHash", MessageDigest.getInstance("SHA-224")
                .digest(trojanPassword.toByteArray(Charsets.UTF_8)).toHex())
            put("subToken", subToken)
            put("trafficLimitGB", 0)
            put("usedUpBytes", 0)
            put("usedDownBytes", 0)
            put("connections", 0)
            put("expiryDays", 0)
            put("expiresAt", 0)
            put("startOnFirstUse", false)
            put("firstConnectedAt", 0)
            put("lastSeenAt", 0)
            put("createdAt", nowMillis)
        }
        // SimpleDateFormat, not java.time (API 26+; minSdk is 24).
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(nowMillis))
        val document = buildJsonObject {
            put("version", 3)
            put("revision", 1)
            put("updatedAt", nowMillis)
            put("auth", auth)
            put("settings", defaultSettings(pages))
            put("cfApi", buildJsonObject {
                put("token", "")
                put("accountId", "")
                put("accountName", "")
                put("scriptName", "")
                put("dailyLimit", 100_000)
                put("canEditWorkers", false)
                put("updatedAt", 0)
            })
            put("users", JsonArray(listOf(user)))
            put("writeStats", buildJsonObject {
                put("day", day)
                put("count", 1)
                put("lastFlushAt", nowMillis)
            })
            put("usageHistory", JsonObject(emptyMap()))
            put("usageActors", JsonObject(emptyMap()))
            put("configRevision", 1)
            put("logs", JsonArray(listOf(buildJsonObject {
                put("ts", nowMillis)
                put("event", "setup")
                put("detail", "راه‌اندازی اولیه پنل NIGHTLINE انجام شد")
            })))
        }
        return Seed(password, subToken, document.toString())
    }

    /** DEFAULT_SETTINGS after sanitizeSettings({proxyIPs: defaults}). */
    private fun defaultSettings(pages: Boolean): JsonObject = buildJsonObject {
        put("enableVless", true)
        put("enableTrojan", true)
        put("killSwitch", false)
        put("wsPath", "/")
        // Upstream Pages overrides (src/installer.js): pages.dev serves 443
        // only and early data is off; alpn is already http/1.1 below.
        put("earlyData", if (pages) 0 else 2048)
        put("tlsPorts", if (pages) ints(443) else ints(443, 8443, 2053, 2083, 2087, 2096))
        put("httpPorts", ints(80, 8080, 8880, 2052, 2082, 2086, 2095))
        put("enableHttpPorts", false)
        put("fingerprint", "chrome")
        put("alpn", "http/1.1")
        put("enableECH", false) // sanitizeSettings forces this off
        put("cleanIPs", strings("www.speedtest.net#Speedtest"))
        put("customDomains", JsonArray(emptyList()))
        put("proxyIPs", strings(
            "ProxyIP.NL.CMLiussss.net", "ProxyIP.DE.CMLiussss.net",
            "ProxyIP.US.CMLiussss.net", "nima.nscl.ir"
        ))
        put("enableNAT64", true)
        put("nat64Prefixes", strings("2a02:898:146:64::", "2602:fc59:b0:64::", "2602:fc59:11:64::"))
        put("chainProxy", "")
        put("enableTgProxy", true)
        // sanitizeSettings replaces the empty default with 16 random bytes.
        put("tgProxySecret", randomBytes(16).toHex())
        put("tgProxyDomain", "")
        put("enableFragment", true)
        put("fragmentMode", "tlshello")
        put("fragmentPackets", "tlshello")
        put("fragmentLength", "100-200")
        put("fragmentInterval", "1-3")
        put("enableNoise", false)
        put("upstreamDoH", "https://1.1.1.1/dns-query")
        put("remoteDnsMode", "private-doh")
        put("directDns", "8.8.8.8")
        put("bypassIran", true)
        put("bypassLAN", true)
        put("bypassChina", false)
        put("bypassRussia", false)
        put("blockQuic", true)
        put("blockAds", true)
        put("blockAdult", false)
        put("sanctionBypass", true)
        put("customDirectDomains", JsonArray(emptyList()))
        put("customProxyDomains", strings(
            "chatgpt.com", "openai.com", "claude.ai", "anthropic.com",
            "gemini.google.com", "docker.io", "github.com", "gitlab.com"
        ))
        put("customBlockDomains", JsonArray(emptyList()))
        put("showSubInfoNodes", true) // sanitizeSettings forces this on
        put("subUpdateHours", 6)
        put("rootMode", "panel")
        put("fallbackDomain", "")
    }

    private fun ints(vararg values: Int): JsonArray = buildJsonArray { values.forEach { add(it) } }
    private fun strings(vararg values: String): JsonArray = buildJsonArray { values.forEach { add(it) } }

    private fun randomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

    private fun randomToken(length: Int): String =
        pick("abcdefghjkmnpqrstuvwxyz23456789", length)

    private fun randomPassword(length: Int): String =
        pick("ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789", length)

    private fun pick(alphabet: String, length: Int): String =
        randomBytes(length).joinToString("") { alphabet[(it.toInt() and 0xff) % alphabet.length].toString() }

    /**
     * PBKDF2-HMAC-SHA256, 32-byte output (one block). Hand-rolled because
     * SecretKeyFactory "PBKDF2WithHmacSHA256" only exists from API 26 and
     * the app's minSdk is 24; HmacSHA256 itself is available everywhere.
     * Matches WebCrypto deriveBits({name:"PBKDF2", hash:"SHA-256"}, 256).
     */
    private fun pbkdf2Sha256(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        var u = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
        val out = u.copyOf()
        repeat(iterations - 1) {
            u = mac.doFinal(u)
            for (i in out.indices) out[i] = (out[i].toInt() xor u[i].toInt()).toByte()
        }
        return out
    }

    internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

package com.nightline.ng.engines.manager

import com.nightline.ng.engines.api.AmneziaWgParams
import com.nightline.ng.engines.api.WireGuardParams
import java.net.Inet4Address
import java.net.InetAddress
import com.nightline.ng.engines.api.NightLineBase64

/**
 * AmneziaWG UAPI settings text for the in-process amneziawg-go bridge.
 *
 * Verified at amneziawg-go
 * 1015ffbe5c7c17b1911521bdd9c8f63b8bfc5c11:
 *  1. endpoint was passed verbatim. conn/bind_std.go:90 ParseEndpoint is
 *     netip.ParseAddrPort: IP literals only, a hostname fails IpcSet.
 *     Hence [resolveEndpoint], called BEFORE the TUN exists.
 *  2. header_protection_key was passed verbatim. .conf carries base64
 *     (official Android Interface.java:663,702), UAPI wants 64 hex chars
 *     (device/noise-types.go HeaderCipherKey.FromHex).
 *  3. random_trailers/disable_cookies were passed verbatim; .conf on/off
 *     fails strconv.ParseBool in device/uapi.go.
 *  4. allowed_ip could be a bare IP (the repo parser accepts isIpOrCidr);
 *     UAPI is netip.ParsePrefix and requires /32 or /128.
 *  5. Keys were not length-checked; FromHex needs exactly 32 bytes.
 *  6. No listen_port, and persistent keepalive could not be a range.
 *
 * Values are otherwise passed through untouched and in canonical order.
 * Range/overlap/junk validation is deliberately left to the core
 * (ipcSetDevice.mergeWithDevice: headers must not overlap, jmin <= jmax,
 * S1..S4 >= header-cipher nonce when a header key is set); its error comes
 * back through AmneziaWgNative.lastError() instead of being re-implemented
 * here and drifting.
 */
object AmneziaWgUapi {

    /** Device obfuscation keys in device/uapi.go handleDeviceLine, pinned SHA. */
    val DEVICE_KEYS = listOf(
        "jc", "jmin", "jmax", "s1", "s2", "s3", "s4", "h1", "h2", "h3", "h4",
        "i1", "i2", "i3", "i4", "i5", "header_protection_key",
        "content_padding_addition", "rekey_after_time", "rekey_timeout",
        "reject_after_time", "keepalive_timeout", "max_handshake_attempts",
        "random_trailers", "disable_cookies"
    )

    /** .conf [Interface] key (lowercased, underscores removed) -> UAPI key.
     *  Names from the pinned amneziawg-android Interface.java parse switch. */
    val CONF_KEYS = mapOf(
        "jc" to "jc", "jmin" to "jmin", "jmax" to "jmax",
        "s1" to "s1", "s2" to "s2", "s3" to "s3", "s4" to "s4",
        "h1" to "h1", "h2" to "h2", "h3" to "h3", "h4" to "h4",
        "i1" to "i1", "i2" to "i2", "i3" to "i3", "i4" to "i4", "i5" to "i5",
        "headerprotectionkey" to "header_protection_key",
        "contentpaddingaddition" to "content_padding_addition",
        "rekeyaftertime" to "rekey_after_time",
        "rekeytimeout" to "rekey_timeout",
        "rejectaftertime" to "reject_after_time",
        "keepalivetimeout" to "keepalive_timeout",
        "maxhandshakeattempts" to "max_handshake_attempts",
        "randomtrailers" to "random_trailers",
        "disablecookies" to "disable_cookies"
    )

    /**
     * Resolve host:port to the IP-literal form netip.ParseAddrPort accepts
     * ("1.2.3.4:51820" / "[v6]:51820"). Network I/O: call off the main
     * thread and before establish(), or DNS may go into a TUN that has no
     * peer yet. IPv4 preferred, as the official Android client does
     * (InetEndpoint.getResolved, DNS64/NAT workaround). IP literals still go
     * through InetAddress, which does not touch the network for them.
     * @throws IllegalArgumentException on a bad endpoint or failed lookup.
     */
    fun resolveEndpoint(endpoint: String): String {
        val text = endpoint.trim()
        val host: String
        val portText: String
        if (text.startsWith("[")) {
            val close = text.indexOf(']')
            require(close > 1 && text.getOrNull(close + 1) == ':') {
                "Bad AmneziaWG endpoint: $endpoint"
            }
            host = text.substring(1, close)
            portText = text.substring(close + 2)
        } else {
            val colon = text.lastIndexOf(':')
            require(colon > 0) { "Bad AmneziaWG endpoint: $endpoint" }
            host = text.substring(0, colon)
            portText = text.substring(colon + 1)
        }
        val port = portText.toIntOrNull()
        require(port != null && port in 1..65535) { "Bad AmneziaWG endpoint port: $endpoint" }
        val candidates = runCatching { InetAddress.getAllByName(host) }.getOrNull()
            ?.filter { it.hostAddress != null }
            .orEmpty()
        require(candidates.isNotEmpty()) { "AmneziaWG endpoint host did not resolve: $host" }
        val chosen = candidates.firstOrNull { it is Inet4Address } ?: candidates.first()
        // Strip any IPv6 zone ("%wlan0"): ParseAddrPort accepts zones, but a
        // VPN endpoint zone from a lookup is meaningless after a network change.
        val ip = chosen.hostAddress!!.substringBefore('%')
        return if (ip.contains(':')) "[$ip]:$port" else "$ip:$port"
    }

    /**
     * @param resolvedEndpoint output of [resolveEndpoint]; never a hostname.
     * Settings order matters only in that every device key must precede
     * public_key (IpcSetOperation switches to peer parsing there).
     */
    fun build(wg: WireGuardParams, awg: AmneziaWgParams, resolvedEndpoint: String): String {
        val supplied = LinkedHashMap<String, String>()
        for ((key, value) in awg.parameters) {
            val canonical = key.lowercase()
            require(canonical in DEVICE_KEYS) { "Unknown AmneziaWG parameter: $key" }
            require(supplied.put(canonical, value) == null) {
                "Duplicate AmneziaWG parameter: $canonical"
            }
        }
        require(wg.privateKey.isNotBlank()) { "This AmneziaWG profile has no private key." }
        require(wg.publicKey.isNotBlank()) { "This AmneziaWG profile has no peer public key." }

        val lines = ArrayList<String>()
        lines.add("private_key=" + keyToHex(wg.privateKey, "private key"))
        awg.listenPort?.let {
            require(it in 0..65535) { "Bad AmneziaWG listen port: $it" }
            if (it > 0) lines.add("listen_port=$it")
        }
        for (key in DEVICE_KEYS) {
            val raw = supplied[key] ?: continue
            val clean = cleanValue(key, raw)
            lines.add(
                key + "=" + when (key) {
                    "header_protection_key" -> headerKeyToHex(clean)
                    "random_trailers", "disable_cookies" -> toUapiBool(key, clean)
                    else -> clean
                }
            )
        }
        lines.add("replace_peers=true")
        lines.add("public_key=" + keyToHex(wg.publicKey, "public key"))
        if (wg.presharedKey.isNotBlank()) {
            lines.add("preshared_key=" + keyToHex(wg.presharedKey, "preshared key"))
        }
        lines.add("endpoint=" + cleanValue("endpoint", resolvedEndpoint))

        val keepalive = awg.persistentKeepalive.trim()
        when {
            keepalive.equals("off", ignoreCase = true) -> Unit
            keepalive.isNotEmpty() ->
                lines.add("persistent_keepalive_interval=" + cleanValue("persistent keepalive", keepalive))
            wg.persistentKeepalive > 0 ->
                lines.add("persistent_keepalive_interval=" + wg.persistentKeepalive)
        }

        lines.add("replace_allowed_ips=true")
        val allowed = wg.allowedIps.split(",").map { it.trim() }.filter { it.isNotBlank() }
        require(allowed.isNotEmpty()) {
            "This AmneziaWG profile has no AllowedIPs; refusing to invent a default route."
        }
        allowed.forEach { lines.add("allowed_ip=" + toPrefix(it)) }
        return lines.joinToString("\n") + "\n"
    }

    private fun cleanValue(key: String, value: String): String {
        val clean = value.trim()
        require(clean.isNotBlank() && clean.none { it == '\n' || it == '\r' }) {
            "Bad AmneziaWG value for $key"
        }
        return clean
    }

    /** netip.ParsePrefix needs a prefix length; a bare IP is a host route. */
    private fun toPrefix(value: String): String {
        val clean = cleanValue("allowed_ip", value)
        if ('/' in clean) return clean
        return clean + if (clean.contains(':')) "/128" else "/32"
    }

    /** Strict: the official client's toUapiBool maps anything unknown to 0,
     *  which would silently change the user's config. */
    private fun toUapiBool(key: String, value: String): String = when (value.lowercase()) {
        "on", "1", "true", "t", "yes" -> "1"
        "off", "0", "false", "f", "no" -> "0"
        else -> throw IllegalArgumentException("Bad AmneziaWG value for $key: $value")
    }

    private fun headerKeyToHex(value: String): String =
        // 64 hex chars cannot be a 32-byte base64 key, so this is unambiguous.
        if (value.length == 64 && value.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) {
            value.lowercase()
        } else {
            keyToHex(value, "header protection key")
        }

    private fun keyToHex(value: String, what: String): String {
        val bytes = NightLineBase64.decode(value.trim())
            ?: throw IllegalArgumentException("The AmneziaWG $what is not base64.")
        require(bytes.size == 32) { "The AmneziaWG $what is not a 32-byte key." }
        return bytes.joinToString("") { "%02x".format(it) }
    }
}

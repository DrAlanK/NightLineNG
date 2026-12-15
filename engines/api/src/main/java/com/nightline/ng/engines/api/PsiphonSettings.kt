package com.nightline.ng.engines.api

import kotlinx.serialization.json.*

/** Only an explicitly imported, operator-issued document can create this profile.
 *  Network data is supplied by its owner. Local sockets, paths and diagnostics
 *  remain under the application's control. */
class PsiphonSettings private constructor(
    private val fields: JsonObject,
    val entries: String
) {
    val defaultRegion get() = fields["EgressRegion"]?.jsonPrimitive?.content.orEmpty().trim().uppercase()

    fun runtimeJson(
        port: Int,
        directory: String,
        upstream: Int? = null,
        region: String? = null,
        diagnostics: Boolean = false
    ): String {
        require(port in 1024..65534)
        return buildJsonObject {
            fields.forEach { (key, value) -> put(key, value) }
            val exit = region ?: defaultRegion
            require(exit.isEmpty() || validRegion(exit))
            put("EgressRegion", exit)
            if (upstream != null) {
                require(upstream in 1024..65535 && upstream != port)
                put("UpstreamProxyURL", "socks5://127.0.0.1:$upstream")
            }
            put("DataRootDirectory", directory)
            put("ListenInterface", "")
            put("LocalSocksProxyPort", port)
            put("DisableLocalSocksProxy", false)
            put("DisableLocalHTTPProxy", true)
            put("EmitDiagnosticNotices", diagnostics)
        }.toString()
    }

    companion object {
        fun validRegion(code: String) = code.length == 2 && code.all { it in 'A'..'Z' }
        fun availableRegions(values: Collection<String>) =
            values.map { it.trim().uppercase() }.filter(::validRegion).distinct().sorted()

        const val MAX_BYTES = 512 * 1024
        private val allowed = setOf(
            "PropagationChannelId", "SponsorId", "ClientVersion", "EgressRegion",
            "RemoteServerListURLs", "RemoteServerListUrl", "ObfuscatedServerListRootURLs",
            "RemoteServerListSignaturePublicKey", "ServerEntrySignaturePublicKey",
            "ServerEntrySignaturePublicKeys", "Authorizations", "ExchangeObfuscationKey"
        )

        fun parse(raw: String): PsiphonSettings? = runCatching {
            if (raw.length > MAX_BYTES || raw.toByteArray().size > MAX_BYTES) return null
            val root = Json.parseToJsonElement(raw).jsonObject
            fun text(key: String) = (root[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (text("PropagationChannelId").isBlank() || text("SponsorId").isBlank()) return null
            if ("ClientVersion" in root && text("ClientVersion").toIntOrNull() == null) return null
            if ("EgressRegion" in root) {
                val region = root.getValue("EgressRegion").jsonPrimitive
                if (!region.isString || (region.content.isNotBlank() && !validRegion(region.content.trim().uppercase()))) return null
            }
            val entries = text("EmbeddedServerEntries")
            val remote = text("RemoteServerListUrl").isNotEmpty() ||
                listOf("RemoteServerListURLs", "ObfuscatedServerListRootURLs").any { key ->
                    (root[key] as? JsonArray)?.isNotEmpty() == true
                }
            if (remote && text("RemoteServerListSignaturePublicKey").isEmpty()) return null
            if (entries.isBlank() && !remote) return null
            PsiphonSettings(JsonObject(root.filterKeys { it in allowed }), entries)
        }.getOrNull()
    }
}

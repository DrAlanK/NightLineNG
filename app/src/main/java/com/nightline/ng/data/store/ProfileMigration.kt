package com.nightline.ng.data.store

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

import com.nightline.ng.engines.api.PsiphonSettings

/** Keep current Psiphon profiles. Remove unsupported legacy markers before
 *  decoding so one old entry cannot invalidate the whole profile store. */
object ProfileMigration {

    fun profilesText(text: String): String = runCatching {
        val root = Json.parseToJsonElement(text)
        if (root !is JsonArray) text else cleanProfiles(root).first.toString()
    }.getOrDefault(text)

    fun backupText(text: String): String = runCatching {
        val root = Json.parseToJsonElement(text)
        if (root !is JsonObject) return@runCatching text
        val profiles = root["profiles"] as? JsonArray ?: return@runCatching text
        val (clean, removedIds) = cleanProfiles(profiles)
        val out = root.toMutableMap()
        out["profiles"] = clean
        val selected = (root["selectedProfileId"] as? JsonPrimitive)?.content
        if (selected != null && selected in removedIds) out.remove("selectedProfileId")
        JsonObject(out).toString()
    }.getOrDefault(text)

    private fun cleanProfiles(array: JsonArray): Pair<JsonArray, Set<String>> {
        fun field(obj: JsonObject, key: String): String? =
            (obj[key] as? JsonPrimitive)?.content
        fun removed(element: JsonElement): Boolean {
            val obj = element as? JsonObject ?: return false
            val kind = field(obj, "kind") == "PSIPHON"
            val engine = field(obj, "preferredEngine") == "PSIPHON"
            return (kind || engine) && (!kind || !engine ||
                PsiphonSettings.parse(field(obj, "rawConfig").orEmpty()) == null)
        }
        val removedIds = array.filter { removed(it) }
            .mapNotNull { (it as? JsonObject)?.let { obj -> field(obj, "id") } }.toSet()
        val clean = array.filterNot { removed(it) }.map { element ->
            val obj = element as? JsonObject ?: return@map element
            val out = obj.toMutableMap()
            out.remove("psiphon")
            if (field(obj, "chainProfileId") in removedIds) out.remove("chainProfileId")
            JsonObject(out)
        }
        return JsonArray(clean) to removedIds
    }
}

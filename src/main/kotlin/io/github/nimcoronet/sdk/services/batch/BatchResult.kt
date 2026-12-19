package io.github.nimcoronet.sdk

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Result of a single sub-request in a batch response. */
public data class BatchResult(
    public val status: Int = 0,
    public val body: JsonElement = JsonNull,
) {
    public companion object {
        /** Parses a `{ "status": N, "body": ... }` batch response element. */
        public fun fromJson(element: JsonElement): BatchResult {
            val obj = element as? JsonObject ?: return BatchResult()
            val statusElement = obj["status"] as? JsonPrimitive
            val status = statusElement?.content?.toIntOrNull()
                ?: statusElement?.content?.toDoubleOrNull()?.toInt()
                ?: 0
            return BatchResult(status = status, body = obj["body"] ?: JsonNull)
        }
    }
}

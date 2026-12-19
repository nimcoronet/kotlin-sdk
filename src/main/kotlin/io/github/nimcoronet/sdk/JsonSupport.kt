package io.github.nimcoronet.sdk

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Default lenient JSON configuration used by the client. */
public val defaultJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = true
}

private val HEX = "0123456789ABCDEF".toCharArray()

/** JS `encodeURIComponent` compatible percent encoding. */
internal fun encodeURIComponent(input: String): String {
    val bytes = input.toByteArray(Charsets.UTF_8)
    val sb = StringBuilder(bytes.size)
    for (b in bytes) {
        val c = b.toInt() and 0xFF
        if ((c >= 'A'.code && c <= 'Z'.code) ||
            (c >= 'a'.code && c <= 'z'.code) ||
            (c >= '0'.code && c <= '9'.code) ||
            c == '-'.code || c == '_'.code || c == '.'.code || c == '!'.code ||
            c == '~'.code || c == '*'.code || c == '\''.code || c == '('.code || c == ')'.code
        ) {
            sb.append(c.toChar())
        } else {
            sb.append('%')
            sb.append(HEX[(c shr 4) and 0x0F])
            sb.append(HEX[c and 0x0F])
        }
    }
    return sb.toString()
}

/** Formats an instant like JS `Date.toISOString()` (with millis and `Z`). */
internal fun formatIsoInstant(instant: Instant): String {
    val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
    formatter.timeZone = TimeZone.getTimeZone("UTC")
    return formatter.format(Date.from(instant))
}

internal fun formatDate(value: Date): String = formatIsoInstant(value.toInstant())

/** Formats a number the way JS String()/JSON.stringify() usually does. */
internal fun numberToString(value: Number): String = when (value) {
    is Float, is Double -> {
        val d = value.toDouble()
        if (d.isFinite() && d == Math.rint(d) && Math.abs(d) < 1e15) {
            d.toLong().toString()
        } else {
            value.toString()
        }
    }
    else -> value.toString()
}

internal fun toJsonElement(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is String -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is Char -> JsonPrimitive(value.toString())
    is Enum<*> -> JsonPrimitive(value.name)
    is Date -> JsonPrimitive(formatDate(value))
    is Instant -> JsonPrimitive(formatIsoInstant(value))
    is Map<*, *> -> buildJsonObject {
        for ((k, v) in value) {
            put(k.toString(), toJsonElement(v))
        }
    }
    is Iterable<*> -> buildJsonArray {
        for (v in value) add(toJsonElement(v))
    }
    is Array<*> -> buildJsonArray {
        for (v in value) add(toJsonElement(v))
    }
    else -> JsonPrimitive(value.toString())
}

internal fun jsonElementToKotlin(element: JsonElement?): Any? = when (element) {
    null, is JsonNull -> null
    is JsonPrimitive -> when {
        element.isString -> element.content
        element.content == "true" -> true
        element.content == "false" -> false
        else -> element.content.toLongOrNull() ?: element.content.toDoubleOrNull() ?: element.content
    }
    is JsonObject -> element.mapValues { (_, v) -> jsonElementToKotlin(v) }
    is JsonArray -> element.map { jsonElementToKotlin(it) }
}

private fun prepareQueryParamValue(value: Any?): String? = when (value) {
    null, is JsonNull -> null
    is Date -> encodeURIComponent(formatDate(value).replace("T", " "))
    is Instant -> encodeURIComponent(formatIsoInstant(value).replace("T", " "))
    is String -> encodeURIComponent(value)
    is Boolean -> encodeURIComponent(value.toString())
    is Number -> encodeURIComponent(numberToString(value))
    is Char -> encodeURIComponent(value.toString())
    is JsonPrimitive -> encodeURIComponent(if (value.isString) value.content else value.content)
    is JsonObject -> encodeURIComponent(defaultJson.encodeToString(JsonElement.serializer(), value))
    is JsonArray -> encodeURIComponent(defaultJson.encodeToString(JsonElement.serializer(), value))
    is Map<*, *> -> encodeURIComponent(defaultJson.encodeToString(JsonElement.serializer(), toJsonElement(value)))
    is Iterable<*> -> encodeURIComponent(defaultJson.encodeToString(JsonElement.serializer(), toJsonElement(value)))
    else -> encodeURIComponent(defaultJson.encodeToString(JsonElement.serializer(), toJsonElement(value)))
}

/** Serializes query parameters like the JS SDK's `serializeQueryParams`. */
internal fun serializeQueryParams(params: Map<String, Any?>): String {
    val parts = ArrayList<String>()
    for ((key, value) in params) {
        if (value == null) continue
        val values: Iterable<Any?> = when (value) {
            is Iterable<*> -> value
            is Array<*> -> value.asIterable()
            is JsonArray -> value
            else -> listOf(value)
        }
        val encodedKey = encodeURIComponent(key)
        for (item in values) {
            val encoded = prepareQueryParamValue(item) ?: continue
            parts.add("$encodedKey=$encoded")
        }
    }
    return parts.joinToString("&")
}

internal fun mergeOptionsQuery(
    base: Map<String, Any?>,
    expand: String? = null,
    fields: String? = null,
    filter: String? = null,
    sort: String? = null,
    skipTotal: Any? = null,
): LinkedHashMap<String, Any?> {
    val query = LinkedHashMap<String, Any?>()
    query.putAll(base)
    if (expand != null) query["expand"] = expand
    if (fields != null) query["fields"] = fields
    if (filter != null) query["filter"] = filter
    if (sort != null) query["sort"] = sort
    if (skipTotal != null) query["skipTotal"] = skipTotal
    return query
}

package io.github.nimcoronet.sdk

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.InputStream

/**
 * A file to upload as part of a multipart request.
 *
 * @property field the record field name
 * @property filename the uploaded file name
 * @property bytes the file content
 * @property contentType the MIME content type
 */
public class FileUpload @JvmOverloads constructor(
    public val field: String,
    public val filename: String,
    public val bytes: ByteArray,
    public val contentType: String = "application/octet-stream",
) {
    public constructor(
        field: String,
        file: File,
        filename: String = file.name,
        contentType: String = "application/octet-stream",
    ) : this(field, filename, file.readBytes(), contentType)

    public constructor(
        field: String,
        filename: String,
        stream: InputStream,
        contentType: String = "application/octet-stream",
    ) : this(field, filename, stream.readBytes(), contentType)
}

internal data class MultipartPayload(
    val bytes: ByteArray,
    val contentType: String,
)

/**
 * Builds a multipart/form-data body, following the JS SDK rule:
 * - primitive body fields are sent as plain form parts
 * - non-string body values (objects, arrays, null, ...) are collected into
 *   a single `@jsonPayload` JSON part
 */
internal fun buildMultipartPayload(body: Map<String, Any?>, files: List<FileUpload>): MultipartPayload {
    val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
    val jsonPayload = LinkedHashMap<String, Any?>()
    var hasJsonPayload = false

    for ((key, value) in body) {
        when (value) {
            null -> {
                jsonPayload[key] = null
                hasJsonPayload = true
            }
            is String -> builder.addFormDataPart(key, value)
            is Char -> builder.addFormDataPart(key, value.toString())
            is Boolean -> builder.addFormDataPart(key, value.toString())
            is Number -> builder.addFormDataPart(key, numberToString(value))
            is JsonPrimitive -> {
                if (value is JsonNull) {
                    jsonPayload[key] = null
                    hasJsonPayload = true
                } else if (value.isString) {
                    builder.addFormDataPart(key, value.content)
                } else {
                    builder.addFormDataPart(key, value.content)
                }
            }
            is JsonObject, is JsonArray -> {
                jsonPayload[key] = value
                hasJsonPayload = true
            }
            is Map<*, *>, is Iterable<*>, is Array<*> -> {
                jsonPayload[key] = value
                hasJsonPayload = true
            }
            else -> {
                jsonPayload[key] = value
                hasJsonPayload = true
            }
        }
    }

    if (hasJsonPayload) {
        val encoded = defaultJson.encodeToString(JsonElement.serializer(), toJsonElement(jsonPayload))
        builder.addFormDataPart("@jsonPayload", encoded)
    }

    for (file in files) {
        val mediaType = file.contentType.toMediaTypeOrNull()
        builder.addFormDataPart(file.field, file.filename, file.bytes.toRequestBody(mediaType))
    }

    val multipart = builder.build()
    val buffer = Buffer()
    multipart.writeTo(buffer)
    val contentType = multipart.type?.toString()?.takeIf { it.contains("boundary=") }
        ?: (multipart.type?.toString() ?: "multipart/form-data") + "; boundary=" + multipart.boundary
    return MultipartPayload(buffer.readByteArray(), contentType)
}

/** Decodes a `@jsonPayload` string back to a map (used in tests/utilities). */
public fun parseJsonPayload(payload: String): Map<String, Any?> {
    val element = defaultJson.parseToJsonElement(payload)
    val obj = element as? JsonObject ?: return emptyMap()
    return obj.mapValues { (_, v) -> jsonElementToKotlin(v) }
}

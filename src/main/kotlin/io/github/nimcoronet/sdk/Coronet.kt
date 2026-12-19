package io.github.nimcoronet.sdk

import io.github.nimcoronet.sdk.services.BackupService
import io.github.nimcoronet.sdk.services.BatchService
import io.github.nimcoronet.sdk.services.CollectionService
import io.github.nimcoronet.sdk.services.CronService
import io.github.nimcoronet.sdk.services.FileService
import io.github.nimcoronet.sdk.services.HealthService
import io.github.nimcoronet.sdk.services.LogService
import io.github.nimcoronet.sdk.services.RealtimeService
import io.github.nimcoronet.sdk.services.SettingsService
import io.github.nimcoronet.sdk.services.SqlService
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Alias kept for compatibility with PocketBase naming. */
public typealias PocketBase = Coronet

/**
 * The main Coronet/PocketBase client.
 *
 * @param baseUrl base server URL, optionally including a path prefix
 *   (e.g. `https://example.com/t/acme`)
 * @param authStore the auth store to use (defaults to [MemoryAuthStore])
 * @param lang language sent in the `Accept-Language` header
 * @param httpClient optional custom OkHttp client
 * @param json JSON instance used to encode/decode payloads
 */
public open class Coronet @JvmOverloads constructor(
    baseUrl: String,
    public var authStore: AuthStore = MemoryAuthStore(),
    public var lang: String = "en-US",
    httpClient: OkHttpClient? = null,
    public val json: Json = defaultJson,
) {
    public var baseUrl: String = baseUrl

    /** Legacy alias for [baseUrl]. */
    public val baseURL: String get() = baseUrl

    public val httpClient: OkHttpClient = httpClient ?: OkHttpClient.Builder().build()

    /**
     * Optional hook invoked right before sending a request.
     * Return a [BeforeSendResult] to replace the url and/or options.
     */
    public var beforeSend: (suspend (url: String, options: SendOptions) -> BeforeSendResult?)? = null

    /**
     * Optional hook invoked after parsing the response body (before error
     * status handling). The returned value replaces the parsed data.
     */
    public var afterSend: (suspend (url: String, status: Int, data: JsonElement, options: SendOptions) -> JsonElement)? = null

    public open val realtime: RealtimeService = RealtimeService(this)
    public val files: FileService = FileService(this)
    public val collections: CollectionService = CollectionService(this)
    public val settings: SettingsService = SettingsService(this)
    public val logs: LogService = LogService(this)
    public val backups: BackupService = BackupService(this)
    public val crons: CronService = CronService(this)
    public val health: HealthService = HealthService(this)
    public val sql: SqlService = SqlService(this)

    private val recordServices = ConcurrentHashMap<String, RecordService>()

    /** Returns (and caches) the [RecordService] for the given collection id or name. */
    public fun collection(idOrName: String): RecordService =
        recordServices.getOrPut(idOrName) { RecordService(this, idOrName) }

    /** Legacy alias for [collection]. */
    public val admins: RecordService get() = collection("_superusers")

    /** Creates a new batch request builder. */
    public fun createBatch(): BatchService = BatchService(this)

    /** Builds a full URL by safely concatenating [path] to [baseUrl]. */
    public fun buildUrl(path: String): String {
        if (path.isEmpty()) return baseUrl
        var url = baseUrl
        if (!url.endsWith("/")) url += "/"
        url += if (path.startsWith("/")) path.substring(1) else path
        return url
    }

    /** Legacy alias for [buildUrl]. */
    public fun buildURL(path: String): String = buildUrl(path)

    /** Builds a full URL with serialized query parameters. */
    public fun buildUrl(path: String, query: Map<String, Any?>): String {
        val url = buildUrl(path)
        val qs = serializeQueryParams(query)
        if (qs.isEmpty()) return url
        return url + (if (url.contains("?")) "&" else "?") + qs
    }

    /**
     * Constructs a filter expression with `{:param}` placeholders populated
     * from [params] using the same escaping rules as the JS SDK.
     */
    public fun filter(raw: String, params: Map<String, Any?> = emptyMap()): String {
        if (params.isEmpty()) return raw
        var result = raw
        for ((key, value) in params) {
            val replacement = filterValue(value)
            result = result.replace("{:$key}", replacement)
        }
        return result
    }

    private fun filterValue(value: Any?): String = when (value) {
        null -> "null"
        is Boolean -> value.toString()
        is Number -> numberToString(value)
        is String -> "'" + value.replace("'", "\\'") + "'"
        is Date -> "'" + formatDate(value).replace("T", " ") + "'"
        is java.time.Instant -> "'" + formatIsoInstant(value).replace("T", " ") + "'"
        is JsonPrimitive -> if (value is JsonNull) {
            "null"
        } else if (value.isString) {
            "'" + value.content.replace("'", "\\'") + "'"
        } else {
            value.content
        }
        else -> {
            val element = when (value) {
                is JsonElement -> value
                else -> toJsonElement(value)
            }
            var encoded = json.encodeToString(JsonElement.serializer(), element)
            encoded = encoded.replace("'", "\\'")
            "'$encoded'"
        }
    }

    /**
     * Sends a raw HTTP request and returns the parsed JSON response.
     * Transport and API errors are wrapped in [ClientException].
     */
    public suspend fun send(path: String, options: SendOptions = SendOptions()): JsonElement {
        var currentOptions = options
        var url = buildUrl(path)

        val hook = beforeSend
        if (hook != null) {
            val result = hook(url, currentOptions)
            if (result != null) {
                if (result.url != null) url = result.url
                if (result.options != null) currentOptions = result.options
            }
        }

        if (currentOptions.query.isNotEmpty()) {
            val qs = serializeQueryParams(currentOptions.query)
            if (qs.isNotEmpty()) {
                url += (if (url.contains("?")) "&" else "?") + qs
            }
        }

        val headers = LinkedHashMap<String, String>()
        for ((key, value) in currentOptions.headers) headers[key] = value

        fun hasHeader(name: String): Boolean = headers.keys.any { it.equals(name, ignoreCase = true) }
        fun removeHeader(name: String) {
            headers.keys.filter { it.equals(name, ignoreCase = true) }.forEach { headers.remove(it) }
        }
        fun headerValue(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        val method = currentOptions.method.uppercase(Locale.ROOT)
        var requestBody: RequestBody? = null

        if (currentOptions.files.isNotEmpty()) {
            val bodyMap: Map<String, Any?> = when (val b = currentOptions.body) {
                null -> emptyMap()
                is Map<*, *> -> {
                    val map = LinkedHashMap<String, Any?>()
                    for ((k, v) in b) map[k.toString()] = v
                    map
                }
                is JsonObject -> b.mapValues { (_, v) -> jsonElementToKotlin(v) }
                else -> throw ClientException(url = url, originalError = IllegalArgumentException("Multipart body must be a Map"))
            }
            val payload = buildMultipartPayload(bodyMap, currentOptions.files)
            removeHeader("Content-Type")
            headers["Content-Type"] = payload.contentType
            requestBody = payload.bytes.toRequestBody(null)
        } else {
            val body = currentOptions.body
            if (body != null) {
                val existingContentType = headerValue("Content-Type")
                when (body) {
                    is ByteArray -> requestBody = body.toRequestBody(existingContentType?.toMediaTypeOrNull())
                    is String -> requestBody = body.toByteArray(Charsets.UTF_8).toRequestBody(existingContentType?.toMediaTypeOrNull())
                    is JsonElement -> {
                        if (!hasHeader("Content-Type")) headers["Content-Type"] = "application/json"
                        requestBody = json.encodeToString(JsonElement.serializer(), body)
                            .toByteArray(Charsets.UTF_8)
                            .toRequestBody(headerValue("Content-Type")?.toMediaTypeOrNull())
                    }
                    else -> {
                        if (!hasHeader("Content-Type")) headers["Content-Type"] = "application/json"
                        requestBody = json.encodeToString(JsonElement.serializer(), toJsonElement(body))
                            .toByteArray(Charsets.UTF_8)
                            .toRequestBody(headerValue("Content-Type")?.toMediaTypeOrNull())
                    }
                }
            }
        }

        if (!hasHeader("Content-Type")) headers["Content-Type"] = "application/json"
        if (!hasHeader("Accept-Language")) headers["Accept-Language"] = lang
        if (authStore.token.isNotEmpty() && !hasHeader("Authorization")) {
            headers["Authorization"] = authStore.token
        }

        if (requestBody == null && requiresRequestBody(method)) {
            requestBody = ByteArray(0).toRequestBody(headerValue("Content-Type")?.toMediaTypeOrNull())
        }

        val requestBuilder = Request.Builder().url(url)
        for ((key, value) in headers) requestBuilder.header(key, value)
        requestBuilder.method(method, if (method == "GET" || method == "HEAD") null else requestBody)

        val call = httpClient.newCall(requestBuilder.build())
        val raw = suspendCancellableCoroutine { continuation ->
            var cancelled = false
            continuation.invokeOnCancellation {
                cancelled = true
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    val error = ClientException(
                        url = url,
                        isAbort = cancelled || call.isCanceled(),
                        originalError = e,
                    )
                    continuation.resumeWith(Result.failure(error))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (!continuation.isActive) return
                        try {
                            val text = resp.body?.string() ?: ""
                            continuation.resumeWith(
                                Result.success(
                                    RawResponse(
                                        url = resp.request.url.toString(),
                                        code = resp.code,
                                        text = text,
                                    ),
                                ),
                            )
                        } catch (t: Throwable) {
                            continuation.resumeWith(
                                Result.failure(ClientException(url = url, originalError = t)),
                            )
                        }
                    }
                }
            })
        }

        var data: JsonElement = parseResponseBody(raw.text)
        val after = afterSend
        if (after != null) {
            data = after(raw.url, raw.code, data, currentOptions)
        }
        if (raw.code >= 400) {
            val responseObject = data as? JsonObject
                ?: buildJsonObject {
                    if (data !is JsonNull) put("message", data)
                }
            throw ClientException(
                url = raw.url,
                status = raw.code,
                response = responseObject,
            )
        }
        return data
    }

    private data class RawResponse(
        val url: String,
        val code: Int,
        val text: String,
    )

    private fun parseResponseBody(text: String): JsonElement {
        if (text.isEmpty()) return JsonObject(emptyMap())
        return try {
            json.parseToJsonElement(text)
        } catch (_: Throwable) {
            JsonPrimitive(text)
        }
    }

    private fun requiresRequestBody(method: String): Boolean = when (method) {
        "POST", "PUT", "PATCH", "PROPPATCH", "REPORT" -> true
        else -> false
    }
}

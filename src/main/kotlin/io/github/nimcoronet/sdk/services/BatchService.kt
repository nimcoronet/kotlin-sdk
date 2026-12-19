package io.github.nimcoronet.sdk.services

import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.FileUpload
import io.github.nimcoronet.sdk.RecordOptions
import io.github.nimcoronet.sdk.SendOptions
import io.github.nimcoronet.sdk.encodeURIComponent
import io.github.nimcoronet.sdk.mergeOptionsQuery
import io.github.nimcoronet.sdk.serializeQueryParams
import io.github.nimcoronet.sdk.toJsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Alias kept in the services package for callers importing it from there. */
public typealias BatchResult = io.github.nimcoronet.sdk.BatchResult

/**
 * Service for building and sending transactional batch requests
 * (`POST /api/batch`).
 */
public open class BatchService(public val client: Coronet) {
    internal data class BatchRequestEntry(
        val method: String,
        val url: String,
        val headers: Map<String, String>,
        val body: Map<String, Any?>,
        val files: List<FileUpload>,
    )

    private val requests = ArrayList<BatchRequestEntry>()
    private val subs = LinkedHashMap<String, SubBatchService>()

    /** Starts (or returns the cached) sub-batch builder for a collection. */
    public open fun collection(collectionIdOrName: String): SubBatchService =
        subs.getOrPut(collectionIdOrName) { SubBatchService(this, collectionIdOrName) }

    /**
     * Sends all queued sub-requests to `/api/batch` and returns the results
     * in request order.
     */
    public open suspend fun send(options: SendOptions = SendOptions()): List<BatchResult> {
        val requestElements = ArrayList<JsonElement>(requests.size)
        val allFiles = ArrayList<FileUpload>()

        for ((index, request) in requests.withIndex()) {
            val entry = buildJsonObject {
                put("method", request.method)
                put("url", request.url)
                put(
                    "headers",
                    buildJsonObject {
                        for ((key, value) in request.headers) put(key, value)
                    },
                )
                put("body", toJsonElement(request.body))
            }
            requestElements.add(entry)

            for (file in request.files) {
                allFiles.add(
                    FileUpload(
                        field = "requests.$index.${file.field}",
                        filename = file.filename,
                        bytes = file.bytes,
                        contentType = file.contentType,
                    ),
                )
            }
        }

        val payload = buildJsonObject {
            put("requests", JsonArray(requestElements))
        }

        val data = client.send(
            "/api/batch",
            SendOptions(
                method = "POST",
                body = payload,
                query = options.query,
                headers = options.headers,
                files = allFiles,
            ),
        )

        val array = data as? JsonArray ?: return emptyList()
        return array.map { BatchResult.fromJson(it) }
    }

    internal fun addRequest(entry: BatchRequestEntry) {
        requests.add(entry)
    }
}

/**
 * Builder for record requests targeting a single collection within a
 * [BatchService].
 */
public class SubBatchService internal constructor(
    private val batch: BatchService,
    public val collectionIdOrName: String,
) {
    /** Registers an upsert (`PUT /records`) request. */
    @JvmOverloads
    public fun upsert(
        body: Map<String, Any?> = emptyMap(),
        files: List<FileUpload> = emptyList(),
        options: RecordOptions = RecordOptions(),
    ) {
        add("PUT", recordUrl(options, null, includeRecordOptions = true), body, files, options)
    }

    /** Registers a create (`POST /records`) request. */
    @JvmOverloads
    public fun create(
        body: Map<String, Any?> = emptyMap(),
        files: List<FileUpload> = emptyList(),
        options: RecordOptions = RecordOptions(),
    ) {
        add("POST", recordUrl(options, null, includeRecordOptions = true), body, files, options)
    }

    /** Registers an update (`PATCH /records/{id}`) request. */
    @JvmOverloads
    public fun update(
        id: String,
        body: Map<String, Any?> = emptyMap(),
        files: List<FileUpload> = emptyList(),
        options: RecordOptions = RecordOptions(),
    ) {
        add("PATCH", recordUrl(options, id, includeRecordOptions = true), body, files, options)
    }

    /** Registers a delete (`DELETE /records/{id}`) request. */
    @JvmOverloads
    public fun delete(
        id: String,
        options: RecordOptions = RecordOptions(),
    ) {
        add("DELETE", recordUrl(options, id, includeRecordOptions = false), emptyMap(), emptyList(), options)
    }

    private fun add(
        method: String,
        url: String,
        body: Map<String, Any?>,
        files: List<FileUpload>,
        options: RecordOptions,
    ) {
        val (cleanBody, extractedFiles) = prepareBodyAndFiles(body, files)
        batch.addRequest(
            BatchService.BatchRequestEntry(
                method = method,
                url = url,
                headers = LinkedHashMap(options.headers),
                body = cleanBody,
                files = extractedFiles,
            ),
        )
    }

    private fun recordUrl(
        options: RecordOptions,
        recordId: String?,
        includeRecordOptions: Boolean,
    ): String {
        var path = "/api/collections/${encodeURIComponent(collectionIdOrName)}/records"
        if (recordId != null) {
            path += "/${encodeURIComponent(recordId)}"
        }
        val query = if (includeRecordOptions) {
            mergeOptionsQuery(
                base = options.query,
                expand = options.expand,
                fields = options.fields,
            )
        } else {
            LinkedHashMap<String, Any?>().apply { putAll(options.query) }
        }
        val qs = serializeQueryParams(query)
        if (qs.isNotEmpty()) {
            path += (if (path.contains("?")) "&" else "?") + qs
        }
        return path
    }

    private fun prepareBodyAndFiles(
        body: Map<String, Any?>,
        files: List<FileUpload>,
    ): Pair<Map<String, Any?>, List<FileUpload>> {
        val cleanBody = LinkedHashMap<String, Any?>()
        val collectedFiles = ArrayList<FileUpload>()
        collectedFiles.addAll(files)

        for ((key, value) in body) {
            when (value) {
                is FileUpload -> {
                    collectedFiles.add(
                        FileUpload(
                            field = key,
                            filename = value.filename,
                            bytes = value.bytes,
                            contentType = value.contentType,
                        ),
                    )
                }
                is List<*> -> {
                    if (value.isNotEmpty() && value.all { it is FileUpload }) {
                        for (item in value) {
                            val file = item as FileUpload
                            collectedFiles.add(
                                FileUpload(
                                    field = key,
                                    filename = file.filename,
                                    bytes = file.bytes,
                                    contentType = file.contentType,
                                ),
                            )
                        }
                    } else {
                        cleanBody[key] = value
                    }
                }
                else -> cleanBody[key] = value
            }
        }
        return cleanBody to collectedFiles
    }
}

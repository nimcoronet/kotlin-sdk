package io.github.nimcoronet.sdk.services

import io.github.nimcoronet.sdk.ClientException
import io.github.nimcoronet.sdk.CollectionModel
import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.ListOptions
import io.github.nimcoronet.sdk.RecordOptions
import io.github.nimcoronet.sdk.ResultList
import io.github.nimcoronet.sdk.SendOptions
import io.github.nimcoronet.sdk.encodeURIComponent
import io.github.nimcoronet.sdk.mergeOptionsQuery
import io.github.nimcoronet.sdk.toJsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Service handling the Collections admin API (`/api/collections`).
 *
 * All endpoints require a superuser auth token, except none of the methods
 * check it locally (the server validates it).
 */
public open class CollectionService(public val client: Coronet) {

    public open val baseCrudPath: String
        get() = "/api/collections"

    public open suspend fun getList(
        page: Int = 1,
        perPage: Int = 30,
        options: ListOptions = ListOptions(),
    ): ResultList<CollectionModel> {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
            filter = options.filter,
            sort = options.sort,
        )
        query["page"] = page
        query["perPage"] = perPage
        if (options.skipTotal != null) query["skipTotal"] = if (options.skipTotal) 1 else 0
        val data = client.send(
            baseCrudPath,
            SendOptions(method = "GET", query = query, headers = options.headers),
        ) as? JsonObject ?: JsonObject(emptyMap())
        return decodeResultList(data)
    }

    public open suspend fun getFullList(options: ListOptions): List<CollectionModel> =
        getFullList(options.batch, options)

    public open suspend fun getFullList(
        batch: Int = 1000,
        options: ListOptions = ListOptions(),
    ): List<CollectionModel> {
        val result = ArrayList<CollectionModel>()
        val pageSize = if (batch <= 0) 1000 else batch
        var page = 1
        while (true) {
            val listOptions = ListOptions(
                expand = options.expand,
                fields = options.fields,
                query = options.query,
                headers = options.headers,
                filter = options.filter,
                sort = options.sort,
                skipTotal = true,
                batch = options.batch,
            )
            val list = getList(page, pageSize, listOptions)
            result.addAll(list.items)
            if (list.items.size < pageSize || list.items.isEmpty()) break
            page++
        }
        return result
    }

    public open suspend fun getOne(
        id: String,
        options: RecordOptions = RecordOptions(),
    ): CollectionModel {
        if (id.isEmpty()) {
            throw ClientException(
                url = client.buildUrl("$baseCrudPath/"),
                status = 404,
                response = buildJsonObject {
                    put("code", 404)
                    put("message", "Missing required record id.")
                    put("data", JsonObject(emptyMap()))
                },
            )
        }
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        val data = client.send(
            "$baseCrudPath/${encodeURIComponent(id)}",
            SendOptions(method = "GET", query = query, headers = options.headers),
        )
        return asCollectionModel(data)
    }

    public open suspend fun create(
        body: Map<String, Any?> = emptyMap(),
        options: RecordOptions = RecordOptions(),
    ): CollectionModel {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        val data = client.send(
            baseCrudPath,
            SendOptions(
                method = "POST",
                body = body,
                query = query,
                headers = options.headers,
            ),
        )
        return asCollectionModel(data)
    }

    public open suspend fun update(
        id: String,
        body: Map<String, Any?> = emptyMap(),
        options: RecordOptions = RecordOptions(),
    ): CollectionModel {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        val data = client.send(
            "$baseCrudPath/${encodeURIComponent(id)}",
            SendOptions(
                method = "PATCH",
                body = body,
                query = query,
                headers = options.headers,
            ),
        )
        return asCollectionModel(data)
    }

    public open suspend fun delete(
        id: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "$baseCrudPath/${encodeURIComponent(id)}",
            SendOptions(method = "DELETE", query = query, headers = options.headers),
        )
        return true
    }

    /**
     * Deletes all records associated with the specified collection.
     */
    public open suspend fun truncate(
        collectionIdOrName: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "$baseCrudPath/${encodeURIComponent(collectionIdOrName)}/truncate",
            SendOptions(method = "DELETE", query = query, headers = options.headers),
        )
        return true
    }

    /**
     * Imports the provided collections configuration.
     *
     * Each element may be a [CollectionModel], a [JsonObject], or a map/JSON
     * serializable value describing a collection.
     *
     * If [deleteMissing] is `true`, all local collections (and their fields)
     * that are not present in the imported configuration will be deleted
     * (including their related records data).
     */
    public open suspend fun `import`(
        collections: List<Any?>,
        deleteMissing: Boolean = false,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val serialized: List<JsonElement> = collections.map { item ->
            when (item) {
                is CollectionModel -> item.toJson()
                is JsonObject -> item
                else -> toJsonElement(item)
            }
        }
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        client.send(
            "$baseCrudPath/import",
            SendOptions(
                method = "PUT",
                body = mapOf(
                    "collections" to serialized,
                    "deleteMissing" to deleteMissing,
                ),
                query = query,
                headers = options.headers,
            ),
        )
        return true
    }

    /**
     * Returns a map keyed by collection type (`base`, `auth`, `view`) with
     * scaffolded collection models populated with their default field values.
     */
    public open suspend fun getScaffolds(
        options: RecordOptions = RecordOptions(),
    ): Map<String, CollectionModel> {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        val data = client.send(
            "$baseCrudPath/meta/scaffolds",
            SendOptions(method = "GET", query = query, headers = options.headers),
        ) as? JsonObject ?: JsonObject(emptyMap())
        val result = LinkedHashMap<String, CollectionModel>()
        for ((key, value) in data) {
            result[key] = CollectionModel(value as? JsonObject ?: JsonObject(emptyMap()))
        }
        return result
    }

    private fun asCollectionModel(data: JsonElement): CollectionModel =
        CollectionModel(data as? JsonObject ?: JsonObject(emptyMap()))

    private fun decodeResultList(data: JsonObject): ResultList<CollectionModel> {
        fun intField(name: String): Int =
            (data[name] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        val items = (data["items"] as? JsonArray)?.mapNotNull { element ->
            (element as? JsonObject)?.let { CollectionModel(it) }
        } ?: emptyList()
        return ResultList(
            page = intField("page"),
            perPage = intField("perPage"),
            totalItems = intField("totalItems"),
            totalPages = intField("totalPages"),
            items = items,
        )
    }
}

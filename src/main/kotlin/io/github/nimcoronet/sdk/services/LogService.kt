package io.github.nimcoronet.sdk.services

import io.github.nimcoronet.sdk.ClientException
import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.HourlyStats
import io.github.nimcoronet.sdk.ListOptions
import io.github.nimcoronet.sdk.LogModel
import io.github.nimcoronet.sdk.RecordOptions
import io.github.nimcoronet.sdk.ResultList
import io.github.nimcoronet.sdk.SendOptions
import io.github.nimcoronet.sdk.encodeURIComponent
import io.github.nimcoronet.sdk.mergeOptionsQuery
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Service handling the Logs admin API (`/api/logs`).
 */
public open class LogService(public val client: Coronet) {

    /** Returns a paginated logs list. */
    public open suspend fun getList(
        page: Int = 1,
        perPage: Int = 30,
        options: ListOptions = ListOptions(),
    ): ResultList<LogModel> {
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
            "/api/logs",
            SendOptions(method = "GET", query = query, headers = options.headers),
        ) as? JsonObject ?: JsonObject(emptyMap())
        return decodeResultList(data)
    }

    /**
     * Returns a single log by its id.
     *
     * Throws a synthetic 404 [ClientException] when [id] is empty.
     */
    public open suspend fun getOne(
        id: String,
        options: RecordOptions = RecordOptions(),
    ): LogModel {
        if (id.isEmpty()) {
            throw ClientException(
                url = client.buildUrl("/api/logs/"),
                status = 404,
                response = buildJsonObject {
                    put("code", 404)
                    put("message", "Missing required log id.")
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
            "/api/logs/${encodeURIComponent(id)}",
            SendOptions(method = "GET", query = query, headers = options.headers),
        ) as? JsonObject ?: JsonObject(emptyMap())
        return client.json.decodeFromJsonElement(LogModel.serializer(), data)
    }

    /** Returns request logs statistics. */
    public open suspend fun getStats(
        options: RecordOptions = RecordOptions(),
    ): List<HourlyStats> {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        return fetchStats(query, options)
    }

    /** Returns request logs statistics filtered by [filter]. */
    public open suspend fun getStats(
        filter: String,
        options: RecordOptions = RecordOptions(),
    ): List<HourlyStats> {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
            filter = filter,
        )
        return fetchStats(query, options)
    }

    private suspend fun fetchStats(
        query: Map<String, Any?>,
        options: RecordOptions,
    ): List<HourlyStats> {
        val data = client.send(
            "/api/logs/stats",
            SendOptions(method = "GET", query = query, headers = options.headers),
        )
        val array = data as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            (element as? JsonObject)?.let {
                client.json.decodeFromJsonElement(HourlyStats.serializer(), it)
            }
        }
    }

    private fun decodeResultList(data: JsonObject): ResultList<LogModel> {
        fun intField(name: String): Int =
            (data[name] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        val items = (data["items"] as? JsonArray)?.mapNotNull { element ->
            (element as? JsonObject)?.let {
                client.json.decodeFromJsonElement(LogModel.serializer(), it)
            }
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

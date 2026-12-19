package io.github.nimcoronet.sdk.services

import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.RecordOptions
import io.github.nimcoronet.sdk.SendOptions
import io.github.nimcoronet.sdk.SqlResult
import io.github.nimcoronet.sdk.mergeOptionsQuery
import kotlinx.serialization.json.JsonObject

/**
 * Service handling the SQL admin API (`POST /api/sql`).
 *
 * Only superusers are allowed to execute queries.
 */
public open class SqlService(public val client: Coronet) {

    /** Executes the specified raw SQL query. */
    public open suspend fun run(
        query: String,
        options: RecordOptions = RecordOptions(),
    ): SqlResult {
        val queryParams = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        val data = client.send(
            "/api/sql",
            SendOptions(
                method = "POST",
                body = mapOf("query" to query),
                query = queryParams,
                headers = options.headers,
            ),
        )
        return SqlResult.fromJson(data as? JsonObject ?: JsonObject(emptyMap()))
    }
}

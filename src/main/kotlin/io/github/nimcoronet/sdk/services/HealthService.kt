package io.github.nimcoronet.sdk.services

import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.HealthCheck
import io.github.nimcoronet.sdk.RecordOptions
import io.github.nimcoronet.sdk.SendOptions
import io.github.nimcoronet.sdk.mergeOptionsQuery
import kotlinx.serialization.json.JsonObject

/**
 * Service handling the Health API (`/api/health`).
 */
public open class HealthService(public val client: Coronet) {

    /** Checks the health status of the API. */
    public open suspend fun check(
        options: RecordOptions = RecordOptions(),
    ): HealthCheck {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        val data = client.send(
            "/api/health",
            SendOptions(method = "GET", query = query, headers = options.headers),
        ) as? JsonObject ?: JsonObject(emptyMap())
        return client.json.decodeFromJsonElement(HealthCheck.serializer(), data)
    }
}

package io.github.nimcoronet.sdk.services

import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.CronJob
import io.github.nimcoronet.sdk.RecordOptions
import io.github.nimcoronet.sdk.SendOptions
import io.github.nimcoronet.sdk.encodeURIComponent
import io.github.nimcoronet.sdk.mergeOptionsQuery
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Service handling the Crons admin API (`/api/crons`).
 */
public open class CronService(public val client: Coronet) {

    /** Returns all registered cron jobs. */
    public open suspend fun getFullList(
        options: RecordOptions = RecordOptions(),
    ): List<CronJob> {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        val data = client.send(
            "/api/crons",
            SendOptions(method = "GET", query = query, headers = options.headers),
        )
        val array = data as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            (element as? JsonObject)?.let {
                client.json.decodeFromJsonElement(CronJob.serializer(), it)
            }
        }
    }

    /** Runs the specified cron job. */
    public open suspend fun run(
        jobId: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "/api/crons/${encodeURIComponent(jobId)}",
            SendOptions(method = "POST", query = query, headers = options.headers),
        )
        return true
    }
}

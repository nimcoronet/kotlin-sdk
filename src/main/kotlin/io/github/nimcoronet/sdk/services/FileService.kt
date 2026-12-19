package io.github.nimcoronet.sdk.services

import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.RecordModel
import io.github.nimcoronet.sdk.SendOptions
import io.github.nimcoronet.sdk.encodeURIComponent
import io.github.nimcoronet.sdk.serializeQueryParams
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Service handling the Files API: building record file download URLs and
 * issuing short-lived file tokens.
 */
public open class FileService(public val client: Coronet) {

    /**
     * Builds an absolute URL for a record file.
     *
     * Returns an empty string when the filename, record id or record
     * collection reference is missing.
     *
     * @param record the record containing the file
     * @param filename the stored filename
     * @param thumb optional thumbnail size (e.g. `100x100`)
     * @param download when `true`, adds the `download=true` query parameter
     * @param token optional file access token
     */
    @JvmOverloads
    public open fun getURL(
        record: RecordModel,
        filename: String,
        thumb: String? = null,
        download: Boolean? = null,
        token: String? = null,
    ): String {
        if (filename.isEmpty() || record.id.isEmpty()) return ""
        val collectionIdOrName = record.collectionId.ifEmpty { record.collectionName }
        if (collectionIdOrName.isEmpty()) return ""

        val path = "/api/files/" +
            "${encodeURIComponent(collectionIdOrName)}/" +
            "${encodeURIComponent(record.id)}/" +
            encodeURIComponent(filename)
        var url = client.buildUrl(path)

        val query = LinkedHashMap<String, Any?>()
        if (!thumb.isNullOrEmpty()) query["thumb"] = thumb
        if (download == true) query["download"] = true
        if (!token.isNullOrEmpty()) query["token"] = token

        val qs = serializeQueryParams(query)
        if (qs.isNotEmpty()) {
            url += (if (url.contains("?")) "&" else "?") + qs
        }
        return url
    }

    /** Legacy alias for [getURL]. */
    @JvmOverloads
    public open fun getUrl(
        record: RecordModel,
        filename: String,
        thumb: String? = null,
        download: Boolean? = null,
        token: String? = null,
    ): String = getURL(record, filename, thumb, download, token)

    /** Requests a new short-lived file access token for the current auth state. */
    public open suspend fun getToken(options: SendOptions = SendOptions()): String {
        val data = client.send(
            "/api/files/token",
            options.copy(method = "POST"),
        )
        val tokenElement = (data as? JsonObject)?.get("token")
        if (tokenElement == null || tokenElement is JsonNull) return ""
        return (tokenElement as? JsonPrimitive)?.content ?: ""
    }
}

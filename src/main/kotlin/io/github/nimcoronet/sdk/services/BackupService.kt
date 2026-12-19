package io.github.nimcoronet.sdk.services

import io.github.nimcoronet.sdk.BackupFileInfo
import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.FileUpload
import io.github.nimcoronet.sdk.RecordOptions
import io.github.nimcoronet.sdk.SendOptions
import io.github.nimcoronet.sdk.encodeURIComponent
import io.github.nimcoronet.sdk.mergeOptionsQuery
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Service handling the Backups admin API (`/api/backups`).
 */
public open class BackupService(public val client: Coronet) {

    /** Returns all available backup files. */
    public open suspend fun getFullList(
        options: RecordOptions = RecordOptions(),
    ): List<BackupFileInfo> {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        val data = client.send(
            "/api/backups",
            SendOptions(method = "GET", query = query, headers = options.headers),
        )
        val array = data as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            (element as? JsonObject)?.let {
                client.json.decodeFromJsonElement(BackupFileInfo.serializer(), it)
            }
        }
    }

    /** Initializes a new backup with the given basename (e.g. `my_backup.zip`). */
    public open suspend fun create(
        basename: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        client.send(
            "/api/backups",
            SendOptions(
                method = "POST",
                body = mapOf("name" to basename),
                query = query,
                headers = options.headers,
            ),
        )
        return true
    }

    /**
     * Uploads an existing backup file (multipart field name must be `file`).
     */
    public open suspend fun upload(
        body: Map<String, Any?> = emptyMap(),
        files: List<FileUpload> = emptyList(),
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        client.send(
            "/api/backups/upload",
            SendOptions(
                method = "POST",
                body = body,
                query = query,
                headers = options.headers,
                files = files,
            ),
        )
        return true
    }

    /** Uploads a single backup file. */
    public open suspend fun upload(
        file: FileUpload,
        options: RecordOptions = RecordOptions(),
    ): Boolean = upload(emptyMap(), listOf(file), options)

    /** Deletes a single backup file. */
    public open suspend fun delete(
        key: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "/api/backups/${encodeURIComponent(key)}",
            SendOptions(method = "DELETE", query = query, headers = options.headers),
        )
        return true
    }

    /** Initializes an app data restore from an existing backup. */
    public open suspend fun restore(
        key: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "/api/backups/${encodeURIComponent(key)}/restore",
            SendOptions(method = "POST", query = query, headers = options.headers),
        )
        return true
    }

    /**
     * Builds a download URL for a single existing backup using a superuser
     * file token (obtainable via `pb.files.getToken()`) and the backup key.
     */
    public open fun getDownloadURL(
        token: String,
        key: String,
        query: Map<String, Any?> = emptyMap(),
    ): String {
        val params = LinkedHashMap<String, Any?>()
        params.putAll(query)
        if (!params.containsKey("token")) params["token"] = token
        return client.buildUrl("/api/backups/${encodeURIComponent(key)}", params)
    }
}

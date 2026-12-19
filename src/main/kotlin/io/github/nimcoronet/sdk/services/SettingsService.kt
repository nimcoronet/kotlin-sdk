package io.github.nimcoronet.sdk.services

import io.github.nimcoronet.sdk.AppleClientSecret
import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.RecordOptions
import io.github.nimcoronet.sdk.SendOptions
import io.github.nimcoronet.sdk.mergeOptionsQuery
import kotlinx.serialization.json.JsonObject

/**
 * Service handling the Settings admin API (`/api/settings`).
 */
public open class SettingsService(public val client: Coronet) {

    /** Fetches all available app settings. */
    public open suspend fun getAll(options: RecordOptions = RecordOptions()): JsonObject {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        return client.send(
            "/api/settings",
            SendOptions(method = "GET", query = query, headers = options.headers),
        ) as? JsonObject ?: JsonObject(emptyMap())
    }

    /** Bulk updates app settings (partial update semantics on the server). */
    public open suspend fun update(
        body: Map<String, Any?> = emptyMap(),
        options: RecordOptions = RecordOptions(),
    ): JsonObject {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        return client.send(
            "/api/settings",
            SendOptions(method = "PATCH", body = body, query = query, headers = options.headers),
        ) as? JsonObject ?: JsonObject(emptyMap())
    }

    /**
     * Performs an S3 filesystem connection test.
     *
     * @param filesystem `"storage"` or `"backups"`
     */
    public open suspend fun testS3(
        filesystem: String = "storage",
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        client.send(
            "/api/settings/test/s3",
            SendOptions(
                method = "POST",
                body = mapOf("filesystem" to filesystem),
                query = query,
                headers = options.headers,
            ),
        )
        return true
    }

    /**
     * Sends a test email.
     *
     * @param collectionIdOrName auth collection id or name (empty falls back to `_superusers` on newer servers)
     * @param emailTemplate one of `verification`, `password-reset`, `email-change`, `otp`, `login-alert`
     */
    public open suspend fun testEmail(
        collectionIdOrName: String,
        toEmail: String,
        emailTemplate: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        client.send(
            "/api/settings/test/email",
            SendOptions(
                method = "POST",
                body = mapOf(
                    "collection" to collectionIdOrName,
                    "email" to toEmail,
                    "template" to emailTemplate,
                ),
                query = query,
                headers = options.headers,
            ),
        )
        return true
    }

    /** Generates a new Apple OAuth2 client secret. */
    public open suspend fun generateAppleClientSecret(
        clientId: String,
        teamId: String,
        keyId: String,
        privateKey: String,
        duration: Int,
        options: RecordOptions = RecordOptions(),
    ): AppleClientSecret {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
        )
        val data = client.send(
            "/api/settings/apple/generate-client-secret",
            SendOptions(
                method = "POST",
                body = mapOf(
                    "clientId" to clientId,
                    "teamId" to teamId,
                    "keyId" to keyId,
                    "privateKey" to privateKey,
                    "duration" to duration,
                ),
                query = query,
                headers = options.headers,
            ),
        ) as? JsonObject ?: JsonObject(emptyMap())
        return client.json.decodeFromJsonElement(AppleClientSecret.serializer(), data)
    }
}

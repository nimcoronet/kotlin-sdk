package io.github.nimcoronet.sdk

import io.github.nimcoronet.sdk.services.UnsubscribeFunc
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Service for a single collection's records and auth endpoints
 * (mirrors the JS SDK's `RecordService`).
 */
public class RecordService(
    public val client: Coronet,
    public val collectionIdOrName: String,
) {
    public val baseCollectionPath: String
        get() = "/api/collections/${encodeURIComponent(collectionIdOrName)}"

    public val baseCrudPath: String
        get() = "$baseCollectionPath/records"

    public val isSuperusers: Boolean
        get() = collectionIdOrName == "_superusers" || collectionIdOrName == "_pbc_2773867675"

    // ------------------------------------------------------------------
    // Realtime delegation

    public suspend fun subscribe(
        topic: String = "*",
        options: SendOptions = SendOptions(),
        listener: (RecordSubscriptionEvent) -> Unit,
    ): UnsubscribeFunc {
        if (topic.isEmpty()) throw IllegalArgumentException("Missing topic.")
        return client.realtime.subscribe("$collectionIdOrName/$topic", options) { element ->
            val obj = element as? JsonObject ?: return@subscribe
            listener(RecordSubscriptionEvent.fromJson(obj))
        }
    }

    public suspend fun unsubscribe(topic: String? = null) {
        if (!topic.isNullOrEmpty()) {
            client.realtime.unsubscribe("$collectionIdOrName/$topic")
        } else {
            client.realtime.unsubscribeByPrefix(collectionIdOrName)
        }
    }

    // ------------------------------------------------------------------
    // CRUD

    public suspend fun getList(
        page: Int = 1,
        perPage: Int = 30,
        options: ListOptions = ListOptions(),
    ): ResultList<RecordModel> {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
            filter = options.filter,
            sort = options.sort,
        )
        query["page"] = page
        query["perPage"] = perPage
        if (options.skipTotal != null) {
            query["skipTotal"] = if (options.skipTotal) 1 else 0
        }
        val data = client.send(
            baseCrudPath,
            SendOptions(method = "GET", query = query, headers = options.headers),
        ) as? JsonObject ?: JsonObject(emptyMap())
        return decodeResultList(data)
    }

    public suspend fun getFullList(options: ListOptions): List<RecordModel> =
        getFullList(options.batch, options)

    public suspend fun getFullList(
        batch: Int = 1000,
        options: ListOptions = ListOptions(),
    ): List<RecordModel> {
        val result = ArrayList<RecordModel>()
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

    public suspend fun getFirstListItem(
        filter: String,
        options: ListOptions = ListOptions(),
    ): RecordModel {
        val query = mergeOptionsQuery(
            base = options.query,
            expand = options.expand,
            fields = options.fields,
            filter = filter,
            sort = options.sort,
            skipTotal = 1,
        )
        query["page"] = 1
        query["perPage"] = 1
        val data = client.send(
            baseCrudPath,
            SendOptions(method = "GET", query = query, headers = options.headers),
        ) as? JsonObject ?: JsonObject(emptyMap())
        val list = decodeResultList(data)
        if (list.items.isEmpty()) {
            throw ClientException(
                url = client.buildURL(baseCrudPath),
                status = 404,
                response = buildJsonObject {
                    put("code", 404)
                    put("message", "The requested resource wasn't found.")
                    put("data", JsonObject(emptyMap()))
                },
            )
        }
        return list.items.first()
    }

    public suspend fun getOne(
        id: String,
        options: RecordOptions = RecordOptions(),
    ): RecordModel {
        if (id.isEmpty()) {
            throw ClientException(
                url = client.buildURL("$baseCrudPath/"),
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
        return asRecordModel(data)
    }

    public suspend fun create(
        body: Map<String, Any?> = emptyMap(),
        files: List<FileUpload> = emptyList(),
        options: RecordOptions = RecordOptions(),
    ): RecordModel {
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
                files = files,
            ),
        )
        return asRecordModel(data)
    }

    public suspend fun update(
        id: String,
        body: Map<String, Any?> = emptyMap(),
        files: List<FileUpload> = emptyList(),
        options: RecordOptions = RecordOptions(),
    ): RecordModel {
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
                files = files,
            ),
        )
        val updated = asRecordModel(data)
        val storeRecord = client.authStore.record
        if (storeRecord != null &&
            storeRecord.id == updated.id &&
            (storeRecord.collectionId == collectionIdOrName || storeRecord.collectionName == collectionIdOrName)
        ) {
            val merged = LinkedHashMap<String, JsonElement>()
            merged.putAll(storeRecord.data)
            merged.putAll(updated.data)
            val oldExpand = storeRecord.expand
            val newExpand = updated.expand
            if (oldExpand != null || newExpand != null) {
                val mergedExpand = LinkedHashMap<String, JsonElement>()
                oldExpand?.let { mergedExpand.putAll(it) }
                newExpand?.let { mergedExpand.putAll(it) }
                merged["expand"] = JsonObject(mergedExpand)
            }
            client.authStore.save(client.authStore.token, RecordModel(JsonObject(merged)))
        }
        return updated
    }

    public suspend fun delete(
        id: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "$baseCrudPath/${encodeURIComponent(id)}",
            SendOptions(method = "DELETE", query = query, headers = options.headers),
        )
        val storeRecord = client.authStore.record
        if (storeRecord != null &&
            storeRecord.id == id &&
            (storeRecord.collectionId == collectionIdOrName || storeRecord.collectionName == collectionIdOrName)
        ) {
            client.authStore.clear()
        }
        return true
    }

    // ------------------------------------------------------------------
    // Auth

    public suspend fun listAuthMethods(options: RecordOptions = RecordOptions()): AuthMethodsList {
        val query = mergeOptionsQuery(base = options.query, expand = options.expand, fields = options.fields)
        if (options.fields == null && !query.containsKey("fields")) {
            query["fields"] = "mfa,otp,password,oauth2"
        }
        val data = client.send(
            "$baseCollectionPath/auth-methods",
            SendOptions(method = "GET", query = query, headers = options.headers),
        ) as? JsonObject ?: JsonObject(emptyMap())
        return AuthMethodsList.fromJson(data, client.json)
    }

    public suspend fun authWithPassword(
        identity: String,
        password: String,
        options: RecordOptions = RecordOptions(),
    ): RecordAuthResponse {
        val query = mergeOptionsQuery(base = options.query, expand = options.expand, fields = options.fields)
        val data = client.send(
            "$baseCollectionPath/auth-with-password",
            SendOptions(
                method = "POST",
                body = mapOf("identity" to identity, "password" to password),
                query = query,
                headers = options.headers,
            ),
        )
        return authResponse(data)
    }

    public suspend fun authWithOAuth2Code(
        provider: String,
        code: String,
        codeVerifier: String,
        redirectUrl: String,
        createData: Map<String, Any?> = emptyMap(),
        options: RecordOptions = RecordOptions(),
    ): RecordAuthResponse {
        val query = mergeOptionsQuery(base = options.query, expand = options.expand, fields = options.fields)
        val data = client.send(
            "$baseCollectionPath/auth-with-oauth2",
            SendOptions(
                method = "POST",
                body = mapOf(
                    "provider" to provider,
                    "code" to code,
                    "codeVerifier" to codeVerifier,
                    "redirectURL" to redirectUrl,
                    "createData" to createData,
                ),
                query = query,
                headers = options.headers,
            ),
        )
        return authResponse(data)
    }

    public suspend fun authRefresh(options: RecordOptions = RecordOptions()): RecordAuthResponse {
        val query = mergeOptionsQuery(base = options.query, expand = options.expand, fields = options.fields)
        val data = client.send(
            "$baseCollectionPath/auth-refresh",
            SendOptions(method = "POST", query = query, headers = options.headers),
        )
        return authResponse(data)
    }

    public suspend fun requestPasswordReset(
        email: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "$baseCollectionPath/request-password-reset",
            SendOptions(
                method = "POST",
                body = mapOf("email" to email),
                query = query,
                headers = options.headers,
            ),
        )
        return true
    }

    public suspend fun confirmPasswordReset(
        passwordResetToken: String,
        password: String,
        passwordConfirm: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "$baseCollectionPath/confirm-password-reset",
            SendOptions(
                method = "POST",
                body = mapOf(
                    "token" to passwordResetToken,
                    "password" to password,
                    "passwordConfirm" to passwordConfirm,
                ),
                query = query,
                headers = options.headers,
            ),
        )
        return true
    }

    public suspend fun requestVerification(
        email: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "$baseCollectionPath/request-verification",
            SendOptions(
                method = "POST",
                body = mapOf("email" to email),
                query = query,
                headers = options.headers,
            ),
        )
        return true
    }

    public suspend fun confirmVerification(
        verificationToken: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "$baseCollectionPath/confirm-verification",
            SendOptions(
                method = "POST",
                body = mapOf("token" to verificationToken),
                query = query,
                headers = options.headers,
            ),
        )
        val payload = getTokenPayload(verificationToken)
        val storeRecord = client.authStore.record
        if (storeRecord != null &&
            !storeRecord.getBoolean("verified") &&
            storeRecord.id == (payload["id"] as? JsonPrimitive)?.content &&
            storeRecord.collectionId == (payload["collectionId"] as? JsonPrimitive)?.content
        ) {
            val updated = storeRecord.copyWith("verified", JsonPrimitive(true))
            client.authStore.save(client.authStore.token, updated)
        }
        return true
    }

    public suspend fun requestEmailChange(
        newEmail: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "$baseCollectionPath/request-email-change",
            SendOptions(
                method = "POST",
                body = mapOf("newEmail" to newEmail),
                query = query,
                headers = options.headers,
            ),
        )
        return true
    }

    public suspend fun confirmEmailChange(
        emailChangeToken: String,
        password: String,
        options: RecordOptions = RecordOptions(),
    ): Boolean {
        val query = mergeOptionsQuery(base = options.query)
        client.send(
            "$baseCollectionPath/confirm-email-change",
            SendOptions(
                method = "POST",
                body = mapOf("token" to emailChangeToken, "password" to password),
                query = query,
                headers = options.headers,
            ),
        )
        val payload = getTokenPayload(emailChangeToken)
        val storeRecord = client.authStore.record
        if (storeRecord != null &&
            storeRecord.id == (payload["id"] as? JsonPrimitive)?.content &&
            storeRecord.collectionId == (payload["collectionId"] as? JsonPrimitive)?.content
        ) {
            client.authStore.clear()
        }
        return true
    }

    public suspend fun requestOTP(
        email: String,
        options: RecordOptions = RecordOptions(),
    ): OTPResponse {
        val query = mergeOptionsQuery(base = options.query)
        val data = client.send(
            "$baseCollectionPath/request-otp",
            SendOptions(
                method = "POST",
                body = mapOf("email" to email),
                query = query,
                headers = options.headers,
            ),
        ) as? JsonObject ?: JsonObject(emptyMap())
        val otpId = (data["otpId"] as? JsonPrimitive)?.content ?: ""
        return OTPResponse(otpId)
    }

    public suspend fun authWithOTP(
        otpId: String,
        password: String,
        options: RecordOptions = RecordOptions(),
    ): RecordAuthResponse {
        val query = mergeOptionsQuery(base = options.query, expand = options.expand, fields = options.fields)
        val data = client.send(
            "$baseCollectionPath/auth-with-otp",
            SendOptions(
                method = "POST",
                body = mapOf("otpId" to otpId, "password" to password),
                query = query,
                headers = options.headers,
            ),
        )
        return authResponse(data)
    }

    public suspend fun impersonate(
        recordId: String,
        duration: Int = 0,
        options: RecordOptions = RecordOptions(),
    ): Coronet {
        val query = mergeOptionsQuery(base = options.query, expand = options.expand, fields = options.fields)
        val headers = LinkedHashMap<String, String>()
        headers.putAll(options.headers)
        val hasAuthorization = headers.keys.any { it.equals("Authorization", ignoreCase = true) }
        if (!hasAuthorization) headers["Authorization"] = client.authStore.token

        val tempClient = Coronet(
            baseUrl = client.baseUrl,
            authStore = MemoryAuthStore(),
            lang = client.lang,
            httpClient = client.httpClient,
            json = client.json,
        )
        val data = tempClient.send(
            "$baseCollectionPath/impersonate/${encodeURIComponent(recordId)}",
            SendOptions(
                method = "POST",
                body = mapOf("duration" to duration),
                query = query,
                headers = headers,
            ),
        )
        val auth = RecordAuthResponse.fromJson(data as? JsonObject ?: JsonObject(emptyMap()))
        tempClient.authStore.save(auth.token, auth.record)
        return tempClient
    }

    public suspend fun authAnonymous(options: RecordOptions = RecordOptions()): RecordAuthResponse {
        val query = mergeOptionsQuery(base = options.query, expand = options.expand, fields = options.fields)
        val data = client.send(
            "$baseCollectionPath/auth-anonymous",
            SendOptions(method = "POST", query = query, headers = options.headers),
        )
        return authResponse(data)
    }

    public suspend fun upgradeAnonymous(
        email: String,
        password: String,
        passwordConfirm: String,
        options: RecordOptions = RecordOptions(),
    ): RecordAuthResponse {
        val query = mergeOptionsQuery(base = options.query, expand = options.expand, fields = options.fields)
        val data = client.send(
            "$baseCollectionPath/upgrade-anonymous",
            SendOptions(
                method = "POST",
                body = mapOf(
                    "email" to email,
                    "password" to password,
                    "passwordConfirm" to passwordConfirm,
                ),
                query = query,
                headers = options.headers,
            ),
        )
        return authResponse(data)
    }

    private fun authResponse(data: JsonElement): RecordAuthResponse {
        val auth = RecordAuthResponse.fromJson(data as? JsonObject ?: JsonObject(emptyMap()))
        client.authStore.save(auth.token, auth.record)
        return auth
    }

    private fun asRecordModel(data: JsonElement): RecordModel =
        RecordModel(data as? JsonObject ?: JsonObject(emptyMap()))

    private fun decodeResultList(data: JsonObject): ResultList<RecordModel> {
        fun intField(name: String): Int =
            (data[name] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        val items = (data["items"] as? JsonArray)?.mapNotNull { el ->
            (el as? JsonObject)?.let { RecordModel(it) }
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

/** Coronet extension: anonymous sign-in for the given auth collection (Coronet only). */
public suspend fun Coronet.authAnonymous(
    collection: String = "users",
    options: RecordOptions = RecordOptions(),
): RecordAuthResponse = collection(collection).authAnonymous(options)

/** Coronet extension: upgrade an anonymous record to email/password (Coronet only). */
public suspend fun Coronet.upgradeAnonymous(
    email: String,
    password: String,
    passwordConfirm: String,
    collection: String = "users",
    options: RecordOptions = RecordOptions(),
): RecordAuthResponse = collection(collection).upgradeAnonymous(email, password, passwordConfirm, options)

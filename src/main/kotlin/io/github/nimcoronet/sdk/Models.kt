package io.github.nimcoronet.sdk

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

/**
 * A PocketBase/Coronet record. Wraps the raw [JsonObject] and provides
 * typed accessors plus [decode] for users' own `@Serializable` classes.
 */
public class RecordModel(public val data: JsonObject = JsonObject(emptyMap())) {

    public val id: String get() = getString("id")
    public val collectionId: String get() = getString("collectionId")
    public val collectionName: String get() = getString("collectionName")
    public val expand: JsonObject? get() = data["expand"] as? JsonObject

    public fun jsonValue(field: String): JsonElement? {
        if (field.isEmpty()) return data
        val parts = field.split('.')
        var current: JsonElement? = data
        for (part in parts) {
            current = when (val c = current) {
                is JsonObject -> c[part]
                is JsonArray -> part.toIntOrNull()?.let { c.getOrNull(it) }
                else -> null
            }
            if (current == null) return null
        }
        return current
    }

    public fun getString(field: String, defaultValue: String = ""): String {
        val el = jsonValue(field) ?: return defaultValue
        if (el is JsonNull) return defaultValue
        return (el as? JsonPrimitive)?.content ?: defaultValue
    }

    public fun getInt(field: String, defaultValue: Int = 0): Int {
        val el = jsonValue(field) ?: return defaultValue
        if (el is JsonNull) return defaultValue
        val content = (el as? JsonPrimitive)?.content ?: return defaultValue
        return content.toIntOrNull() ?: content.toDoubleOrNull()?.toInt() ?: defaultValue
    }

    public fun getLong(field: String, defaultValue: Long = 0L): Long {
        val el = jsonValue(field) ?: return defaultValue
        if (el is JsonNull) return defaultValue
        val content = (el as? JsonPrimitive)?.content ?: return defaultValue
        return content.toLongOrNull() ?: content.toDoubleOrNull()?.toLong() ?: defaultValue
    }

    public fun getDouble(field: String, defaultValue: Double = 0.0): Double {
        val el = jsonValue(field) ?: return defaultValue
        if (el is JsonNull) return defaultValue
        val content = (el as? JsonPrimitive)?.content ?: return defaultValue
        return content.toDoubleOrNull() ?: defaultValue
    }

    public fun getBoolean(field: String, defaultValue: Boolean = false): Boolean {
        val el = jsonValue(field) ?: return defaultValue
        if (el is JsonNull) return defaultValue
        val content = (el as? JsonPrimitive)?.content ?: return defaultValue
        return when (content) {
            "true" -> true
            "false" -> false
            else -> content.toIntOrNull()?.let { it != 0 } ?: defaultValue
        }
    }

    public fun getStringList(field: String, defaultValue: List<String> = emptyList()): List<String> {
        val el = jsonValue(field) ?: return defaultValue
        if (el is JsonNull) return defaultValue
        return when (el) {
            is JsonArray -> el.mapNotNull { item ->
                if (item is JsonNull) null else (item as? JsonPrimitive)?.content ?: item.toString()
            }
            is JsonPrimitive -> listOf(el.content)
            else -> defaultValue
        }
    }

    public inline fun <reified T> get(field: String, defaultValue: T? = null, json: Json = defaultJson): T? {
        val el = jsonValue(field)
        if (el == null || el is JsonNull) return defaultValue
        return try {
            json.decodeFromJsonElement(kotlinx.serialization.serializer<T>(), el)
        } catch (_: Exception) {
            defaultValue
        }
    }

    public inline fun <reified T> decode(json: Json = defaultJson): T =
        json.decodeFromJsonElement(kotlinx.serialization.serializer<T>(), data)

    public fun toJson(): JsonObject = data

    public fun copyWith(field: String, value: JsonElement): RecordModel {
        val map = LinkedHashMap<String, JsonElement>(data)
        map[field] = value
        return RecordModel(JsonObject(map))
    }

    override fun toString(): String = data.toString()
}

/** A generic paginated result list. */
public data class ResultList<T>(
    public val page: Int = 0,
    public val perPage: Int = 0,
    public val totalItems: Int = 0,
    public val totalPages: Int = 0,
    public val items: List<T> = emptyList(),
)

/** Successful auth response. */
public data class RecordAuthResponse(
    public val token: String = "",
    public val record: RecordModel = RecordModel(),
    public val meta: JsonObject? = null,
) {
    public companion object {
        public fun fromJson(obj: JsonObject): RecordAuthResponse {
            val token = (obj["token"] as? JsonPrimitive)?.content ?: ""
            val record = RecordModel(obj["record"] as? JsonObject ?: JsonObject(emptyMap()))
            val meta = obj["meta"] as? JsonObject
            return RecordAuthResponse(token, record, meta)
        }
    }
}

/** A PocketBase collection model (wraps the raw JSON). */
public class CollectionModel(public val data: JsonObject = JsonObject(emptyMap())) {
    public val id: String get() = getString("id")
    public val name: String get() = getString("name")
    public val type: String get() = getString("type")
    public val system: Boolean get() = getBoolean("system")
    public val listRule: String? get() = nullableString("listRule")
    public val viewRule: String? get() = nullableString("viewRule")
    public val createRule: String? get() = nullableString("createRule")
    public val updateRule: String? get() = nullableString("updateRule")
    public val deleteRule: String? get() = nullableString("deleteRule")
    public val fields: JsonArray get() = data["fields"] as? JsonArray ?: JsonArray(emptyList())
    public val indexes: JsonArray get() = data["indexes"] as? JsonArray ?: JsonArray(emptyList())

    private fun nullableString(key: String): String? {
        val el = data[key] ?: return null
        if (el is JsonNull) return null
        return (el as? JsonPrimitive)?.content
    }

    public fun getString(field: String, defaultValue: String = ""): String {
        val el = data[field] ?: return defaultValue
        if (el is JsonNull) return defaultValue
        return (el as? JsonPrimitive)?.content ?: defaultValue
    }

    public fun getBoolean(field: String, defaultValue: Boolean = false): Boolean {
        val el = data[field] ?: return defaultValue
        if (el is JsonNull) return defaultValue
        val content = (el as? JsonPrimitive)?.content ?: return defaultValue
        return when (content) {
            "true" -> true
            "false" -> false
            else -> defaultValue
        }
    }

    public inline fun <reified T> decode(json: Json = defaultJson): T =
        json.decodeFromJsonElement(kotlinx.serialization.serializer<T>(), data)

    public fun toJson(): JsonObject = data

    override fun toString(): String = data.toString()
}

// ---------------------------------------------------------------------------
// Auth methods / misc DTOs

public data class AuthMethodMfa(
    public val enabled: Boolean = false,
    public val duration: Int = 0,
)

public data class AuthMethodOtp(
    public val enabled: Boolean = false,
    public val duration: Int = 0,
)

public data class AuthMethodPassword(
    public val enabled: Boolean = false,
    public val identityFields: List<String> = emptyList(),
)

public data class AuthProviderInfo(
    public val name: String = "",
    public val displayName: String = "",
    public val state: String = "",
    public val authURL: String = "",
    public val codeVerifier: String = "",
    public val codeChallenge: String = "",
    public val codeChallengeMethod: String = "",
)

public data class AuthMethodOAuth2(
    public val enabled: Boolean = false,
    public val providers: List<AuthProviderInfo> = emptyList(),
)

public data class AuthMethodsList(
    public val mfa: AuthMethodMfa = AuthMethodMfa(),
    public val otp: AuthMethodOtp = AuthMethodOtp(),
    public val password: AuthMethodPassword = AuthMethodPassword(),
    public val oauth2: AuthMethodOAuth2 = AuthMethodOAuth2(),
) {
    public companion object {
        public fun fromJson(obj: JsonObject, json: Json = defaultJson): AuthMethodsList {
            val mfaObj = obj["mfa"] as? JsonObject
            val otpObj = obj["otp"] as? JsonObject
            val passwordObj = obj["password"] as? JsonObject
            val oauth2Obj = obj["oauth2"] as? JsonObject
            val providers = (oauth2Obj?.get("providers") as? JsonArray)?.mapNotNull { el ->
                val p = el as? JsonObject ?: return@mapNotNull null
                AuthProviderInfo(
                    name = (p["name"] as? JsonPrimitive)?.content ?: "",
                    displayName = (p["displayName"] as? JsonPrimitive)?.content ?: "",
                    state = (p["state"] as? JsonPrimitive)?.content ?: "",
                    authURL = (p["authURL"] as? JsonPrimitive)?.content
                        ?: (p["authUrl"] as? JsonPrimitive)?.content ?: "",
                    codeVerifier = (p["codeVerifier"] as? JsonPrimitive)?.content ?: "",
                    codeChallenge = (p["codeChallenge"] as? JsonPrimitive)?.content ?: "",
                    codeChallengeMethod = (p["codeChallengeMethod"] as? JsonPrimitive)?.content ?: "",
                )
            } ?: emptyList()
            return AuthMethodsList(
                mfa = AuthMethodMfa(
                    enabled = booleanOf(mfaObj?.get("enabled")),
                    duration = intOf(mfaObj?.get("duration")),
                ),
                otp = AuthMethodOtp(
                    enabled = booleanOf(otpObj?.get("enabled")),
                    duration = intOf(otpObj?.get("duration")),
                ),
                password = AuthMethodPassword(
                    enabled = booleanOf(passwordObj?.get("enabled")),
                    identityFields = ((passwordObj?.get("identityFields") as? JsonArray) ?: JsonArray(emptyList()))
                        .mapNotNull { (it as? JsonPrimitive)?.content },
                ),
                oauth2 = AuthMethodOAuth2(
                    enabled = booleanOf(oauth2Obj?.get("enabled")),
                    providers = providers,
                ),
            )
        }

        private fun booleanOf(el: JsonElement?): Boolean =
            (el as? JsonPrimitive)?.content == "true"

        private fun intOf(el: JsonElement?): Int =
            (el as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
    }
}

public data class OTPResponse(public val otpId: String = "")

public data class RecordSubscriptionEvent(
    public val action: String,
    public val record: RecordModel,
) {
    public companion object {
        public fun fromJson(obj: JsonObject): RecordSubscriptionEvent =
            RecordSubscriptionEvent(
                action = (obj["action"] as? JsonPrimitive)?.content ?: "",
                record = RecordModel(obj["record"] as? JsonObject ?: JsonObject(emptyMap())),
            )
    }
}

@kotlinx.serialization.Serializable
public data class LogModel(
    public val id: String = "",
    public val created: String = "",
    public val updated: String = "",
    public val level: Int = 0,
    public val message: String = "",
    public val data: JsonObject = JsonObject(emptyMap()),
)

@kotlinx.serialization.Serializable
public data class BackupFileInfo(
    public val key: String = "",
    public val size: Long = 0,
    public val modified: String = "",
)

@kotlinx.serialization.Serializable
public data class CronJob(
    public val id: String = "",
    public val expression: String = "",
)

@kotlinx.serialization.Serializable
public data class HealthCheck(
    public val code: Int = 0,
    public val message: String = "",
    public val data: JsonObject = JsonObject(emptyMap()),
)

package io.github.nimcoronet.sdk

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/** Decodes the (unverified) payload of a JWT. Returns an empty object on any failure. */
public fun getTokenPayload(token: String): JsonObject {
    if (token.isEmpty()) return JsonObject(emptyMap())
    return try {
        val parts = token.split(".")
        if (parts.size < 2) return JsonObject(emptyMap())
        val decoded = Base64.getUrlDecoder().decode(padBase64(parts[1]))
        val text = String(decoded, Charsets.UTF_8)
        defaultJson.parseToJsonElement(text) as? JsonObject ?: JsonObject(emptyMap())
    } catch (_: Throwable) {
        JsonObject(emptyMap())
    }
}

/** Loosely checks whether the token is expired (mirrors JS `isTokenExpired`). */
public fun isTokenExpired(token: String, thresholdSeconds: Long = 0): Boolean {
    val payload = getTokenPayload(token)
    if (payload.isEmpty()) return true
    val expElement = payload["exp"]
    if (expElement == null || expElement is JsonNull) return false
    val exp = (expElement as? JsonPrimitive)?.content?.toDoubleOrNull() ?: return false
    val nowSeconds = System.currentTimeMillis() / 1000.0
    return !(exp - thresholdSeconds > nowSeconds)
}

private fun padBase64(input: String): String {
    val remainder = input.length % 4
    return if (remainder == 0) input else input + "=".repeat(4 - remainder)
}

/** Listener invoked on auth store changes. */
public typealias AuthStoreListener = (token: String, record: RecordModel?) -> Unit

/**
 * Base authentication store. Stores the auth token and record in memory and
 * notifies change listeners. Mirrors the JS SDK's `BaseAuthStore`.
 */
public open class AuthStore @JvmOverloads constructor(
    initialToken: String = "",
    initialRecord: RecordModel? = null,
) {
    private var currentToken: String = initialToken
    private var currentRecord: RecordModel? = initialRecord
    private val listeners = CopyOnWriteArrayList<AuthStoreListener>()

    public open val token: String get() = currentToken
    public open val record: RecordModel? get() = currentRecord

    public open val isValid: Boolean get() = !isTokenExpired(token)

    public open val isSuperuser: Boolean
        get() {
            val payload = getTokenPayload(token)
            val type = (payload["type"] as? JsonPrimitive)?.content
            if (type != "auth") return false
            val recordCollection = record?.collectionName?.takeIf { it.isNotEmpty() }
            if (recordCollection == "_superusers") return true
            if (recordCollection == null) {
                val collectionId = (payload["collectionId"] as? JsonPrimitive)?.content
                return collectionId == "pbc_3142635823"
            }
            return false
        }

    public open fun save(token: String, record: RecordModel? = null) {
        currentToken = token
        currentRecord = record
        triggerChange()
    }

    public open fun clear() {
        currentToken = ""
        currentRecord = null
        triggerChange()
    }

    public fun onChange(listener: AuthStoreListener): () -> Unit =
        registerListener(listener, fireImmediately = false)

    public fun onChange(listener: AuthStoreListener, fireImmediately: Boolean): () -> Unit =
        registerListener(listener, fireImmediately)

    private fun registerListener(listener: AuthStoreListener, fireImmediately: Boolean): () -> Unit {
        listeners.add(listener)
        if (fireImmediately) listener(token, record)
        return { listeners.remove(listener) }
    }

    protected open fun triggerChange() {
        for (listener in listeners) {
            try {
                listener(currentToken, currentRecord)
            } catch (_: Throwable) {
                // listener errors must not break the store
            }
        }
    }

    internal fun loadWithoutNotify(token: String, record: RecordModel?) {
        currentToken = token
        currentRecord = record
    }
}

/** Default in-memory auth store. */
public class MemoryAuthStore @JvmOverloads constructor(
    initialToken: String = "",
    initialRecord: RecordModel? = null,
) : AuthStore(initialToken, initialRecord)

/**
 * Auth store backed by an async persistence callback. Persists the JSON
 * `{"token": ..., "record": ...}` and queues writes in order.
 *
 * Typical usage from Android is with SharedPreferences/DataStore:
 * ```
 * val store = AsyncAuthStore(
 *     save = { prefs.edit().putString("pb_auth", it).apply() },
 *     initial = prefs.getString("pb_auth", null),
 * )
 * ```
 */
public class AsyncAuthStore @JvmOverloads constructor(
    save: suspend (String) -> Unit,
    initial: String? = null,
    clear: (suspend () -> Unit)? = null,
) : AuthStore() {

    private val saveFunc: suspend (String) -> Unit = save
    private val clearFunc: (suspend () -> Unit)? = clear
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (operation in queue) {
                try {
                    operation()
                } catch (_: Throwable) {
                    // persistence errors should not crash the caller
                }
            }
        }
        if (!initial.isNullOrEmpty()) {
            loadInitial(initial)
        }
    }

    override fun save(token: String, record: RecordModel?) {
        super.save(token, record)
        val payload = buildJsonObject {
            put("token", token)
            put("record", record?.toJson() ?: JsonNull)
        }
        val serialized = defaultJson.encodeToString(JsonElement.serializer(), payload)
        enqueue { saveFunc(serialized) }
    }

    override fun clear() {
        super.clear()
        val clearHandler = clearFunc
        if (clearHandler != null) {
            enqueue { clearHandler() }
        } else {
            enqueue { saveFunc("") }
        }
    }

    private fun enqueue(operation: suspend () -> Unit) {
        queue.trySend(operation)
    }

    private fun loadInitial(initial: String) {
        val decoded = try {
            defaultJson.parseToJsonElement(initial) as? JsonObject
        } catch (_: Throwable) {
            null
        } ?: return
        val token = (decoded["token"] as? JsonPrimitive)?.content
            ?: (decoded["token"]?.takeIf { it !is JsonNull }?.toString()?.trim('"') ?: "")
        val recordEl = decoded["record"] ?: decoded["model"]
        val record = when (recordEl) {
            is JsonObject -> RecordModel(recordEl)
            else -> null
        }
        loadWithoutNotify(token, record)
    }

    /** Waits until every previously queued persistence write has completed. */
    public suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        queue.send { done.complete(Unit) }
        done.await()
    }
}

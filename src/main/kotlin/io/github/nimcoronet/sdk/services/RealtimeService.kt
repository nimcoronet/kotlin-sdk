package io.github.nimcoronet.sdk.services

import io.github.nimcoronet.sdk.ClientException
import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.SendOptions
import io.github.nimcoronet.sdk.encodeURIComponent
import io.github.nimcoronet.sdk.toJsonElement
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException

/** Type of the function returned by subscribe methods. */
public typealias UnsubscribeFunc = suspend () -> Unit

/**
 * Service handling the Realtime API (SSE subscriptions).
 *
 * Uses okhttp-sse to open `GET /api/realtime`, waits for the `PB_CONNECT`
 * event, then posts the current subscription list (and auth header) to
 * `POST /api/realtime`. Reconnects automatically with backoff and re-posts
 * subscriptions whenever the connection is re-established or the auth store
 * token changes.
 */
public open class RealtimeService(public val client: Coronet) {
    private class Listener(val callback: (JsonElement) -> Unit)

    private sealed interface Signal {
        val attemptId: Long

        data class Event(
            override val attemptId: Long,
            val id: String,
            val eventType: String,
            val data: String,
        ) : Signal

        data class Closed(override val attemptId: Long) : Signal

        data class Failed(
            override val attemptId: Long,
            val error: Throwable,
        ) : Signal
    }

    private class DisconnectCleanup(
        val eventSource: EventSource?,
        val timeoutJob: Job?,
        val reconnectJob: Job?,
        val pendingConnects: List<CompletableDeferred<Unit>>,
        val callbackSubscriptions: List<String>?,
    )

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val signalChannel = Channel<Signal>(Channel.UNLIMITED)

    private val subscriptions = LinkedHashMap<String, MutableList<Listener>>()
    private val pendingConnects = ArrayList<CompletableDeferred<Unit>>()
    private val pendingSubmits = ArrayList<CompletableDeferred<Unit>>()

    private var submitProcessing: Boolean = false
    @Volatile
    private var pendingConnectCount: Int = 0
    @Volatile
    private var clientIdInternal: String = ""
    @Volatile
    private var eventSource: EventSource? = null
    private var lastSentSubscriptions: List<String> = emptyList()
    private var reconnectAttempts: Int = 0
    private var reconnectJob: Job? = null
    private var connectTimeoutJob: Job? = null
    private var attemptCounter: Long = 0
    private var activeAttemptId: Long = 0
    private var connecting: Boolean = false
    private var lastAuthToken: String = client.authStore.token

    /** The established SSE connection client id (empty when disconnected). */
    public open val clientId: String get() = clientIdInternal

    /** Whether the realtime connection is currently established. */
    public open val isConnected: Boolean
        get() = eventSource != null && clientIdInternal.isNotEmpty() && pendingConnectCount == 0

    /**
     * Invoked when the realtime connection is closed, either because all
     * subscriptions were removed or because of a network/server error.
     * Receives the active subscription keys at the time of disconnect.
     */
    public open var onDisconnect: ((activeSubscriptions: List<String>) -> Unit)? = null

    init {
        client.authStore.onChange { token, _ ->
            val previous = lastAuthToken
            if (token != previous) {
                lastAuthToken = token
                scope.launch {
                    try {
                        handleAuthTokenChanged()
                    } catch (_: Throwable) {
                        // background resubmission errors are ignored
                    }
                }
            }
        }

        scope.launch {
            for (signal in signalChannel) {
                try {
                    when (signal) {
                        is Signal.Event -> {
                            if (signal.eventType == "PB_CONNECT") {
                                handleConnectEvent(signal.attemptId, signal.id, signal.data)
                            } else {
                                dispatchEvent(signal.attemptId, signal.eventType, signal.data)
                            }
                        }
                        is Signal.Closed -> {
                            connectErrorHandler(
                                IOException("Failed to establish realtime connection."),
                                signal.attemptId,
                            )
                        }
                        is Signal.Failed -> {
                            connectErrorHandler(signal.error, signal.attemptId)
                        }
                    }
                } catch (_: Throwable) {
                    // keep the signal consumer alive
                }
            }
        }
    }

    /**
     * Subscribes to [topic]; [listener] receives the parsed JSON event data.
     *
     * @return a suspend function that unsubscribes this listener.
     */
    public open suspend fun subscribe(
        topic: String,
        options: SendOptions = SendOptions(),
        listener: (JsonElement) -> Unit,
    ): UnsubscribeFunc {
        if (topic.isEmpty()) throw IllegalArgumentException("topic must be set.")

        val key = buildSubscriptionKey(topic, options)
        val entry = Listener(listener)

        var startConnect = false
        var connectDeferred: CompletableDeferred<Unit>? = null
        var needSubmit = false
        var startSubmit = false

        mutex.withLock {
            val list = subscriptions.getOrPut(key) { ArrayList() }
            val isFirst = list.isEmpty()
            list.add(entry)

            when {
                isConnectedLocked() -> {
                    if (isFirst) {
                        needSubmit = true
                    }
                }
                reconnectAttempts > 0 -> {
                    // A reconnect is already pending; subscription will be
                    // included when the connection is re-established.
                }
                else -> {
                    val deferred = CompletableDeferred<Unit>()
                    pendingConnects.add(deferred)
                    pendingConnectCount = pendingConnects.size
                    connectDeferred = deferred
                    if (!connecting && eventSource == null) {
                        connecting = true
                        startConnect = true
                    }
                }
            }
        }

        if (startConnect) {
            initConnect()
        }
        if (needSubmit) {
            startSubmit = true
        }
        if (startSubmit) {
            submitSubscriptions()
        }
        connectDeferred?.await()

        return {
            unsubscribeByTopicAndListener(topic, entry)
        }
    }

    /**
     * Unsubscribes all listeners for [topic] (including variants with
     * `?options=...`), or all active subscriptions when [topic] is `null`/blank.
     */
    public open suspend fun unsubscribe(topic: String? = null) {
        mutex.withLock {
            if (topic.isNullOrEmpty()) {
                subscriptions.clear()
            } else {
                val keys = matchingTopicKeysLocked(topic)
                for (key in keys) {
                    subscriptions.remove(key)
                }
            }
        }
        submitSubscriptions()
    }

    /** Unsubscribes all subscriptions whose key starts with [prefix]. */
    public open suspend fun unsubscribeByPrefix(prefix: String) {
        var removed = false
        mutex.withLock {
            val keys = subscriptions.keys.filter { "$it?".startsWith(prefix) }
            for (key in keys) {
                subscriptions.remove(key)
                removed = true
            }
        }
        if (removed) {
            submitSubscriptions()
        }
    }

    // ------------------------------------------------------------------
    // Subscription helpers

    private fun buildSubscriptionKey(topic: String, options: SendOptions): String {
        if (options.query.isEmpty() && options.headers.isEmpty()) return topic
        val optionsObject = buildJsonObject {
            put("query", toJsonElement(options.query))
            put("headers", toJsonElement(options.headers))
        }
        val encoded = "options=" +
            encodeURIComponent(client.json.encodeToString(JsonElement.serializer(), optionsObject))
        return topic + (if (topic.contains("?")) "&" else "?") + encoded
    }

    private fun matchingTopicKeysLocked(topic: String): List<String> {
        val prefix = if (topic.contains("?")) topic else "$topic?"
        return subscriptions.keys.filter { "$it?".startsWith(prefix) }
    }

    private fun hasSubscriptionListenersLocked(): Boolean =
        subscriptions.values.any { it.isNotEmpty() }

    private fun getNonEmptySubscriptionKeysLocked(): List<String> =
        subscriptions.filterValues { it.isNotEmpty() }.keys.toList()

    private fun hasUnsentSubscriptionsLocked(): Boolean {
        val current = getNonEmptySubscriptionKeysLocked()
        if (current.size != lastSentSubscriptions.size) return true
        return current.any { it !in lastSentSubscriptions }
    }

    private fun isConnectedLocked(): Boolean =
        eventSource != null && clientIdInternal.isNotEmpty() && pendingConnects.isEmpty()

    private suspend fun unsubscribeByTopicAndListener(topic: String, entry: Listener) {
        mutex.withLock {
            val keys = matchingTopicKeysLocked(topic)
            for (key in keys) {
                val list = subscriptions[key] ?: continue
                list.removeAll { it === entry }
                if (list.isEmpty()) {
                    subscriptions.remove(key)
                }
            }
        }
        submitSubscriptions()
    }

    // ------------------------------------------------------------------
    // Connection lifecycle

    private suspend fun initConnect() {
        val (cleanup, attemptId) = mutex.withLock {
            val cleanup = disconnectLocked(keepReconnect = true)
            connecting = true
            val id = ++attemptCounter
            activeAttemptId = id
            connectTimeoutJob = scope.launch {
                delay(MAX_CONNECT_TIMEOUT_MS)
                connectErrorHandler(IOException("EventSource connect took too long."), id)
            }
            cleanup to id
        }
        finishCleanup(cleanup)

        val request = try {
            Request.Builder()
                .url(client.buildUrl("/api/realtime"))
                .header("Accept", "text/event-stream")
                .header("Accept-Language", client.lang)
                .build()
        } catch (t: Throwable) {
            connectErrorHandler(t, attemptId)
            return
        }

        val listener = object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                // connection opened; PB_CONNECT event carries the client id
            }

            override fun onEvent(
                eventSource: EventSource,
                id: String?,
                type: String?,
                data: String,
            ) {
                val eventType = type ?: "message"
                signalChannel.trySend(Signal.Event(attemptId, id ?: "", eventType, data))
            }

            override fun onClosed(eventSource: EventSource) {
                signalChannel.trySend(Signal.Closed(attemptId))
            }

            override fun onFailure(
                eventSource: EventSource,
                t: Throwable?,
                response: Response?,
            ) {
                val error = t ?: IOException(
                    if (response != null) {
                        "Realtime connection failed with HTTP ${response.code}."
                    } else {
                        "Failed to establish realtime connection."
                    },
                )
                signalChannel.trySend(Signal.Failed(attemptId, error))
            }
        }

        val source = try {
            EventSources.createFactory(client.httpClient).newEventSource(request, listener)
        } catch (t: Throwable) {
            connectErrorHandler(t, attemptId)
            return
        }

        val accepted = mutex.withLock {
            if (activeAttemptId == attemptId && eventSource == null) {
                eventSource = source
                true
            } else {
                false
            }
        }
        if (!accepted) {
            source.cancel()
        }
    }

    private suspend fun handleConnectEvent(attemptId: Long, eventId: String, data: String) {
        val parsed = parseEventData(data)
        val clientIdElement = (parsed as? JsonObject)?.get("clientId")
        val dataClientId = if (clientIdElement == null || clientIdElement is JsonNull) {
            ""
        } else {
            (clientIdElement as? JsonPrimitive)?.content ?: ""
        }
        val newClientId = eventId.ifEmpty { dataClientId }

        val accepted = mutex.withLock {
            if (attemptId != activeAttemptId) return@withLock false
            clientIdInternal = newClientId
            lastSentSubscriptions = emptyList()
            true
        }
        if (!accepted) return

        var failure: Throwable? = null
        try {
            submitSubscriptions()
        } catch (t: Throwable) {
            failure = t
        }
        if (failure != null) {
            mutex.withLock {
                if (attemptId == activeAttemptId) {
                    clientIdInternal = ""
                    lastSentSubscriptions = emptyList()
                }
            }
            connectErrorHandler(failure, attemptId)
            return
        }

        var pending: List<CompletableDeferred<Unit>> = emptyList()
        var pbConnectListeners: List<Listener> = emptyList()
        val stillCurrent = mutex.withLock {
            if (attemptId != activeAttemptId) return@withLock false
            reconnectAttempts = 0
            connecting = false
            val timeout = connectTimeoutJob
            connectTimeoutJob = null
            timeout?.cancel()
            val reconnect = reconnectJob
            reconnectJob = null
            reconnect?.cancel()
            pending = pendingConnects.toList()
            pendingConnects.clear()
            pendingConnectCount = 0
            pbConnectListeners = collectPBConnectListenersLocked()
            true
        }
        if (!stillCurrent) return

        pending.forEach { it.complete(Unit) }
        for (listener in pbConnectListeners) {
            try {
                listener.callback(parsed)
            } catch (_: Throwable) {
                // listener errors must not break the connection
            }
        }
    }

    private fun collectPBConnectListenersLocked(): List<Listener> {
        val result = ArrayList<Listener>()
        val prefix = "PB_CONNECT?"
        for ((key, listeners) in subscriptions) {
            if ("$key?".startsWith(prefix)) {
                result.addAll(listeners)
            }
        }
        return result
    }

    private suspend fun dispatchEvent(attemptId: Long, eventType: String, data: String) {
        val listeners = mutex.withLock {
            if (attemptId != activeAttemptId) return@withLock emptyList()
            subscriptions[eventType]?.toList() ?: emptyList()
        }
        if (listeners.isEmpty()) return
        val parsed = parseEventData(data)
        for (listener in listeners) {
            try {
                listener.callback(parsed)
            } catch (_: Throwable) {
                // listener errors must not break other listeners
            }
        }
    }

    private fun parseEventData(data: String): JsonElement {
        if (data.isEmpty()) return JsonObject(emptyMap())
        return try {
            val element = client.json.parseToJsonElement(data)
            if (element is JsonNull) JsonObject(emptyMap()) else element
        } catch (_: Throwable) {
            JsonObject(emptyMap())
        }
    }

    private suspend fun handleAuthTokenChanged() {
        val shouldSubmit = mutex.withLock {
            if (eventSource == null || clientIdInternal.isEmpty()) return@withLock false
            if (!hasSubscriptionListenersLocked()) return@withLock false
            lastSentSubscriptions = emptyList()
            true
        }
        if (shouldSubmit) {
            try {
                submitSubscriptions()
            } catch (_: Throwable) {
                // failed auth resubmission will be retried on reconnect
            }
        }
    }

    // ------------------------------------------------------------------
    // Subscription submission

    private suspend fun submitSubscriptions() {
        val deferred = CompletableDeferred<Unit>()
        var startProcessing = false
        mutex.withLock {
            pendingSubmits.add(deferred)
            if (!submitProcessing && pendingSubmits.size == 1) {
                submitProcessing = true
                startProcessing = true
            }
        }
        if (startProcessing) {
            scope.launch {
                processPendingSubmits()
            }
        }
        deferred.await()
    }

    private suspend fun processPendingSubmits() {
        while (true) {
            val batch = mutex.withLock {
                if (pendingSubmits.isEmpty()) {
                    submitProcessing = false
                    return
                }
                val copy = pendingSubmits.toList()
                pendingSubmits.clear()
                copy
            }
            try {
                sendSubscriptions()
                batch.forEach { it.complete(Unit) }
            } catch (t: Throwable) {
                batch.forEach { it.completeExceptionally(t) }
            }
        }
    }

    private suspend fun sendSubscriptions() {
        var disconnectNow = false
        var clientIdToSend = ""
        var subscriptionsToSend: List<String>? = null

        mutex.withLock {
            val hasListeners = hasSubscriptionListenersLocked()
            if (!hasListeners) {
                if (clientIdInternal.isNotEmpty() ||
                    eventSource != null ||
                    connecting ||
                    reconnectJob != null ||
                    reconnectAttempts > 0
                ) {
                    disconnectNow = true
                }
            } else if (clientIdInternal.isNotEmpty() && hasUnsentSubscriptionsLocked()) {
                clientIdToSend = clientIdInternal
                val keys = getNonEmptySubscriptionKeysLocked()
                lastSentSubscriptions = keys
                subscriptionsToSend = keys
            }
        }

        if (disconnectNow) {
            disconnectInternal(keepReconnect = false)
            return
        }

        val keys = subscriptionsToSend ?: return
        client.send(
            "/api/realtime",
            SendOptions(
                method = "POST",
                body = mapOf(
                    "clientId" to clientIdToSend,
                    "subscriptions" to keys,
                ),
            ),
        )
    }

    // ------------------------------------------------------------------
    // Reconnect / disconnect

    private suspend fun connectErrorHandler(error: Throwable, attemptId: Long) {
        var shouldReject = false
        var shouldSchedule = false
        var rejectList: List<CompletableDeferred<Unit>> = emptyList()
        var nextInterval: Long = 0L

        mutex.withLock {
            if (attemptId != activeAttemptId) return
            val currentClientId = clientIdInternal
            val attempts = reconnectAttempts
            if ((currentClientId.isEmpty() && attempts == 0) || attempts > MAX_RECONNECT_ATTEMPTS) {
                shouldReject = true
                rejectList = pendingConnects.toList()
                pendingConnects.clear()
                pendingConnectCount = 0
            } else {
                val index = minOf(attempts, PREDEFINED_RECONNECT_INTERVALS.size - 1)
                nextInterval = PREDEFINED_RECONNECT_INTERVALS[index]
                reconnectAttempts = attempts + 1
                shouldSchedule = true
            }
        }

        if (shouldReject) {
            val exception = if (error is ClientException) {
                error
            } else {
                ClientException(
                    url = client.buildUrl("/api/realtime"),
                    originalError = error,
                )
            }
            rejectList.forEach { it.completeExceptionally(exception) }
            disconnectInternal(keepReconnect = false)
            return
        }

        if (shouldSchedule) {
            disconnectInternal(keepReconnect = true)
            mutex.withLock {
                val job = scope.launch {
                    delay(nextInterval)
                    mutex.withLock {
                        reconnectJob = null
                    }
                    initConnect()
                }
                reconnectJob = job
            }
        }
    }

    private fun disconnectLocked(keepReconnect: Boolean): DisconnectCleanup {
        val callbackSubscriptions = if (clientIdInternal.isNotEmpty() && onDisconnect != null) {
            subscriptions.keys.toList()
        } else {
            null
        }

        val source = eventSource
        eventSource = null
        val timeout = connectTimeoutJob
        connectTimeoutJob = null
        val reconnect = reconnectJob
        reconnectJob = null

        val pending = if (!keepReconnect) {
            reconnectAttempts = 0
            val list = pendingConnects.toList()
            pendingConnects.clear()
            pendingConnectCount = 0
            list
        } else {
            emptyList()
        }

        clientIdInternal = ""
        lastSentSubscriptions = emptyList()
        activeAttemptId = 0
        connecting = false

        return DisconnectCleanup(source, timeout, reconnect, pending, callbackSubscriptions)
    }

    private suspend fun disconnectInternal(keepReconnect: Boolean = false) {
        val cleanup = mutex.withLock { disconnectLocked(keepReconnect) }
        finishCleanup(cleanup)
    }

    private fun finishCleanup(cleanup: DisconnectCleanup) {
        cleanup.timeoutJob?.cancel()
        cleanup.reconnectJob?.cancel()
        cleanup.eventSource?.cancel()
        cleanup.pendingConnects.forEach { it.complete(Unit) }
        cleanup.callbackSubscriptions?.let { invokeOnDisconnect(it) }
    }

    private fun invokeOnDisconnect(activeSubscriptions: List<String>) {
        val callback = onDisconnect ?: return
        try {
            callback(activeSubscriptions)
        } catch (_: Throwable) {
            // user callback errors must not break cleanup
        }
    }

    private companion object {
        private const val MAX_CONNECT_TIMEOUT_MS = 15_000L
        private const val MAX_RECONNECT_ATTEMPTS = Int.MAX_VALUE
        private val PREDEFINED_RECONNECT_INTERVALS = longArrayOf(
            200L,
            300L,
            500L,
            1_000L,
            1_200L,
            1_500L,
            2_000L,
        )
    }
}

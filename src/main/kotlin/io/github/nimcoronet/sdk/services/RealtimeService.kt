package io.github.nimcoronet.sdk.services

import io.github.nimcoronet.sdk.Coronet
import io.github.nimcoronet.sdk.SendOptions
import kotlinx.serialization.json.JsonElement

/** Type of the function returned by subscribe methods. */
public typealias UnsubscribeFunc = suspend () -> Unit

/**
 * Service handling the Realtime API (SSE subscriptions).
 *
 * TODO(phase B worker): implement SSE connection handling, PB_CONNECT,
 * resubscribe/reconnect and options support. This stub provides the API
 * surface used by RecordService.
 */
public open class RealtimeService(public val client: Coronet) {
    public open val isConnected: Boolean get() = false

    public open var onDisconnect: ((activeSubscriptions: List<String>) -> Unit)? = null

    /** Subscribes to [topic]; [listener] receives the raw JSON event data. */
    public open suspend fun subscribe(
        topic: String,
        options: SendOptions = SendOptions(),
        listener: (JsonElement) -> Unit,
    ): UnsubscribeFunc = TODO("RealtimeService.subscribe is not implemented in phase A")

    public open suspend fun unsubscribe(topic: String? = null): Unit =
        TODO("RealtimeService.unsubscribe is not implemented in phase A")

    public open suspend fun unsubscribeByPrefix(prefix: String): Unit =
        TODO("RealtimeService.unsubscribeByPrefix is not implemented in phase A")
}
